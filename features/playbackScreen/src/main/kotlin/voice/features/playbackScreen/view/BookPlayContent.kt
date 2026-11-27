package voice.features.playbackScreen.view

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import voice.core.data.BookId
import voice.features.playbackScreen.BookPlayViewState
import kotlin.time.Duration

@Composable
internal fun BookPlayContent(
  contentPadding: PaddingValues,
  viewState: BookPlayViewState,
  bookId: BookId,
  onPlayClick: () -> Unit,
  onRewindClick: () -> Unit,
  onFastForwardClick: () -> Unit,
  onSeek: (Duration) -> Unit,
  onSkipToNext: () -> Unit,
  onSkipToPrevious: () -> Unit,
  onCurrentChapterClick: () -> Unit,
  onSpeedChange: (Float) -> Unit,
  speedExpanded: Boolean,
  onSpeedExpandedChange: (Boolean) -> Unit,
  panelOpen: Boolean = false,
  onDismissPanel: () -> Unit = {},
  useLandscapeLayout: Boolean,
  clipSheet: @Composable () -> Unit = {},
) {
  if (useLandscapeLayout) {
    Row(Modifier.padding(contentPadding).voidTapDismiss(panelOpen, onDismissPanel)) {
      Box(
        modifier = Modifier
          .fillMaxHeight()
          .weight(1F),
      ) {
        CoverRow(
          bookId = bookId,
          cover = viewState.cover,
          playing = viewState.playing,
          onPlayClick = onPlayClick,
          sleepTimerState = viewState.sleepTimerState,
          modifier = Modifier
            .fillMaxSize()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
        )
        if (panelOpen) {
          Box(Modifier.fillMaxSize().voidTapDismiss(enabled = true, onDismissPanel))
        }
      }
      Column(
        modifier = Modifier
          .fillMaxHeight()
          .weight(1F),
        verticalArrangement = Arrangement.Center,
      ) {
        viewState.chapterName?.let { chapterName ->
          ChapterRow(
            chapterName = chapterName,
            nextPreviousVisible = viewState.showPreviousNextButtons,
            onSkipToNext = onSkipToNext,
            onSkipToPrevious = onSkipToPrevious,
            onCurrentChapterClick = onCurrentChapterClick,
          )
        }
        Spacer(modifier = Modifier.size(20.dp))
        SliderRow(
          duration = viewState.duration,
          playedTime = viewState.playedTime,
          onSeek = onSeek,
        )
        Spacer(modifier = Modifier.size(16.dp))
        PlaybackRow(
          playing = viewState.playing,
          bookPosition = viewState.bookPosition,
          bookDuration = viewState.bookDuration,
          onPlayClick = onPlayClick,
          onRewindClick = onRewindClick,
          onFastForwardClick = onFastForwardClick,
        )
        Spacer(modifier = Modifier.size(16.dp))
        SpeedSlider(
          speed = viewState.playbackSpeed,
          expanded = speedExpanded,
          onSpeedChange = onSpeedChange,
          modifier = Modifier.fillMaxWidth(),
        )
        SpeedRow(
          speed = viewState.playbackSpeed,
          expanded = speedExpanded,
          onToggle = { onSpeedExpandedChange(!speedExpanded) },
          onSpeedChange = onSpeedChange,
          modifier = Modifier.fillMaxWidth(),
        )
        PanelSurface(panelOpen) { clipSheet() }
      }
    }
  } else {
    // The cover is the weighted leftover: the speed slider and every control
    // below it live in the fixed stack, so they are always fully visible —
    // in a split-screen pane the cover just shrinks, never grows. A cover
    // already starved to a sliver before the menu opens stays hidden instead
    // of showing a meaningless strip of art, and the fixed gaps compress so
    // the stack fits under the title bar.
    // A cover with real height (fullscreen) keeps every pixel of its region:
    // its slider overlays the art's bottom edge instead of taking stack
    // space, because any height change re-fits the art (ContentScale.Fit)
    // and the visible re-zoom reads as jitter.
    var collapsedCoverHeightPx by remember { mutableIntStateOf(0) }
    val minVisibleCoverPx = with(LocalDensity.current) { 100.dp.toPx() }
    val coverHasRoom = collapsedCoverHeightPx >= minVisibleCoverPx
    val gap = if (speedExpanded && !coverHasRoom) 8.dp else 16.dp
    Column(Modifier.padding(contentPadding).voidTapDismiss(panelOpen, onDismissPanel)) {
      if (coverHasRoom || !speedExpanded) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .weight(1F)
            .onSizeChanged { if (!speedExpanded) collapsedCoverHeightPx = it.height },
        ) {
          CoverRow(
            bookId = bookId,
            onPlayClick = onPlayClick,
            cover = viewState.cover,
            playing = viewState.playing,
            sleepTimerState = viewState.sleepTimerState,
            modifier = Modifier
              .fillMaxSize()
              .padding(start = 16.dp, end = 16.dp, top = 8.dp),
          )
          if (panelOpen) {
            // Artwork layer: sits above the cover (whose own tap toggles
            // play/pause) and below the speed slider, so a tap on the art
            // only dismisses the panel and has no other effect.
            Box(Modifier.fillMaxSize().voidTapDismiss(enabled = true, onDismissPanel))
          }
          if (coverHasRoom) {
            SpeedSlider(
              speed = viewState.playbackSpeed,
              expanded = speedExpanded,
              onSpeedChange = onSpeedChange,
              modifier = Modifier.align(Alignment.BottomCenter),
            )
          }
        }
      } else {
        Spacer(Modifier.weight(1F))
      }
      if (!coverHasRoom) {
        SpeedSlider(
          speed = viewState.playbackSpeed,
          expanded = speedExpanded,
          onSpeedChange = onSpeedChange,
          modifier = Modifier.fillMaxWidth(),
        )
      }
      SpeedRow(
        speed = viewState.playbackSpeed,
        expanded = speedExpanded,
        onToggle = { onSpeedExpandedChange(!speedExpanded) },
        onSpeedChange = onSpeedChange,
        modifier = Modifier.fillMaxWidth(),
      )
      Spacer(modifier = Modifier.size(gap))
      viewState.chapterName?.let { chapterName ->
        ChapterRow(
          chapterName = chapterName,
          nextPreviousVisible = viewState.showPreviousNextButtons,
          onSkipToNext = onSkipToNext,
          onSkipToPrevious = onSkipToPrevious,
          onCurrentChapterClick = onCurrentChapterClick,
        )
        Spacer(modifier = Modifier.size(gap + 4.dp))
      }
      SliderRow(
        duration = viewState.duration,
        playedTime = viewState.playedTime,
        onSeek = onSeek,
      )
      Spacer(modifier = Modifier.size(gap))
      PlaybackRow(
        playing = viewState.playing,
        bookPosition = viewState.bookPosition,
        bookDuration = viewState.bookDuration,
        onPlayClick = onPlayClick,
        onRewindClick = onRewindClick,
        onFastForwardClick = onFastForwardClick,
      )
      Spacer(modifier = Modifier.size(gap * 1.5F))
      PanelSurface(panelOpen) { clipSheet() }
    }
  }
}

/**
 * Shared void-tap dismiss for every in-place toolbar panel on this screen
 * (speed, clip). Applied only to the background/artwork layer and to void
 * space: controls are children composed on top of it and consume their own
 * taps first, so play/pause, skip, seek, chapter and other toolbar buttons
 * keep their normal action and never dismiss. When no panel is open this is
 * a no-op modifier and taps keep their previous behavior.
 */
@Composable
private fun Modifier.voidTapDismiss(enabled: Boolean, onDismiss: () -> Unit): Modifier =
  if (enabled) {
    clickable(
      interactionSource = remember { MutableInteractionSource() },
      indication = null,
      onClick = onDismiss,
    )
  } else {
    this
  }

/** Consumes taps that land on an open panel's own surface without dismissing it. */
@Composable
private fun PanelSurface(panelOpen: Boolean, content: @Composable () -> Unit) {
  Box(Modifier.voidTapDismiss(panelOpen) {}) {
    content()
  }
}
