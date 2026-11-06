package voice.navigation

/**
 * Set by the playback screen right before a swipe-down dismissal pops it off
 * the back stack. The gesture itself animates the screen out (it slides down
 * following the finger), so the pop transition must not replay the Z-axis
 * transition on top of that. [consume] reads and clears the flag at the point
 * where the pop transition spec is built.
 */
object GestureDismiss {
  var active: Boolean = false

  fun consume(): Boolean = active.also { active = false }
}
