package voice.features.bookOverview.views

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.features.bookOverview.overview.BookOverviewViewState
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class MiniPlayerBarTest {

  @get:Rule
  val rule = createComposeRule()

  private val state = BookOverviewViewState.MiniPlayer(
    bookId = BookId("id"),
    title = "Title",
    chapter = "Chapter 1",
    coverUrl = null,
    progress = 0.25f,
    isPlaying = true,
  )

  @Test
  fun swipeUpExpands() {
    var expanded = false
    rule.setContent {
      MiniPlayerBar(state, onOpenPlayer = { expanded = true }, onPlayPauseClick = {})
    }

    rule.onNodeWithTag("mini_player").performTouchInput { swipeUp() }

    rule.waitForIdle()
    assertTrue(expanded)
  }

  @Test
  fun tapExpands() {
    var expanded = false
    rule.setContent {
      MiniPlayerBar(state, onOpenPlayer = { expanded = true }, onPlayPauseClick = {})
    }

    rule.onNodeWithTag("mini_player").performClick()

    rule.waitForIdle()
    assertTrue(expanded)
  }

  @Test
  fun swipeDownDoesNotExpand() {
    var expanded = false
    rule.setContent {
      MiniPlayerBar(state, onOpenPlayer = { expanded = true }, onPlayPauseClick = {})
    }

    rule.onNodeWithTag("mini_player").performTouchInput { swipeDown() }

    rule.waitForIdle()
    assertFalse(expanded)
  }

  @Test
  fun playPauseTapDoesNotExpand() {
    var expanded = false
    var playPauseToggles = 0
    rule.setContent {
      MiniPlayerBar(state, onOpenPlayer = { expanded = true }, onPlayPauseClick = { playPauseToggles++ })
    }

    rule.onNodeWithContentDescription("Pause").performClick()

    rule.waitForIdle()
    assertFalse(expanded)
    assertEquals(1, playPauseToggles)
  }

  @Test
  fun swipeStartingOnPlayPauseButtonExpands() {
    var expanded = false
    var playPauseToggles = 0
    rule.setContent {
      MiniPlayerBar(state, onOpenPlayer = { expanded = true }, onPlayPauseClick = { playPauseToggles++ })
    }

    // Swipe starting on the button, with travel beyond the node (a Robolectric
    // density-1 swipeUp on a 48dp node is too short for the 40dp threshold).
    rule.onNodeWithContentDescription("Pause").performTouchInput {
      down(centerBottom)
      moveBy(Offset(0f, -height * 3f))
      up()
    }

    rule.waitForIdle()
    assertTrue(expanded)
    assertEquals(0, playPauseToggles)
  }
}
