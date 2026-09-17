package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import voice.core.data.BookId
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayViewState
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
  onVolumeBoostClick: () -> Unit,
  onSkipToNext: () -> Unit,
  onSkipToPrevious: () -> Unit,
  onCloseClick: () -> Unit,
  onCurrentChapterClick: () -> Unit,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
) {
  // The speed menu expands into the title bar's room, but only in small
  // (split-screen) windows: there the cover region is too small for the
  // slider, so the app bar slides up and away while the menu is open.
  // Fullscreen windows have plenty of cover and keep the bar.
  val hideBarWhileSpeedMenuOpen = LocalConfiguration.current.screenHeightDp < 500
  var speedExpanded by remember { mutableStateOf(false) }
  Scaffold(
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState)
    },
    topBar = {
      AnimatedVisibility(
        visible = !speedExpanded || !hideBarWhileSpeedMenuOpen,
        enter = expandVertically(expandFrom = Alignment.Top),
        exit = shrinkVertically(shrinkTowards = Alignment.Top),
      ) {
        BookPlayAppBar(
          viewState = viewState,
          onSleepTimerClick = onSleepTimerClick,
          onBookmarkClick = onBookmarkClick,
          onBookmarkLongClick = onBookmarkLongClick,
          onClipClick = onClipClick,
          onSkipSilenceClick = onSkipSilenceClick,
          onVolumeBoostClick = onVolumeBoostClick,
          onCloseClick = onCloseClick,
          useLandscapeLayout = useLandscapeLayout,
        )
      }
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
      onVolumeBoostClick = {},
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
