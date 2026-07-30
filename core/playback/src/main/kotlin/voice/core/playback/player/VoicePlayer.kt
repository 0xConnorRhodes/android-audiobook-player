package voice.core.playback.player

import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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
import voice.core.data.repo.BookRepository
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.CurrentBookStore
import voice.core.data.store.SeekTimeStore
import voice.core.logging.api.Logger
import voice.core.playback.misc.Decibel
import voice.core.playback.misc.VolumeGain
import voice.core.playback.session.MediaId
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.playbackItemForPosition
import voice.core.playback.session.positionInMediaItem
import voice.core.playback.session.toMediaIdOrNull
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerState
import voice.core.sync.CouchSync
import voice.core.sync.isRemoteNewer
import voice.core.sync.parseSyncTimestamp
import java.time.Instant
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
  private val mediaItemProvider: MediaItemProvider,
  private val scope: CoroutineScope,
  private val volumeGain: VolumeGain,
  private val sleepTimer: SleepTimer,
  private val analytics: Analytics,
  private val couchSync: CouchSync,
) : ForwardingPlayer(player) {

  private val endOfChapterSleepTimerListener = object : Player.Listener {
    override fun onPositionDiscontinuity(
      oldPosition: Player.PositionInfo,
      newPosition: Player.PositionInfo,
      reason: Int,
    ) {
      if (reason == DISCONTINUITY_REASON_AUTO_TRANSITION) {
        pauseAndDisableSleepTimerIfEndOfChapter()
      }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
      if (playbackState == STATE_ENDED) {
        pauseAndDisableSleepTimerIfEndOfChapter()
      }
    }

    private fun pauseAndDisableSleepTimerIfEndOfChapter() {
      if (sleepTimer.state.value !is SleepTimerState.Enabled.WithEndOfChapter) return
      Logger.v("Pausing due to EndOfChapter")
      sleepTimer.disable()
      player.pause()
    }
  }

  init {
    player.addListener(endOfChapterSleepTimerListener)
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
      val nextMediaItemIndex = player.nextMediaItemIndex.takeUnless { it == C.INDEX_UNSET }
        ?: return@launch
      player.seekTo(nextMediaItemIndex, 0)
    }
  }

  fun forceSeekToPrevious() {
    scope.launch {
      val currentPosition = player.currentPosition
      if (currentPosition > THRESHOLD_FOR_BACK_SEEK_MS) {
        player.seekTo(0)
      } else {
        val previousMediaItemIndex = player.previousMediaItemIndex.takeUnless { it == C.INDEX_UNSET }
        if (previousMediaItemIndex != null) {
          player.seekTo(previousMediaItemIndex, 0)
        } else {
          player.seekTo(0)
        }
      }
    }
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
      // Hide the draggable seek bar on the media notification. The system
      // renders it whenever COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM is advertised
      // (mapped to PlaybackState ACTION_SEEK_TO). Dropping it here removes the
      // bar while leaving seeking intact: in-app seeking goes through
      // seekTo(index, position) (COMMAND_SEEK_TO_MEDIA_ITEM), and rewind /
      // fast-forward use COMMAND_SEEK_BACK / COMMAND_SEEK_FORWARD.
      .remove(COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
      .build()
  }

  override fun seekToPreviousMediaItem() {
    seekBack()
  }

  override fun seekToNextMediaItem() {
    seekForward()
  }

  override fun seekToPrevious() {
    seekBack()
  }

  override fun seekToNext() {
    seekForward()
  }

  override fun seekBack() {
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
      if (previousMediaItemIndex < 0) {
        player.seekTo(0)
        return
      }
      val previousMediaItem = player.getMediaItemAt(previousMediaItemIndex)
      currentPosition = previousMediaItem.mediaMetadata.durationMs?.milliseconds ?: return
      mediaItemIndex = previousMediaItemIndex
    }

    player.seekTo(mediaItemIndex, (currentPosition - remaining).inWholeMilliseconds)
  }

  override fun seekForward() {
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
      val currentPosition = player.currentPosition.takeUnless { it == C.TIME_UNSET }?.milliseconds ?: ZERO
      if (currentPosition > ZERO) {
        scope.launch {
          seekBackBy(
            skipAmount = autoRewindAmountStore.data.first().seconds,
            crossMediaItems = false,
          )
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
        val book = runBlocking {
          repo.get(mediaId.id)
        }
        if (book != null) {
          // Pull the freshest remote progress BEFORE positioning the player.
          // Otherwise the player starts at the (possibly stale) local position
          // and the periodic PositionUpdater flush clobbers the remote doc with
          // that stale position before the pull lands. The pull is bounded by a
          // timeout so a slow/dead network can't hang the main thread forever.
          val content = runBlocking {
            try {
              withTimeout(REMOTE_PULL_TIMEOUT_MS.milliseconds) { reconcileWithRemote(book) }
            } catch (e: Exception) {
              Logger.w("CouchDB pull on setBook failed: ${e.message}")
              book.content
            }
          }
          lastReconciledAt = Instant.now()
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
            currentPlaybackItem.index,
            currentPlaybackItem.positionInMediaItem(content.positionInChapter),
          )
        }
      } else {
        Logger.w("Unexpected mediaId=$mediaId")
      }
    }
  }

  /**
   * Pull the freshest remote progress for [book] and, if it's newer than what we
   * have locally, persist it and return the reconciled [BookContent]. Returns
   * [Book.content] unchanged when the remote is missing, older, or behind.
   */
  private suspend fun reconcileWithRemote(book: Book): BookContent {
    val remote = try {
      couchSync.pullProgress(book.chapters.map { it.id })
    } catch (e: Exception) {
      Logger.w("CouchDB pull failed: ${e.message}")
      return book.content
    }
    val latest = remote.entries
      .filter { isRemoteNewer(it.value.updatedAt, book.content.lastPlayedAt) }
      .maxByOrNull { parseSyncTimestamp(it.value.updatedAt) ?: Instant.EPOCH }
      ?: return book.content
    if (latest.value.positionMs <= book.content.positionInChapter &&
      latest.key == book.content.currentChapter
    ) {
      return book.content
    }
    val remoteAt = parseSyncTimestamp(latest.value.updatedAt) ?: Instant.now()
    repo.updateBook(book.id) {
      it.copy(
        currentChapter = latest.key,
        positionInChapter = latest.value.positionMs,
        lastPlayedAt = remoteAt,
      )
    }
    Logger.d("CouchDB pull: '${book.content.name}' -> ${latest.value.positionMs}ms in ${latest.key}")
    return book.content.copy(
      currentChapter = latest.key,
      positionInChapter = latest.value.positionMs,
      lastPlayedAt = remoteAt,
    )
  }

  /**
   * Called on every play/resume. If we haven't reconciled with CouchDB recently
   * (i.e. the book has been sitting paused long enough that another device
   * could have advanced it), pull the freshest remote position and seek the
   * player there before playback resumes — otherwise the player keeps playing
   * the stale paused position and the PositionUpdater flush clobbers the remote
   * doc with it. Skipped within [RECONCILE_MIN_INTERVAL] of the last reconcile
   * (e.g. right after a load) to avoid a redundant pull on the load→play hop.
   */
  private fun reconcileBeforeResume() {
    if (!Instant.now().isAfter(lastReconciledAt.plus(RECONCILE_MIN_INTERVAL))) return
    val pair = runBlocking {
      val id = currentBookStoreId.data.first() ?: return@runBlocking null
      val b = repo.get(id) ?: return@runBlocking null
      val c = try {
        withTimeout(REMOTE_PULL_TIMEOUT_MS.milliseconds) { reconcileWithRemote(b) }
      } catch (e: Exception) {
        Logger.w("CouchDB pull on resume failed: ${e.message}")
        b.content
      }
      b to c
    } ?: return
    val book = pair.first
    val content = pair.second
    lastReconciledAt = Instant.now()
    // reconcileWithRemote only returns changed content when the remote was
    // newer AND ahead, so a difference here means we must move the player.
    if (content.currentChapter != book.content.currentChapter ||
      content.positionInChapter != book.content.positionInChapter
    ) {
      val playbackItem = book.playbackItemForPosition(
        chapterId = content.currentChapter,
        positionInChapterMs = content.positionInChapter,
      )
      if (playbackItem != null && player.currentMediaItem != null) {
        player.seekTo(
          playbackItem.index,
          playbackItem.positionInMediaItem(content.positionInChapter),
        )
        Logger.d("CouchDB resume reconcile: seeked to ${content.positionInChapter}ms in ${content.currentChapter}")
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
private const val REMOTE_PULL_TIMEOUT_MS = 2000L
private val RECONCILE_MIN_INTERVAL: java.time.Duration = java.time.Duration.ofSeconds(5)
