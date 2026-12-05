package voice.core.playback.session

import android.app.Application
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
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

  @Test
  fun `wear sentinel items resolve through the library provider`() {
    // The session timeline carries a sentinel window on each side of
    // the chapters (WearSessionPlayer). A consumer resolving the
    // timeline's items through the library (the Wear companion's
    // bridging) drops items the provider cannot resolve, collapsing
    // the bridged timeline to the real chapters alone; the sentinels
    // must therefore resolve here, with the same playable URI the
    // timeline items carry.
    val application = mockk<Application> {
      every { packageName } returns "de.ph1b.audiobook"
    }
    val provider = MediaItemProvider(mockk(), application, mockk(), mockk(), mockk(), mockk())

    runBlocking {
      for (id in listOf(SENTINEL_BEFORE_ID, SENTINEL_AFTER_ID)) {
        val item = provider.item(id)
        assertEquals(expected = id, actual = item?.mediaId)
        assertEquals(
          expected = "android.resource://de.ph1b.audiobook/raw/wear_sentinel",
          actual = item?.localConfiguration?.uri?.toString(),
        )
        assertEquals(expected = false, actual = item?.mediaMetadata?.isBrowsable)
        assertEquals(expected = true, actual = item?.mediaMetadata?.isPlayable)
      }
    }
  }
}
