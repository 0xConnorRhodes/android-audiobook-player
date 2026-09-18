package voice.features.playbackScreen.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
    // The slider lives inside the weighted cover region so that expanding it
    // shrinks the cover instead of pushing the controls below out of small
    // (split-screen) windows. In split-screen the collapsed cover is squeezed
    // to a sliver; hiding the app bar then hands this region height, and a
    // tiny strip of art would pop up above the slider. So the cover only
    // comes along when it had meaningful height before the menu opened —
    // otherwise its space stays empty above the slider.
    var collapsedCoverHeightPx by remember { mutableIntStateOf(0) }
    val minVisibleCoverPx = with(LocalDensity.current) { 100.dp.toPx() }
    val keepCoverWhenExpanded = collapsedCoverHeightPx >= minVisibleCoverPx
    Column(Modifier.padding(contentPadding)) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1F),
      ) {
        if (!speedExpanded || keepCoverWhenExpanded) {
          CoverRow(
            bookId = bookId,
            onPlayClick = onPlayClick,
            cover = viewState.cover,
            playing = viewState.playing,
            sleepTimerState = viewState.sleepTimerState,
            modifier = Modifier
              .fillMaxWidth()
              .weight(1F)
              .onSizeChanged { if (!speedExpanded) collapsedCoverHeightPx = it.height }
              .padding(start = 16.dp, end = 16.dp, top = 8.dp),
          )
        } else {
          Spacer(Modifier.fillMaxWidth().weight(1F))
        }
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
      viewState.chapterName?.let { chapterName ->
        Spacer(modifier = Modifier.size(16.dp))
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
      Spacer(modifier = Modifier.size(24.dp))
      clipSheet()
    }
  }
}
