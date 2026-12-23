package voice.features.bookOverview.views.topbar

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import voice.core.data.BookId
import voice.core.sync.OnDeckBook
import voice.features.bookOverview.onDeck.OnDeckSearchContent
import voice.features.bookOverview.onDeck.OnDeckViewState
import voice.features.bookOverview.search.BookSearchContent
import voice.features.bookOverview.search.BookSearchViewState
import voice.navigation.LibraryPage

@Composable
internal fun ColumnScope.BookOverviewSearchBar(
  horizontalPadding: Dp,
  onQueryChange: (String) -> Unit,
  onActiveChange: (Boolean) -> Unit,
  onBookFolderClick: () -> Unit,
  onSettingsClick: () -> Unit,
  onSearchBookClick: (BookId) -> Unit,
  searchActive: Boolean,
  showAddBookHint: Boolean,
  showFolderPickerIcon: Boolean,
  searchViewState: BookSearchViewState,
  libraryPage: LibraryPage = LibraryPage.OnPhone,
  onDeckViewState: OnDeckViewState = OnDeckViewState(loading = false),
  onDeckCoverUrl: (OnDeckBook) -> String? = { null },
  onDeckApiKey: String = "",
  onDeckDownloadClick: (OnDeckBook) -> Unit = {},
  onDeckDeleteLocalClick: (OnDeckBook) -> Unit = {},
  onDeckCancelClick: (OnDeckBook) -> Unit = {},
  onDeckToggleNext: (OnDeckBook) -> Unit = {},
) {
  SearchBar(
    inputField = {
      SearchBarDefaults.InputField(
        query = if (searchActive) {
          searchViewState.query
        } else {
          ""
        },
        onQueryChange = onQueryChange,
        onSearch = onQueryChange,
        expanded = searchActive,
        onExpandedChange = onActiveChange,
        leadingIcon = {
          TopBarLeadingIcon(
            searchActive = searchActive,
            onActiveChange = onActiveChange,
          )
        },
        trailingIcon = {
          TopBarTrailingIcon(
            searchActive = searchActive,
            showAddBookHint = showAddBookHint,
            showFolderPickerIcon = showFolderPickerIcon,
            onBookFolderClick = onBookFolderClick,
            onSettingsClick = onSettingsClick,
          )
        },
      )
    },
    expanded = searchActive,
    onExpandedChange = onActiveChange,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = horizontalPadding),
    content = {
      if (libraryPage == LibraryPage.OnDeck) {
        OnDeckSearchContent(
          query = searchViewState.query,
          books = onDeckViewState.books,
          coverUrl = onDeckCoverUrl,
          apiKey = onDeckApiKey,
          downloads = onDeckViewState.downloads,
          downloadedFolders = onDeckViewState.downloadedFolders,
          onQueryChange = onQueryChange,
          onDownloadClick = onDeckDownloadClick,
          onDeleteLocalClick = onDeckDeleteLocalClick,
          onCancelClick = onDeckCancelClick,
          onToggleNext = onDeckToggleNext,
        )
      } else {
        BookSearchContent(
          viewState = searchViewState,
          contentPadding = PaddingValues(),
          onQueryChange = onQueryChange,
          onBookClick = onSearchBookClick,
        )
      }
    },
  )
}
