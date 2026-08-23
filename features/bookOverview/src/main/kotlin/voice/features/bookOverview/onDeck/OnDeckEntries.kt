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
