package voice.app.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitVerticalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.LifecycleOwner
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
import voice.navigation.PlaybackOpenDrag
import kotlin.math.roundToInt

/**
 * Podcasts' player-collapse rule, copied exactly from
 * podcasts/ui/PlayerScreen.kt: the sheet dismisses on release when the raw
 * downward drag displacement reaches 150dp (dismissPx = 150.dp.toPx());
 * below it the sheet springs back with a MediumLow spring. Podcasts has no
 * fling/velocity threshold on the player collapse.
 */
private val SheetDismissDistance = 150.dp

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
    val scope = rememberCoroutineScope()
    if (style.fullBleed) {
      // The playback sheet: a finger-following overlay in the Podcasts'
      // PlayerScreen mold instead of an M3 modal sheet. Its offset is an
      // Animatable fraction of screen height (0 = open, 1 = parked below
      // the screen); drags snapTo it every frame, and release settles by a
      // positional commit rule — so the pull-down to dismiss AND the
      // expand drag started on the library's mini player bar both track
      // the finger continuously with no pause-then-animate.
      val fraction = remember {
        Animatable(
          when {
            style.openExpanded -> 0f
            else -> PlaybackOpenDrag.fraction.value ?: 1f
          }
        )
      }
      val requestClose: () -> Unit = {
        scope.launch {
          fraction.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
          onBack()
        }
      }
      FingerFollowSheet(
        fraction = fraction,
        openExpanded = style.openExpanded,
        swipeDismissEnabled = swipeDismissEnabled,
        onBack = onBack,
      ) {
        sheetContent(
          lifecycleOwner = lifecycleOwner,
          swipeDismissEnabled = swipeDismissEnabled,
          requestClose = requestClose,
        )
      }
    } else {
      // Direct entry (notification/widget/relaunch while playing) passes
      // openExpanded: the sheet is born Expanded over the plain window
      // background, so M3's show() is a no-op — no slide, nothing behind it.
      val sheetState = rememberBottomSheetState(
        initialValue = if (style.openExpanded) Expanded else Hidden,
        enabledValues = setOf(Hidden, Expanded),
        // While a screen marks swipe-dismiss unsafe (e.g. the playback sheet
        // with an open clip selection), drags spring back to the expanded
        // anchor and the hide animation is rejected.
        confirmValueChange = { value -> swipeDismissEnabled.value || value != Hidden },
      )
      // Hide plays the sheet's slide-down animation; M3 then fires
      // onDismissRequest, which pops the entry.
      val requestClose: () -> Unit = { scope.launch { sheetState.hide() } }
      ModalBottomSheet(
        onDismissRequest = onBack,
        properties = modalBottomSheetProperties,
        sheetState = sheetState,
      ) {
        sheetContent(
          lifecycleOwner = lifecycleOwner,
          swipeDismissEnabled = swipeDismissEnabled,
          requestClose = requestClose,
        )
      }
    }
  }

  @Composable
  private fun sheetContent(
    lifecycleOwner: LifecycleOwner,
    swipeDismissEnabled: MutableState<Boolean>,
    requestClose: () -> Unit,
  ) {
    // The sheet may live in its own dialog window (M3 sheets); the
    // finger-following playback overlay composes in the activity window.
    // MainActivity's insets controller only reaches the activity window, so
    // the fullscreen toggle from the player's overflow menu must be applied
    // to whichever window hosts this content.
    val fullscreenView = LocalView.current
    val fullscreen by fullscreenMode.fullscreen.collectAsState()
    DisposableEffect(fullscreenView, fullscreen) {
      val window = findWindow(fullscreenView)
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
      // A modal sheet lives in its own dialog window; shared-element overlays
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

  private fun findWindow(view: android.view.View): android.view.Window? {
    val dialog = generateSequence(view) { it.parent as? android.view.View }
      .filterIsInstance<DialogWindowProvider>()
      .firstOrNull()?.window
    if (dialog != null) return dialog
    // Composed in the activity window (finger-following playback overlay):
    // unwrap the context chain for the activity.
    var context = view.context
    while (context is android.content.ContextWrapper) {
      if (context is android.app.Activity) return context.window
      context = context.baseContext
    }
    return null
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
}

/**
 * The playback sheet as a finger-following overlay (Podcasts PlayerScreen
 * mechanics): offset = fraction * screen height, drags snapTo the fraction
 * every frame, release settles by a positional commit rule with the fling
 * velocity carried into the settle animation. Born parked (tap on the mini
 * bar: slide-up like Podcasts' openSheet), born at the mini bar's drag
 * position (expand drag: the sheet keeps tracking the finger via
 * [PlaybackOpenDrag]), or born open (direct entry: no motion at all).
 */
@Composable
internal fun FingerFollowSheet(
  fraction: Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
  openExpanded: Boolean,
  swipeDismissEnabled: MutableState<Boolean>,
  onBack: () -> Unit,
  content: @Composable () -> Unit,
) {
  val density = LocalDensity.current
  val screenH = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
  val commitPx = with(density) { SheetDismissDistance.toPx() }
  val scope = rememberCoroutineScope()
  val back = rememberUpdatedState(onBack)
  val bornFromDrag = remember { PlaybackOpenDrag.fraction.value != null && !openExpanded }

  LaunchedEffect(Unit) {
    if (openExpanded) {
      // Born fully open: nothing moves. Clear any stale bar drag state.
      PlaybackOpenDrag.fraction.value = null
    } else if (!bornFromDrag && fraction.targetValue >= 1f) {
      // Tap birth: parked below the screen; slide up like Podcasts' openSheet.
      fraction.animateTo(0f, tween(300, easing = FastOutSlowInEasing))
    }
  }
  if (bornFromDrag) {
    LaunchedEffect(Unit) {
      // Mirror the mini bar's owning drag frame by frame. The bar clears
      // the fraction when its settle animation finishes; null at a parked
      // fraction means the drag aborted and the sheet must pop (it is
      // already fully offscreen, so the pop is seamless); null at 0 means
      // the drag committed and the sheet's own pull-down drag takes over.
      snapshotFlow { PlaybackOpenDrag.fraction.value }.collect { f ->
        if (f == null) {
          if (fraction.value >= 0.999f) back.value()
        } else {
          fraction.snapTo(f)
        }
      }
    }
  }
  DisposableEffect(Unit) {
    onDispose { PlaybackOpenDrag.fraction.value = null }
  }

  val requestClose: () -> Unit = {
    scope.launch {
      fraction.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
      onBack()
    }
  }
  // The back gesture mirrors the X: slide the sheet down (animated), then
  // pop. Screens with their own enabled BackHandler (the clip panel)
  // intercept before this one, exactly as with the M3 sheet.
  BackHandler { requestClose() }

  Box(
    Modifier
      .fillMaxSize()
      .offset { IntOffset(0, (fraction.value * screenH).roundToInt()) }
      .pointerInput(Unit) {
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false)
          var applied = 0f
          var startFraction = fraction.value
          println("MINIDBG sheet DOWN start=$startFraction")
          val slopResult = awaitVerticalTouchSlopOrCancellation(down.id) { change, overslop ->
            change.consume()
            applied += change.positionChange().y
            println("MINIDBG sheet slop applied=$applied overslop=$overslop")
          } ?: run { println("MINIDBG sheet slop CANCELLED"); return@awaitEachGesture }
          println("MINIDBG sheet DRAG START applied=$applied")
          verticalDrag(slopResult.id) { change ->
            val dy = change.positionChange().y
            change.consume()
            // While swipe-dismiss is unsafe (clip panel open), downward
            // drags don't move the sheet; upward drags still pull back.
            if (swipeDismissEnabled.value || dy < 0f) {
              applied += dy
              scope.launch {
                fraction.snapTo((startFraction + applied / screenH).coerceIn(0f, 1f))
              }
            }
          }
          // Podcasts' commit rule, exactly: the raw downward displacement
          // at release decides — no velocity term. applied is read from
          // the local accumulator, so the decision never sees a stale
          // fraction (v57 read the sheet's lagging snapTo state, which
          // inflated the effective drag distance past 150dp).
          println("MINIDBG sheet SETTLE applied=$applied commitPx=$commitPx enabled=${swipeDismissEnabled.value}")
          val draggedDown = applied >= commitPx
          if (draggedDown && swipeDismissEnabled.value) {
            scope.launch {
              fraction.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
              onBack()
            }
          } else {
            scope.launch {
              fraction.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            }
          }
        }
      },
  ) {
    content()
  }
}
