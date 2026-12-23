package voice.features.bookOverview.onDeck

import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.sync.OnDeckBook
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The downloaded row state must follow the book's actual presence in
 * the LOCAL LIBRARY, not only the app's download roots: a copy held
 * from a folder picked before the download flow existed (kept under
 * the phone name, with the sequence prefix stripped) marks the book
 * downloaded exactly like a downloaded copy does. Without that, a row
 * keeps offering Download for a book that already plays from this
 * device, and a second download can start.
 */
@RunWith(RobolectricTestRunner::class)
class OnDeckDownloadedStateTest {

  private fun onDeckBook(
    folderName: String,
    phoneName: String = folderName,
  ) = OnDeckBook(
    folderName = folderName,
    phoneName = phoneName,
    title = folderName,
    author = "Author",
    location = "server",
  )

  /** A local library book whose files sit under [leaf], the folder name. */
  private fun stubbedBook(
    leaf: String,
    isActive: Boolean,
  ): Book {
    val book = mockk<Book>()
    io.mockk.every { book.content } returns mockk {
      io.mockk.every { this@mockk.isActive } returns isActive
    }
    io.mockk.every { book.id } returns BookId(
      // The scanner's ids are hierarchical file URIs with encoded spaces.
      Uri.parse("file:///storage/emulated/0/old-library/${leaf.replace(" ", "%20")}"),
    )
    return book
  }

  @Test
  fun `a pre-flow library copy under the server folder name marks the book downloaded`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = listOf(stubbedBook("Astral Prime", isActive = true)),
      storageHasBook = { false },
    )
    assertEquals(setOf("Astral Prime"), folders)
  }

  @Test
  fun `a pre-flow library copy under the stripped phone name marks the book downloaded`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook(folderName = "1 Area X", phoneName = "Area X")),
      localBooks = listOf(stubbedBook("Area X", isActive = true)),
      storageHasBook = { false },
    )
    assertEquals(setOf("1 Area X"), folders)
  }

  @Test
  fun `an inactive library entry does not mark the book downloaded`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = listOf(stubbedBook("Astral Prime", isActive = false)),
      storageHasBook = { false },
    )
    assertEquals(emptySet(), folders)
  }

  @Test
  fun `a copy in the download roots still marks the book downloaded`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = emptyList(),
      storageHasBook = { it == "Astral Prime" },
    )
    assertEquals(setOf("Astral Prime"), folders)
  }

  @Test
  fun `an unknown book stays downloadable`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = listOf(stubbedBook("Some Other Book", isActive = true)),
      storageHasBook = { false },
    )
    assertEquals(emptySet(), folders)
  }

  @Test
  fun `folder name matching never counts for the wrong book`() {
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime", phoneName = "Astral Prime")),
      localBooks = listOf(stubbedBook("Astral Prime 2", isActive = true)),
      storageHasBook = { false },
    )
    assertEquals(emptySet(), folders)
  }

  @Test
  fun `deleting the local copy makes Download available again`() {
    val localBooks = mutableListOf(stubbedBook("Astral Prime", isActive = true))
    val folders = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = localBooks,
      storageHasBook = { false },
    )
    assertEquals(setOf("Astral Prime"), folders)

    // Delete local: the library copy goes away and nothing reappears.
    localBooks.clear()
    val after = downloadedFolders(
      books = listOf(onDeckBook("Astral Prime")),
      localBooks = localBooks,
      storageHasBook = { false },
    )
    assertEquals(emptySet(), after)
  }
}
