package voice.features.playbackScreen.view

import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import voice.core.data.BookId
import voice.core.data.SkipSilenceTuning
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayViewState
import voice.features.playbackScreen.SeekHistoryMenuItem
import voice.features.playbackScreen.clip.ClipSheet
import voice.features.playbackScreen.clip.ClipViewState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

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
  onSkipSilenceTuningChange: (SkipSilenceTuning) -> Unit,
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
  var showSkipTuning by remember { mutableStateOf(false) }
  if (showSkipTuning) {
    SkipSilenceTuningSheet(
      skipSilence = viewState.skipSilence,
      tuning = viewState.skipSilenceTuning,
      onSkipSilenceClick = onSkipSilenceClick,
      onTuningChange = onSkipSilenceTuningChange,
      onDismiss = { showSkipTuning = false },
    )
  }
  Scaffold(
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
        onSkipSilenceLongClick = { showSkipTuning = true },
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
        panelOpen = speedExpanded || clipViewState != null,
        onDismissPanel = {
          // One shared dismiss for every in-place panel: void/artwork taps
          // close whatever is open, exactly as each panel's own toggle or
          // close button would. Modal dialogs and the sleep timer bottom
          // sheet are not in-place panels; they dismiss on their own scrim.
          speedExpanded = false
          if (clipViewState != null) onClipClose()
        },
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
      onSkipSilenceTuningChange = {},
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
