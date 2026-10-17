package voice.features.playbackScreen

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.runner.RunWith
import voice.core.data.BookId
import voice.core.data.ChapterId
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
class SeekHistoryStoreTest {

  private val store = SeekHistoryStore(ApplicationProvider.getApplicationContext())

  @Test
  fun addAndEntriesNewestFirstWithDedupAndCap() {
    val bookId = BookId("book1")
    val chapterA = ChapterId("a")
    val chapterB = ChapterId("b")

    assertEquals(emptyList(), store.entries(bookId))

    store.add(bookId, SeekHistoryEntry(chapterA, 60_000))
    store.add(bookId, SeekHistoryEntry(chapterB, 120_000))
    assertEquals(
      listOf(chapterB to 120_000L, chapterA to 60_000L),
      store.entries(bookId).map { it.chapterId to it.positionInChapterMs },
    )

    // Near-duplicate in the same chapter replaces instead of duplicating.
    store.add(bookId, SeekHistoryEntry(chapterB, 120_500))
    assertEquals(2, store.entries(bookId).size)

    // Non-positive positions are skipped.
    store.add(bookId, SeekHistoryEntry(chapterB, 0))
    assertEquals(2, store.entries(bookId).size)

    // The list is capped; the newest entries survive.
    repeat(30) { store.add(bookId, SeekHistoryEntry(ChapterId("c$it"), it * 10_000L)) }
    assertEquals(20, store.entries(bookId).size)
    assertEquals("c29", store.entries(bookId).first().chapterId.value)
  }

  @Test
  fun entriesArePerBook() {
    val book1 = BookId("book1")
    val book2 = BookId("book2")
    store.add(book1, SeekHistoryEntry(ChapterId("a"), 1_000))
    assertEquals(1, store.entries(book1).size)
    assertEquals(0, store.entries(book2).size)
  }
}
