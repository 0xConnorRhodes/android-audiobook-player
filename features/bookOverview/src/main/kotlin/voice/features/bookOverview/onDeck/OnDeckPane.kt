package voice.features.bookOverview.onDeck

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import voice.core.sync.DownloadStatus
import voice.core.sync.OnDeckBook
import voice.core.ui.icons.VoiceIcons
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OnDeckPane(
  viewState: OnDeckViewState,
  coverUrl: (OnDeckBook) -> String?,
  apiKey: String,
  onRefreshClick: () -> Unit,
  onDownloadClick: (OnDeckBook) -> Unit,
  onDeleteLocalClick: (OnDeckBook) -> Unit,
  onCancelClick: (OnDeckBook) -> Unit,
  onNextFilterToggle: () -> Unit,
  onToggleNext: (OnDeckBook) -> Unit,
) {
  PullToRefreshBox(
    isRefreshing = viewState.refreshing,
    onRefresh = onRefreshClick,
    state = rememberPullToRefreshState(),
    modifier = Modifier.fillMaxSize(),
  ) {
    OnDeckPaneContent(
      viewState = viewState,
      coverUrl = coverUrl,
      apiKey = apiKey,
      onRefreshClick = onRefreshClick,
      onDownloadClick = onDownloadClick,
      onDeleteLocalClick = onDeleteLocalClick,
      onCancelClick = onCancelClick,
      onNextFilterToggle = onNextFilterToggle,
      onToggleNext = onToggleNext,
    )
  }
}

@Composable
private fun OnDeckPaneContent(
  viewState: OnDeckViewState,
  coverUrl: (OnDeckBook) -> String?,
  apiKey: String,
  onRefreshClick: () -> Unit,
  onDownloadClick: (OnDeckBook) -> Unit,
  onDeleteLocalClick: (OnDeckBook) -> Unit,
  onCancelClick: (OnDeckBook) -> Unit,
  onNextFilterToggle: () -> Unit,
  onToggleNext: (OnDeckBook) -> Unit,
) {
  when {
    viewState.loading && viewState.books.isEmpty() -> {
      Box(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
      ) {
        CircularProgressIndicator()
      }
    }
    viewState.error != null && viewState.books.isEmpty() -> {
      Column(
        Modifier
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
      Column(
        Modifier
          .padding(24.dp)
          .fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Text(text = stringResource(StringsR.string.on_deck_empty))
        TextButton(onClick = onRefreshClick) {
          Text(text = stringResource(StringsR.string.on_deck_action_refresh))
        }
      }
    }
    else -> {
      var expandedSeries by remember { mutableStateOf(setOf<String>()) }
      val visibleBooks = if (viewState.nextOnly) {
        viewState.books.filter { it.next }
      } else {
        viewState.books
      }
      val entries = remember(visibleBooks, viewState.nextOnly) {
        if (viewState.nextOnly) visibleBooks.nextEntries() else visibleBooks.seriesEntries()
      }
      LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "next-filter") {
          FilterChip(
            selected = viewState.nextOnly,
            onClick = onNextFilterToggle,
            label = { Text(stringResource(StringsR.string.on_deck_filter_next)) },
            leadingIcon = { Icon(imageVector = VoiceIcons.Tag, contentDescription = null) },
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
          )
        }
        if (viewState.error != null) {
          item {
            Text(
              text = viewState.error,
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }
        }
        if (visibleBooks.isEmpty()) {
          item {
            Text(
              text = stringResource(StringsR.string.on_deck_filter_next_empty),
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
          }
        }
        entryItems(
          entries = entries,
          expandedSeries = expandedSeries,
          onSeriesToggle = { name ->
            expandedSeries = if (name in expandedSeries) {
              expandedSeries - name
            } else {
              expandedSeries + name
            }
          },
          coverUrl = coverUrl,
          apiKey = apiKey,
          downloads = viewState.downloads,
          downloadedFolders = viewState.downloadedFolders,
          onDownloadClick = onDownloadClick,
          onDeleteLocalClick = onDeleteLocalClick,
          onCancelClick = onCancelClick,
          onToggleNext = onToggleNext,
        )
      }
    }
  }
}

@Composable
internal fun OnDeckSearchContent(
  query: String,
  books: List<OnDeckBook>,
  coverUrl: (OnDeckBook) -> String?,
  apiKey: String,
  downloads: Map<String, voice.core.sync.DownloadState>,
  downloadedFolders: Set<String>,
  onQueryChange: (String) -> Unit,
  onDownloadClick: (OnDeckBook) -> Unit,
  onDeleteLocalClick: (OnDeckBook) -> Unit,
  onCancelClick: (OnDeckBook) -> Unit,
  onToggleNext: (OnDeckBook) -> Unit,
) {
  val entries = remember(query, books) { books.searchEntries(query) }
  if (query.isBlank()) {
    val authors = remember(books) {
      books.map { it.author }.filter { it.isNotBlank() }.distinct()
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
      items(authors, key = { it }) { author ->
        ListItem(
          modifier = Modifier
            .fillMaxWidth()
            .clickable { onQueryChange(author) },
          headlineContent = { Text(author) },
        )
      }
    }
    return
  }
  if (entries.isEmpty()) {
    Box(
      Modifier
        .padding(24.dp)
        .fillMaxSize(),
    ) {
      Text(text = stringResource(StringsR.string.on_deck_search_empty))
    }
    return
  }
  var expandedSeries by remember(entries) {
    mutableStateOf(entries.filterIsInstance<OnDeckEntry.Series>().map { it.name }.toSet())
  }
  LazyColumn(modifier = Modifier.fillMaxSize()) {
    entryItems(
      entries = entries,
      expandedSeries = expandedSeries,
      onSeriesToggle = { name ->
        expandedSeries = if (name in expandedSeries) {
          expandedSeries - name
        } else {
          expandedSeries + name
        }
      },
      coverUrl = coverUrl,
      apiKey = apiKey,
      downloads = downloads,
      downloadedFolders = downloadedFolders,
      onDownloadClick = onDownloadClick,
      onDeleteLocalClick = onDeleteLocalClick,
      onCancelClick = onCancelClick,
      onToggleNext = onToggleNext,
    )
  }
}

private fun LazyListScope.entryItems(
  entries: List<OnDeckEntry>,
  expandedSeries: Set<String>,
  onSeriesToggle: (String) -> Unit,
  coverUrl: (OnDeckBook) -> String?,
  apiKey: String,
  downloads: Map<String, voice.core.sync.DownloadState>,
  downloadedFolders: Set<String>,
  onDownloadClick: (OnDeckBook) -> Unit,
  onDeleteLocalClick: (OnDeckBook) -> Unit,
  onCancelClick: (OnDeckBook) -> Unit,
  onToggleNext: (OnDeckBook) -> Unit,
) {
  items(entries, key = { it.key }) { entry ->
    when (entry) {
      is OnDeckEntry.Series -> {
        SeriesRow(
          series = entry,
          expanded = entry.name in expandedSeries,
          onToggle = { onSeriesToggle(entry.name) },
        )
        if (entry.name in expandedSeries) {
          Column(Modifier.padding(start = 16.dp)) {
            entry.books.forEach { book ->
              OnDeckRow(
                book = book,
                coverUrl = coverUrl(book),
                apiKey = apiKey,
                downloadState = downloads[book.folderName],
                downloaded = book.folderName in downloadedFolders,
                onDownloadClick = { onDownloadClick(book) },
                onDeleteLocalClick = { onDeleteLocalClick(book) },
                onCancelClick = { onCancelClick(book) },
                onToggleNext = { onToggleNext(book) },
              )
            }
          }
        }
      }
      is OnDeckEntry.Standalone -> {
        OnDeckRow(
          book = entry.book,
          coverUrl = coverUrl(entry.book),
          apiKey = apiKey,
          downloadState = downloads[entry.book.folderName],
          downloaded = entry.book.folderName in downloadedFolders,
          onDownloadClick = { onDownloadClick(entry.book) },
          onDeleteLocalClick = { onDeleteLocalClick(entry.book) },
          onCancelClick = { onCancelClick(entry.book) },
          onToggleNext = { onToggleNext(entry.book) },
        )
      }
    }
  }
}

@Composable
private fun SeriesRow(
  series: OnDeckEntry.Series,
  expanded: Boolean,
  onToggle: () -> Unit,
) {
  val authors = remember(series) {
    series.books.map { it.author }.filter { it.isNotBlank() }.distinct().joinToString(", ")
  }
  val subtitle = buildString {
    if (authors.isNotEmpty()) append(authors)
    if (isNotEmpty()) append(" · ")
    append(
      pluralStringResource(
        StringsR.plurals.on_deck_series_book_count,
        series.books.size,
        series.books.size,
      ),
    )
  }
  ListItem(
    headlineContent = { Text(series.name) },
    supportingContent = { Text(subtitle) },
    leadingContent = {
      Icon(
        imageVector = VoiceIcons.LibraryBooks,
        contentDescription = null,
      )
    },
    trailingContent = {
      Icon(
        imageVector = VoiceIcons.ChevronRight,
        contentDescription = stringResource(StringsR.string.on_deck_series_toggle),
        modifier = Modifier.rotate(if (expanded) 90f else 0f),
      )
    },
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onToggle),
  )
}

@Composable
private fun OnDeckRow(
  book: OnDeckBook,
  coverUrl: String?,
  apiKey: String,
  downloadState: voice.core.sync.DownloadState?,
  downloaded: Boolean,
  onDownloadClick: () -> Unit,
  onDeleteLocalClick: () -> Unit,
  onCancelClick: () -> Unit,
  onToggleNext: () -> Unit,
) {
  val context = LocalContext.current
  val subtitle = buildString {
    if (book.author.isNotBlank()) append(book.author)
    val series = book.series
    if (!series?.name.isNullOrBlank()) {
      if (isNotEmpty()) append(" · ")
      append(series.name)
      series.place?.let { place ->
        append(" #")
        append(if (place % 1.0 == 0.0) place.toInt().toString() else place.toString())
      }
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
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (book.next) {
          Icon(
            imageVector = VoiceIcons.Tag,
            contentDescription = stringResource(StringsR.string.on_deck_action_toggle_next),
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(end = 8.dp),
          )
        }
        when {
          downloadState?.status == DownloadStatus.Downloading -> {
            Column(horizontalAlignment = Alignment.End) {
              Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(
                  progress = { downloadState.fraction },
                  modifier = Modifier.size(24.dp),
                  strokeWidth = 2.dp,
                )
                TextButton(onClick = onCancelClick) {
                  Text(stringResource(StringsR.string.on_deck_action_cancel))
                }
              }
              Text(
                text = "${(downloadState.fraction * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
              )
            }
          }
          downloadState?.status is DownloadStatus.Failed -> {
            Button(onClick = onDownloadClick) {
              Text(stringResource(StringsR.string.on_deck_action_retry))
            }
          }
          downloaded -> {
            Text(
              text = stringResource(StringsR.string.on_deck_downloaded),
              style = MaterialTheme.typography.labelMedium,
              modifier = Modifier.padding(end = 8.dp),
            )
            TextButton(onClick = onDeleteLocalClick) {
              Text(stringResource(StringsR.string.on_deck_action_delete_local))
            }
          }
          else -> {
            Button(onClick = onDownloadClick) {
              Text(stringResource(StringsR.string.on_deck_action_download))
            }
          }
        }
      }
    },
    modifier = Modifier
      .fillMaxWidth()
      .combinedClickable(
        onClick = {},
        onLongClick = onToggleNext,
      ),
  )
}
