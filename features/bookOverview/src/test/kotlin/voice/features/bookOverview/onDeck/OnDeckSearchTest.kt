package voice.features.bookOverview.onDeck

import voice.core.sync.OnDeckBook
import voice.core.sync.OnDeckSeries
import kotlin.test.Test
import kotlin.test.assertEquals

class OnDeckSearchTest {

  private val books = listOf(
    OnDeckBook(
      folderName = "1 Harborlight Dawn",
      phoneName = "Harborlight Dawn",
      title = "Harborlight Dawn",
      author = "Author Two",
      series = OnDeckSeries(name = "The Harborlight Saga", place = 1),
      location = "server",
    ),
    OnDeckBook(
      folderName = "Northbound",
      phoneName = "Northbound",
      title = "Northbound",
      author = "Author One",
      series = OnDeckSeries(name = "The Longshore Series", place = 12),
      location = "server",
    ),
  )

  @Test
  fun `matches title author series and folder name`() {
    assertEquals(listOf(books[0]), books.matching("harborlight"))
    assertEquals(listOf(books[1]), books.matching("one"))
    assertEquals(listOf(books[1]), books.matching("longshore"))
    assertEquals(listOf(books[0]), books.matching("1 Harborlight"))
    assertEquals(emptyList(), books.matching("nope"))
    assertEquals(books, books.matching(" "))
  }
}
