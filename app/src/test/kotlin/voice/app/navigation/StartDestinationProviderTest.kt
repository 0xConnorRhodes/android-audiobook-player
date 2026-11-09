package voice.app.navigation

import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.core.DataStore
import io.mockk.every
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

  private fun playing(active: Boolean) {
    every { playerController.isPlaybackActive } returns active
  }

  private fun notificationIntent() = Intent().apply {
    putExtra(MainActivity.NI_GO_TO_BOOK, true)
  }

  @Test
  fun plainLaunchShowsBookOverviewOnly() = runTest {
    playing(false)
    currentBookStore.updateData { BookId("book") }
    assertEquals(listOf(Destination.BookOverview), provider(Intent()))
  }

  @Test
  fun plainLaunchWhilePlayingStillShowsBookOverview() = runTest {
    playing(true)
    currentBookStore.updateData { BookId("book") }
    assertEquals(listOf(Destination.BookOverview), provider(Intent()))
  }

  @Test
  fun notificationLaunchOpensPlaybackDirectly() = runTest {
    playing(false)
    currentBookStore.updateData { BookId("book") }
    assertEquals(
      listOf(Destination.PlaybackBackdrop, Destination.Playback(BookId("book"), directEntry = true)),
      provider(notificationIntent()),
    )
  }

  @Test
  fun notificationLaunchWithoutCurrentBookFallsBackToOverview() = runTest {
    playing(false)
    currentBookStore.updateData { null }
    assertEquals(listOf(Destination.BookOverview), provider(notificationIntent()))
  }

  @Test
  fun goToCurrentBookMatchesNotificationLaunchStack() = runTest {
    playing(false)
    currentBookStore.updateData { BookId("book") }
    assertEquals(provider(notificationIntent()), provider.goToCurrentBook())
  }

  @Test
  fun launcherRelaunchWhilePlayingOpensPlaybackDirectly() = runTest {
    playing(true)
    currentBookStore.updateData { BookId("book") }
    val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
    assertEquals(
      listOf(Destination.PlaybackBackdrop, Destination.Playback(BookId("book"), directEntry = true)),
      provider(intent),
    )
  }

  @Test
  fun launcherRelaunchWhilePausedShowsBookOverview() = runTest {
    playing(false)
    currentBookStore.updateData { BookId("book") }
    val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
    assertEquals(listOf(Destination.BookOverview), provider(intent))
  }

  @Test
  fun launcherRelaunchWhilePlayingWithoutCurrentBookShowsBookOverview() = runTest {
    playing(true)
    currentBookStore.updateData { null }
    val intent = Intent(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
    assertEquals(listOf(Destination.BookOverview), provider(intent))
  }

  @Test
  fun playCurrentStartsPlayback() = runTest {
    playing(false)
    currentBookStore.updateData { BookId("book") }
    val intent = Intent().apply { action = "playCurrent" }
    assertEquals(
      listOf(Destination.PlaybackBackdrop, Destination.Playback(BookId("book"), directEntry = true)),
      provider(intent),
    )
    verify { playerController.play() }
  }
}
