package voice.core.playback.playstate

import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import voice.core.featureflag.ExperimentalPlaybackPersistenceQualifier
import voice.core.featureflag.FeatureFlag
import voice.core.playback.di.PlaybackScope
import voice.core.sync.Telemetry
import java.time.Instant

/**
 * Player.Listener that streams playback-state transitions, rebuffer gaps, and
 * player errors into [Telemetry] to diagnose the periodic ~1s audio pauses
 * and chapter-boundary stalls.
 *
 * Attached to the raw ExoPlayer (not the [voice.core.playback.player.VoicePlayer]
 * ForwardingPlayer), so it observes the real [Player.STATE_BUFFERING] states
 * that the ForwardingPlayer remaps to READY for the UI.
 *
 * Each `playback_state` event carries the ms spent in the previous state, the
 * current position, and the buffered position — enough to read the rebuffer
 * cadence (~30s) and duration (~1s) directly off the telemetry.
 *
 * `play_when_ready_changed` carries the Media3 **reason** (USER_REQUEST vs
 * AUDIO_FOCUS_LOSS vs END_OF_MEDIA_ITEM vs SUPPRESSED…), and
 * `media_item_transition` / `position_discontinuity` mark chapter boundaries
 * and seeks directly — so a chapter-boundary pause is visible without
 * inferring it from a position reset.
 */
@Inject
@SingleIn(PlaybackScope::class)
class PlaybackTelemetry(
  private val telemetry: Telemetry,
  @ExperimentalPlaybackPersistenceQualifier
  private val experimentalPlaybackPersistenceFeatureFlag: FeatureFlag<Boolean>,
) : Player.Listener {

  private var player: Player? = null
  private var lastState: Int = Player.STATE_IDLE
  private var lastStateChangeAt: Instant = Instant.now()

  fun attachTo(player: Player) {
    this.player?.removeListener(this)
    this.player = player
    lastStateChangeAt = Instant.now()
    player.addListener(this)
  }

  override fun onPlaybackStateChanged(playbackState: Int) {
    val p = player ?: return
    val now = Instant.now()
    val msSinceLast = now.toEpochMilli() - lastStateChangeAt.toEpochMilli()
    telemetry.event(
      "playback_state",
      mapOf(
        "state" to stateName(playbackState),
        "prev" to stateName(lastState),
        "msSinceLastChange" to msSinceLast,
        "playWhenReady" to p.playWhenReady,
        "positionMs" to p.currentPosition,
        "bufferedMs" to p.bufferedPosition,
        "bufferedAheadMs" to (p.bufferedPosition - p.currentPosition),
      ),
    )
    lastState = playbackState
    lastStateChangeAt = now
  }

  override fun onMediaItemTransition(
    mediaItem: MediaItem?,
    reason: Int,
  ) {
    // A single-file audiobook is one media item per chapter mark; an AUTO
    // transition here IS a chapter boundary. Recording it (with the resulting
    // playWhenReady) makes a chapter-boundary stall directly visible instead
    // of having to infer it from a position reset.
    val p = player ?: return
    telemetry.event(
      "media_item_transition",
      mapOf(
        "reason" to transitionReasonName(reason),
        "positionMs" to p.currentPosition,
        "bufferedAheadMs" to (p.bufferedPosition - p.currentPosition),
        "playWhenReady" to p.playWhenReady,
      ),
    )
  }

  override fun onPositionDiscontinuity(
    oldPosition: Player.PositionInfo,
    newPosition: Player.PositionInfo,
    reason: Int,
  ) {
    val p = player ?: return
    telemetry.event(
      "position_discontinuity",
      mapOf(
        "reason" to discontinuityReasonName(reason),
        "oldPositionMs" to oldPosition.positionMs,
        "newPositionMs" to newPosition.positionMs,
        "playWhenReady" to p.playWhenReady,
      ),
    )
  }

  override fun onPlayerErrorChanged(error: PlaybackException?) {
    if (error == null) return
    telemetry.event(
      "playback_error",
      mapOf(
        "errorCodeName" to error.errorCodeName,
        "message" to (error.message ?: ""),
        "positionMs" to player?.currentPosition,
        "playWhenReady" to player?.playWhenReady,
      ),
    )
  }

  override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
    // The reason is the key diagnostic: USER_REQUEST vs AUDIO_FOCUS_LOSS vs
    // AUDIO_BECOMING_NOISY vs SUPPRESSED tells us *who* paused. Previously we
    // only recorded playWhenReady as a side field on state events, so a pause
    // with no state change was invisible.
    telemetry.event(
      "play_when_ready_changed",
      mapOf(
        "playWhenReady" to playWhenReady,
        "reason" to playWhenReadyReasonName(reason),
        "positionMs" to player?.currentPosition,
      ),
    )
    if (playWhenReady) {
      telemetry.event(
        "playback_started",
        mapOf(
          "experimentalPersistence" to experimentalPlaybackPersistenceFeatureFlag.get(),
        ),
      )
      telemetry.setActive(true)
    } else {
      telemetry.setActive(false)
    }
  }

  private fun stateName(state: Int): String = when (state) {
    Player.STATE_IDLE -> "IDLE"
    Player.STATE_BUFFERING -> "BUFFERING"
    Player.STATE_READY -> "READY"
    Player.STATE_ENDED -> "ENDED"
    else -> "UNKNOWN($state)"
  }

  private fun playWhenReadyReasonName(reason: Int): String = when (reason) {
    Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST -> "USER_REQUEST"
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS -> "AUDIO_FOCUS_LOSS"
    Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY -> "AUDIO_BECOMING_NOISY"
    Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE -> "REMOTE"
    Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM -> "END_OF_MEDIA_ITEM"
    Player.PLAY_WHEN_READY_CHANGE_REASON_SUPPRESSED_TOO_LONG -> "SUPPRESSED_TOO_LONG"
    else -> "UNKNOWN($reason)"
  }

  private fun transitionReasonName(reason: Int): String = when (reason) {
    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> "REPEAT"
    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> "AUTO"
    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> "SEEK"
    Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED -> "PLAYLIST_CHANGED"
    else -> "UNKNOWN($reason)"
  }

  private fun discontinuityReasonName(reason: Int): String = when (reason) {
    Player.DISCONTINUITY_REASON_AUTO_TRANSITION -> "AUTO_TRANSITION"
    Player.DISCONTINUITY_REASON_SEEK -> "SEEK"
    Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT -> "SEEK_ADJUSTMENT"
    Player.DISCONTINUITY_REASON_SKIP -> "SKIP"
    Player.DISCONTINUITY_REASON_REMOVE -> "REMOVE"
    Player.DISCONTINUITY_REASON_SILENCE_SKIP -> "SILENCE_SKIP"
    Player.DISCONTINUITY_REASON_INTERNAL -> "INTERNAL"
    else -> "UNKNOWN($reason)"
  }
}
