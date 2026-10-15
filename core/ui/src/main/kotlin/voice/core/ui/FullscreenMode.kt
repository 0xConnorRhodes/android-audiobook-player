package voice.core.ui

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * App-wide fullscreen state, toggled from the player's overflow menu.
 * While enabled, the Android system bars (status bar with clock etc.)
 * stay hidden on every screen until toggled off again.
 */
@SingleIn(AppScope::class)
@Inject
class FullscreenMode {

  private val _fullscreen = MutableStateFlow(false)
  val fullscreen: StateFlow<Boolean> = _fullscreen

  fun toggle() {
    _fullscreen.value = !_fullscreen.value
  }
}
