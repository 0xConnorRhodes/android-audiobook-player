package voice.core.playback.session

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.test.Test
import kotlin.test.assertEquals

// Robolectric because building a media item touches android.net.Uri.
@RunWith(RobolectricTestRunner::class)
class WearSessionPlayerTest {

  private fun playerWith(
    items: List<MediaItem>,
    currentIndex: Int,
  ): Player {
    return mockk(relaxed = true) {
      every { getMediaItemCount() } returns items.size
      every { getCurrentMediaItemIndex() } returns currentIndex
      every { getMediaItemAt(any()) } answers { items[firstArg()] }
    }
  }

  private fun chapter(id: String): MediaItem = MediaItem.Builder().setMediaId(id).build()

  private fun sentinelPlaylist(): List<MediaItem> {
    val uri = Uri.parse("android.resource://com.connor.audiobook_player/raw/wear_sentinel")
    return listOf(
      sentinelItem(SENTINEL_BEFORE_ID, uri),
      chapter("ch1"),
      sentinelItem(SENTINEL_AFTER_ID, uri),
    )
  }

  @Test
  fun `session presents the wrapped player's real playlist unchanged`() {
    // The sentinels are real playlist items now (MediaItemProvider
    // .playbackItems); the session player fabricates nothing, so the
    // facts the Wear companion derives arrow availability from are the
    // real ones: active item 1 of 3, a neighbour on both sides.
    val sessionPlayer = WearSessionPlayer(playerWith(sentinelPlaylist(), currentIndex = 1))
    assertEquals(3, sessionPlayer.mediaItemCount)
    assertEquals(1, sessionPlayer.currentMediaItemIndex)
    assertEquals(SENTINEL_BEFORE_ID, sessionPlayer.getMediaItemAt(0).mediaId)
    assertEquals("ch1", sessionPlayer.getMediaItemAt(1).mediaId)
    assertEquals(SENTINEL_AFTER_ID, sessionPlayer.getMediaItemAt(2).mediaId)
  }

  @Test
  fun `controller seek to a sentinel clamps to the nearest chapter`() {
    val delegate = playerWith(sentinelPlaylist(), currentIndex = 1)
    val sessionPlayer = WearSessionPlayer(delegate)
    sessionPlayer.seekTo(0, 0L)
    verify { delegate.seekTo(1, 0L) }
    sessionPlayer.seekTo(2, 0L)
    verify { delegate.seekTo(1, 0L) }
    sessionPlayer.seekToDefaultPosition(0)
    verify { delegate.seekToDefaultPosition(1) }
    sessionPlayer.seekToDefaultPosition(2)
    verify { delegate.seekToDefaultPosition(1) }
  }

  @Test
  fun `controller seek to a chapter passes through`() {
    val uri = Uri.parse("android.resource://com.connor.audiobook_player/raw/wear_sentinel")
    val delegate = playerWith(
      listOf(
        sentinelItem(SENTINEL_BEFORE_ID, uri),
        chapter("ch1"),
        chapter("ch2"),
        sentinelItem(SENTINEL_AFTER_ID, uri),
      ),
      currentIndex = 1,
    )
    val sessionPlayer = WearSessionPlayer(delegate)
    sessionPlayer.seekTo(2, 500L)
    verify { delegate.seekTo(2, 500L) }
  }

  @Test
  fun `sentinel items carry the playable uri and the library flags`() {
    // The Wear companion's bridging resolves the playlist's items; a
    // sentinel without a playable URI, or without the flags the library
    // layer requires, is dropped from the bridged timeline.
    val uri = Uri.parse("android.resource://com.connor.audiobook_player/raw/wear_sentinel")
    val item = sentinelItem(SENTINEL_BEFORE_ID, uri)
    assertEquals(SENTINEL_BEFORE_ID, item.mediaId)
    assertEquals(uri.toString(), item.localConfiguration?.uri?.toString())
    assertEquals(true, item.mediaMetadata.isPlayable)
    assertEquals(false, item.mediaMetadata.isBrowsable)
  }
}
