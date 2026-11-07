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
      series = OnDeckSeries(name = "The Harborlight Saga", place = 1.0),
      location = "server",
    ),
    OnDeckBook(
      folderName = "2 Harborlight War",
      phoneName = "Harborlight War",
      title = "Harborlight War",
      author = "Author Two",
      series = OnDeckSeries(name = "The Harborlight Saga", place = 2.0),
      location = "server",
    ),
    OnDeckBook(
      folderName = "Northbound",
      phoneName = "Northbound",
      title = "Northbound",
      author = "Author One",
      series = OnDeckSeries(name = "The Longshore Series", place = 12.0),
      location = "server",
    ),
    OnDeckBook(
      folderName = "Islandia",
      phoneName = "Islandia",
      title = "Islandia",
      author = "Author Three",
      location = "server",
    ),
    OnDeckBook(
      folderName = "Viking Saga",
      phoneName = "Viking Saga",
      title = "Viking Saga",
      author = "Unknown",
      location = "server",
    ),
  )

  @Test
  fun `series name match returns whole series ordered first to last`() {
    val entries = books.searchEntries("harborlight")

    val series = entries.single() as OnDeckEntry.Series
    assertEquals("The Harborlight Saga", series.name)
    assertEquals(listOf("Harborlight Dawn", "Harborlight War"), series.books.map { it.title })
  }

  @Test
  fun `series match has priority over title match`() {
    val entries = books.searchEntries("saga")

    assertEquals(2, entries.size)
    val series = entries.first() as OnDeckEntry.Series
    assertEquals("The Harborlight Saga", series.name)
    assertEquals(listOf("Harborlight Dawn", "Harborlight War"), series.books.map { it.title })
    val standalone = entries[1] as OnDeckEntry.Standalone
    assertEquals("Viking Saga", standalone.book.title)
  }

  @Test
  fun `title matches are grouped in series ordered first to last`() {
    val entries = books.searchEntries("harborlight")

    val series = entries.single() as OnDeckEntry.Series
    assertEquals("The Harborlight Saga", series.name)
    assertEquals(listOf("Harborlight Dawn", "Harborlight War"), series.books.map { it.title })
  }

  @Test
  fun `author match is grouped in its series`() {
    val entries = books.searchEntries("one")

    val series = entries.single() as OnDeckEntry.Series
    assertEquals("The Longshore Series", series.name)
    assertEquals(listOf("Northbound"), series.books.map { it.title })
  }

  @Test
  fun `folder name match is grouped in its series`() {
    val entries = books.searchEntries("1 Harborlight")

    val series = entries.single() as OnDeckEntry.Series
    assertEquals("The Harborlight Saga", series.name)
    assertEquals(listOf("Harborlight Dawn"), series.books.map { it.title })
  }

  @Test
  fun `standalone title match is not grouped`() {
    val entries = books.searchEntries("islandia")

    val standalone = entries.single() as OnDeckEntry.Standalone
    assertEquals("Islandia", standalone.book.title)
  }

  @Test
  fun `blank and unmatched queries return empty`() {
    assertEquals(emptyList(), books.searchEntries("nope"))
    assertEquals(emptyList(), books.searchEntries(" "))
    assertEquals(emptyList(), books.searchEntries(""))
  }
}
