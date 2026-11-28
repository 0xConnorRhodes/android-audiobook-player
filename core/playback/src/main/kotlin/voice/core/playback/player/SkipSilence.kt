package voice.core.playback.player

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import voice.core.data.SkipSilenceTuning
import kotlin.math.roundToLong

/**
 * Mapping from [SkipSilenceTuning] onto Media3's
 * [SilenceSkippingAudioProcessor], identical to the Movie Player app:
 *  - minimumSilenceDurationUs = shortestSeconds
 *  - maxSilenceToKeepDurationUs = keptSeconds, with retention ratio 1.0
 *    (0 when keptSeconds is 0) so the slider reads as an absolute amount
 *    of silence kept per cut, not a proportion of each segment.
 *  - threshold and min-volume keep the processor defaults.
 */
data class SkipSilenceProcessorParams(
  val minimumSilenceDurationUs: Long,
  val silenceRetentionRatio: Float,
  val maxSilenceToKeepDurationUs: Long,
  val minVolumeToKeepPercentage: Int,
  val silenceThresholdLevel: Short,
)

fun SkipSilenceTuning.toProcessorParams(): SkipSilenceProcessorParams {
  val t = coerced()
  return SkipSilenceProcessorParams(
    minimumSilenceDurationUs = (t.shortestSeconds * 1_000_000f).roundToLong(),
    silenceRetentionRatio = if (t.keptSeconds > 0f) 1.0f else 0.0f,
    maxSilenceToKeepDurationUs = (t.keptSeconds * 1_000_000f).roundToLong(),
    minVolumeToKeepPercentage = SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
    silenceThresholdLevel = SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL,
  )
}

fun SkipSilenceTuning.createProcessor(): SilenceSkippingAudioProcessor {
  val p = toProcessorParams()
  return SilenceSkippingAudioProcessor(
    p.minimumSilenceDurationUs,
    p.silenceRetentionRatio,
    p.maxSilenceToKeepDurationUs,
    p.minVolumeToKeepPercentage,
    p.silenceThresholdLevel,
  )
}

/**
 * Processor chain carrying a tunable silence processor plus the Sonic
 * processor the default chain uses for speed/pitch (same wiring as the
 * Movie Player app and DefaultAudioSink.DefaultAudioProcessorChain,
 * except the silence processor is ours and can be rebuilt).
 *
 * The stock processor's parameters are constructor-final, so a tuning
 * change swaps in a new processor instance. The owner then toggles
 * ExoPlayer.skipSilenceEnabled off and on, which makes the audio sink
 * rebuild its pipeline with the new parameters mid-playback.
 *
 * Singleton: the renderers factory (created by Media3 DI without the
 * playback scope) and VoicePlayer must share one chain instance.
 */
object SkipSilenceChain : AudioProcessorChain {
  private val sonic = SonicAudioProcessor()
  private var silence: SilenceSkippingAudioProcessor =
    SkipSilenceTuning.DEFAULT.createProcessor()
  private var processors: Array<AudioProcessor> = arrayOf(silence, sonic)
  private var enabled: Boolean = false

  @Synchronized
  fun retune(tuning: SkipSilenceTuning) {
    silence = tuning.createProcessor().also { it.setEnabled(enabled) }
    processors = arrayOf(silence, sonic)
  }

  override fun getAudioProcessors(): Array<AudioProcessor> = processors

  override fun applyPlaybackParameters(playbackParameters: PlaybackParameters): PlaybackParameters {
    sonic.setSpeed(playbackParameters.speed)
    sonic.setPitch(playbackParameters.pitch)
    return playbackParameters
  }

  @Synchronized
  override fun applySkipSilenceEnabled(skipSilenceEnabled: Boolean): Boolean {
    enabled = skipSilenceEnabled
    silence.setEnabled(skipSilenceEnabled)
    return skipSilenceEnabled
  }

  override fun getMediaDuration(mediaDurationUs: Long): Long =
    if (sonic.isActive) sonic.getMediaDuration(mediaDurationUs) else mediaDurationUs

  override fun getSkippedOutputFrameCount(): Long = silence.skippedFrames
}
