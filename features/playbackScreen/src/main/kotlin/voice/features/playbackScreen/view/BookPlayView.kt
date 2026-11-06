package voice.features.playbackScreen.view

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import voice.core.data.BookId
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayViewState
import voice.features.playbackScreen.SeekHistoryMenuItem
import voice.features.playbackScreen.clip.ClipSheet
import voice.features.playbackScreen.clip.ClipViewState
import voice.navigation.GestureDismiss
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.launch

// A swipe further down than this dismisses the player back to the book list.
private val SwipeDownThreshold = 120.dp

// A downward fling faster than this dismisses even when the drag is short —
// a quick flick should throw the screen away, not stop dead at 100.dp.
private val DismissFlingVelocity = 1_000.dp

// Drags starting in this fraction of the screen height from the top edge are
// ignored. In fullscreen mode the status bar is hidden, and the swipe that
// reveals it starts at the top edge — that must not also dismiss the player.
private const val TopDeadZoneFraction = 0.05f

// Floor for the dead zone so it stays reachable in landscape, where the
// fraction of a short screen would otherwise be too thin to hit reliably.
private val TopDeadZoneFloor = 48.dp

// Dragging up is a dead end, so it only moves the screen at a fraction of
// the finger (a soft rubber-band) and springs straight back on release.
private const val UpwardDragResistance = 3f

@Composable
internal fun BookPlayView(
  viewState: BookPlayViewState,
  bookId: BookId,
  useLandscapeLayout: Boolean,
  onPlayClick: () -> Unit,
  onRewindClick: () -> Unit,
  onFastForwardClick: () -> Unit,
  onSeek: (Duration) -> Unit,
  onSleepTimerClick: () -> Unit,
  seekHistoryItems: List<SeekHistoryMenuItem>?,
  onSeekHistoryClick: () -> Unit,
  onSeekHistoryEntrySelected: (SeekHistoryMenuItem) -> Unit,
  onSeekHistoryDismiss: () -> Unit,
  onBookmarkClick: () -> Unit,
  onBookmarkLongClick: () -> Unit,
  onClipClick: () -> Unit,
  clipViewState: ClipViewState?,
  onSetClipStartFromCurrent: () -> Unit,
  onSetClipEndFromCurrent: () -> Unit,
  onAdjustClipStart: (Long) -> Unit,
  onAdjustClipEnd: (Long) -> Unit,
  onOpenClipStartBookmarkPicker: () -> Unit,
  onOpenClipEndBookmarkPicker: () -> Unit,
  onClipPreview: () -> Unit,
  onClipStopPreview: () -> Unit,
  onClipPreviewSpeedSelected: (Float) -> Unit,
  onClipSave: () -> Unit,
  onClipClose: () -> Unit,
  onSpeedChange: (Float) -> Unit,
  onSkipSilenceClick: () -> Unit,
  onVolumeAdjustClick: () -> Unit,
  onToggleFullscreenClick: () -> Unit,
  onSkipToNext: () -> Unit,
  onSkipToPrevious: () -> Unit,
  onCloseClick: () -> Unit,
  onCurrentChapterClick: () -> Unit,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  // The title bar always stays. When the speed menu opens, its slider joins
  // the fixed content stack below and the cover region absorbs the change —
  // it can shrink to nothing in a split-screen pane, but never grows.
  var speedExpanded by remember { mutableStateOf(false) }
  val coroutineScope = rememberCoroutineScope()
  val dragOffset = remember { Animatable(0f) }
  Scaffold(
    modifier = Modifier
      .graphicsLayer { translationY = dragOffset.value }
      .pointerInput(onCloseClick) {
        val topDeadZone = maxOf(
          size.height * TopDeadZoneFraction,
          TopDeadZoneFloor.toPx(),
        )
        val thresholdPx = SwipeDownThreshold.toPx()
        val flingPx = DismissFlingVelocity.toPx()
        var startedInDeadZone = false
        var dismissing = false
        val velocityTracker = VelocityTracker()

        fun springBack() {
          coroutineScope.launch {
            dragOffset.animateTo(
              0f,
              spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
              ),
            )
          }
        }

        fun dismissWithVelocity(velocity: Float) {
          dismissing = true
          coroutineScope.launch {
            // Fling fully offscreen BEFORE popping. The pop's first frame
            // composes the whole book list (a 50-100 ms stall on the debug
            // build); landing that stall mid-fling breaks the motion into
            // one or two jumped frames. After the fling it's just a static
            // pause on the backdrop — invisible.
            dragOffset.animateTo(
              size.height + thresholdPx * 2f,
              spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium,
              ),
              initialVelocity = velocity,
            )
            GestureDismiss.active = true
            onCloseClick()
          }
        }

        detectVerticalDragGestures(
          onDragStart = { start ->
            velocityTracker.resetTracking()
            startedInDeadZone = dismissing || start.y <= topDeadZone
          },
          onVerticalDrag = { change, dragAmount ->
            velocityTracker.addPosition(change.uptimeMillis, change.position)
            if (!startedInDeadZone) {
              val raw = dragOffset.value + dragAmount
              val next = if (raw < 0f) raw / UpwardDragResistance else raw
              coroutineScope.launch { dragOffset.snapTo(next) }
            }
          },
          onDragEnd = {
            if (!startedInDeadZone) {
              val velocity = velocityTracker.calculateVelocity().y
              val dragged = dragOffset.value
              val dismiss =
                (dragged > thresholdPx && velocity > -flingPx) ||
                  (dragged > 0f && velocity > flingPx)
              if (dismiss) {
                dismissWithVelocity(velocity)
              } else {
                springBack()
              }
            }
          },
          onDragCancel = {
            if (!startedInDeadZone) springBack()
          },
        )
      },
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState)
    },
    topBar = {
      BookPlayAppBar(
        viewState = viewState,
        onSleepTimerClick = onSleepTimerClick,
        seekHistoryItems = seekHistoryItems,
        onSeekHistoryClick = onSeekHistoryClick,
        onSeekHistoryEntrySelected = onSeekHistoryEntrySelected,
        onSeekHistoryDismiss = onSeekHistoryDismiss,
        onBookmarkClick = onBookmarkClick,
        onBookmarkLongClick = onBookmarkLongClick,
        onClipClick = onClipClick,
        onSkipSilenceClick = onSkipSilenceClick,
        onVolumeAdjustClick = onVolumeAdjustClick,
        onToggleFullscreenClick = onToggleFullscreenClick,
        onCloseClick = onCloseClick,
        useLandscapeLayout = useLandscapeLayout,
      )
    },
    content = {
      BookPlayContent(
        contentPadding = it,
        viewState = viewState,
        bookId = bookId,
        onPlayClick = onPlayClick,
        onRewindClick = onRewindClick,
        onFastForwardClick = onFastForwardClick,
        onSeek = onSeek,
        onSkipToNext = onSkipToNext,
        onSkipToPrevious = onSkipToPrevious,
        onCurrentChapterClick = onCurrentChapterClick,
        onSpeedChange = onSpeedChange,
        speedExpanded = speedExpanded,
        onSpeedExpandedChange = { speedExpanded = it },
        useLandscapeLayout = useLandscapeLayout,
        clipSheet = {
          clipViewState?.let { state ->
            ClipSheet(
              viewState = state,
              onSetStartFromCurrent = onSetClipStartFromCurrent,
              onSetEndFromCurrent = onSetClipEndFromCurrent,
              onAdjustStart = onAdjustClipStart,
              onAdjustEnd = onAdjustClipEnd,
              onOpenStartBookmarkPicker = onOpenClipStartBookmarkPicker,
              onOpenEndBookmarkPicker = onOpenClipEndBookmarkPicker,
              onPreview = onClipPreview,
              onStopPreview = onClipStopPreview,
              onPreviewSpeedSelected = onClipPreviewSpeedSelected,
              onSave = onClipSave,
              onClose = onClipClose,
            )
          }
        },
      )
    },
  )
}

@Composable
@Preview
private fun BookPlayPreview(
  @PreviewParameter(BookPlayViewStatePreviewProvider::class)
  viewState: BookPlayViewState,
) {
  VoiceTheme {
    BookPlayView(
      viewState = viewState,
      bookId = BookId("preview"),
      onPlayClick = {},
      onRewindClick = {},
      onFastForwardClick = {},
      onSeek = {},
      onSleepTimerClick = {},
      seekHistoryItems = null,
      onSeekHistoryClick = {},
      onSeekHistoryEntrySelected = {},
      onSeekHistoryDismiss = {},
      onBookmarkClick = {},
      onBookmarkLongClick = {},
      onClipClick = {},
      clipViewState = null,
      onSetClipStartFromCurrent = {},
      onSetClipEndFromCurrent = {},
      onAdjustClipStart = {},
      onAdjustClipEnd = {},
      onOpenClipStartBookmarkPicker = {},
      onOpenClipEndBookmarkPicker = {},
      onClipPreview = {},
      onClipStopPreview = {},
      onClipPreviewSpeedSelected = {},
      onClipSave = {},
      onClipClose = {},
      onSpeedChange = {},
      onSkipSilenceClick = {},
      onVolumeAdjustClick = {},
      onToggleFullscreenClick = {},
      onSkipToNext = {},
      onSkipToPrevious = {},
      onCloseClick = {},
      onCurrentChapterClick = {},
      useLandscapeLayout = false,
    )
  }
}

private class BookPlayViewStatePreviewProvider : PreviewParameterProvider<BookPlayViewState> {
  override val values = sequence {
    val initial = BookPlayViewState(
      chapterName = "My Chapter",
      showPreviousNextButtons = false,
      cover = null,
      duration = 10.minutes,
      playedTime = 3.minutes,
      bookPosition = 3.minutes,
      bookDuration = 10.minutes,
      playing = true,
      skipSilence = true,
      playbackSpeed = 1F,
      sleepTimerState = BookPlayViewState.SleepTimerViewState.Disabled,
      title = "Das Ende der Welt",
    )
    yield(initial)
    yield(
      initial.copy(
        showPreviousNextButtons = !initial.showPreviousNextButtons,
        playing = !initial.playing,
        skipSilence = !initial.skipSilence,
      ),
    )
    yield(initial.copy(chapterName = null))
  }
}
