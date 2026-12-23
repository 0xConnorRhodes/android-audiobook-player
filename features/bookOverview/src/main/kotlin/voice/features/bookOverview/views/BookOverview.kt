package voice.features.bookOverview.views

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue.Expanded
import androidx.compose.material3.SheetValue.Hidden
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewParameterProvider
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import kotlinx.coroutines.launch
import voice.core.common.rootGraphAs
import voice.core.data.BookId
import voice.core.ui.PlayButton
import voice.core.ui.VoiceTheme
import voice.core.ui.icons.VoiceIcons
import voice.core.ui.playButtonSharedBoundsModifier
import voice.features.bookOverview.bottomSheet.BottomSheetContent
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.deleteBook.DeleteBookDialog
import voice.features.bookOverview.di.BookOverviewGraph
import voice.features.bookOverview.editAuthor.EditBookAuthorDialog
import voice.features.bookOverview.editTitle.EditBookTitleDialog
import voice.core.sync.OnDeckBook
import voice.features.bookOverview.onDeck.OnDeckPane
import voice.features.bookOverview.onDeck.OnDeckViewState
import voice.features.bookOverview.overview.BookOverviewCategory
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.features.bookOverview.overview.BookOverviewLayoutMode
import voice.features.bookOverview.overview.BookOverviewViewState
import voice.features.bookOverview.returnToOnDeck.ReturnToOnDeckDialog
import voice.features.bookOverview.search.BookSearchViewState
import voice.features.bookOverview.views.topbar.BookOverviewTopBar
import voice.navigation.Destination
import voice.navigation.LibraryPage
import voice.navigation.LibraryPageGraph
import voice.navigation.NavEntryProvider
import kotlin.uuid.Uuid
import voice.core.strings.R as StringsR

@ContributesTo(AppScope::class)
interface BookOverviewProvider {

  @Provides
  @IntoSet
  fun bookOverviewNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.BookOverview> { key ->
    NavEntry(key) {
      BookOverviewScreen()
    }
  }
}

@Composable
fun BookOverviewScreen(modifier: Modifier = Modifier) {
  val bookGraph = retain<BookOverviewGraph> {
    rootGraphAs<BookOverviewGraph.Factory.Provider>()
      .bookOverviewGraphProviderFactory.create()
  }
  val bookOverviewViewModel = bookGraph.bookOverviewViewModel
  val editBookTitleViewModel = bookGraph.editBookTitleViewModel
  val editBookAuthorViewModel = bookGraph.editBookAuthorViewModel
  val bottomSheetViewModel = bookGraph.bottomSheetViewModel
  val deleteBookViewModel = bookGraph.deleteBookViewModel
  val returnToOnDeckViewModel = bookGraph.returnToOnDeckViewModel
  val fileCoverViewModel = bookGraph.fileCoverViewModel
  val onDeckViewModel = bookGraph.onDeckViewModel
  val libraryPageController = remember {
    rootGraphAs<LibraryPageGraph>().libraryPageController
  }
  val libraryPage by libraryPageController.page.collectAsState()
  val onDeckViewState by onDeckViewModel.state
  val snackbarHostState = remember { SnackbarHostState() }
  val onDeckMessage = onDeckViewState.message
  LaunchedEffect(onDeckMessage) {
    if (onDeckMessage != null) {
      snackbarHostState.showSnackbar(onDeckMessage)
      onDeckViewModel.consumeMessage()
    }
  }

  LaunchedEffect(Unit) {
    bookOverviewViewModel.attach()
    // The catalog prefetch only runs on a true process start; a warm-process
    // relaunch (swipe-away doesn't kill on OnePlus) would keep showing the
    // previous snapshot. Re-fetch whenever the library screen is entered.
    onDeckViewModel.refresh()
  }
  val viewState = bookOverviewViewModel.state()

  val scope = rememberCoroutineScope()

  val getContentLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.GetContent(),
    onResult = { uri ->
      if (uri != null) {
        fileCoverViewModel.onImagePicked(uri)
      }
    },
  )

  var showBottomSheet by remember { mutableStateOf(false) }
  BookOverview(
    viewState = viewState,
    onSettingsClick = bookOverviewViewModel::onSettingsClick,
    onBookClick = bookOverviewViewModel::onBookClick,
    onBookLongClick = { bookId ->
      bottomSheetViewModel.bookSelected(bookId)
      showBottomSheet = true
    },
    onBookFolderClick = bookOverviewViewModel::onBookFolderClick,
    onFolderPickerMovedDialogDismiss = bookOverviewViewModel::onFolderPickerMovedDialogDismiss,
    onPlayButtonClick = bookOverviewViewModel::playPause,
    onSearchActiveChange = bookOverviewViewModel::onSearchActiveChange,
    onSearchQueryChange = bookOverviewViewModel::onSearchQueryChange,
    onSearchBookClick = bookOverviewViewModel::onSearchBookClick,
    onPermissionBugCardClick = bookOverviewViewModel::onPermissionBugCardClick,
    onAddBooksCardClick = { libraryPageController.setPage(LibraryPage.OnDeck) },
    onBookStarToggle = bookOverviewViewModel::onBookStarToggle,
    libraryPage = libraryPage,
    onLibraryPageSelected = libraryPageController::setPage,
    snackbarHostState = snackbarHostState,
    onDeckViewState = onDeckViewState,
    onDeckCoverUrl = onDeckViewModel::coverUrl,
    onDeckApiKey = onDeckViewModel.apiKey(),
    onDeckDownloadClick = onDeckViewModel::download,
    onDeckDeleteLocalClick = onDeckViewModel::deleteLocal,
    onDeckCancelClick = onDeckViewModel::cancel,
    onDeckToggleNext = onDeckViewModel::toggleNext,
    onDeckContent = {
      OnDeckPane(
        viewState = onDeckViewState,
        coverUrl = onDeckViewModel::coverUrl,
        apiKey = onDeckViewModel.apiKey(),
        onRefreshClick = onDeckViewModel::refresh,
        onDownloadClick = onDeckViewModel::download,
        onDeleteLocalClick = onDeckViewModel::deleteLocal,
        onCancelClick = onDeckViewModel::cancel,
        onNextFilterToggle = onDeckViewModel::toggleNextFilter,
        onToggleNext = onDeckViewModel::toggleNext,
      )
    },
    onMiniPlayerClick = bookOverviewViewModel::onMiniPlayerClick,
  )
  val deleteBookViewState = deleteBookViewModel.state.value
  if (deleteBookViewState != null) {
    DeleteBookDialog(
      viewState = deleteBookViewState,
      onDismiss = deleteBookViewModel::onDismiss,
      onConfirmDeletion = deleteBookViewModel::onConfirmDeletion,
      onDeleteCheckBoxCheck = deleteBookViewModel::onDeleteCheckBoxCheck,
    )
  }
  val returnToOnDeckViewState = returnToOnDeckViewModel.state.value
  if (returnToOnDeckViewState != null) {
    ReturnToOnDeckDialog(
      viewState = returnToOnDeckViewState,
      onDismiss = returnToOnDeckViewModel::onDismiss,
      onConfirm = returnToOnDeckViewModel::onConfirm,
    )
  }
  val editBookTitleState = editBookTitleViewModel.state.value
  if (editBookTitleState != null) {
    EditBookTitleDialog(
      onDismissEditTitleClick = editBookTitleViewModel::onDismissEditTitle,
      onConfirmEditTitle = editBookTitleViewModel::onConfirmEditTitle,
      viewState = editBookTitleState,
      onUpdateEditTitle = editBookTitleViewModel::onUpdateEditTitle,
    )
  }
  val editBookAuthorState = editBookAuthorViewModel.state.value
  if (editBookAuthorState != null) {
    EditBookAuthorDialog(
      onDismissEditAuthorClick = editBookAuthorViewModel::onDismissEditAuthor,
      onConfirmEditAuthor = editBookAuthorViewModel::onConfirmEditAuthor,
      viewState = editBookAuthorState,
      onUpdateEditAuthor = editBookAuthorViewModel::onUpdateEditAuthor,
    )
  }
  val editBookAuthorMessage = editBookAuthorViewModel.message.value
  val context = LocalContext.current
  LaunchedEffect(editBookAuthorMessage) {
    val message = editBookAuthorMessage ?: return@LaunchedEffect
    val text = if (message.failedFiles == 0) {
      context.getString(StringsR.string.book_edit_author_updated)
    } else {
      context.getString(StringsR.string.book_edit_author_partial, message.failedFiles)
    }
    snackbarHostState.showSnackbar(text)
    editBookAuthorViewModel.consumeMessage()
  }

  if (showBottomSheet) {
    val sheetState = rememberBottomSheetState(
      initialValue = Hidden,
      enabledValues = setOf(Hidden, Expanded),
    )
    ModalBottomSheet(
      modifier = modifier,
      sheetState = sheetState,
      content = {
        BottomSheetContent(
          state = bottomSheetViewModel.state.value,
          onItemClick = { item ->
            if (item == BottomSheetItem.FileCover) {
              getContentLauncher.launch("image/*")
            }
            scope.launch {
              sheetState.hide()
              bottomSheetViewModel.onItemClick(item)
              showBottomSheet = false
            }
          },
        )
      },
      onDismissRequest = {
        showBottomSheet = false
      },
    )
  }
}

@Composable
internal fun BookOverview(
  viewState: BookOverviewViewState,
  onSettingsClick: () -> Unit,
  onBookClick: (BookId) -> Unit,
  onBookLongClick: (BookId) -> Unit,
  onBookFolderClick: () -> Unit,
  onFolderPickerMovedDialogDismiss: () -> Unit,
  onPlayButtonClick: () -> Unit,
  onSearchActiveChange: (Boolean) -> Unit,
  onSearchQueryChange: (String) -> Unit,
  onSearchBookClick: (BookId) -> Unit,
  onPermissionBugCardClick: () -> Unit,
  onAddBooksCardClick: () -> Unit = {},
  onBookStarToggle: (BookId) -> Unit = {},
  libraryPage: LibraryPage = LibraryPage.OnPhone,
  onLibraryPageSelected: (LibraryPage) -> Unit = {},
  snackbarHostState: SnackbarHostState = SnackbarHostState(),
  onDeckViewState: OnDeckViewState = OnDeckViewState(loading = false),
  onDeckCoverUrl: (OnDeckBook) -> String? = { null },
  onDeckApiKey: String = "",
  onDeckDownloadClick: (OnDeckBook) -> Unit = {},
  onDeckDeleteLocalClick: (OnDeckBook) -> Unit = {},
  onDeckCancelClick: (OnDeckBook) -> Unit = {},
  onDeckToggleNext: (OnDeckBook) -> Unit = {},
  onDeckContent: @Composable () -> Unit = {},
  onMiniPlayerClick: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  val pagerState = rememberPagerState(
    initialPage = libraryPage.ordinal,
    pageCount = { 2 },
  )
  val scope = rememberCoroutineScope()
  LaunchedEffect(libraryPage) {
    if (pagerState.currentPage != libraryPage.ordinal) {
      pagerState.animateScrollToPage(libraryPage.ordinal)
    }
  }
  LaunchedEffect(pagerState.currentPage) {
    val page = LibraryPage.entries[pagerState.currentPage]
    if (page != libraryPage) {
      onLibraryPageSelected(page)
    }
  }
  Scaffold(
    modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    topBar = {
      BookOverviewTopBar(
        viewState = viewState,
        libraryPage = libraryPage,
        onBookFolderClick = onBookFolderClick,
        onSettingsClick = onSettingsClick,
        onActiveChange = onSearchActiveChange,
        onQueryChange = onSearchQueryChange,
        onSearchBookClick = onSearchBookClick,
        onDeckViewState = onDeckViewState,
        onDeckCoverUrl = onDeckCoverUrl,
        onDeckApiKey = onDeckApiKey,
        onDeckDownloadClick = onDeckDownloadClick,
        onDeckDeleteLocalClick = onDeckDeleteLocalClick,
        onDeckCancelClick = onDeckCancelClick,
        onDeckToggleNext = onDeckToggleNext,
      )
    },
    floatingActionButton = {
      // The mini player owns playback controls while it is docked — the FAB
      // would be a second play/pause control on the same screen.
      if (pagerState.currentPage == 0 && viewState.playButtonState != null && viewState.miniPlayer == null) {
        PlayButton(
          modifier = if (viewState.searchActive) Modifier.navigationBarsPadding() else Modifier,
          playing = viewState.playButtonState == BookOverviewViewState.PlayButtonState.Playing,
          fabSize = 56.dp,
          iconSize = 24.dp,
          onPlayClick = onPlayButtonClick,
          sharedElementModifier = Modifier.playButtonSharedBoundsModifier(),
        )
      }
    },
    bottomBar = {
      if (!viewState.searchActive) {
        Column {
          viewState.miniPlayer?.let { mini ->
            MiniPlayerBar(
              state = mini,
              onOpenPlayer = onMiniPlayerClick,
              onPlayPauseClick = onPlayButtonClick,
            )
          }
          NavigationBar {
            NavigationBarItem(
              selected = pagerState.currentPage == 0,
              onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
              icon = {
                Icon(
                  imageVector = VoiceIcons.ViewList,
                  contentDescription = null,
                )
              },
              label = { Text(stringResource(StringsR.string.library_tab_on_phone)) },
            )
            NavigationBarItem(
              selected = pagerState.currentPage == 1,
              onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
              icon = {
                Icon(
                  imageVector = VoiceIcons.LibraryBooks,
                  contentDescription = null,
                )
              },
              label = { Text(stringResource(StringsR.string.library_tab_on_deck)) },
            )
          }
        }
      }
    },
    contentWindowInsets = WindowInsets(0, 0, 0, 0),
  ) { contentPadding ->
    HorizontalPager(
      state = pagerState,
      modifier = Modifier
        .padding(contentPadding)
        .consumeWindowInsets(contentPadding)
        .fillMaxSize(),
      beyondViewportPageCount = 1,
      userScrollEnabled = !viewState.searchActive,
    ) { page ->
      when (page) {
        0 -> {
          Box(Modifier.fillMaxSize()) {
            when (viewState.layoutMode) {
              BookOverviewLayoutMode.List -> {
                ListBooks(
                  books = viewState.books,
                  onBookClick = onBookClick,
                  onBookLongClick = onBookLongClick,
                  onBookStarToggle = onBookStarToggle,
                  showPermissionBugCard = viewState.showStoragePermissionBugCard,
                  onPermissionBugCardClick = onPermissionBugCardClick,
                  showAddBooksCard = viewState.showAddBookHint,
                  onAddBooksCardClick = onAddBooksCardClick,
                )
              }
              BookOverviewLayoutMode.Grid -> {
                GridBooks(
                  books = viewState.books,
                  onBookClick = onBookClick,
                  onBookLongClick = onBookLongClick,
                  showPermissionBugCard = viewState.showStoragePermissionBugCard,
                  onPermissionBugCardClick = onPermissionBugCardClick,
                  showAddBooksCard = viewState.showAddBookHint,
                  onAddBooksCardClick = onAddBooksCardClick,
                )
              }
            }
          }
        }
        else -> onDeckContent()
      }
    }
  }
  Dialog(
    dialog = viewState.dialog,
    onFolderPickerMovedDialogDismiss = onFolderPickerMovedDialogDismiss,
  )
}

@Composable
private fun Dialog(
  dialog: BookOverviewViewState.Dialog?,
  onFolderPickerMovedDialogDismiss: () -> Unit,
) {
  when (dialog) {
    BookOverviewViewState.Dialog.FolderPickerMovedToSettings -> {
      AlertDialog(
        onDismissRequest = onFolderPickerMovedDialogDismiss,
        icon = {
          Row {
            Icon(imageVector = VoiceIcons.ArrowForward, contentDescription = null)
            Icon(imageVector = VoiceIcons.Settings, contentDescription = null)
            Icon(imageVector = VoiceIcons.ArrowBack, contentDescription = null)
          }
        },
        title = {
          Text(stringResource(StringsR.string.library_folders_moved_dialog_title))
        },
        text = {
          Text(stringResource(StringsR.string.library_folders_moved_dialog_message))
        },
        confirmButton = {
          TextButton(onClick = onFolderPickerMovedDialogDismiss) {
            Text(stringResource(StringsR.string.common_dialog_ok))
          }
        },
      )
    }
    null -> Unit
  }
}

@Suppress("ktlint:compose:preview-public-check")
@Preview
@Composable
fun BookOverviewPreview(
  @PreviewParameter(BookOverviewPreviewParameterProvider::class)
  viewState: BookOverviewViewState,
) {
  VoiceTheme {
    BookOverview(
      viewState = viewState,
      onSettingsClick = {},
      onBookClick = {},
      onBookLongClick = {},
      onBookFolderClick = {},
      onFolderPickerMovedDialogDismiss = {},
      onPlayButtonClick = {},
      onSearchActiveChange = {},
      onSearchQueryChange = {},
      onSearchBookClick = {},
      onPermissionBugCardClick = {},
    )
  }
}

internal class BookOverviewPreviewParameterProvider : PreviewParameterProvider<BookOverviewViewState> {

  fun book(): BookOverviewItemViewState {
    return BookOverviewItemViewState(
      name = "Book",
      author = "Author",
      cover = null,
      progress = 0.8F,
      id = BookId(Uuid.random().toString()),
      remainingTime = "01:04",
    )
  }

  override val values = sequenceOf(
    BookOverviewViewState(
      books = mapOf(
        BookOverviewCategory.CURRENT to buildMap {
          repeat(10) {
            put(
              BookId(Uuid.random().toString()),
              mutableStateOf(book()),
            )
          }
        },
        BookOverviewCategory.FINISHED to buildMap {
          repeat(2) {
            put(
              BookId(Uuid.random().toString()),
              mutableStateOf(book()),
            )
          }
        },
      ),
      layoutMode = BookOverviewLayoutMode.List,
      playButtonState = BookOverviewViewState.PlayButtonState.Paused,
      showAddBookHint = false,
      showSearchIcon = true,
      isLoading = true,
      searchActive = true,
      searchViewState = BookSearchViewState.EmptySearch(
        suggestedAuthors = emptyList(),
        recentQueries = emptyList(),
        query = "",
      ),
      showStoragePermissionBugCard = false,
      showFolderPickerIcon = true,
      dialog = null,
    ),
  )
}
