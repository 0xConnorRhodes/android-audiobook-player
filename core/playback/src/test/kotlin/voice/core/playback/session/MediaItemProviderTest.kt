package voice.core.playback.session

import io.mockk.mockk
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.playback.session.search.book
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

// Robolectric because building a media item touches android.net.Uri.
@RunWith(RobolectricTestRunner::class)
class MediaItemProviderTest {

  @Test
  fun `playback items carry the book title as album title next to the chapter title`() {
    // The system now-playing surfaces (media notification, Wear OS card,
    // lock screen) render media metadata: the title is the chapter, so
    // the book title must ride along as the album title or the surface
    // shows a chapter with no indication of which book it belongs to.
    val chapter = Chapter(
      id = ChapterId(Uuid.random().toString()),
      name = "chapter",
      duration = 20_000,
      fileLastModified = Instant.EPOCH,
      markData = listOf(MarkData(startMs = 0, name = "Intro")),
      fileSize = 0,
    )
    val book = book(listOf(chapter))
    val provider = MediaItemProvider(mockk(), mockk(), mockk(), mockk(), mockk(), mockk())

    val item = provider.playbackItems(book).single()

    assertEquals(expected = chapter.name, actual = item.mediaMetadata.title?.toString())
    assertEquals(expected = book.content.name, actual = item.mediaMetadata.albumTitle?.toString())
  }
}
