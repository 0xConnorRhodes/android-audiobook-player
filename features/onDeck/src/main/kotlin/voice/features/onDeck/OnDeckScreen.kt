package voice.features.onDeck

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MediumTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.sync.OnDeckBook
import voice.core.ui.icons.VoiceIcons
import voice.navigation.Destination
import voice.navigation.NavEntryProvider
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@ContributesTo(AppScope::class)
interface OnDeckGraph {
  val onDeckViewModel: OnDeckViewModel
}

@ContributesTo(AppScope::class)
interface OnDeckProvider {

  @Provides
  @IntoSet
  fun onDeckNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.OnDeck> { key ->
    NavEntry(key) {
      OnDeckScreen()
    }
  }
}

@Composable
fun OnDeckScreen() {
  val viewModel: OnDeckViewModel = retain<OnDeckViewModel> {
    rootGraphAs<OnDeckGraph>().onDeckViewModel
  }
  val viewState by viewModel.state
  val snackbarHostState = remember { SnackbarHostState() }
  val message = viewState.message
  LaunchedEffect(message) {
    if (message != null) {
      snackbarHostState.showSnackbar(message)
      viewModel.consumeMessage()
    }
  }
  OnDeckContent(
    viewState = viewState,
    coverUrl = viewModel::coverUrl,
    apiKey = viewModel.apiKey(),
    snackbarHostState = snackbarHostState,
    onCloseClick = viewModel::onCloseClick,
    onRefreshClick = viewModel::refresh,
    onSyncClick = viewModel::syncToPhone,
  )
}

@Composable
private fun OnDeckContent(
  viewState: OnDeckViewState,
  coverUrl: (OnDeckBook) -> String?,
  apiKey: String,
  snackbarHostState: SnackbarHostState,
  onCloseClick: () -> Unit,
  onRefreshClick: () -> Unit,
  onSyncClick: (OnDeckBook) -> Unit,
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    topBar = {
      MediumTopAppBar(
        scrollBehavior = scrollBehavior,
        title = {
          Text(text = stringResource(StringsR.string.on_deck_title))
        },
        navigationIcon = {
          IconButton(onClick = onCloseClick) {
            Icon(
              imageVector = VoiceIcons.ArrowBack,
              contentDescription = stringResource(StringsR.string.common_action_close),
            )
          }
        },
      )
    },
  ) { contentPadding ->
    when {
      viewState.loading && viewState.books.isEmpty() -> {
        Box(
          Modifier
            .padding(contentPadding)
            .fillMaxSize(),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator()
        }
      }
      viewState.error != null && viewState.books.isEmpty() -> {
        Column(
          Modifier
            .padding(contentPadding)
            .padding(24.dp)
            .fillMaxSize(),
        ) {
          Text(text = viewState.error)
          TextButton(onClick = onRefreshClick) {
            Text(stringResource(StringsR.string.common_error_generic_retry))
          }
        }
      }
      viewState.books.isEmpty() -> {
        Box(
          Modifier
            .padding(contentPadding)
            .padding(24.dp)
            .fillMaxSize(),
        ) {
          Text(text = stringResource(StringsR.string.on_deck_empty))
        }
      }
      else -> {
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = contentPadding,
        ) {
          if (viewState.error != null) {
            item {
              Text(
                text = viewState.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
              )
            }
          }
          items(viewState.books, key = { it.folderName }) { book ->
            OnDeckRow(
              book = book,
              coverUrl = coverUrl(book),
              apiKey = apiKey,
              pending = viewState.pendingFolder == book.folderName,
              enabled = viewState.pendingFolder == null,
              onSyncClick = { onSyncClick(book) },
            )
          }
        }
      }
    }
  }
}

@Composable
private fun OnDeckRow(
  book: OnDeckBook,
  coverUrl: String?,
  apiKey: String,
  pending: Boolean,
  enabled: Boolean,
  onSyncClick: () -> Unit,
) {
  val context = LocalContext.current
  val subtitle = buildString {
    if (book.author.isNotBlank()) append(book.author)
    val series = book.series
    if (!series?.name.isNullOrBlank()) {
      if (isNotEmpty()) append(" · ")
      append(series.name)
      series.place?.let { append(" #$it") }
    }
  }
  ListItem(
    headlineContent = { Text(book.title) },
    supportingContent = if (subtitle.isNotEmpty()) {
      { Text(subtitle) }
    } else {
      null
    },
    leadingContent = {
      val model = if (coverUrl != null) {
        ImageRequest.Builder(context)
          .data(coverUrl)
          .addHeader("x-api-key", apiKey)
          .crossfade(true)
          .build()
      } else {
        null
      }
      AsyncImage(
        modifier = Modifier
          .size(56.dp)
          .clip(RoundedCornerShape(8.dp)),
        model = model,
        placeholder = painterResource(id = UiR.drawable.album_art),
        error = painterResource(id = UiR.drawable.album_art),
        contentScale = ContentScale.Crop,
        contentDescription = null,
      )
    },
    trailingContent = {
      if (pending) {
        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
      } else {
        Button(onClick = onSyncClick, enabled = enabled) {
          Text(stringResource(StringsR.string.on_deck_action_sync))
        }
      }
    },
    modifier = Modifier.fillMaxWidth(),
  )
}
