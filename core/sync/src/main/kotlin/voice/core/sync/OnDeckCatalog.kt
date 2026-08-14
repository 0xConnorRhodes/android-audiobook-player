package voice.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.logging.api.Logger

public data class OnDeckCatalogSnapshot(
  val books: List<OnDeckBook> = emptyList(),
  val loading: Boolean = true,
  val error: String? = null,
)

@SingleIn(AppScope::class)
@Inject
public class OnDeckCatalog(
  private val api: OnDeckApi,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  private val mutex = Mutex()

  public val snapshot: StateFlow<OnDeckCatalogSnapshot>
    field = MutableStateFlow(OnDeckCatalogSnapshot())

  public fun prefetch() {
    refresh()
  }

  public fun refresh() {
    scope.launch { refreshNow() }
  }

  public suspend fun refreshNow() {
    mutex.withLock {
      val previous = snapshot.value
      if (previous.books.isEmpty()) {
        snapshot.value = previous.copy(loading = true, error = null)
      }
      try {
        snapshot.value = OnDeckCatalogSnapshot(
          books = api.listOnDeck(),
          loading = false,
          error = null,
        )
      } catch (e: Exception) {
        Logger.e(e, "Failed to list on-deck books")
        snapshot.value = previous.copy(
          loading = false,
          error = e.message ?: e::class.java.simpleName,
        )
      }
    }
  }
}
