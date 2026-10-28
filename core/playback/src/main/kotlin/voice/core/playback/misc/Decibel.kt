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
   * audio_preamp, podcasts2) passes true millibels, so a dB value is
   * interchangeable across apps. Stored gains were divided by 10 in Room
   * Migration61 so existing books keep their exact loudness under the new
   * scale.
   */
  val milliBel: Int get() = (value * 1000).toInt()

  operator fun compareTo(other: Decibel) = value.compareTo(other.value)

  companion object {
    val Zero = Decibel(0F)
  }
}
