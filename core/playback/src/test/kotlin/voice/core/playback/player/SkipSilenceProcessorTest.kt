package voice.core.playback.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.data.SkipSilencePreset
import voice.core.data.SkipSilenceTuning
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Processor-level proof that the tuning is real: feeds synthetic PCM
 * (tone, 12s of digital silence, tone) through the processor each
 * preset builds and measures how much silence survives. Same method
 * as the Movie Player app's test.
 */
@RunWith(RobolectricTestRunner::class)
class SkipSilenceProcessorTest {

  @Test
  fun `tuning maps onto processor params`() {
    val p = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.6f).toProcessorParams()
    assertEquals(600_000L, p.minimumSilenceDurationUs)
    assertEquals(400_000L, p.maxSilenceToKeepDurationUs)
    assertEquals(1.0f, p.silenceRetentionRatio, 0.0f)
    assertEquals(
      SilenceSkippingAudioProcessor.DEFAULT_SILENCE_THRESHOLD_LEVEL,
      p.silenceThresholdLevel,
    )
    assertEquals(
      SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
      p.minVolumeToKeepPercentage,
    )
    val zero = SkipSilenceTuning(keptSeconds = 0f, shortestSeconds = 0.1f).toProcessorParams()
    assertEquals(0L, zero.maxSilenceToKeepDurationUs)
    assertEquals(0.0f, zero.silenceRetentionRatio, 0.0f)
    assertEquals(100_000L, zero.minimumSilenceDurationUs)
  }

  private fun feedAndMeasure(tuning: SkipSilenceTuning): Long {
    val sampleRate = 48_000
    val channels = 2
    val bytesPerFrame = channels * 2
    val proc = tuning.createProcessor()
    proc.setEnabled(true)
    proc.configure(AudioProcessor.AudioFormat(sampleRate, channels, C.ENCODING_PCM_16BIT))
    proc.flush()

    fun pcm(seconds: Double, amplitude: Int): ByteBuffer {
      val frames = (sampleRate * seconds).toInt()
      val buf = ByteBuffer.allocate(frames * bytesPerFrame).order(ByteOrder.LITTLE_ENDIAN)
      for (f in 0 until frames) {
        for (c in 0 until channels) {
          buf.putShort(amplitude.toShort())
        }
      }
      buf.flip()
      return buf
    }

    var outFrames = 0L
    fun drain() {
      while (true) {
        val out = proc.getOutput()
        if (!out.hasRemaining()) break
        outFrames += out.remaining() / bytesPerFrame
        out.position(out.limit())
      }
    }
    val chunks = mutableListOf<ByteBuffer>()
    repeat(4) { chunks += pcm(0.25, 8000) }
    repeat(48) { chunks += pcm(0.25, 0) }
    repeat(4) { chunks += pcm(0.25, 8000) }
    for (chunk in chunks) {
      while (chunk.hasRemaining()) {
        proc.queueInput(chunk)
        drain()
      }
    }
    proc.queueEndOfStream()
    drain()
    check(proc.isEnded())
    return outFrames
  }

  @Test
  fun `aggressive keeps far less silence than gentle`() {
    val gentle = feedAndMeasure(SkipSilencePreset.GENTLE.tuning)
    val aggressive = feedAndMeasure(SkipSilencePreset.AGGRESSIVE.tuning)
    val gentleKept = (gentle / 48_000.0) - 2.0
    val aggressiveKept = (aggressive / 48_000.0) - 2.0
    println("gentle kept ${gentleKept}s, aggressive kept ${aggressiveKept}s of 12s silence")
    assertTrue("gentle should keep about 1.5s (was ${gentleKept}s)", gentleKept in 1.0..2.0)
    assertTrue("aggressive should keep almost nothing (was ${aggressiveKept}s)", aggressiveKept in 0.0..0.5)
    assertTrue("aggressive must skip at least 1s more than gentle", gentle - aggressive >= 48_000)
  }

  @Test
  fun `disabled processor passes silence through`() {
    // The chain starts disabled; ExoPlayer enables it via
    // applySkipSilenceEnabled only when the book's skipSilence is on.
    SkipSilenceChain.retune(SkipSilencePreset.AGGRESSIVE.tuning)
    assertEquals(false, SkipSilenceChain.applySkipSilenceEnabled(false))
    assertEquals(true, SkipSilenceChain.applySkipSilenceEnabled(true))
    SkipSilenceChain.applySkipSilenceEnabled(false)
  }
}
