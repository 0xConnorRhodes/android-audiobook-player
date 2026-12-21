package voice.core.playback.misc

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the fleet preamp conversions at values that die under the
 * historical unit confusions (this app's old value*100 dialect, the
 * audio_preamp v16 100x bug, and the per-session LoudnessEnhancer
 * negatives that grossly over-attenuated on the MediaPad — see the
 * preamp-db-standard learning). audio_preamp is the benchmark: 1 unit
 * = 1 true dB, millibels rounded the same way everywhere.
 */
class DecibelTest {

  @Test
  fun `millibels are true millibels, rounded like audio_preamp`() {
    assertEquals(0, Decibel(0f).milliBel)
    assertEquals(3500, Decibel(3.5f).milliBel)
    assertEquals(-4000, Decibel(-4f).milliBel)
    assertEquals(-25000, Decibel(-25f).milliBel)
    assertEquals(-500, Decibel(-0.5f).milliBel)
    assertEquals(1, Decibel(0.0005f).milliBel)
  }

  @Test
  fun `player-volume scalar applies true dB attenuation`() {
    val eps = 1e-3f
    assertEquals(1f, Decibel(0f).playerVolume, eps)
    assertEquals(0.891f, Decibel(-1f).playerVolume, eps)
    assertEquals(0.794f, Decibel(-2f).playerVolume, eps)
    assertEquals(0.562f, Decibel(-5f).playerVolume, eps)
    assertEquals(0.316f, Decibel(-10f).playerVolume, eps)
    assertEquals(0.056f, Decibel(-25f).playerVolume, 0.001f)
  }

  @Test
  fun `player-volume scalar never boosts - boosts belong to the LE`() {
    assertEquals(1f, Decibel(0.5f).playerVolume, 0f)
    assertEquals(1f, Decibel(25f).playerVolume, 0f)
  }
}
