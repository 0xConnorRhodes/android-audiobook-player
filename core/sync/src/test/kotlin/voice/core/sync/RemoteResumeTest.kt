package voice.core.sync

import voice.core.data.ChapterId
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RemoteResumeTest {

  private val intro = ChapterId("file:///a/Book/01%20Intro.mp3")
  private val ch1 = ChapterId("file:///a/Book/02%20Chapter%201.mp3")
  private val ch2 = ChapterId("file:///a/Book/03%20Chapter%202.mp3")
  private val chapters = listOf(intro, ch1, ch2)
  private val since = Instant.parse("2026-08-01T00:00:00Z")

  private fun progress(positionMs: Long, finished: Boolean, updatedAt: String) =
    ProgressResult(positionMs = positionMs, speed = 1f, finished = finished, updatedAt = updatedAt)

  @Test
  fun latestUnfinishedDocWins() {
    val remote = mapOf(
      intro to progress(140_000, false, "2026-08-02T00:00:00Z"),
      ch1 to progress(5_000, false, "2026-08-02T00:00:05+00:00"),
    )
    assertEquals(
      RemoteResume(ch1, 5_000, Instant.parse("2026-08-02T00:00:05Z")),
      latestRemoteResume(remote, chapters, since),
    )
  }

  @Test
  fun finishedDocResumesAtNextChapterStart() {
    val remote = mapOf(
      intro to progress(140_000, false, "2026-08-02T00:00:00Z"),
      ch1 to progress(0, true, "2026-08-02T00:10:00Z"),
    )
    assertEquals(
      RemoteResume(ch2, 0, Instant.parse("2026-08-02T00:10:00Z")),
      latestRemoteResume(remote, chapters, since),
    )
  }

  @Test
  fun finishedLastChapterStaysPut() {
    val remote = mapOf(ch2 to progress(0, true, "2026-08-02T00:00:00Z"))
    assertEquals(ch2, latestRemoteResume(remote, chapters, since)?.chapterId)
  }

  @Test
  fun nothingNewerThanLocal() {
    val remote = mapOf(ch1 to progress(5_000, false, "2026-07-31T00:00:00Z"))
    assertNull(latestRemoteResume(remote, chapters, since))
  }
}
