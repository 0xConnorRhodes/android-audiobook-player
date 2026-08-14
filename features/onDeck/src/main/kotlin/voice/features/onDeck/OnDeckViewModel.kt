package voice.features.onDeck

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.logging.api.Logger
import voice.core.sync.OnDeckApi
import voice.core.sync.OnDeckBook
import voice.navigation.Navigator

data class OnDeckViewState(
  val books: List<OnDeckBook> = emptyList(),
  val loading: Boolean = true,
  val error: String? = null,
  val pendingFolder: String? = null,
  val message: String? = null,
)

@Inject
class OnDeckViewModel(
  private val api: OnDeckApi,
  private val navigator: Navigator,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  internal val state: MutableState<OnDeckViewState> = mutableStateOf(OnDeckViewState())

  init {
    refresh()
  }

  fun coverUrl(book: OnDeckBook): String? = api.absoluteCoverUrl(book.coverUrl)

  fun apiKey(): String = api.apiKey

  fun refresh() {
    scope.launch {
      state.value = state.value.copy(loading = true, error = null)
      try {
        val books = api.listOnDeck()
        state.value = state.value.copy(books = books, loading = false, error = null)
      } catch (e: Exception) {
        Logger.e(e, "Failed to list on-deck books")
        state.value = state.value.copy(
          loading = false,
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
        val books = api.listOnDeck()
        state.value = state.value.copy(
          books = books,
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

  fun onCloseClick() {
    navigator.goBack()
  }
}
