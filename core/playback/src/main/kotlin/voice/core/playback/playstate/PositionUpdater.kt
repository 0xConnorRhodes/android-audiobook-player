package voice.core.playback.playstate

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import voice.core.data.ChapterId
import voice.core.data.repo.BookRepository
import voice.core.featureflag.ExperimentalPlaybackPersistenceQualifier
import voice.core.featureflag.FeatureFlag
import voice.core.logging.api.Logger
import voice.core.playback.di.PlaybackScope
import voice.core.sync.CouchSync
import voice.core.playback.session.bookId
import voice.core.playback.session.positionInChapter
import voice.core.playback.session.realChapterId
import voice.core.playback.session.toMediaIdOrNull
import java.time.Instant
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Inject
@SingleIn(PlaybackScope::class)
class PositionUpdater(
  private val bookRepo: BookRepository,
  private val scope: CoroutineScope,
  private val playStateManager: PlayStateManager,
  private val couchSync: CouchSync,
  @ExperimentalPlaybackPersistenceQualifier
  private val experimentalPlaybackPersistenceFeatureFlag: FeatureFlag<Boolean>,
) : Player.Listener {

  private var player: Player? = null
  private var updateJob: Job? = null
  private var lastPushedChapter: ChapterId? = null
  private var lastPushedPositionMs: Long = -1L
  private var lastPushedSpeed: Float = Float.NaN

  fun attachTo(player: Player) {
    this.player?.removeListener(this)
    this.player = player
    player.addListener(this)

    updateJob = scope.launch {
      playStateManager.playStateFlow
        .map { it == PlayStateManager.PlayState.Playing }
        .distinctUntilChanged()
        .collectLatest { playing ->
          if (playing) {
            while (true) {
              delay(
                if (experimentalPlaybackPersistenceFeatureFlag.get()) {
                  5.minutes
                } else {
                  5.seconds
                },
              )
              flushPositionNow(force = false)
            }
          }
        }
    }
  }

  override fun onPositionDiscontinuity(
    oldPosition: Player.PositionInfo,
    newPosition: Player.PositionInfo,
    reason: Int,
  ) {
    flushPosition()
  }

  override fun onPlayWhenReadyChanged(
    playWhenReady: Boolean,
    reason: Int,
  ) {
    flushPosition()
  }

  override fun onPlaybackStateChanged(playbackState: Int) {
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
      flushPosition()
    }
  }

  override fun onMediaItemTransition(
    mediaItem: MediaItem?,
    reason: Int,
  ) {
    flushPosition()
  }

  private fun flushPosition() {
    scope.launch {
      flushPositionNow(force = true)
    }
  }

  suspend fun flushPositionNow(force: Boolean = true) {
    val player = player ?: return
    val mediaItem = player.currentMediaItem ?: return
    val currentPosition = player.currentPosition
      .takeIf { it >= 0 } ?: return
    val mediaId = mediaItem.mediaId.toMediaIdOrNull() ?: return
    val bookId = mediaId.bookId ?: return
    val chapterId = mediaId.realChapterId ?: return
    val positionInChapter = mediaId.positionInChapter(currentPosition) ?: return
    val speed = player.playbackParameters.speed
    if (
      !force &&
      chapterId == lastPushedChapter &&
      kotlin.math.abs(positionInChapter - lastPushedPositionMs) < 1000L &&
      speed == lastPushedSpeed
    ) {
      return
    }
    bookRepo.updateBook(bookId) { content ->
      if (chapterId in content.chapters) {
        Logger.d("$positionInChapter is the new position!")
        content.copy(
          currentChapter = chapterId,
          positionInChapter = positionInChapter,
          lastPlayedAt = Instant.now(),
        )
      } else {
        Logger.w("$mediaId not in $content")
        content
      }
    }
    try {
      couchSync.pushProgress(
        bookId = bookId,
        chapterId = chapterId,
        positionMs = positionInChapter,
        speed = speed,
        finished = false,
      )
      lastPushedChapter = chapterId
      lastPushedPositionMs = positionInChapter
      lastPushedSpeed = speed
    } catch (e: Exception) {
      Logger.w("CouchDB sync push failed: ${e.message}")
    }
  }

  fun release() {
    player?.removeListener(this)
    updateJob?.cancel()
  }
}
