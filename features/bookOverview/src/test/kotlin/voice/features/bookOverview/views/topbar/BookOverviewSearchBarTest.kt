package voice.features.bookOverview.views.topbar

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import voice.core.strings.R
import voice.core.ui.VoiceTheme
import voice.features.bookOverview.search.BookSearchViewState
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class BookOverviewSearchBarTest {

  @get:Rule
  val rule = createComposeRule()

  private val context = ApplicationProvider.getApplicationContext<android.content.Context>()

  private var active by mutableStateOf(false)

  private val viewState = BookSearchViewState.EmptySearch(
    suggestedAuthors = listOf("M. D. Cooper"),
    recentQueries = listOf(),
    query = "",
  )

  @Test
  fun `tapping the collapsed bar opens search`() {
    active = false
    rule.setContent {
      VoiceTheme {
        Column {
          BookOverviewSearchBar(
            horizontalPadding = 0.dp,
            onQueryChange = {},
            onActiveChange = { active = it },
            onBookFolderClick = {},
            onSettingsClick = {},
            onSearchBookClick = {},
            searchActive = active,
            showAddBookHint = false,
            showFolderPickerIcon = false,
            searchViewState = viewState,
          )
        }
      }
    }
    // The collapsed bar shows no placeholder text, only the search icon.
    rule.onNodeWithText(context.getString(R.string.library_search_hint)).assertDoesNotExist()
    rule
      .onNodeWithContentDescription(context.getString(R.string.library_search_hint))
      .performClick()
    rule.waitForIdle()
    assertTrue(active)
    rule
      .onNodeWithContentDescription(context.getString(R.string.common_action_close))
      .assertIsDisplayed()
  }

  @Test
  fun `back arrow closes search and the collapsed bar returns`() {
    active = true
    rule.setContent {
      VoiceTheme {
        Column {
          BookOverviewSearchBar(
            horizontalPadding = 0.dp,
            onQueryChange = {},
            onActiveChange = { active = it },
            onBookFolderClick = {},
            onSettingsClick = {},
            onSearchBookClick = {},
            searchActive = active,
            showAddBookHint = false,
            showFolderPickerIcon = false,
            searchViewState = viewState,
          )
        }
      }
    }
    rule.onNodeWithContentDescription(context.getString(R.string.common_action_close)).performClick()
    rule.waitForIdle()
    assertFalse(active)
    // The collapsed bar is back and the expanded input field is gone: with
    // the M3 field mounted while collapsed, its delayed focus clear bounced
    // focus back on API 24 and re-expanded the search (the on-deck trap).
    rule
      .onNodeWithContentDescription(context.getString(R.string.library_search_hint))
      .assertIsDisplayed()
    rule.onNodeWithText(context.getString(R.string.library_search_hint)).assertDoesNotExist()
    rule
      .onNodeWithContentDescription(context.getString(R.string.common_action_close))
      .assertDoesNotExist()
  }

  @Test
  fun `collapsed bar tap target closes over the folder and settings icons`() {
    active = false
    var settingsClicked = false
    rule.setContent {
      VoiceTheme {
        Column {
          BookOverviewSearchBar(
            horizontalPadding = 0.dp,
            onQueryChange = {},
            onActiveChange = { active = it },
            onBookFolderClick = {},
            onSettingsClick = { settingsClicked = true },
            onSearchBookClick = {},
            searchActive = active,
            showAddBookHint = false,
            showFolderPickerIcon = false,
            searchViewState = viewState,
          )
        }
      }
    }
    rule.onNodeWithContentDescription(context.getString(R.string.settings_action_open)).performClick()
    rule.waitForIdle()
    assertTrue(settingsClicked)
    assertFalse(active)
  }
}
