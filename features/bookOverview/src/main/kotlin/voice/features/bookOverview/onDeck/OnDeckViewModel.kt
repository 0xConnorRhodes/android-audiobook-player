package voice.features.bookOverview.onDeck

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.logging.api.Logger
import voice.core.sync.OnDeckApi
import voice.core.sync.OnDeckBook
import voice.core.sync.OnDeckCatalog
import voice.features.bookOverview.di.BookOverviewScope

data class OnDeckViewState(
  val books: List<OnDeckBook> = emptyList(),
  val loading: Boolean = true,
  val refreshing: Boolean = false,
  val error: String? = null,
  val pendingFolder: String? = null,
  val message: String? = null,
  val nextOnly: Boolean = false,
)

@SingleIn(BookOverviewScope::class)
@Inject
class OnDeckViewModel(
  private val api: OnDeckApi,
  private val catalog: OnDeckCatalog,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  internal val state: MutableState<OnDeckViewState> = mutableStateOf(OnDeckViewState())

  init {
    scope.launch {
      catalog.snapshot.collect { snap ->
        state.value = state.value.copy(
          books = snap.books,
          loading = snap.loading,
          error = snap.error,
        )
      }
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
  }

  fun toggleNextFilter() {
    state.value = state.value.copy(nextOnly = !state.value.nextOnly)
  }

  fun toggleNext(book: OnDeckBook) {
    val updated = book.copy(next = !book.next)
    state.value = state.value.copy(
      books = state.value.books.map { if (it == book) updated else it },
    )
    scope.launch {
      try {
        api.setNext(book.folderName, updated.next)
      } catch (e: Exception) {
        Logger.e(e, "Failed to toggle next for ${book.folderName}")
        state.value = state.value.copy(
          books = state.value.books.map { if (it == updated) book else it },
          error = e.message ?: e::class.java.simpleName,
        )
      }
    }
  }

  fun syncToPhone(book: OnDeckBook) {
    if (state.value.pendingFolder != null) return
    scope.launch {
      state.value = state.value.copy(pendingFolder = book.folderName, error = null, message = null)
      try {
        api.setOnPhone(book.folderName, true)
        catalog.refreshNow()
        state.value = state.value.copy(
          pendingFolder = null,
          message = "${book.title} will appear on this phone after the file sync tool copies it.",
        )
      } catch (e: Exception) {
        Logger.e(e, "Failed to sync ${book.folderName} to phone")
        state.value = state.value.copy(
          pendingFolder = null,
          error = e.message ?: e::class.java.simpleName,
        )
      }
    }
  }

  fun consumeMessage() {
    state.value = state.value.copy(message = null)
  }
}
