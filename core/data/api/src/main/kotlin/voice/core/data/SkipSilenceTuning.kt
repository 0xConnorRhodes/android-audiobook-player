package voice.core.data

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * User tuning for skip silence, mirroring the Movie Player app so the
 * two apps share presets, ranges and semantics.
 *
 * Two settings, in seconds:
 *  - keptSeconds: silence retained around each cut. Range 0 to 2.
 *  - shortestSeconds: the shortest pause worth skipping. Range 0.1
 *    (Connor's explicit floor) to 3.
 * Both snap to 0.05 steps, matching the tuning sliders.
 */
@Serializable
public data class SkipSilenceTuning(
  val keptSeconds: Float,
  val shortestSeconds: Float,
) {

  public fun coerced(): SkipSilenceTuning = SkipSilenceTuning(
    keptSeconds = snap(keptSeconds).coerceIn(MIN_KEPT_SECONDS, MAX_KEPT_SECONDS),
    shortestSeconds = snap(shortestSeconds).coerceIn(MIN_SHORTEST_SECONDS, MAX_SHORTEST_SECONDS),
  )

  /** The preset these values match (within float error), or null for custom. */
  public fun preset(): SkipSilencePreset? {
    val t = coerced()
    return SkipSilencePreset.entries.firstOrNull {
      abs(it.tuning.keptSeconds - t.keptSeconds) < 0.001f &&
        abs(it.tuning.shortestSeconds - t.shortestSeconds) < 0.001f
    }
  }

  public companion object {
    public const val MIN_KEPT_SECONDS: Float = 0.0f
    public const val MAX_KEPT_SECONDS: Float = 2.0f
    public const val MIN_SHORTEST_SECONDS: Float = 0.1f
    public const val MAX_SHORTEST_SECONDS: Float = 3.0f
    public const val STEP_SECONDS: Float = 0.05f
    public val DEFAULT: SkipSilenceTuning = SkipSilencePreset.BALANCED.tuning

    public fun snap(value: Float): Float = (value / STEP_SECONDS).roundToInt() * STEP_SECONDS
  }
}

@Serializable
public enum class SkipSilencePreset(
  public val label: String,
  public val tuning: SkipSilenceTuning,
) {
  GENTLE("Gentle", SkipSilenceTuning(keptSeconds = 1.5f, shortestSeconds = 2.0f)),
  BALANCED("Balanced", SkipSilenceTuning(keptSeconds = 0.4f, shortestSeconds = 0.6f)),
  AGGRESSIVE("Aggressive", SkipSilenceTuning(keptSeconds = 0.05f, shortestSeconds = 0.1f)),
}
