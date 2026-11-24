package voice.features.bookOverview.views

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertDoesNotExist
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.features.bookOverview.BookOverviewPreviewParameterProvider
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class ListBookRowSwipeTest {

  @get:Rule
  val rule = createComposeRule()

  private fun bookName(): String {
    return BookOverviewPreviewParameterProvider().book().name
  }

  @Test
  fun unstarredRowShowsNoStar() {
    rule.setContent {
      ListBookRow(
        book = BookOverviewPreviewParameterProvider().book(),
        onBookClick = {},
        onBookLongClick = {},
        onSwipeToStar = {},
      )
    }

    rule.onNodeWithContentDescription("Starred").assertDoesNotExist()
  }

  @Test
  fun starredRowShowsStar() {
    rule.setContent {
      ListBookRow(
        book = BookOverviewPreviewParameterProvider().book().copy(starred = true),
        onBookClick = {},
        onBookLongClick = {},
        onSwipeToStar = {},
      )
    }

    rule.onNodeWithContentDescription("Starred").assertIsDisplayed()
  }

  @Test
  fun leftSwipeTogglesStar() {
    var toggles = 0
    rule.setContent {
      ListBookRow(
        book = BookOverviewPreviewParameterProvider().book(),
        onBookClick = {},
        onBookLongClick = {},
        onSwipeToStar = { toggles++ },
      )
    }

    rule.onNodeWithText(bookName()).performTouchInput { swipeLeft() }
    rule.waitForIdle()

    assertEquals(expected = 1, actual = toggles)
  }

  @Test
  fun shortDragSpringsBackWithoutToggling() {
    var toggles = 0
    rule.setContent {
      ListBookRow(
        book = BookOverviewPreviewParameterProvider().book(),
        onBookClick = {},
        onBookLongClick = {},
        onSwipeToStar = { toggles++ },
      )
    }

    rule.onNodeWithText(bookName()).performTouchInput {
      down(centerRight)
      moveBy(Offset(-width / 10f, 0f))
      up()
    }
    rule.waitForIdle()

    assertEquals(expected = 0, actual = toggles)
  }
}
