package voice.features.bookOverview.onDeck

import voice.core.sync.OnDeckBook
import voice.core.sync.OnDeckSeries
import kotlin.test.Test
import kotlin.test.assertEquals

class OnDeckEntriesTest {

  private fun book(
    title: String,
    series: OnDeckSeries? = null,
    author: String = "Author",
    next: Boolean = false,
  ) = OnDeckBook(
    folderName = title,
    phoneName = title,
    title = title,
    author = author,
    series = series,
    location = "server",
    next = next,
  )

  @Test
  fun `next filter yields a flat sorted list without series grouping`() {
    val books = listOf(
      book("Harborlight Dawn", OnDeckSeries(name = "The Harborlight Saga", place = 1.0), next = true),
      book("Harborlight War", OnDeckSeries(name = "The Harborlight Saga", place = 2.0)),
      book("Amsterdam"),
      book("Tagged Standalone", next = true),
    )

    val entries = books.filter { it.next }.nextEntries()

    assertEquals(
      listOf(
        OnDeckEntry.Standalone(book("Harborlight Dawn", OnDeckSeries(name = "The Harborlight Saga", place = 1.0), next = true)).key,
        OnDeckEntry.Standalone(book("Tagged Standalone", next = true)).key,
      ),
      entries.map { it.key },
    )
  }

  @Test
  fun `groups by series name and sorts books by place first to last`() {
    val entries = listOf(
      book("Harborlight War", OnDeckSeries(name = "The Harborlight Saga", place = 2.0)),
      book("Harborlight Legacy", OnDeckSeries(name = "The Harborlight Saga", place = 3.0)),
      book("Harborlight Dawn", OnDeckSeries(name = "The Harborlight Saga", place = 1.0)),
    ).seriesEntries()

    val series = entries.single() as OnDeckEntry.Series
    assertEquals(listOf("Harborlight Dawn", "Harborlight War", "Harborlight Legacy"), series.books.map { it.title })
  }

  @Test
  fun `books without place sort last within a series`() {
    val entries = listOf(
      book("Unnumbered", OnDeckSeries(name = "The Longshore Series")),
      book("Second", OnDeckSeries(name = "The Longshore Series", place = 2.0)),
      book("First", OnDeckSeries(name = "The Longshore Series", place = 1.0)),
    ).seriesEntries()

    val series = entries.single() as OnDeckEntry.Series
    assertEquals(listOf("First", "Second", "Unnumbered"), series.books.map { it.title })
  }

  @Test
  fun `series and standalone books are sorted together by name`() {
    val entries = listOf(
      book("Zodiac", OnDeckSeries(name = "Zodiac Series", place = 1.0)),
      book("Amsterdam"),
      book("Longshore Book", OnDeckSeries(name = "B Longshore", place = 1.0)),
    ).seriesEntries()

    assertEquals(
      listOf(
        OnDeckEntry.Standalone(book("Amsterdam")).key,
        OnDeckEntry.Series("B Longshore", listOf()).key,
        OnDeckEntry.Series("Zodiac Series", listOf()).key,
      ),
      entries.map { it.key },
    )
  }

  @Test
  fun `fractional places sort between whole places`() {
    val entries = listOf(
      book("Main", OnDeckSeries(name = "Malazan", place = 1.0)),
      book("Novella", OnDeckSeries(name = "Malazan", place = 1.5)),
      book("Second", OnDeckSeries(name = "Malazan", place = 2.0)),
    ).seriesEntries()

    val series = entries.single() as OnDeckEntry.Series
    assertEquals(listOf("Main", "Novella", "Second"), series.books.map { it.title })
  }

  @Test
  fun `series name matching is case insensitive`() {
    val entries = listOf(
      book("A", OnDeckSeries(name = "longshore", place = 2.0)),
      book("B", OnDeckSeries(name = "The Longshore Series", place = 1.0)),
    ).seriesEntries()

    val series = entries.single() as OnDeckEntry.Series
    assertEquals(listOf("B", "A"), series.books.map { it.title })
  }

  @Test
  fun `blank series name is standalone`() {
    val entries = listOf(
      book("A", OnDeckSeries(name = " ")),
      book("B"),
    ).seriesEntries()

    assertEquals(
      listOf(
        OnDeckEntry.Standalone(book("A")).key,
        OnDeckEntry.Standalone(book("B")).key,
      ),
      entries.map { it.key },
    )
  }
}
