package voice.features.playbackScreen.view

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import voice.core.data.BookId
import voice.core.ui.VoiceTheme
import voice.features.playbackScreen.BookPlayViewState
import voice.features.sleepTimer.SleepTimerViewState
import voice.navigation.GestureDismiss
import kotlin.time.Duration.Companion.minutes

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class BookPlayViewSwipeDismissTest {

  @get:Rule
  val rule = createComposeRule()

  @Before
  fun resetGestureDismiss() {
    GestureDismiss.active = false
  }

  private fun setContent(onCloseClick: () -> Unit) {
    rule.setContent {
      VoiceTheme {
        BookPlayView(
          viewState = BookPlayViewState(
            chapterName = "Chapter 1",
            showPreviousNextButtons = true,
            title = "Test Book",
            sleepTimerState = SleepTimerViewState.Disabled,
            playedTime = 1.minutes,
            duration = 10.minutes,
            bookPosition = 1.minutes,
            bookDuration = 10.minutes,
            playing = false,
            cover = null,
            skipSilence = false,
            playbackSpeed = 1f,
          ),
          bookId = BookId("test"),
          useLandscapeLayout = false,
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
          onCloseClick = onCloseClick,
          onCurrentChapterClick = {},
        )
      }
    }
  }

  @Test
  fun swipePastThresholdDismissesViaGesture() {
    var closed = false
    setContent(onCloseClick = { closed = true })
    rule.waitForIdle()
    rule.onRoot().performTouchInput {
      down(center)
      repeat(8) { moveBy(Offset(0f, 60f), delayMillis = 16) }
      up()
    }
    rule.waitForIdle()
    rule.runOnIdle {
      assertTrue("swipe past threshold must call onCloseClick", closed)
      assertTrue(
        "gesture dismissal must flag GestureDismiss so the pop transition snaps",
        GestureDismiss.active,
      )
    }
  }

  @Test
  fun shortSlowDragSpringsBackWithoutClosing() {
    var closed = false
    setContent(onCloseClick = { closed = true })
    rule.waitForIdle()
    rule.onRoot().performTouchInput {
      down(center)
      moveBy(Offset(0f, 20f), delayMillis = 100)
      moveBy(Offset(0f, 20f), delayMillis = 100)
      up()
    }
    rule.waitForIdle()
    rule.runOnIdle {
      assertFalse("short slow drag must not dismiss", closed)
      assertFalse("spring-back must not flag GestureDismiss", GestureDismiss.active)
    }
  }

  @Test
  fun upwardDragDoesNotDismiss() {
    var closed = false
    setContent(onCloseClick = { closed = true })
    rule.waitForIdle()
    rule.onRoot().performTouchInput {
      down(center)
      repeat(6) { moveBy(Offset(0f, -60f), delayMillis = 16) }
      up()
    }
    rule.waitForIdle()
    rule.runOnIdle {
      assertFalse("upward drag must not dismiss", closed)
    }
  }
}
