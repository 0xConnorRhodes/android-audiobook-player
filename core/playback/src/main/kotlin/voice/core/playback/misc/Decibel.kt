package voice.core.playback.misc

import kotlinx.serialization.Serializable

@JvmInline
@Serializable
value class Decibel(val value: Float) {

  /**
   * True millibels for [android.media.audiofx.LoudnessEnhancer.setTargetGain].
   *
   * This used to be value*100, which made the slider a quiet dialect of
   * dB: "-10 dB" applied a true -1 dB. Now every app in the fleet (this,
   * audio_preamp, podcasts) passes true millibels, so a dB value is
   * interchangeable across apps. Stored gains were divided by 10 in Room
   * Migration61 so existing books keep their exact loudness under the new
   * scale. Rounded like audio_preamp's PreampMath (Math.round, not
   * truncation) so half-millibel values land on the same grid everywhere.
   */
  val milliBel: Int get() = Math.round(value * 1000f)

  /** Amplitude scalar (10^(dB/20)) that applies this value as true dB
   *  through the player volume — the negative-gain path where no
   *  DynamicsProcessing exists (per-session LoudnessEnhancer negatives
   *  grossly over-attenuate: a -5 dB dial measured ~-56 dB of real
   *  attenuation; see the preamp-db-standard learning). Positive values
   *  return 1f: boosts belong to the LE (a >1.0 volume would clip), and
   *  the scalar must neutralize to exactly unity first so the two paths
   *  never stack. */
  val playerVolume: Float
    get() = if (value <= 0f) Math.pow(10.0, (value / 20.0).toDouble()).toFloat() else 1f

  operator fun compareTo(other: Decibel) = value.compareTo(other.value)

  companion object {
    val Zero = Decibel(0F)
  }
}
