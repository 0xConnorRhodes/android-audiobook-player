package voice.features.bookOverview.onDeck

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.Book
import voice.core.data.repo.BookRepository
import voice.core.logging.api.Logger
import voice.core.playback.PlayerController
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

/**
 * The folders of [books] that are already on this device, keyed by the
 * server's folder name.
 *
 * A book counts as downloaded when it is present in the LOCAL LIBRARY,
 * not merely in the app's download storage: a copy the library holds
 * from a folder picked before the download flow existed (kept under
 * the server's phone name, with the sequence prefix stripped, or at
 * any other scanned location) must mark the book downloaded exactly
 * like a copy in the download roots does. The local book's folder name
 * comes from its book id, the same leaf-folder extraction the
 * return-to-on-deck flow uses. The download-root probe stays in the
 * union so a book that just finished downloading flips over before the
 * next library scan lands.
 */
internal fun downloadedFolders(
  books: List<OnDeckBook>,
  localBooks: List<Book>,
  storageHasBook: (String) -> Boolean,
): Set<String> {
  val localFolderNames = localBooks
    .asSequence()
    .filter { it.content.isActive }
    .mapNotNull { OnDeckApi.phoneFolderName(it.id) }
    .toSet()
  return books
    .filter { book ->
      book.folderName in localFolderNames ||
        book.phoneName in localFolderNames ||
        storageHasBook(book.folderName)
    }
    .map { it.folderName }
    .toSet()
}

@SingleIn(BookOverviewScope::class)
@Inject
class OnDeckViewModel(
  private val api: OnDeckApi,
  private val catalog: OnDeckCatalog,
  private val nextQueue: OnDeckNextQueue,
  private val downloader: BookDownloader,
  private val bookRepository: BookRepository,
  private val mediaScanTrigger: MediaScanTrigger,
  private val playerController: PlayerController,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  internal val state: MutableState<OnDeckViewState> = mutableStateOf(OnDeckViewState())

  // The user's "# Next" filter selection lives here, not inside
  // [state]: the combine below rebuilds OnDeckViewState from its
  // upstream flows on every emission (a download progress tick, a
  // library write, a catalog refresh), and a selection stored in the
  // rebuilt object would be reset to its default by the next emission
  // of any of them. As a combine input it flows into every rebuild.
  private val nextOnly = MutableStateFlow(false)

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
      combine(
        catalog.snapshot,
        nextQueue.pending,
        bookRepository.flow(),
        downloader.downloads,
        nextOnly,
      ) { snap, pending, localBooks, downloads, nextOnly ->
        val books = snap.books.map { book ->
          book.copy(next = pending[book.folderName] ?: book.next)
        }
        OnDeckViewState(
          books = books,
          loading = snap.loading,
          error = snap.error,
          nextOnly = nextOnly,
          downloads = downloads,
          downloadedFolders = downloadedFolders(books, localBooks) {
            downloader.isDownloaded(it)
          },
        )
      }.collect { state.value = it }
    }
    scope.launch {
      catalog.refreshing.collect { refreshing ->
        state.value = state.value.copy(refreshing = refreshing)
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
    nextOnly.value = !nextOnly.value
  }

  fun toggleNext(book: OnDeckBook) {
    // book.next is the overlaid (offline-effective) value; the queue owns
    // persistence and retrying the push when connectivity returns.
    nextQueue.setNext(book.folderName, !book.next)
  }

  /**
   * Downloads the book into app storage. The server copy stays in
   * on-deck; nothing on the server moves. The transfer runs in the
   * foreground service, so leaving the app cannot stop it.
   */
  fun download(book: OnDeckBook) {
    state.value = state.value.copy(error = null, message = null)
    downloader.download(book)
  }

  /** Cancels the running download of [book]: the transfer stops, the
   *  partial copy is discarded, and the row returns to Download. */
  fun cancel(book: OnDeckBook) {
    state.value = state.value.copy(error = null, message = null)
    downloader.cancel(book.folderName)
    mediaScanTrigger.scan()
  }

  /** Deletes every local copy of [book]: the download-root copy and
   *  any other copy the local library sees (a folder picked before the
   *  download flow existed, held under the phone name). The book stays
   *  listed on the server. */
  fun deleteLocal(book: OnDeckBook) {
    scope.launch {
      try {
        downloader.deleteLocal(book.folderName)
        val names = setOf(book.folderName, book.phoneName)
        bookRepository.all()
          .filter { it.content.isActive }
          .filter { OnDeckApi.phoneFolderName(it.id) in names }
          .forEach {
            playerController.pauseIfCurrentBook(it.id)
            mediaScanTrigger.hideUntilGone(it.id)
          }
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
