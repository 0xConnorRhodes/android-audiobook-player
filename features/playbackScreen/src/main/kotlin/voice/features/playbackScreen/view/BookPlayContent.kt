package voice.features.playbackScreen.view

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
  useLandscapeLayout: Boolean,
  clipSheet: @Composable () -> Unit = {},
) {
  if (useLandscapeLayout) {
    Row(Modifier.padding(contentPadding)) {
      CoverRow(
        bookId = bookId,
        cover = viewState.cover,
        playing = viewState.playing,
        onPlayClick = onPlayClick,
        sleepTimerState = viewState.sleepTimerState,
        modifier = Modifier
          .fillMaxHeight()
          .weight(1F)
          .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
      )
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
        clipSheet()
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
    Column(Modifier.padding(contentPadding)) {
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
      clipSheet()
    }
  }
}
