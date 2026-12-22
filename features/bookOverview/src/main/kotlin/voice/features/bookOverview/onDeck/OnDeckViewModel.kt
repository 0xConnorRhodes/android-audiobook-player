package voice.features.bookOverview.onDeck

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.logging.api.Logger
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.BookDownloader
import voice.core.sync.DownloadState
import voice.core.sync.OnDeckApi
import voice.core.sync.OnDeckBook
import voice.core.sync.OnDeckCatalog
import voice.core.sync.OnDeckNextQueue
import voice.features.bookOverview.di.BookOverviewScope

data class OnDeckViewState(
  val books: List<OnDeckBook> = emptyList(),
  val loading: Boolean = true,
  val refreshing: Boolean = false,
  val error: String? = null,
  val message: String? = null,
  val nextOnly: Boolean = false,
  val downloads: Map<String, DownloadState> = emptyMap(),
  val downloadedFolders: Set<String> = emptySet(),
)

@SingleIn(BookOverviewScope::class)
@Inject
class OnDeckViewModel(
  private val api: OnDeckApi,
  private val catalog: OnDeckCatalog,
  private val nextQueue: OnDeckNextQueue,
  private val downloader: BookDownloader,
  private val mediaScanTrigger: MediaScanTrigger,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  internal val state: MutableState<OnDeckViewState> = mutableStateOf(OnDeckViewState())

  init {
    scope.launch {
      catalog.snapshot.collect { snap ->
        // Only a successful fetch may clear queued next tags. A failed or
        // unconfigured fetch carries stale or empty books; reconciling
        // against those would silently drop pending toggles.
        if (snap.error == null && !snap.loading) {
          nextQueue.reconcile(snap.books)
        }
      }
    }
    scope.launch {
      combine(catalog.snapshot, nextQueue.pending) { snap, pending ->
        snap.books.map { book ->
          book.copy(next = pending[book.folderName] ?: book.next)
        }
      }.collect { books ->
        state.value = state.value.copy(
          books = books,
          downloadedFolders = books
            .filter { downloader.isDownloaded(it.folderName) }
            .map { it.folderName }
            .toSet(),
        )
      }
    }
    scope.launch {
      catalog.snapshot.collect { snap ->
        state.value = state.value.copy(loading = snap.loading, error = snap.error)
      }
    }
    scope.launch {
      catalog.refreshing.collect { refreshing ->
        state.value = state.value.copy(refreshing = refreshing)
      }
    }
    scope.launch {
      downloader.downloads.collect { downloads ->
        val finished = downloads.values.any {
          it.status == voice.core.sync.DownloadStatus.Done
        }
        state.value = state.value.copy(
          downloads = downloads,
          downloadedFolders = state.value.books
            .filter { downloader.isDownloaded(it.folderName) }
            .map { it.folderName }
            .toSet(),
        )
        if (finished) {
          // A completed download joins the local library.
          mediaScanTrigger.scan()
        }
      }
    }
  }

  fun coverUrl(book: OnDeckBook): String? = api.absoluteCoverUrl(book.coverUrl)

  fun apiKey(): String = api.apiKey

  fun refresh() {
    catalog.refresh()
    nextQueue.drain()
  }

  fun toggleNextFilter() {
    state.value = state.value.copy(nextOnly = !state.value.nextOnly)
  }

  fun toggleNext(book: OnDeckBook) {
    // book.next is the overlaid (offline-effective) value; the queue owns
    // persistence and retrying the push when connectivity returns.
    nextQueue.setNext(book.folderName, !book.next)
  }

  /**
   * Downloads the book into app storage. The server copy stays in
   * on-deck; nothing on the server moves.
   */
  fun download(book: OnDeckBook) {
    state.value = state.value.copy(error = null, message = null)
    downloader.download(book)
  }

  /** Deletes only the downloaded copy. The book stays listed on the server. */
  fun deleteLocal(book: OnDeckBook) {
    scope.launch {
      try {
        downloader.deleteLocal(book.folderName)
        mediaScanTrigger.scan()
        state.value = state.value.copy(
          downloadedFolders = state.value.downloadedFolders - book.folderName,
          message = "${book.title} was removed from this device. It is still on the server.",
        )
      } catch (e: Exception) {
        Logger.e(e, "Failed to delete local copy of ${book.folderName}")
        state.value = state.value.copy(error = e.message ?: e::class.java.simpleName)
      }
    }
  }

  fun consumeMessage() {
    state.value = state.value.copy(message = null)
  }
}
