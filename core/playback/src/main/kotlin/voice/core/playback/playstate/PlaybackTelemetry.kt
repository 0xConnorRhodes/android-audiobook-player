package voice.core.playback.playstate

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
 * player errors into [Telemetry] to diagnose the periodic ~1s audio pauses.
 *
 * Attached to the raw ExoPlayer (not the [voice.core.playback.player.VoicePlayer]
 * ForwardingPlayer), so it observes the real [Player.STATE_BUFFERING] states
 * that the ForwardingPlayer remaps to READY for the UI.
 *
 * Each `playback_state` event carries the ms spent in the previous state, the
 * current position, and the buffered position — enough to read the rebuffer
 * cadence (~30s) and duration (~1s) directly off the telemetry.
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
}
