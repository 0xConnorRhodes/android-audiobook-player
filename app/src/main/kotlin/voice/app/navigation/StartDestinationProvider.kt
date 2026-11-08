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
        return listOf(Destination.BookOverview, Destination.Playback(bookId))
      }
    }
    return listOf(Destination.BookOverview)
  }

  /**
   * Stack for the "open the current book" entry points (playback notification,
   * widget session activity). The playback sheet opens already expanded: no
   * list detour and no slide-up, matching an icon relaunch onto an open
   * playback screen.
   */
  fun goToCurrentBook(): List<Destination.Compose> {
    val bookId = runBlocking { currentBookStore.data.first() }
    return if (bookId != null) {
      listOf(Destination.BookOverview, Destination.Playback(bookId, openExpanded = true))
    } else {
      listOf(Destination.BookOverview)
    }
  }
}
