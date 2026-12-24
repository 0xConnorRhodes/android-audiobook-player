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

  private fun provider(): MediaItemProvider {
    val application = mockk<Application> {
      every { packageName } returns "com.connor.audiobook_player"
    }
    return MediaItemProvider(mockk(), application, mockk(), mockk(), mockk(), mockk())
  }

  private fun chapter(): Chapter {
    return Chapter(
      id = ChapterId(Uuid.random().toString()),
      name = "chapter",
      duration = 20_000,
      fileLastModified = Instant.EPOCH,
      markData = listOf(MarkData(startMs = 0, name = "Intro")),
      fileSize = 0,
    )
  }

  @Test
  fun `playback items carry the book title as album title next to the chapter title`() {
    // The system now-playing surfaces (media notification, Wear OS card,
    // lock screen) render media metadata: the title is the chapter, so
    // the book title must ride along as the album title or the surface
    // shows a chapter with no indication of which book it belongs to.
    val chapter = chapter()
    val book = book(listOf(chapter))

    // Index 1: playbackItems wraps the chapters in the Wear sentinels.
    val item = provider().playbackItems(book)[1]

    assertEquals(expected = chapter.name, actual = item.mediaMetadata.title?.toString())
    assertEquals(expected = book.content.name, actual = item.mediaMetadata.albumTitle?.toString())
  }

  @Test
  fun `playback items wrap the chapters in real sentinel items`() {
    // The Wear companion's bridged-timeline recompute only credits real
    // playlist windows, so the playlist itself must carry a sentinel on
    // each side of the chapters (the fabricated-timeline sentinels of
    // v75 to v77 were dropped by the recompute and skip-forward stayed
    // greyed). The sentinels are the same items the library resolves.
    val book = book(listOf(chapter(), chapter()))

    val items = provider().playbackItems(book)

    assertEquals(expected = 4, actual = items.size)
    assertEquals(expected = SENTINEL_BEFORE_ID, actual = items.first().mediaId)
    assertEquals(expected = SENTINEL_AFTER_ID, actual = items.last().mediaId)
    for (sentinel in listOf(items.first(), items.last())) {
      assertEquals(
        expected = "android.resource://com.connor.audiobook_player/raw/wear_sentinel",
        actual = sentinel.localConfiguration?.uri?.toString(),
      )
      assertEquals(expected = true, actual = sentinel.mediaMetadata.isPlayable)
      assertEquals(expected = false, actual = sentinel.mediaMetadata.isBrowsable)
    }
  }

  @Test
  fun `wear sentinel items resolve through the library provider`() {
    // The playlist carries a real sentinel item on each side of the
    // chapters (see playbackItems). A consumer resolving the playlist's
    // items through the library (the Wear companion's bridging) drops
    // items the provider cannot resolve, collapsing the bridged
    // timeline to the real chapters alone; the sentinels must therefore
    // resolve here, identical to the playlist entries.
    val provider = provider()

    runBlocking {
      for (id in listOf(SENTINEL_BEFORE_ID, SENTINEL_AFTER_ID)) {
        val item = provider.item(id)
        assertEquals(expected = id, actual = item?.mediaId)
        assertEquals(
          expected = "android.resource://com.connor.audiobook_player/raw/wear_sentinel",
          actual = item?.localConfiguration?.uri?.toString(),
        )
        assertEquals(expected = false, actual = item?.mediaMetadata?.isBrowsable)
        assertEquals(expected = true, actual = item?.mediaMetadata?.isPlayable)
      }
    }
  }
}
