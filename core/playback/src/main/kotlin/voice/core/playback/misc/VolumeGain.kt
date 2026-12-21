package voice.core.playback.misc

import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.LoudnessEnhancer
import android.os.Build
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import voice.core.logging.api.Logger
import kotlin.properties.Delegates

@Inject
class VolumeGainSetter {

  private var currentConfiguration: CurrentConfiguration? = null

  /**
   * Player volume sink, registered by the playback layer (VoicePlayer
   * binds its ExoPlayer's [androidx.media3.common.Player.setVolume]).
   * Carries NEGATIVE gains wherever DynamicsProcessing is unavailable:
   * a per-session LoudnessEnhancer negative target grossly
   * over-attenuates (a -5 dB dial measured ~-56 dB of real attenuation;
   * the 2026-12 MediaPad report hit movie_player's identical fallback).
   * Null means no player bound yet — gains then apply through the
   * effects only, exactly as before.
   */
  @Volatile
  var playerVolumeSink: ((Float) -> Unit)? = null

  fun set(
    gain: Decibel,
    audioSession: Int,
  ) {
    Logger.v("set gain=$gain, session=$audioSession")
    if (gain == Decibel.Zero) {
      reset()
      Logger.v("Decibel=Zero. Detach the effect.")
      return
    }

    if (!updateCurrentConfiguration(audioSession, gain)) {
      createNewConfiguration(audioSession, gain)
    }
  }

  fun reset() {
    Logger.v("reset")
    currentConfiguration?.preampEffect?.release()
    currentConfiguration = null
    // no preamp = unity: a stale volume scalar would keep a negative
    // dial's attenuation alive after the effect is gone
    playerVolumeSink?.invoke(1f)
  }

  private fun createNewConfiguration(
    audioSession: Int,
    gain: Decibel,
  ) {
    reset()

    val effect = createEffect(audioSession, { playerVolumeSink })
    if (effect != null) {
      effect.setGain(gain)
      currentConfiguration = CurrentConfiguration(effect, gain, audioSession)
      Logger.v("new configuration applied")
    } else {
      Logger.v("Could not apply new configuration.")
    }
  }

  private fun updateCurrentConfiguration(
    audioSession: Int,
    gain: Decibel,
  ): Boolean {
    val configuration = currentConfiguration ?: return false
    if (configuration.audioSession == audioSession) {
      if (configuration.gain != gain) {
        configuration.preampEffect.setGain(gain)
        currentConfiguration = configuration.copy(gain = gain)
      }
      Logger.v("configuration updated")
      return true
    } else {
      Logger.v("configuration not updated.")
      return false
    }
  }

  /**
   * Per-session preamp effect. DynamicsProcessing input gain (true dB) is
   * the primary path: per-session LoudnessEnhancer with a NEGATIVE target
   * gain over-attenuates grossly on many stacks (a -5 dB dial measured
   * ~-56 dB of real attenuation — effectively mute — on an AVD, and
   * "barely audible past -4" was reported on-device), while DP attenuates
   * exactly. Wherever DP is unavailable (below API 28 / constructor
   * failure) negative gains ride the player volume scalar via the sink
   * and the LE carries boosts only, pinned to 0 while the volume path is
   * active (neutralize first: the boost and the scalar must never stack).
   */
  private class PreampEffect(
    sessionId: Int,
    private val playerVolumeSink: () -> ((Float) -> Unit)?,
  ) {
    private val dp: DynamicsProcessing?
    private val le: LoudnessEnhancer?

    init {
      var d: DynamicsProcessing? = null
      if (Build.VERSION.SDK_INT >= 28) {
        d = try {
          DynamicsProcessing(sessionId).apply { enabled = true }
        } catch (e: RuntimeException) {
          Logger.d(e)
          null
        }
      }
      dp = d
      le = if (d == null) {
        try {
          LoudnessEnhancer(sessionId).apply { enabled = true }
        } catch (e: RuntimeException) {
          Logger.d(e)
          null
        }
      } else null
    }

    fun setGain(gain: Decibel) {
      val d = dp
      if (d != null) {
        try {
          d.setInputGainAllChannelsTo(gain.value)
        } catch (e: RuntimeException) {
          Logger.d(e)
        }
        playerVolumeSink()?.invoke(1f)   // heals a stale scalar if DP
                                         // only attached after a fallback leg
        return
      }
      if (gain.value <= 0f) {
        try {
          le?.setTargetGain(0)
        } catch (e: RuntimeException) {
          Logger.d(e)
        }
        playerVolumeSink()?.invoke(gain.playerVolume)
      } else {
        playerVolumeSink()?.invoke(1f)
        try {
          le?.setTargetGain(gain.milliBel)
        } catch (e: RuntimeException) {
          Logger.d(e)
        }
      }
    }

    fun release() {
      try { dp?.release() } catch (e: RuntimeException) { Logger.d(e) }
      try { le?.release() } catch (e: RuntimeException) { Logger.d(e) }
    }
  }

  private fun createEffect(
    audioSessionId: Int,
    playerVolumeSink: () -> ((Float) -> Unit)?,
  ): PreampEffect? {
    return try {
      PreampEffect(audioSessionId, playerVolumeSink)
    } catch (e: RuntimeException) {
      Logger.d(e)
      null
    }
  }

  private data class CurrentConfiguration(
    val preampEffect: PreampEffect,
    val gain: Decibel,
    val audioSession: Int,
  )
}

@SingleIn(AppScope::class)
@Inject
class VolumeGain(private val volumeGainSetter: VolumeGainSetter) {

  /** Bind the player volume sink (see
   *  [VolumeGainSetter.playerVolumeSink]). Called by the playback layer
   *  when its player exists; gains applied before this run effects
   *  only. */
  fun bindPlayerVolume(sink: (Float) -> Unit) {
    volumeGainSetter.playerVolumeSink = sink
  }

  var gain: Decibel by Delegates.observable(Decibel(0F)) { _, _, _ -> updateLoudnessEnhancer() }
  var audioSessionId: Int? by Delegates.observable(null) { _, _, _ -> updateLoudnessEnhancer() }

  private fun updateLoudnessEnhancer() {
    Logger.v("updateLoudnessEnhancer(audioSessionId=$audioSessionId, gain=$gain")
    val audioSessionId = audioSessionId
    if (audioSessionId != null) {
      volumeGainSetter.set(gain, audioSessionId)
    } else {
      volumeGainSetter.reset()
    }
  }

  companion object {
    val MIN_GAIN = Decibel(-25F)
    val MAX_GAIN = Decibel(25F)
  }
}
