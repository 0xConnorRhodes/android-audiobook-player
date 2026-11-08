package voice.app.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.rememberLifecycleOwner
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.get
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import kotlinx.coroutines.launch
import voice.core.ui.FullscreenMode
import voice.core.ui.LocalSharedTransitionScope
import voice.navigation.BottomSheetNav
import voice.navigation.BottomSheetStyle
import voice.navigation.LocalBottomSheetRequestClose
import voice.navigation.LocalBottomSheetSwipeDismissEnabled

class BottomSheetSceneStrategy<T : Any>(
  private val fullscreenMode: FullscreenMode,
) : SceneStrategy<T> {

  override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
    val lastEntry = entries.lastOrNull() ?: return null
    val bottomSheetProperties = lastEntry.metadata[BottomSheetNav.BottomSheetKey] ?: return null
    return bottomSheetProperties.let { properties ->
      @Suppress("UNCHECKED_CAST")
      BottomSheetScene(
        key = lastEntry.contentKey as T,
        previousEntries = entries.dropLast(1),
        overlaidEntries = entries.dropLast(1),
        entry = lastEntry,
        modalBottomSheetProperties = properties,
        style = lastEntry.metadata[BottomSheetNav.BottomSheetStyleKey] ?: BottomSheetStyle(),
        fullscreenMode = fullscreenMode,
        onBack = onBack,
      )
    }
  }
}

private data class BottomSheetScene<T : Any>(
  override val key: T,
  override val previousEntries: List<NavEntry<T>>,
  override val overlaidEntries: List<NavEntry<T>>,
  private val entry: NavEntry<T>,
  private val modalBottomSheetProperties: ModalBottomSheetProperties,
  private val style: BottomSheetStyle,
  private val fullscreenMode: FullscreenMode,
  private val onBack: () -> Unit,
) : OverlayScene<T> {

  override val entries: List<NavEntry<T>> = listOf(entry)

  override val content: @Composable (() -> Unit) = {
    val lifecycleOwner = rememberLifecycleOwner()
    val swipeDismissEnabled = remember { mutableStateOf(true) }
    // Entry points that re-anchor onto the current book (notification/widget
    // tap) pass openExpanded so the sheet is born expanded: show() below then
    // animates Expanded→Expanded, i.e. no slide-up over the list.
    val sheetState = rememberBottomSheetState(
      initialValue = if (style.openExpanded) Expanded else Hidden,
      enabledValues = setOf(Hidden, Expanded),
      // While a screen marks swipe-dismiss unsafe (e.g. the playback sheet
      // with an open clip selection), drags spring back to the expanded
      // anchor and the hide animation is rejected.
      confirmValueChange = { value -> swipeDismissEnabled.value || value != Hidden },
    )
    val scope = rememberCoroutineScope()
    // Hide plays the sheet's slide-down animation; M3 then fires
    // onDismissRequest, which pops the entry.
    val requestClose: () -> Unit = { scope.launch { sheetState.hide() } }
    val sheetContent: @Composable () -> Unit = {
      // The sheet lives in its own dialog window; MainActivity's insets
      // controller only reaches the activity window, so the fullscreen
      // toggle from the player's overflow menu must be applied here too.
      val fullscreenView = LocalView.current
      val fullscreen by fullscreenMode.fullscreen.collectAsState()
      DisposableEffect(fullscreenView, fullscreen) {
        val window = generateSequence(fullscreenView) { it.parent as? android.view.View }
          .filterIsInstance<DialogWindowProvider>()
          .firstOrNull()
          ?.window
        if (window != null) {
          val insetsController = WindowCompat.getInsetsController(window, fullscreenView)
          insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
          if (fullscreen) {
            insetsController.hide(WindowInsetsCompat.Type.systemBars())
          } else {
            insetsController.show(WindowInsetsCompat.Type.systemBars())
          }
          onDispose {
            // Only re-show when fullscreen is off. While fullscreen stays on,
            // the dying sheet window must not request the bars visible:
            // SystemUI honors that request for a moment before the window is
            // removed, which flashes the status bar while the playing book is
            // swiped away. The activity window behind keeps its own hide
            // request, so there is nothing to restore here anyway.
            if (!fullscreen) {
              insetsController.show(WindowInsetsCompat.Type.systemBars())
            }
          }
        } else {
          onDispose {}
        }
      }
      CompositionLocalProvider(
        LocalLifecycleOwner provides lifecycleOwner,
        LocalBottomSheetRequestClose provides requestClose,
        LocalBottomSheetSwipeDismissEnabled provides swipeDismissEnabled,
        // The sheet lives in its own dialog window; shared-element overlays
        // can't bridge windows, so switch them off inside the sheet.
        LocalSharedTransitionScope provides null,
      ) {
        if (style.fullBleed) {
          Box(
            Modifier
              .fillMaxWidth()
              .height(LocalConfiguration.current.screenHeightDp.dp),
          ) {
            entry.Content()
            if (fullscreen) {
              StatusBarGestureDeadZone()
            }
          }
        } else {
          entry.Content()
        }
      }
    }
    if (style.fullBleed) {
      // Edge-to-edge sheet: looks like a regular screen but the scene behind
      // stays composed and visible while the sheet is dragged down.
      ModalBottomSheet(
        onDismissRequest = onBack,
        properties = modalBottomSheetProperties,
        sheetState = sheetState,
        sheetMaxWidth = LocalConfiguration.current.screenWidthDp.dp,
        dragHandle = null,
        shape = RectangleShape,
        tonalElevation = 0.dp,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
      ) {
        sheetContent()
      }
    } else {
      ModalBottomSheet(
        onDismissRequest = onBack,
        properties = modalBottomSheetProperties,
        sheetState = sheetState,
      ) {
        sheetContent()
      }
    }
  }
}

/**
 * Invisible touch-eating strip across the status bar area of a fullscreen
 * sheet, so swiping down from the top edge reveals the system bars without
 * dragging the sheet down with it.
 *
 * While the bars are hidden, the same top-edge swipe reaches both the app
 * window and SystemUI: Android reveals the transient bars but still delivers
 * the touch, which starts the sheet's drag gesture and dismisses the playing
 * book. This strip consumes every pointer event that starts within the
 * status bar height; SystemUI reads the gesture before it reaches the app,
 * so the bars still come down regardless of app-side consumption.
 *
 * Exactly the status bar tall: the sheet's top bar buttons sit below the
 * inset and stay tappable.
 */
@Composable
private fun StatusBarGestureDeadZone() {
  val density = LocalDensity.current
  // Regular insets report 0 while the bars are hidden; the
  // *IgnoringVisibility variants keep the geometric height.
  val deadZoneHeight = with(density) {
    WindowInsets.statusBarsIgnoringVisibility.getTop(density).toDp()
  }
  Box(
    Modifier
      .fillMaxWidth()
      .height(deadZoneHeight)
      .pointerInput(Unit) {
        awaitPointerEventScope {
          while (true) {
            awaitPointerEvent().changes.forEach { it.consume() }
          }
        }
      },
  )
}
