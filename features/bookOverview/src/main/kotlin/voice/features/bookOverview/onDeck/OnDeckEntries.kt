package voice.features.bookOverview.onDeck

import voice.core.sync.OnDeckBook

internal sealed interface OnDeckEntry {
  val key: String

  data class Series(val name: String, val books: List<OnDeckBook>) : OnDeckEntry {
    override val key: String get() = "series:$name"
  }

  data class Standalone(val book: OnDeckBook) : OnDeckEntry {
    override val key: String get() = "book:${book.folderName}"
  }
}

internal fun List<OnDeckBook>.searchEntries(query: String): List<OnDeckEntry> {
  val needle = query.trim()
  if (needle.isEmpty()) return emptyList()
  val seriesMatches = filter { book ->
    val name = book.series?.name?.trim()
    !name.isNullOrEmpty() && name.contains(needle, ignoreCase = true)
  }
  val bookMatches = filter { book ->
    book.title.contains(needle, ignoreCase = true) ||
      book.author.contains(needle, ignoreCase = true) ||
      book.folderName.contains(needle, ignoreCase = true) ||
      book.phoneName.contains(needle, ignoreCase = true)
  }
  return seriesMatches.seriesEntries() + bookMatches.filterNot { it in seriesMatches }.seriesEntries()
}

/** Flat book list for the Next filter — no series grouping, sorted by title. */
internal fun List<OnDeckBook>.nextEntries(): List<OnDeckEntry> {
  return sortedBy { it.title.lowercase() }
    .map { OnDeckEntry.Standalone(it) }
}

internal fun List<OnDeckBook>.seriesEntries(): List<OnDeckEntry> {
  val displayNames = LinkedHashMap<String, String>()
  val grouped = LinkedHashMap<String, MutableList<OnDeckBook>>()
  val standalone = mutableListOf<OnDeckBook>()
  for (book in this) {
    val name = book.series?.name?.trim()
    if (name.isNullOrEmpty()) {
      standalone += book
    } else {
      val key = name.lowercase()
      displayNames.putIfAbsent(key, name)
      grouped.getOrPut(key) { mutableListOf() } += book
    }
  }
  val series = grouped.map { (key, books) ->
    OnDeckEntry.Series(
      name = displayNames.getValue(key),
      books = books.sortedWith(
        compareBy<OnDeckBook> { it.series?.place ?: Double.MAX_VALUE }
          .thenBy { it.title.lowercase() },
      ),
    )
  }
  return (series + standalone.map { OnDeckEntry.Standalone(it) })
    .sortedBy { entry ->
      when (entry) {
        is OnDeckEntry.Series -> entry.name.lowercase()
        is OnDeckEntry.Standalone -> entry.book.title.lowercase()
      }
    }
}
