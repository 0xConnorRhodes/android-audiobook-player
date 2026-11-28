package voice.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SkipSilenceTuningTest {

  @Test
  fun `default is balanced`() {
    assertEquals(SkipSilencePreset.BALANCED.tuning, SkipSilenceTuning.DEFAULT)
    assertEquals(SkipSilencePreset.BALANCED, SkipSilenceTuning.DEFAULT.preset())
    assertEquals(0.4f, SkipSilenceTuning.DEFAULT.keptSeconds, 0.0f)
    assertEquals(0.6f, SkipSilenceTuning.DEFAULT.shortestSeconds, 0.0f)
  }

  @Test
  fun `presets match movie player values`() {
    assertEquals(SkipSilenceTuning(1.5f, 2.0f), SkipSilencePreset.GENTLE.tuning)
    assertEquals(SkipSilenceTuning(0.4f, 0.6f), SkipSilencePreset.BALANCED.tuning)
    assertEquals(SkipSilenceTuning(0.05f, 0.1f), SkipSilencePreset.AGGRESSIVE.tuning)
    assertEquals(listOf("Gentle", "Balanced", "Aggressive"), SkipSilencePreset.entries.map { it.label })
  }

  @Test
  fun `each preset matches itself and off preset values are custom`() {
    SkipSilencePreset.entries.forEach { assertEquals(it, it.tuning.preset()) }
    assertNull(SkipSilenceTuning(keptSeconds = 0.45f, shortestSeconds = 0.6f).preset())
    assertNull(SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.65f).preset())
  }

  @Test
  fun `values snap to 0_05 steps`() {
    val t = SkipSilenceTuning(keptSeconds = 0.42f, shortestSeconds = 0.63f).coerced()
    assertEquals(0.40f, t.keptSeconds, 0.001f)
    assertEquals(0.65f, t.shortestSeconds, 0.001f)
    assertEquals(0.05f, SkipSilenceTuning.snap(0.03f), 0.001f)
    assertEquals(0.0f, SkipSilenceTuning.snap(0.02f), 0.001f)
    assertEquals(1.5f, SkipSilenceTuning.snap(1.51f), 0.001f)
  }

  @Test
  fun `shortest pause floor is a tenth of a second`() {
    val t = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.0f).coerced()
    assertEquals(0.1f, t.shortestSeconds, 0.001f)
    val below = SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = -1f).coerced()
    assertEquals(0.1f, below.shortestSeconds, 0.001f)
  }

  @Test
  fun `values are coerced into range`() {
    val t = SkipSilenceTuning(keptSeconds = 99f, shortestSeconds = 99f).coerced()
    assertEquals(SkipSilenceTuning.MAX_KEPT_SECONDS, t.keptSeconds, 0.0f)
    assertEquals(SkipSilenceTuning.MAX_SHORTEST_SECONDS, t.shortestSeconds, 0.0f)
    val low = SkipSilenceTuning(keptSeconds = -1f, shortestSeconds = -1f).coerced()
    assertEquals(SkipSilenceTuning.MIN_KEPT_SECONDS, low.keptSeconds, 0.0f)
    assertEquals(SkipSilenceTuning.MIN_SHORTEST_SECONDS, low.shortestSeconds, 0.0f)
  }
}
