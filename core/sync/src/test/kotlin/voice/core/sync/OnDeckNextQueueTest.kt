package voice.core.sync

import androidx.datastore.core.DataStore
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import voice.core.common.DispatcherProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OnDeckNextQueueTest {

  private val store = MemoryMapDataStore()
  private val pushed = mutableListOf<Pair<String, Boolean>>()
  private var behavior: suspend (String, Boolean) -> Unit = { folder, next -> pushed += folder to next }

  private fun queue() = OnDeckNextQueue(
    writer = NextTagWriter { folder, next -> behavior(folder, next) },
    store = store,
    dispatcherProvider = DispatcherProvider(
      main = UnconfinedTestDispatcher(),
      io = Dispatchers.Unconfined,
      mainImmediate = UnconfinedTestDispatcher(),
    ),
  )

  private fun book(folderName: String, next: Boolean) = OnDeckBook(
    folderName = folderName,
    phoneName = folderName,
    title = folderName,
    author = "Author",
    location = "server",
    next = next,
  )

  @Test
  fun `toggle offline stays queued with latest value`() = runTest {
    val queue = queue()
    behavior = { folder, next ->
      pushed += folder to next
      throw IOException("offline")
    }

    queue.setNext("Harborlight Dawn", true)
    queue.setNext("Harborlight Dawn", false)
    queue.setNext("Northbound", true)

    assertEquals(mapOf("Harborlight Dawn" to false, "Northbound" to true), queue.pending.value)
    // persisted across instances (simulates process death + restart)
    val revived = queue()
    assertEquals(mapOf("Harborlight Dawn" to false, "Northbound" to true), revived.pending.value)
    // retries happened, failures kept the entries queued
    assertTrue(pushed.size >= 2)
  }

  @Test
  fun `push succeeds but entry clears only after server agrees`() = runTest {
    val queue = queue()

    queue.setNext("Harborlight Dawn", true)
    assertEquals(listOf("Harborlight Dawn" to true), pushed)
    // push worked, but the stale catalog hasn't confirmed yet
    assertEquals(mapOf("Harborlight Dawn" to true), queue.pending.value)

    queue.reconcile(listOf(book("Harborlight Dawn", next = false)))
    assertEquals(mapOf("Harborlight Dawn" to true), queue.pending.value)

    queue.reconcile(listOf(book("Harborlight Dawn", next = true)))
    assertEquals(emptyMap(), queue.pending.value)
  }

  @Test
  fun `reconcile drops entries for books missing from the catalog`() = runTest {
    val queue = queue()
    queue.setNext("Gone Book", true)

    queue.reconcile(books = emptyList())

    assertEquals(emptyMap(), queue.pending.value)
  }

  @Test
  fun `drain drops untaggable books and continues with the rest`() = runTest {
    val queue = queue()
    behavior = { folder, _ ->
      if (folder == "Gone Book") {
        throw OnDeckApiException(HttpURLConnection.HTTP_NOT_FOUND, "book not found on deck")
      }
      pushed += folder to true
    }

    queue.setNext("Gone Book", true)
    queue.setNext("Harborlight Dawn", true)

    // 404 entry dropped despite never succeeding; the healthy one pushed
    assertEquals(mapOf("Harborlight Dawn" to true), queue.pending.value)
    assertTrue("Gone Book" to true !in pushed)
    assertTrue("Harborlight Dawn" to true in pushed)
  }

  @Test
  fun `drain stops at connectivity failure and retries later`() = runTest {
    val queue = queue()
    var online = false
    behavior = { folder, next ->
      if (!online) throw IOException("offline")
      pushed += folder to next
    }

    queue.setNext("A", true)
    queue.setNext("B", true)
    assertTrue(pushed.isEmpty())

    online = true
    queue.drain()
    assertEquals(listOf("A" to true, "B" to true), pushed)
  }

  private class MemoryMapDataStore(
    initial: Map<String, Boolean> = emptyMap(),
  ) : DataStore<Map<String, Boolean>> {
    private val state = MutableStateFlow(initial)

    override val data: Flow<Map<String, Boolean>> = state

    override suspend fun updateData(
      transform: suspend (Map<String, Boolean>) -> Map<String, Boolean>,
    ): Map<String, Boolean> {
      val next = transform(state.value)
      state.value = next
      return next
    }
  }
}
