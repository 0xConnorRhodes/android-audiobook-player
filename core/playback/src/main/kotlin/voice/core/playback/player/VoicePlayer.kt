package voice.core.playback.player

import android.os.Looper
import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import voice.core.analytics.api.Analytics
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.markForPosition
import voice.core.data.repo.BookRepository
import voice.core.data.SkipSilenceTuning
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.SeekTimeStore
import voice.core.data.store.SkipSilenceTuningStore
import voice.core.logging.api.Logger
import voice.core.playback.PlaybackActive
import voice.core.playback.RemotePositionPrompter
import voice.core.playback.misc.Decibel
import voice.core.playback.misc.VolumeGain
import voice.core.playback.session.FlatMark
import voice.core.playback.session.SENTINEL_AFTER_ID
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.flattenedMarks
import voice.core.playback.session.playbackItemForPosition
import voice.core.playback.session.positionInMediaItem
import voice.core.playback.session.toMediaIdOrNull
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerState
import voice.core.sync.CouchSync
import voice.core.sync.latestRemoteResume
import java.time.Instant
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Inject
class VoicePlayer(
  private val player: Player,
  private val repo: BookRepository,
  @CurrentBookStore
  private val currentBookStoreId: DataStore<BookId?>,
  @SeekTimeStore
  private val seekTimeStore: DataStore<Int>,
  @AutoRewindAmountStore
  private val autoRewindAmountStore: DataStore<Int>,
  @SkipSilenceTuningStore
  private val skipSilenceTuningStore: DataStore<SkipSilenceTuning>,
  private val mediaItemProvider: MediaItemProvider,
  private val scope: CoroutineScope,
  private val volumeGain: VolumeGain,
  private val sleepTimer: SleepTimer,
  private val analytics: Analytics,
  private val couchSync: CouchSync,
  private val remotePositionPrompter: RemotePositionPrompter,
  private val playbackActive: PlaybackActive,
) : ForwardingPlayer(player) {

  /**
   * End-of-chapter sleep timer support.
   *
   * With the file-based playlist (one media item per file) there is no media-item
   * transition at an embedded chapter-mark boundary, so we can't ride
   * `DISCONTINUITY_REASON_AUTO_TRANSITION` anymore. Instead, whenever the timer
   * is armed and playback is active, we schedule an ExoPlayer [PlayerMessage] at
   * the start of the *next* mark; when playback reaches it, we pause there.
   * [PlayerMessage]s fire on the player's application looper (the same looper
   * `onPlaybackStateChanged(STATE_ENDED)` below uses), so this needs no polling.
   */
  private var endOfChapterMessage: PlayerMessage? = null

  private val endOfChapterSleepTimerListener = object : Player.Listener {
    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
      if (playWhenReady) scheduleEndOfChapterBoundary()
    }

    override fun onPositionDiscontinuity(
      oldPosition: Player.PositionInfo,
      newPosition: Player.PositionInfo,
      reason: Int,
    ) {
      // Reschedule only on a user seek. A natural AUTO_TRANSITION is exactly
      // the boundary the scheduled message targets, so we must NOT cancel it
      // here (doing so could race the message delivery and miss the pause).
      if (reason != DISCONTINUITY_REASON_AUTO_TRANSITION) {
        scheduleEndOfChapterBoundary()
      }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      // Last chapter of the book: no next mark to schedule, so pause at end.
      if (playbackState == STATE_ENDED) {
        pauseAndDisableSleepTimerIfEndOfChapter()
      }
    }
  }

  init {
    // Negative preamp dials ride the player volume where no
    // DynamicsProcessing exists (per-session LE negatives grossly
    // over-attenuate; see VolumeGainSetter.playerVolumeSink).
    volumeGain.bindPlayerVolume { player.volume = it }
    player.addListener(endOfChapterSleepTimerListener)
    // Track real playback activity for synchronous "is a book playing"
    // checks at app entry points (icon launch, notification tap).
    player.addListener(
      object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
          playbackActive.isPlaying = isPlaying
        }
      },
    )
    remotePositionPrompter.responder = { seek, prompt ->
      onRemotePositionResponse(seek, prompt)
    }
    // Skip silence tuning, applied live: retune the shared processor
    // chain, then toggle the ExoPlayer flag off and on so the audio
    // sink rebuilds its pipeline with the new processor and the new
    // parameters take over without restarting the chapter.
    scope.launch {
      skipSilenceTuningStore.data.collect { tuning ->
        SkipSilenceChain.retune(tuning)
        val exo = player as? ExoPlayer ?: return@collect
        if (exo.skipSilenceEnabled) {
          exo.skipSilenceEnabled = false
          exo.skipSilenceEnabled = true
        }
      }
    }
    // Arm the boundary the moment the end-of-chapter timer is enabled, even if
    // playback is already underway (play()/onPlayWhenReadyChanged won't fire).
    scope.launch {
      sleepTimer.state.collect { state ->
        if (state is SleepTimerState.Enabled.WithEndOfChapter) {
          scheduleEndOfChapterBoundary()
        }
      }
    }
  }

  private fun pauseAndDisableSleepTimerIfEndOfChapter() {
    if (sleepTimer.state.value !is SleepTimerState.Enabled.WithEndOfChapter) return
    Logger.v("Pausing due to EndOfChapter")
    sleepTimer.disable()
    player.pause()
  }

  private fun scheduleEndOfChapterBoundary() {
    val exo = player as? ExoPlayer ?: return
    endOfChapterMessage?.cancel()
    endOfChapterMessage = null
    if (sleepTimer.state.value !is SleepTimerState.Enabled.WithEndOfChapter) return
    val book = runBlocking { currentBook() } ?: return
    val fileIndex = player.currentMediaItemIndex.takeUnless { it == C.INDEX_UNSET } ?: return
    val position = player.currentPosition.takeUnless { it == C.TIME_UNSET } ?: return
    // The inner playlist carries the Wear sentinel items at both ends (see
    // MediaItemProvider.playbackItems), so chapter space is fileIndex - 1.
    val chapterIndex = fileIndex - 1
    val chapter = book.chapters.getOrNull(chapterIndex) ?: return
    val currentMark = chapter.markForPosition(position)
    val nextMarkInFile = chapter.chapterMarks.getOrNull(
      chapter.chapterMarks.indexOf(currentMark) + 1,
    )
    // Next mark in the same file, else the start of the next file, else nothing
    // (the last mark of the book pauses via STATE_ENDED above).
    val targetIndex: Int
    val targetPositionMs: Long
    when {
      nextMarkInFile != null -> {
        targetIndex = fileIndex
        targetPositionMs = nextMarkInFile.startMs
      }
      chapterIndex + 1 < book.chapters.size -> {
        targetIndex = fileIndex + 1
        targetPositionMs = 0L
      }
      else -> return
    }
    endOfChapterMessage = exo
      .createMessage { _, _ ->
        if (sleepTimer.state.value is SleepTimerState.Enabled.WithEndOfChapter) {
          Logger.v("Pausing due to EndOfChapter at mark boundary")
          sleepTimer.disable()
          player.seekTo(targetIndex, targetPositionMs)
          player.pause()
        }
      }
      .setPosition(targetIndex, targetPositionMs)
      .setLooper(Looper.getMainLooper())
      .send()
  }

  /**
   * Wall-clock time of the last CouchDB reconcile for the current book. Used to
   * gate resume-time pulls so we don't double-pull immediately after a load
   * (which already reconciled in [setBook]) while still catching a fresher
   * remote position written by another device while this app sat paused.
   */
  private var lastReconciledAt: Instant = Instant.EPOCH

  fun forceSeekToNext() {
    scope.launch {
      val book = currentBook() ?: return@launch
      val marks = book.flattenedMarks()
      val current = currentFlatMarkIndex(book, marks) ?: return@launch
      val next = marks.getOrNull(current + 1) ?: return@launch
      player.seekTo(next.chapterIndex + 1, next.mark.startMs)
    }
  }

  fun forceSeekToPrevious() {
    scope.launch {
      val book = currentBook() ?: return@launch
      val marks = book.flattenedMarks()
      val current = currentFlatMarkIndex(book, marks) ?: return@launch
      val currentMark = marks[current].mark
      val position = player.currentPosition
      // Restart the current mark if we're past its first couple of seconds;
      // otherwise jump to the previous mark's start (or the first mark).
      if (position - currentMark.startMs > THRESHOLD_FOR_BACK_SEEK_MS) {
        player.seekTo(marks[current].chapterIndex + 1, currentMark.startMs)
      } else {
        val previous = marks.getOrNull(current - 1)
        val target = previous ?: marks[current]
        player.seekTo(target.chapterIndex + 1, target.mark.startMs)
      }
    }
  }

  private suspend fun currentBook(): Book? {
    val id = currentBookStoreId.data.first() ?: return null
    return repo.get(id)
  }

  private fun currentFlatMarkIndex(book: Book, marks: List<FlatMark>): Int? {
    val fileIndex = player.currentMediaItemIndex.takeUnless { it == C.INDEX_UNSET } ?: return null
    val position = player.currentPosition.takeUnless { it == C.TIME_UNSET } ?: return null
    // Chapter space is fileIndex - 1: the inner playlist starts with the
    // Wear before-sentinel (see MediaItemProvider.playbackItems).
    val chapterIndex = fileIndex - 1
    val chapter = book.chapters.getOrNull(chapterIndex) ?: return null
    val currentMark = chapter.markForPosition(position)
    return marks.indexOfFirst { it.chapterIndex == chapterIndex && it.mark == currentMark }
      .takeUnless { it == -1 }
  }

  override fun getAvailableCommands(): Player.Commands {
    // On Android 13, the notification always shows the "skip to next" and "skip to previous"
    // actions.
    // However these are also used internally when seeking for example through a bluetooth headset
    // We use these and delegate them to fast forward / rewind.
    // The player however only advertises the seek to next and previous item in the case
    // that it's not the first or last track. Therefore we manually advertise that these
    // are available.
    return super.getAvailableCommands()
      .buildUpon()
      .addAll(
        COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        COMMAND_SEEK_TO_PREVIOUS,
        COMMAND_SEEK_TO_NEXT,
        COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
      )
      // COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM stays advertised. The system maps
      // it to PlaybackState ACTION_SEEK_TO, and controllers that seek by
      // absolute position (the Wear OS media card, through the framework /
      // legacy session) deliver their seeks as onSeekTo. Media3's legacy
      // stub drops those calls silently when this command is not in the
      // player's available commands, which is how the watch's seek-back
      // did nothing while its skip-forward worked (v69). The cost of
      // advertising it is the draggable seek bar in the system media
      // player; in-app seeking is unaffected either way (it uses
      // seekTo(index, position), COMMAND_SEEK_TO_MEDIA_ITEM).
      .build()
  }

  // The four skip-to-next/previous entry points are what external
  // controllers dispatch: the Wear OS media card's forward/back arrows,
  // Bluetooth media keys, and the notification's skip actions. They are
  // fixed 30 second seeks, clamped to the current media item (chapter
  // file), so a watch listener can jump within the chapter without ever
  // hopping into the next or previous chapter. The in-app skip buttons
  // use seekBack()/seekForward() (COMMAND_SEEK_BACK /
  // COMMAND_SEEK_FORWARD) instead and keep the user-configured seek
  // time and its cross-file behavior.
  override fun seekToPreviousMediaItem() {
    Logger.d("seek entry point: seekToPreviousMediaItem")
    seekBackWear()
  }

  override fun seekToNextMediaItem() {
    Logger.d("seek entry point: seekToNextMediaItem")
    seekForwardWear()
  }

  override fun seekToPrevious() {
    Logger.d("seek entry point: seekToPrevious")
    seekBackWear()
  }

  override fun seekToNext() {
    Logger.d("seek entry point: seekToNext")
    seekForwardWear()
  }

  // Position seeks land here: the in-app seek bar (via seekTo(index,
  // position)) and external controllers that seek by absolute position
  // (the Wear OS media card's seek, delivered as onSeekTo). Logged so a
  // controller seek that does nothing can be traced in logcat.
  override fun seekTo(positionMs: Long) {
    Logger.d("seek entry point: seekTo(positionMs=$positionMs)")
    super.seekTo(positionMs)
  }

  override fun seekTo(
    mediaItemIndex: Int,
    positionMs: Long,
  ) {
    Logger.d("seek entry point: seekTo(index=$mediaItemIndex, positionMs=$positionMs)")
    super.seekTo(mediaItemIndex, positionMs)
  }

  // Always report a next/previous item so the Wear card's arrows stay
  // enabled at the first and last chapter too (and for single-file books,
  // whose timeline has no neighbouring window at all). The seeks above
  // clamp at the item boundary, so the arrows stay safe to press there.
  override fun hasNextMediaItem(): Boolean = true

  override fun hasPreviousMediaItem(): Boolean = true

  override fun isCommandAvailable(command: Int): Boolean {
    return when (command) {
      COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
      COMMAND_SEEK_TO_PREVIOUS,
      COMMAND_SEEK_TO_NEXT,
      COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
      -> true
      else -> super.isCommandAvailable(command)
    }
  }

  private fun seekBackWear() {
    scope.launch {
      seekBackBy(
        skipAmount = WEAR_SEEK_AMOUNT,
        crossMediaItems = false,
      )
    }
  }

  private fun seekForwardWear() {
    scope.launch {
      val currentPosition = player.currentPosition.takeUnless { it == C.TIME_UNSET }
        ?.milliseconds
        ?.coerceAtLeast(ZERO)
        ?: return@launch
      val duration = player.duration.takeUnless { it == C.TIME_UNSET }
        ?.milliseconds
      val newPosition = currentPosition + WEAR_SEEK_AMOUNT
      player.seekTo(
        if (duration != null) {
          newPosition.coerceAtMost(duration).inWholeMilliseconds
        } else {
          newPosition.inWholeMilliseconds
        },
      )
    }
  }

  override fun seekBack() {
    Logger.d("seek entry point: seekBack")
    scope.launch {
      seekBackBy(seekTimeStore.data.first().seconds)
    }
  }

  private suspend fun seekBackBy(skipAmount: Duration) {
    seekBackBy(
      skipAmount = skipAmount,
      crossMediaItems = true,
    )
  }

  private suspend fun seekBackBy(
    skipAmount: Duration,
    crossMediaItems: Boolean,
  ) {
    var currentPosition = player.currentPosition.takeUnless { it == C.TIME_UNSET }
      ?.milliseconds
      ?.coerceAtLeast(ZERO)
      ?: return
    var remaining = skipAmount
    var mediaItemIndex = player.currentMediaItemIndex.takeUnless { it == C.INDEX_UNSET } ?: return

    while (remaining > currentPosition) {
      if (!crossMediaItems) {
        player.seekTo(mediaItemIndex, 0)
        return
      }
      remaining -= currentPosition
      val previousMediaItemIndex = mediaItemIndex - 1
      if (previousMediaItemIndex < 1) {
        // Index 0 is the Wear before-sentinel, not a chapter: the start of
        // the book is the first chapter's start.
        player.seekTo(1, 0)
        return
      }
      val previousMediaItem = player.getMediaItemAt(previousMediaItemIndex)
      currentPosition = previousMediaItem.mediaMetadata.durationMs?.milliseconds ?: return
      mediaItemIndex = previousMediaItemIndex
    }

    player.seekTo(mediaItemIndex, (currentPosition - remaining).inWholeMilliseconds)
  }

  override fun seekForward() {
    Logger.d("seek entry point: seekForward")
    scope.launch {
      val skipAmount = seekTimeStore.data.first().seconds

      val currentPosition = player.currentPosition.takeUnless { it == C.TIME_UNSET }
        ?.milliseconds
        ?.coerceAtLeast(ZERO)
        ?: return@launch
      val newPosition = currentPosition + skipAmount

      val duration = player.duration.takeUnless { it == C.TIME_UNSET }
        ?.milliseconds
        ?: return@launch

      if (newPosition > duration) {
        val nextMediaItemIndex = nextMediaItemIndex.takeUnless { it == C.INDEX_UNSET }
          ?: return@launch
        // The item after the last chapter is the Wear after-sentinel, not a
        // chapter: there is no next chapter to spill into.
        if (player.getMediaItemAt(nextMediaItemIndex).mediaId == SENTINEL_AFTER_ID) return@launch
        player.seekTo(nextMediaItemIndex, (duration - newPosition).absoluteValue.inWholeMilliseconds)
      } else {
        player.seekTo(newPosition.inWholeMilliseconds)
      }
    }
  }

  override fun play() {
    playWhenReady = true
  }

  override fun setPlayWhenReady(playWhenReady: Boolean) {
    Logger.d("setPlayWhenReady=$playWhenReady")
    analytics.event(if (playWhenReady) "play" else "pause")

    if (playWhenReady) {
      reconcileBeforeResume()
      updateLastPlayedAt()
    } else {
      val currentPosition = player.currentPosition.takeUnless { it == C.TIME_UNSET } ?: 0L
      if (currentPosition > 0) {
        scope.launch {
          val fileIndex = player.currentMediaItemIndex.takeUnless { it == C.INDEX_UNSET }
            ?: return@launch
          val skipMs = autoRewindAmountStore.data.first().seconds.inWholeMilliseconds
          // Clamp the auto-rewind to the start of the current chapter mark so
          // pausing near a mark boundary doesn't drop you into the previous one.
          val markFloor = currentBook()
            ?.chapters
            ?.getOrNull(fileIndex - 1)
            ?.markForPosition(currentPosition)
            ?.startMs
            ?: 0L
          player.seekTo(fileIndex, (currentPosition - skipMs).coerceAtLeast(markFloor))
        }
      }
    }
    super.setPlayWhenReady(playWhenReady)
  }

  override fun pause() {
    playWhenReady = false
  }

  private fun updateLastPlayedAt() {
    scope.launch {
      currentBookStoreId.data.first()?.let { bookId ->
        repo.updateBook(bookId) {
          val lastPlayedAt = Instant.now()
          Logger.v("Update ${it.name}: lastPlayedAt to $lastPlayedAt")
          it.copy(lastPlayedAt = lastPlayedAt)
        }
      }
    }
  }

  override fun getPlaybackState(): Int = when (val state = super.getPlaybackState()) {
    // redirect buffering to ready to prevent visual artifacts on seeking
    STATE_BUFFERING -> STATE_READY
    else -> state
  }

  override fun setMediaItem(
    mediaItem: MediaItem,
    startPositionMs: Long,
  ) {
    setBook(mediaItem)
  }

  override fun setMediaItem(
    mediaItem: MediaItem,
    resetPosition: Boolean,
  ) {
    setBook(mediaItem)
  }

  override fun setMediaItems(mediaItems: List<MediaItem>) {
    val first = mediaItems.firstOrNull() ?: return
    setBook(first)
  }

  override fun setMediaItems(
    mediaItems: List<MediaItem>,
    resetPosition: Boolean,
  ) {
    val first = mediaItems.firstOrNull() ?: return
    setBook(first)
  }

  override fun setMediaItem(mediaItem: MediaItem) {
    setBook(mediaItem)
  }

  override fun setMediaItems(
    mediaItems: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
  ) {
    val first = mediaItems.firstOrNull() ?: return
    setBook(first)
  }

  private fun setBook(mediaItem: MediaItem) {
    Logger.v("setBook(${mediaItem.mediaId})")
    val mediaId = mediaItem.mediaId.toMediaIdOrNull()
    if (mediaId != null) {
      if (mediaId is MediaId.Book) {
        // Re-setting an already-live book tears down the in-flight prepare and
        // restarts it from scratch. Every redundant setMediaItems at app open
        // (prewarm, session resumption, widget playCurrent) used to cost a full
        // re-prepare of the m4b — 3x on 2026-09-29 18:05Z stretched the
        // press-play-to-audio gap to 9.5s. If this book is already buffering or
        // ready, keep the live prepare instead of resetting.
        val state = player.playbackState
        val currentMediaId = player.currentMediaItem?.mediaId?.toMediaIdOrNull()
        if ((state == STATE_BUFFERING || state == STATE_READY) &&
          (currentMediaId as? MediaId.Chapter)?.bookId == mediaId.id
        ) {
          Logger.v("setBook: ${mediaId.id} already active; keeping current prepare")
          return
        }
        val book = runBlocking {
          repo.get(mediaId.id)
        }
        if (book != null) {
          // Local-first: position the player from local content immediately;
          // the remote reconcile runs in the background and, when far ahead,
          // asks the user instead of jumping (see [promptRemoteIfAhead]).
          remotePositionPrompter.clear()
          lastReconciledAt = Instant.now()
          val content = book.content
          player.setPlaybackSpeed(content.playbackSpeed)
          setSkipSilenceEnabled(content.skipSilence)
          volumeGain.gain = Decibel(content.gain)
          val currentPlaybackItem = book.playbackItemForPosition(
            chapterId = content.currentChapter,
            positionInChapterMs = content.positionInChapter,
          ) ?: return
          val mediaItems = mediaItemProvider.playbackItems(book)
          player.setMediaItems(
            mediaItems,
            currentPlaybackItem.playlistIndex,
            currentPlaybackItem.positionInMediaItem(content.positionInChapter),
          )
          scope.launch { promptRemoteIfAhead(book) }
        }
      } else {
        Logger.w("Unexpected mediaId=$mediaId")
      }
    }
  }

  /**
   * Pull the freshest remote progress for [book] and return it as a
   * [BookContent] when it is newer and ahead of local. Returns [Book.content]
   * unchanged when the remote is missing, older, or behind. Does not persist;
   * callers decide (see [promptRemoteIfAhead] / [onRemotePositionResponse]).
   */
  private suspend fun reconcileWithRemote(book: Book): BookContent {
    val chapterIds = book.chapters.map { it.id }
    val remote = try {
      couchSync.pullProgress(chapterIds)
    } catch (e: Exception) {
      Logger.w("CouchDB pull failed: ${e.message}")
      return book.content
    }
    val latest = latestRemoteResume(remote, chapterIds, book.content.lastPlayedAt)
      ?: return book.content
    if (latest.positionMs <= book.content.positionInChapter &&
      latest.chapterId == book.content.currentChapter
    ) {
      return book.content
    }
    Logger.d("CouchDB pull: '${book.content.name}' -> ${latest.positionMs}ms in ${latest.chapterId}")
    return book.content.copy(
      currentChapter = latest.chapterId,
      positionInChapter = latest.positionMs,
      lastPlayedAt = latest.updatedAt,
    )
  }

  /**
   * Called on every play/resume. If we haven't reconciled with CouchDB recently
   * (i.e. the book has been sitting paused long enough that another device
   * could have advanced it), pull the freshest remote position in the
   * background and, when it is far ahead of local, ask the user whether to
   * seek there (see [promptRemoteIfAhead]) — the player never jumps on its
   * own, and playback resumes immediately from the local position. Skipped
   * within [RECONCILE_MIN_INTERVAL] of the last reconcile (e.g. right after
   * a load) to avoid a redundant pull on the load→play hop.
   */
  private fun reconcileBeforeResume() {
    if (!Instant.now().isAfter(lastReconciledAt.plus(RECONCILE_MIN_INTERVAL))) return
    // Set eagerly so overlapping resumes or a hung pull don't stack pulls.
    lastReconciledAt = Instant.now()
    scope.launch {
      val id = currentBookStoreId.data.first() ?: return@launch
      val book = repo.get(id) ?: return@launch
      promptRemoteIfAhead(book)
    }
  }

  /**
   * Pull the remote position and, when it is far ahead of the local one, offer
   * it to the user via [RemotePositionPrompter]. Small differences (and a
   * remote that is missing, older, or behind) are ignored — local wins. The
   * seek and the local adoption only happen if the user accepts the prompt.
   */
  private suspend fun promptRemoteIfAhead(book: Book) {
    val content = try {
      withTimeout(REMOTE_PULL_TIMEOUT_MS.milliseconds) { reconcileWithRemote(book) }
    } catch (e: Exception) {
      Logger.w("CouchDB pull failed: ${e.message}")
      return
    }
    if (content.currentChapter == book.content.currentChapter &&
      content.positionInChapter == book.content.positionInChapter
    ) {
      return
    }
    val sameChapter = content.currentChapter == book.content.currentChapter
    val diffMs = if (sameChapter) {
      abs(content.positionInChapter - book.content.positionInChapter)
    } else {
      Long.MAX_VALUE
    }
    if (diffMs < REMOTE_PROMPT_THRESHOLD_MS) return
    remotePositionPrompter.offer(
      RemotePositionPrompter.Prompt(
        bookId = book.id,
        chapterId = content.currentChapter,
        chapterName = book.chapters.firstOrNull { it.id == content.currentChapter }?.name,
        positionMs = content.positionInChapter,
      ),
    )
  }

  private fun onRemotePositionResponse(seek: Boolean, prompt: RemotePositionPrompter.Prompt) {
    if (!seek) return
    scope.launch {
      if (currentBookStoreId.data.first() != prompt.bookId) return@launch
      val book = repo.get(prompt.bookId) ?: return@launch
      repo.updateBook(prompt.bookId) {
        it.copy(
          currentChapter = prompt.chapterId,
          positionInChapter = prompt.positionMs,
          lastPlayedAt = Instant.now(),
        )
      }
      val playbackItem = book.playbackItemForPosition(
        chapterId = prompt.chapterId,
        positionInChapterMs = prompt.positionMs,
      ) ?: return@launch
      if (player.currentMediaItem != null) {
        player.seekTo(
          playbackItem.playlistIndex,
          playbackItem.positionInMediaItem(prompt.positionMs),
        )
        Logger.d("Remote position accepted: seeked to ${prompt.positionMs}ms in ${prompt.chapterId}")
      }
    }
  }

  override fun setPlaybackSpeed(speed: Float) {
    super.setPlaybackSpeed(speed)
    scope.launch {
      updateBook { it.copy(playbackSpeed = speed) }
    }
  }

  fun setSkipSilenceEnabled(enabled: Boolean) {
    scope.launch {
      updateBook { it.copy(skipSilence = enabled) }
    }
    if (player is ExoPlayer) {
      player.skipSilenceEnabled = enabled
    }
  }

  fun setGain(gain: Decibel) {
    volumeGain.gain = gain
    scope.launch {
      updateBook { it.copy(gain = gain.value) }
    }
  }

  private suspend fun updateBook(update: (BookContent) -> BookContent) {
    val bookId = currentBookStoreId.data.first() ?: return
    repo.updateBook(bookId, update)
  }
}

private const val THRESHOLD_FOR_BACK_SEEK_MS = 2000
private val WEAR_SEEK_AMOUNT = 30.seconds
private const val REMOTE_PULL_TIMEOUT_MS = 2000L

// Remote positions closer than this to local are ignored silently (local wins);
// farther apart (or in a different chapter) the user gets a seek prompt.
private const val REMOTE_PROMPT_THRESHOLD_MS = 30_000L
private val RECONCILE_MIN_INTERVAL: java.time.Duration = java.time.Duration.ofSeconds(5)
