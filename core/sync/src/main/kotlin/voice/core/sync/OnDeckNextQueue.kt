package voice.core.sync

import androidx.datastore.core.DataStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.store.NextTagsStore
import voice.core.logging.api.Logger

/** Pushes one next-tag mutation to the server. */
public fun interface NextTagWriter {
  public suspend fun setNext(folderName: String, next: Boolean)
}

/**
 * Offline-first queue for on-deck "next" tags. Toggles land in a persisted
 * DataStore map (folderName -> desired value) and are drained to the API
 * whenever connectivity allows; entries survive process death and app
 * restarts. Display code overlays [pending] over the server-provided flags,
 * so the UI reflects a toggle immediately, online or not.
 *
 * An entry leaves the queue only when the server agrees (see [reconcile]) —
 * never right after a successful push, because the cached catalog snapshot
 * is still stale at that point and the tag would flicker off.
 */
@SingleIn(AppScope::class)
@Inject
public class OnDeckNextQueue(
  private val writer: NextTagWriter,
  @NextTagsStore private val store: DataStore<Map<String, Boolean>>,
  dispatcherProvider: DispatcherProvider,
) {
  private val scope = MainScope(dispatcherProvider)
  private val writeMutex = Mutex()
  private val drainMutex = Mutex()
  private val _pending = MutableStateFlow<Map<String, Boolean>>(emptyMap())

  /** Local desired values not yet confirmed by the server. */
  public val pending: StateFlow<Map<String, Boolean>> = _pending

  init {
    scope.launch {
      _pending.value = store.data.first()
    }
  }

  /** Record a toggle locally (persists immediately) and try to push it. */
  public fun setNext(folderName: String, next: Boolean) {
    scope.launch {
      writeMutex.withLock {
        _pending.value = store.updateData { it + (folderName to next) }
      }
      drain()
    }
  }

  /** Push every queued toggle. Connectivity failures keep entries queued. */
  public fun drain() {
    scope.launch {
      if (!drainMutex.tryLock()) return@launch
      try {
        drainLocked()
      } finally {
        drainMutex.unlock()
      }
    }
  }

  /**
   * Drop queued entries the server already agrees with, and entries whose
   * book no longer exists on deck. Call with each fresh catalog snapshot.
   */
  public fun reconcile(books: List<OnDeckBook>) {
    scope.launch {
      writeMutex.withLock {
        val server = books.associate { it.folderName to it.next }
        val current = _pending.value
        val kept = current.filter { (folder, want) ->
          val serverValue = server[folder]
          // Keep only entries the book still exists for and the server
          // still disagrees with. Agreement clears the entry; a book
          // missing from the snapshot can never confirm it.
          serverValue != null && serverValue != want
        }
        if (kept.size != current.size) {
          _pending.value = store.updateData { kept }
        }
      }
    }
  }

  private suspend fun drainLocked() {
    val pushed = mutableSetOf<String>()
    while (true) {
      val entry = _pending.value.entries.firstOrNull { it.key !in pushed } ?: return
      try {
        writer.setNext(entry.key, entry.value)
      } catch (e: OnDeckApiException) {
        if (e.code == HttpURLConnection.HTTP_NOT_FOUND ||
          e.code == HttpURLConnection.HTTP_BAD_REQUEST
        ) {
          // The book is gone (or untaggable); retrying can never succeed.
          Logger.w("Dropping next=${entry.value} for ${entry.key}: ${e.message}")
          _pending.value = store.updateData { it - entry.key }
          continue
        }
        Logger.e(e, "Failed to push next=${entry.value} for ${entry.key}; keeping queued")
        return
      } catch (e: IOException) {
        Logger.e(e, "Offline pushing next=${entry.value} for ${entry.key}; keeping queued")
        return
      } catch (e: Exception) {
        Logger.e(e, "Failed to push next=${entry.value} for ${entry.key}; keeping queued")
        return
      }
      // Keep the entry queued: the cached catalog is still stale, so only
      // reconcile (fresh snapshot agreeing with us) may clear it.
      pushed += entry.key
    }
  }
}

@ContributesTo(AppScope::class)
public interface OnDeckNextModule {
  @Provides
  @SingleIn(AppScope::class)
  public fun nextTagWriter(api: OnDeckApi): NextTagWriter = NextTagWriter(api::setNext)
}
