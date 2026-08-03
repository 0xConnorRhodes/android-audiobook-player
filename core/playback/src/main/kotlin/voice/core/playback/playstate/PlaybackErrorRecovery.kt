package voice.core.playback.playstate

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import voice.core.logging.api.Logger
import voice.core.playback.di.PlaybackScope
import voice.core.sync.Telemetry

/**
 * Auto-resumes after the transient source error that fires when Media3 re-opens
 * the SAF `content://` URI for the next *clipped* chapter-mark media item at an
 * AUTO transition (the "pauses at every chapter boundary" bug on single-file
 * `.m4b` books — see `learnings/midplay-or-chapter-boundary-pauses-investigation.md`).
 *
 * The book is one big file split into many clipped `MediaItem`s (one per
 * embedded chapter mark). Crossing a mark is an AUTO transition, for which
 * ExoPlayer tears down the current source and re-opens the same URI clipped to
 * the new window. That re-open intermittently fails with
 * `ERROR_CODE_IO_UNSPECIFIED` / "Source error", leaving the player in
 * `STATE_IDLE` with `playWhenReady` still true — so playback just stops until
 * the user taps Play.
 *
 * Here we retry [prepare] a bounded number of times for IO-class errors: the
 * failure is transient, so a retry almost always re-opens the source and
 * resumes from the held position. The retry budget resets on every media-item
 * transition, and only IO errors are retried so a permanent format/decode
 * failure can't loop.
 *
 * The structural fix (collapse the file to one un-clipped media item so there
 * is no per-mark re-open) is tracked separately; it requires reimplementing the
 * end-of-chapter sleep timer and force-seek, which both key off per-mark
 * `AUTO_TRANSITION`s today. This listener is the safe mitigation that preserves
 * all of that.
 */
@Inject
@SingleIn(PlaybackScope::class)
class PlaybackErrorRecovery(
  private val telemetry: Telemetry,
) : Player.Listener {

  private var player: Player? = null
  private var retriesForCurrentItem = 0

  fun attachTo(player: Player) {
    this.player?.removeListener(this)
    this.player = player
    retriesForCurrentItem = 0
    player.addListener(this)
  }

  override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
    // Fresh source for a new item: refill the retry budget.
    retriesForCurrentItem = 0
  }

  override fun onPlayerErrorChanged(error: PlaybackException?) {
    if (error == null) return
    val p = player ?: return
    // Only recover playback the user expects; if they paused, leave it paused.
    if (!p.playWhenReady) return
    if (!isTransientIoError(error)) {
      telemetry.event(
        "playback_error_unrecovered",
        mapOf("errorCodeName" to error.errorCodeName, "reason" to "non-retryable"),
      )
      return
    }
    if (retriesForCurrentItem >= MAX_RETRIES) {
      telemetry.event(
        "playback_error_unrecovered",
        mapOf(
          "errorCodeName" to error.errorCodeName,
          "reason" to "max-retries",
          "retries" to retriesForCurrentItem,
        ),
      )
      return
    }
    val index = p.currentMediaItemIndex
    val positionMs = p.currentPosition
    retriesForCurrentItem++
    telemetry.event(
      "playback_error_retry",
      mapOf(
        "errorCodeName" to error.errorCodeName,
        "attempt" to retriesForCurrentItem,
        "positionMs" to positionMs,
      ),
    )
    Logger.w(
      "Source error at item $index ($positionMs ms); retrying prepare " +
        "($retriesForCurrentItem/$MAX_RETRIES)",
    )
    // Hold the position (the error leaves the player in STATE_IDLE at the
    // failure point) and reload. playWhenReady is still true, so this resumes.
    p.seekTo(index, positionMs)
    p.prepare()
  }

  private fun isTransientIoError(error: PlaybackException): Boolean = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
    PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    -> true
    else -> false
  }

  private companion object {
    // Bounded per media item so a permanent failure (e.g. genuinely missing
    // file) can't spin. Media3's own DefaultLoadErrorHandlingPolicy already
    // retries the load a few times before surfacing a PlaybackException, so
    // each attempt here is on top of those internal retries.
    const val MAX_RETRIES = 5
  }
}
