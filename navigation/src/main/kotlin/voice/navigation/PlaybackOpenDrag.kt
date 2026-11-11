package voice.navigation

import androidx.compose.runtime.mutableStateOf

/**
 * Finger-following handoff between the library's mini player bar and the
 * playback sheet. While the bar owns an expand drag (the Podcasts mini-player
 * pull: the full player tracks the finger from the first pixels), it writes
 * the sheet offset here as a FRACTION of screen height — 0 = fully open,
 * 1 = parked below the screen — and the playback sheet scene mirrors it.
 *
 * Protocol: the bar navigates as soon as the drag shows intent (past its
 * birth distance), keeps writing [fraction] until the finger lifts, then
 * settles it itself (animate to 0 on commit, to 1 on abort) and clears it.
 * A null fraction hands ownership to the sheet scene: after a bar-driven
 * birth, null with the fraction still parked (≥ 0.999) means the drag
 * aborted, so the scene pops; null at fraction 0 means the drag committed
 * and the sheet stays open, with its own pull-down drag taking over.
 */
object PlaybackOpenDrag {
  val fraction = mutableStateOf<Float?>(null)
}
