package voice.app.navigation

import android.content.Intent
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import voice.app.MainActivity
import voice.core.data.BookId
import voice.core.data.store.CurrentBookStore
import voice.core.playback.PlayerController
import voice.navigation.Destination

@Inject
class StartDestinationProvider(
  @CurrentBookStore
  private val currentBookStore: DataStore<BookId?>,
  private val playerController: PlayerController,
) {

  operator fun invoke(intent: Intent): List<Destination.Compose> {
    val goToBook = intent.getBooleanExtra(MainActivity.Companion.NI_GO_TO_BOOK, false)
    if (goToBook) {
      return goToCurrentBook()
    }

    if (intent.action == "playCurrent") {
      val bookId = runBlocking { currentBookStore.data.first() }
      if (bookId != null) {
        playerController.play()
        return listOf(Destination.PlaybackBackdrop, Destination.Playback(bookId, directEntry = true))
      }
    }

    // Icon/launcher relaunch while a book is playing: land on the player,
    // exactly like the notification tap.
    if (intent.action == Intent.ACTION_MAIN && playerController.isPlaybackActive) {
      val bookId = runBlocking { currentBookStore.data.first() }
      if (bookId != null) {
        return listOf(Destination.PlaybackBackdrop, Destination.Playback(bookId, directEntry = true))
      }
    }

    return listOf(Destination.BookOverview)
  }

  /**
   * Stack for the "open the current book" entry points (playback notification,
   * widget session activity, icon relaunch while playing): the player as a
   * plain full screen, nothing behind it. The library never draws, so there
   * is no list-then-pop-in flicker; back from the player reopens the library.
   */
  fun goToCurrentBook(): List<Destination.Compose> {
    val bookId = runBlocking { currentBookStore.data.first() }
    return if (bookId != null) {
      listOf(Destination.PlaybackBackdrop, Destination.Playback(bookId, directEntry = true))
    } else {
      listOf(Destination.BookOverview)
    }
  }
}
