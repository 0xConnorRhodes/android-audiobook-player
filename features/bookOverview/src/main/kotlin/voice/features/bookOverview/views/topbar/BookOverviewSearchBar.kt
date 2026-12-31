package voice.features.bookOverview.views.topbar

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBar
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import voice.core.data.BookId
import voice.core.strings.R
import voice.core.sync.OnDeckBook
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.onDeck.OnDeckSearchContent
import voice.features.bookOverview.onDeck.OnDeckViewState
import voice.features.bookOverview.search.BookSearchContent
import voice.features.bookOverview.search.BookSearchViewState
import voice.features.bookOverview.views.BookFolderIcon
import voice.features.bookOverview.views.SettingsIcon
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
  onDeckCancelClick: (OnDeckBook) -> Unit = {},
  onDeckToggleNext: (OnDeckBook) -> Unit = {},
) {
  if (!searchActive) {
    BookOverviewSearchBarCollapsed(
      horizontalPadding = horizontalPadding,
      showFolderPickerIcon = showFolderPickerIcon,
      onActiveChange = onActiveChange,
      onBookFolderClick = onBookFolderClick,
      onSettingsClick = onSettingsClick,
    )
  } else {
    // The M3 input field must not stay composed while the search is
    // collapsed: it expands on any focus gain and clears its own focus after
    // a delay when collapsing, and on API 24 the view layer bounces that
    // focus straight back, whose expand callback re-opens the search the
    // user just closed. Mounting it only while expanded removes the delayed
    // clear (and with it the focus echo) entirely.
    BookOverviewSearchBarExpanded(
      onQueryChange = onQueryChange,
      onActiveChange = onActiveChange,
      onBookFolderClick = onBookFolderClick,
      onSettingsClick = onSettingsClick,
      onSearchBookClick = onSearchBookClick,
      searchViewState = searchViewState,
      libraryPage = libraryPage,
      onDeckViewState = onDeckViewState,
      onDeckCoverUrl = onDeckCoverUrl,
      onDeckApiKey = onDeckApiKey,
      onDeckDownloadClick = onDeckDownloadClick,
      onDeckCancelClick = onDeckCancelClick,
      onDeckToggleNext = onDeckToggleNext,
    )
  }
}

@Composable
private fun ColumnScope.BookOverviewSearchBarCollapsed(
  horizontalPadding: Dp,
  showFolderPickerIcon: Boolean,
  onActiveChange: (Boolean) -> Unit,
  onBookFolderClick: () -> Unit,
  onSettingsClick: () -> Unit,
) {
  val hint = stringResource(R.string.library_search_hint)
  Surface(
    shape = SearchBarDefaults.inputFieldShape,
    color = SearchBarDefaults.colors().containerColor,
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = horizontalPadding)
      .windowInsetsPadding(SearchBarDefaults.windowInsets)
      .semantics { contentDescription = hint }
      .clickable { onActiveChange(true) },
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.height(56.dp),
    ) {
      Icon(
        imageVector = VoiceIcons.Search,
        contentDescription = null,
        modifier = Modifier.padding(start = 16.dp),
      )
      Text(
        text = hint,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
          .weight(1f)
          .padding(start = 12.dp),
      )
      if (showFolderPickerIcon) {
        BookFolderIcon(
          withHint = false,
          onClick = onBookFolderClick,
        )
      }
      SettingsIcon(onSettingsClick)
    }
  }
}

@Composable
private fun ColumnScope.BookOverviewSearchBarExpanded(
  onQueryChange: (String) -> Unit,
  onActiveChange: (Boolean) -> Unit,
  onBookFolderClick: () -> Unit,
  onSettingsClick: () -> Unit,
  onSearchBookClick: (BookId) -> Unit,
  searchViewState: BookSearchViewState,
  libraryPage: LibraryPage,
  onDeckViewState: OnDeckViewState,
  onDeckCoverUrl: (OnDeckBook) -> String?,
  onDeckApiKey: String,
  onDeckDownloadClick: (OnDeckBook) -> Unit,
  onDeckCancelClick: (OnDeckBook) -> Unit,
  onDeckToggleNext: (OnDeckBook) -> Unit,
) {
  val focusRequester = remember { FocusRequester() }
  // Focus the field so the keyboard comes up, as the expanded bar did.
  LaunchedEffect(Unit) {
    focusRequester.requestFocus()
  }
  SearchBar(
    inputField = {
      SearchBarDefaults.InputField(
        modifier = Modifier.focusRequester(focusRequester),
        query = searchViewState.query,
        onQueryChange = onQueryChange,
        onSearch = onQueryChange,
        expanded = true,
        onExpandedChange = onActiveChange,
        leadingIcon = {
          TopBarLeadingIcon(
            searchActive = true,
            onActiveChange = onActiveChange,
          )
        },
        trailingIcon = {
          TopBarTrailingIcon(
            searchActive = true,
            showAddBookHint = false,
            showFolderPickerIcon = false,
            onBookFolderClick = onBookFolderClick,
            onSettingsClick = onSettingsClick,
          )
        },
      )
    },
    expanded = true,
    onExpandedChange = onActiveChange,
    modifier = Modifier.fillMaxWidth(),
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
