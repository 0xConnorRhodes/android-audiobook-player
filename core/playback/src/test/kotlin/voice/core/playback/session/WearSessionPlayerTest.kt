package voice.core.playback.session

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WearSessionPlayerTest {

  /** Minimal timeline with one period per window, like a chapter playlist. */
  private class ChapterTimeline(private val mediaIds: List<String>) : Timeline() {
    override fun getWindowCount(): Int = mediaIds.size
    override fun getPeriodCount(): Int = mediaIds.size

    override fun getWindow(
      windowIndex: Int,
      window: Window,
      defaultPositionProjectionUs: Long,
    ): Window {
      window.uid = "uid-$windowIndex"
      window.mediaItem = MediaItem.Builder().setMediaId(mediaIds[windowIndex]).build()
      window.firstPeriodIndex = windowIndex
      window.lastPeriodIndex = windowIndex
      window.durationUs = 60 * C.MICROS_PER_SECOND
      window.isSeekable = true
      window.isDynamic = false
      window.defaultPositionUs = 0L
      window.positionInFirstPeriodUs = 0L
      return window
    }

    override fun getPeriod(
      periodIndex: Int,
      period: Period,
      setIds: Boolean,
    ): Period {
      return period.set(periodIndex.toLong(), "uid-$periodIndex", periodIndex, 60 * C.MICROS_PER_SECOND, 0L)
    }

    override fun getIndexOfPeriod(uid: Any): Int {
      val index = mediaIds.indices.firstOrNull { "uid-$it" == uid } ?: return C.INDEX_UNSET
      return index
    }

    override fun getUidOfPeriod(periodIndex: Int): Any = "uid-$periodIndex"
  }

  private fun playerWith(
    timeline: Timeline,
    currentIndex: Int,
  ): Player {
    return mockk(relaxed = true) {
      every { getCurrentTimeline() } returns timeline
      every { getCurrentMediaItemIndex() } returns currentIndex
      every { getCurrentPeriodIndex() } returns currentIndex
    }
  }

  @Test
  fun `single chapter gains a sentinel on both sides`() {
    val sessionPlayer = WearSessionPlayer(playerWith(ChapterTimeline(listOf("ch1")), currentIndex = 0))
    val timeline = sessionPlayer.currentTimeline
    assertEquals(3, timeline.windowCount)
    assertEquals(3, timeline.periodCount)
    // The facts the Wear companion derives arrow availability from:
    // active item 1 of 3 - a neighbour exists on both sides.
    assertEquals(1, sessionPlayer.currentMediaItemIndex)
    assertTrue(sessionPlayer.currentMediaItemIndex > 0)
    assertTrue(sessionPlayer.currentMediaItemIndex < timeline.windowCount - 1)
    assertEquals("voice.wear.sentinel.before", sessionPlayer.getMediaItemAt(0).mediaId)
    assertEquals("ch1", sessionPlayer.getMediaItemAt(1).mediaId)
    assertEquals("voice.wear.sentinel.after", sessionPlayer.getMediaItemAt(2).mediaId)
  }

  @Test
  fun `last chapter still has a next window`() {
    val sessionPlayer = WearSessionPlayer(
      playerWith(ChapterTimeline(listOf("ch1", "ch2", "ch3")), currentIndex = 2),
    )
    assertEquals(5, sessionPlayer.currentTimeline.windowCount)
    assertEquals(3, sessionPlayer.currentMediaItemIndex)
    assertEquals("ch3", sessionPlayer.getMediaItemAt(3).mediaId)
    assertEquals("voice.wear.sentinel.after", sessionPlayer.getMediaItemAt(4).mediaId)
  }

  @Test
  fun `controller seek to the after sentinel clamps to the last chapter`() {
    val delegate = playerWith(ChapterTimeline(listOf("ch1", "ch2", "ch3")), currentIndex = 2)
    val sessionPlayer = WearSessionPlayer(delegate)
    sessionPlayer.seekTo(4, 0L)
    verify { delegate.seekTo(2, 0L) }
    sessionPlayer.seekTo(0, 0L)
    verify { delegate.seekTo(0, 0L) }
  }

  @Test
  fun `timeline changed events reach listeners in sentinel space`() {
    // Regression: MediaSessionImpl pairs the onTimelineChanged timeline
    // with the (shifted) current index and PlayerInfo.build() throws
    // when index >= that timeline's window count. On the real session
    // path that killed setMediaItems for a 1-chapter book and playback
    // never started. Listeners must see the sentinel timeline.
    val delegate = playerWith(ChapterTimeline(listOf("ch1")), currentIndex = 0)
    val sessionPlayer = WearSessionPlayer(delegate)
    var received: Timeline? = null
    val target = object : Player.Listener {
      override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        received = timeline
      }
    }
    sessionPlayer.addListener(target)
    val slot = io.mockk.slot<Player.Listener>()
    verify { delegate.addListener(capture(slot)) }
    slot.captured.onTimelineChanged(ChapterTimeline(listOf("ch1")), Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED)
    assertEquals(3, received?.windowCount)
    assertEquals(1, sessionPlayer.currentMediaItemIndex)
  }

  @Test
  fun `position discontinuity int overload passes through, PositionInfo overload shifts`() {
    // Regression: Player.Listener has two onPositionDiscontinuity
    // overloads. Translating by name alone cast the int reason of the
    // deprecated overload to PositionInfo and crashed the app with a
    // ClassCastException on the first controller seek.
    val delegate = playerWith(ChapterTimeline(listOf("ch1")), currentIndex = 0)
    val sessionPlayer = WearSessionPlayer(delegate)
    var intReason: Int? = null
    var newIndex: Int? = null
    val target = object : Player.Listener {
      @Deprecated("deprecated overload, exercised on purpose")
      override fun onPositionDiscontinuity(reason: Int) {
        intReason = reason
      }

      override fun onPositionDiscontinuity(
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int,
      ) {
        newIndex = newPosition.mediaItemIndex
      }
    }
    sessionPlayer.addListener(target)
    val slot = io.mockk.slot<Player.Listener>()
    verify { delegate.addListener(capture(slot)) }
    @Suppress("DEPRECATION")
    slot.captured.onPositionDiscontinuity(Player.DISCONTINUITY_REASON_SEEK)
    assertEquals(Player.DISCONTINUITY_REASON_SEEK, intReason)
    val info = Player.PositionInfo(null, 0, null, null, 0, 0L, 0L, C.INDEX_UNSET, C.INDEX_UNSET)
    slot.captured.onPositionDiscontinuity(info, info, Player.DISCONTINUITY_REASON_SEEK)
    assertEquals(1, newIndex)
  }

  @Test
  fun `empty timeline passes through unchanged`() {
    val sessionPlayer = WearSessionPlayer(playerWith(ChapterTimeline(emptyList()), currentIndex = 0))
    assertEquals(0, sessionPlayer.currentTimeline.windowCount)
    assertEquals(0, sessionPlayer.currentMediaItemIndex)
  }
}
