package voice.app.navigation

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.core.DataStore
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.app.MainActivity
import voice.core.data.BookId
import voice.core.playback.PlayerController
import voice.navigation.Destination
import kotlin.test.Test
import kotlin.test.assertEquals

class MemoryDataStore<T>(initial: T) : DataStore<T> {
  private val state = MutableStateFlow(initial)
  override val data: Flow<T> = state
  override suspend fun updateData(transform: suspend (T) -> T): T =
    transform(state.value).also { state.value = it }
}

@RunWith(AndroidJUnit4::class)
class StartDestinationProviderTest {

  private val currentBookStore = MemoryDataStore<BookId?>(null)
  private val playerController = mockk<PlayerController>(relaxed = true)
  private val provider = StartDestinationProvider(currentBookStore, playerController)

  private fun notificationIntent() = Intent().apply {
    putExtra(MainActivity.NI_GO_TO_BOOK, true)
  }

  @Test
  fun plainLaunchShowsBookOverviewOnly() = runTest {
    currentBookStore.updateData { BookId("book") }
    assertEquals(listOf(Destination.BookOverview), provider(Intent()))
  }

  @Test
  fun notificationLaunchOpensPlaybackExpanded() = runTest {
    currentBookStore.updateData { BookId("book") }
    assertEquals(
      listOf(
        Destination.BookOverview,
        Destination.Playback(BookId("book"), openExpanded = true),
      ),
      provider(notificationIntent()),
    )
  }

  @Test
  fun notificationLaunchWithoutCurrentBookFallsBackToOverview() = runTest {
    currentBookStore.updateData { null }
    assertEquals(listOf(Destination.BookOverview), provider(notificationIntent()))
  }

  @Test
  fun goToCurrentBookMatchesNotificationLaunchStack() = runTest {
    currentBookStore.updateData { BookId("book") }
    assertEquals(provider(notificationIntent()), provider.goToCurrentBook())
  }

  @Test
  fun playCurrentStartsPlayback() = runTest {
    currentBookStore.updateData { BookId("book") }
    val intent = Intent().apply { action = "playCurrent" }
    assertEquals(
      listOf(
        Destination.BookOverview,
        Destination.Playback(BookId("book")),
      ),
      provider(intent),
    )
    verify { playerController.play() }
  }
}
