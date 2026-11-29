package voice.core.playback.session

import io.mockk.mockk
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.playback.session.search.book
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class PlaybackItemsTest {

  @Test
  fun `playback playlist has one item per file, not per mark`() {
    // The gapless-playback fix: a single file with many embedded marks collapses
    // to a single playlist entry so Media3 never re-opens the source at a mark
    // boundary. Marks survive only as navigation/display aids.
    val singleFileWithManyMarks = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "Intro"),
      MarkData(startMs = 12_000, name = "Chapter 1"),
    )
    val book = book(listOf(singleFileWithManyMarks))

    val playlist = book.playbackItems()

    assertEquals(expected = 1, actual = playlist.size)
    assertEquals(
      expected = MediaId.Chapter(bookId = book.id, chapterId = singleFileWithManyMarks.id),
      actual = playlist.single().mediaId,
    )
  }

  @Test
  fun `maps file position to the file playback item 1to1`() {
    val chapter = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "Intro"),
      MarkData(startMs = 12_000, name = "Chapter 1"),
    )
    val book = book(listOf(chapter))

    val playbackItem = book.playbackItemForPosition(
      chapterId = chapter.id,
      positionInChapterMs = 15_000,
    )

    // The media item spans the whole file, so a file-absolute position maps 1:1.
    assertEquals(expected = 0, actual = playbackItem?.index)
    assertEquals(expected = 15_000, actual = playbackItem?.positionInMediaItem(15_000))
    assertEquals(expected = 15_000, actual = playbackItem?.mediaId?.positionInChapter(15_000))
  }

  @Test
  fun `maps chapter duration position clamps to last ms`() {
    val chapter = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "Intro"),
      MarkData(startMs = 12_000, name = "Chapter 1"),
    )
    val book = book(listOf(chapter))

    val playbackItem = book.playbackItemForPosition(
      chapterId = chapter.id,
      positionInChapterMs = chapter.duration,
    )

    assertEquals(expected = 0, actual = playbackItem?.index)
    assertEquals(expected = 19_999, actual = playbackItem?.positionInMediaItem(chapter.duration))
  }

  @Test
  fun `indexes files across chapters`() {
    val firstChapter = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "One"),
      MarkData(startMs = 5_000, name = "Two"),
    )
    val secondChapter = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "Three"),
      MarkData(startMs = 7_000, name = "Four"),
    )
    val book = book(listOf(firstChapter, secondChapter))

    val playbackItem = book.playbackItemForPosition(
      chapterId = secondChapter.id,
      positionInChapterMs = 8_000,
    )

    assertEquals(expected = 1, actual = playbackItem?.index)
    assertEquals(expected = secondChapter.id, actual = playbackItem?.mediaId?.realChapterId)
    assertEquals(expected = 8_000, actual = playbackItem?.positionInMediaItem(8_000))
  }

  @Test
  fun `playback items carry the book title as album title next to the chapter title`() {
    // The system now-playing surfaces (media notification, Wear OS card,
    // lock screen) render media metadata: title is the chapter, so the
    // book title must ride along as the album title or the surface shows
    // a chapter with no indication of which book it belongs to.
    val chapter = chapter(
      duration = 20_000,
      MarkData(startMs = 0, name = "Intro"),
    )
    val book = book(listOf(chapter))
    val provider = MediaItemProvider(mockk(), mockk(), mockk(), mockk(), mockk(), mockk())

    val item = provider.playbackItems(book).single()

    assertEquals(expected = chapter.name, actual = item.mediaMetadata.title?.toString())
    assertEquals(expected = book.content.name, actual = item.mediaMetadata.albumTitle?.toString())
  }

  private fun chapter(
    @Suppress("SameParameterValue") duration: Long,
    vararg marks: MarkData,
  ): Chapter {
    return Chapter(
      id = ChapterId(Uuid.random().toString()),
      name = "chapter",
      duration = duration,
      fileLastModified = Instant.EPOCH,
      markData = marks.toList(),
      fileSize = 0,
    )
  }
}
