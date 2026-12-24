package voice.core.playback.player

import android.app.Application
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.test.utils.FakeMediaSource
import androidx.media3.test.utils.FakeTimeline
import androidx.media3.test.utils.TestExoPlayerBuilder
import androidx.media3.test.utils.robolectric.TestPlayerRunHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.runner.RunWith
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.ChapterMark
import voice.core.data.MarkData
import voice.core.logging.api.LogWriter
import voice.core.logging.api.Logger
import voice.core.playback.MemoryDataStore
import voice.core.playback.PlaybackActive
import voice.core.playback.session.MediaItemProvider
import voice.core.playback.session.SENTINEL_AFTER_ID
import voice.core.playback.session.SENTINEL_BEFORE_ID
import voice.core.playback.session.realChapterId
import voice.core.playback.session.search.book
import voice.core.playback.session.toMediaIdOrNull
import voice.core.sleeptimer.SleepTimer
import voice.core.sleeptimer.SleepTimerMode
import voice.core.sleeptimer.SleepTimerState
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class VoicePlayerTest {

  init {
    Logger.install(
      object : LogWriter {
        override fun log(
          severity: Logger.Severity,
          message: String,
          throwable: Throwable?,
        ) {
          println("$severity: $message")
          throwable?.printStackTrace()
        }
      },
    )
  }

  private val seekTimeStore = MemoryDataStore(2)
  private val autoRewindAmountStore = MemoryDataStore(2)

  private val internalPlayer = TestExoPlayerBuilder(ApplicationProvider.getApplicationContext())
    .setMediaSourceFactory(
      mockk {
        every { createMediaSource(any()) } answers {
          val mediaItem = arg<MediaItem>(0)
          val mediaId = mediaItem.mediaId
          // The playlist leads and ends with the Wear sentinels, which are
          // real items but not chapters: serve them the bundled silence's
          // duration (250 ms) so the fake timeline has the real shape.
          val durationMs = if (mediaId == SENTINEL_BEFORE_ID || mediaId == SENTINEL_AFTER_ID) {
            250L
          } else {
            currentBook.chapters.single {
              it.id == mediaId.toMediaIdOrNull()!!.realChapterId
            }.duration
          }
          FakeMediaSource(
            FakeTimeline(
              FakeTimeline.TimelineWindowDefinition.Builder()
                .setPeriodCount(1)
                .setSeekable(true)
                .setDurationUs(TimeUnit.MILLISECONDS.toMicros(durationMs))
                .setMediaItem(mediaItem)
                .build(),
            ),
          )
        }
      },
    )
    .build()

  private val scope = TestScope()

  // VoicePlayer launches its init collectors (skip silence tuning,
  // sleep timer state) on this scope for the app's whole lifetime.
  // Hanging them off the TestScope makes runTest wait on them forever
  // and fail the test after 1m. Same scheduler as [scope], so the
  // test's advanceUntilIdle/runCurrent still drive them; torn down in
  // [tearDown].
  private val playerScope =
    CoroutineScope(SupervisorJob() + StandardTestDispatcher(scope.testScheduler))

  @After
  fun tearDown() {
    playerScope.cancel()
  }
  private val mediaItemProvider = MediaItemProvider(
    mockk(),
    mockk<Application> {
      every { packageName } returns "com.connor.audiobook_player"
    },
    mockk(),
    mockk(),
    mockk(),
    mockk(),
  )
  private val bookId = BookId(Uuid.random().toString())
  private lateinit var currentBook: Book
  private val sleepTimer = FakeSleepTimer()
  private val player = VoicePlayer(
    player = internalPlayer,
    repo = mockk {
      coEvery { get(bookId) } answers { currentBook }
      coEvery { updateBook(any(), any()) } just Runs
    },
    currentBookStoreId = mockk {
      every { data } returns flowOf(bookId)
    },
    seekTimeStore = seekTimeStore,
    autoRewindAmountStore = autoRewindAmountStore,
    skipSilenceTuningStore = MemoryDataStore(voice.core.data.SkipSilenceTuning.DEFAULT),
    scope = playerScope,
    mediaItemProvider = mediaItemProvider,
    volumeGain = mockk(relaxed = true),
    sleepTimer = sleepTimer,
    analytics = mockk(relaxed = true),
    couchSync = mockk(relaxed = true),
    remotePositionPrompter = mockk(relaxed = true),
    playbackActive = PlaybackActive(),
  )

  @Test
  fun `getAvailableCommands keeps seek in current media item so Wear position seeks are not dropped`() =
    scope.runTest {
      setMediaItems(
        listOf(
          chapter(
            ChapterMark(startMs = 0, endMs = 20_000, name = null),
          ),
        ),
      )

      player.prepare()
      awaitReady()

      // The wrapped ExoPlayer advertises seek-within-item for a seekable window,
      // which the system maps to PlaybackState ACTION_SEEK_TO (the notification bar).
      assertTrue(
        internalPlayer.getAvailableCommands().contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
      )
      // VoicePlayer must keep it advertised: the system maps it to
      // PlaybackState ACTION_SEEK_TO, and Media3's legacy stub silently
      // drops onSeekTo position seeks (the Wear OS media card's seek-back)
      // when the command is not available. Removing it in v69 broke the
      // watch's back button while its skip-forward kept working.
      assertTrue(
        player.getAvailableCommands().contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
      )
    }

  @Test
  fun `seekToNext is the wear 30 second seek, clamped to the current chapter`() = scope.runTest {
    // The skip-to-next entry points are what the Wear OS card's arrows
    // dispatch: a fixed 30s seek (the configured in-app seek time, set to
    // 7 here, does not apply), clamped at the current file's end instead
    // of crossing into the next file.
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 49_999, name = null),
          ChapterMark(startMs = 50_000, endMs = 100_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 49_999, name = null),
          ChapterMark(startMs = 50_000, endMs = 100_000, name = null),
        ),
      ),
    )

    seekTimeStore.updateData { 7 }

    player.prepare()
    awaitReady()
    player.shouldHavePosition(1, 0)

    player.seekToNext()
    player.shouldHavePosition(1, 30_000)

    player.seekToNextMediaItem()
    player.shouldHavePosition(1, 60_000)

    player.seekTo(1, 85_000)
    player.seekToNext()
    // Clamped at the file's end (ExoPlayer reports a seek to the exact
    // end as duration - 1); crucially it does not cross into file two.
    player.shouldHavePosition(1, 99_999)
  }

  @Test
  fun `wear seek commands are available even for a single chapter`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 100_000, name = null),
        ),
      ),
    )

    player.prepare()
    awaitReady()

    // A single-file book has no neighbouring timeline window; the Wear
    // card's arrows must still be enabled (the seeks clamp in place).
    assertTrue(player.hasNextMediaItem())
    assertTrue(player.hasPreviousMediaItem())
    assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
    assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM))
    assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
    assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))
  }

  @Test
  fun `seekToPrevious is the wear 30 second seek, clamped to the current chapter`() = scope.runTest {
    // Fixed 30s back (not the configured seek time of 5), clamped at the
    // current file's start instead of crossing into the previous file.
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 49_999, name = null),
          ChapterMark(startMs = 50_000, endMs = 100_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 49_999, name = null),
          ChapterMark(startMs = 50_000, endMs = 100_000, name = null),
        ),
      ),
    )

    seekTimeStore.updateData { 5 }

    player.seekTo(2, 45_000)
    player.prepare()
    awaitReady()
    player.shouldHavePosition(2, 45_000)

    player.seekToPrevious()
    player.shouldHavePosition(2, 15_000)

    player.seekToPreviousMediaItem()
    player.shouldHavePosition(2, 0)

    player.seekToPrevious()
    player.shouldHavePosition(2, 0)
  }

  @Test
  fun `forceSeekToNext jumps to chapter marks`() = scope.runTest {
    // Two files, two marks each -> four marks total. Skip-to-next jumps
    // mark-to-mark even though the playlist is only two (file) media items.
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
      ),
    )

    player.prepare()
    awaitReady()
    player.shouldHavePosition(1, 0)

    player.forceSeekToNext()
    player.shouldHavePosition(1, 12_000)

    player.forceSeekToNext()
    player.shouldHavePosition(2, 0)

    player.forceSeekToNext()
    player.shouldHavePosition(2, 12_000)

    // Past the last mark: no-op.
    player.forceSeekToNext()
    player.shouldHavePosition(2, 12_000)
  }

  @Test
  fun `forceSeekToPrevious jumps to chapter marks`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
      ),
    )

    player.seekTo(2, 18_000)
    player.prepare()
    awaitReady()
    player.shouldHavePosition(2, 18_000)

    // >2s into the current mark: restart it.
    player.forceSeekToPrevious()
    player.shouldHavePosition(2, 12_000)

    player.forceSeekToPrevious()
    player.shouldHavePosition(2, 0)

    player.forceSeekToPrevious()
    player.shouldHavePosition(1, 12_000)

    player.forceSeekToPrevious()
    player.shouldHavePosition(1, 0)
  }

  @Test
  fun `forceSeekToPrevious jumps to previous chapter when in the 2s window`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
      ),
    )

    player.seekTo(2, 1_000)
    player.prepare()
    awaitReady()
    player.shouldHavePosition(2, 1_000)

    // Within 2s of the current mark start -> jump to the previous mark.
    player.forceSeekToPrevious()
    player.shouldHavePosition(1, 12_000)

    player.seekTo(1, 1_000)
    player.forceSeekToPrevious()
    player.shouldHavePosition(1, 0)
  }

  @Test
  fun `forceSeekToPrevious jumps to chapter start when outside the 2s window`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
      ),
    )

    player.seekTo(2, 3_000)
    player.prepare()
    awaitReady()
    player.shouldHavePosition(2, 3_000)

    // >2s into the current mark -> restart it.
    player.forceSeekToPrevious()
    player.shouldHavePosition(2, 0)

    player.seekTo(2, 1_000)
    player.forceSeekToPrevious()
    player.shouldHavePosition(1, 12_000)
  }

  @Test
  fun `setBook resumes inside matching chapter mark`() = scope.runTest {
    val chapter = chapter(
      ChapterMark(startMs = 0, endMs = 11_999, name = null),
      ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
    )
    setMediaItems(
      chapters = listOf(chapter),
      currentChapter = chapter,
      positionInChapter = 15_000,
    )

    player.prepare()
    awaitReady()

    // The file media item spans the whole file, so a file-absolute resume
    // position maps 1:1 onto the media-item position.
    player.shouldHavePosition(1, 15_000)
  }

  @Test
  fun `setBook on already-live book keeps current prepare`() = scope.runTest {
    val chapter = chapter(
      ChapterMark(startMs = 0, endMs = 20_000, name = null),
    )
    setMediaItems(
      chapters = listOf(chapter),
      currentChapter = chapter,
      positionInChapter = 15_000,
    )

    player.prepare()
    awaitReady()
    player.shouldHavePosition(1, 15_000)

    // A redundant setMediaItem for the same book (prewarm race, session
    // resumption, widget playCurrent) must not re-set the playlist: the live
    // prepare stays and the player keeps its position instead of jumping to
    // the (stale) stored content position.
    setMediaItems(
      chapters = listOf(chapter),
      currentChapter = chapter,
      positionInChapter = 3_000,
    )

    player.shouldHavePosition(1, 15_000)
  }

  @Test
  fun `end of chapter sleep timer pauses at start of next chapter mark`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 1_000, name = null),
          ChapterMark(startMs = 1_000, endMs = 2_000, name = null),
        ),
      ),
    )

    player.prepare()
    awaitReady()
    sleepTimer.enable(SleepTimerMode.EndOfChapter)

    TestPlayerRunHelper.play(internalPlayer).untilPlayWhenReadyIs(false)

    // Paused at the start of the second mark (still inside the single file media
    // item), detected via a PlayerMessage rather than a media-item transition.
    player.shouldHavePosition(1, 1_000)
    assertFalse(player.playWhenReady)
    assertEquals(expected = SleepTimerState.Disabled, actual = sleepTimer.state.value)
  }

  @Test
  fun `end of chapter sleep timer pauses at start of normal file chapter`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(ChapterMark(startMs = 0, endMs = 1_000, name = null)),
        chapter(ChapterMark(startMs = 0, endMs = 1_000, name = null)),
      ),
    )

    player.prepare()
    awaitReady()
    sleepTimer.enable(SleepTimerMode.EndOfChapter)

    TestPlayerRunHelper.play(internalPlayer).untilPlayWhenReadyIs(false)

    player.shouldHavePosition(2, 0)
    assertFalse(player.playWhenReady)
    assertEquals(expected = SleepTimerState.Disabled, actual = sleepTimer.state.value)
  }

  @Test
  fun `auto rewind clamps to current chapter mark start`() = scope.runTest {
    setMediaItems(
      listOf(
        chapter(
          ChapterMark(startMs = 0, endMs = 11_999, name = null),
          ChapterMark(startMs = 12_000, endMs = 20_000, name = null),
        ),
      ),
    )

    autoRewindAmountStore.updateData { 5 }

    player.seekTo(1, 15_000)
    player.prepare()
    awaitReady()
    player.shouldHavePosition(1, 15_000)

    player.pause()

    // 5s rewind from 15_000 would land at 10_000 (previous mark); clamped to the
    // start of the current mark (12_000) instead.
    player.shouldHavePosition(1, 12_000)
  }

  private fun TestScope.setMediaItems(
    chapters: List<Chapter>,
    currentChapter: Chapter = chapters.first(),
    positionInChapter: Long = 0,
  ) {
    currentBook = book(chapters, bookId).update {
      it.copy(
        currentChapter = currentChapter.id,
        positionInChapter = positionInChapter,
      )
    }
    player.setMediaItem(mediaItemProvider.mediaItem(currentBook))
    runCurrent()
  }

  private fun chapter(vararg marks: ChapterMark): Chapter {
    return Chapter(
      id = ChapterId(Uuid.random().toString()),
      name = "chapter",
      duration = marks.maxOf { it.endMs },
      fileLastModified = Instant.EPOCH,
      markData = marks.map {
        MarkData(it.startMs, it.name ?: "mark ")
      },
      fileSize = 0,
    )
  }

  private fun awaitReady() {
    TestPlayerRunHelper.runUntilPlaybackState(internalPlayer, Player.STATE_READY)
  }

  // Indices in these tests are playlist indices: the playlist leads with
  // the Wear before-sentinel, so chapter N sits at index N + 1 (see
  // MediaItemProvider.playbackItems).
  private fun Player.shouldHavePosition(
    currentMediaItemIndex: Int,
    currentPosition: Long,
  ) {
    scope.advanceUntilIdle()
    assertEquals(expected = currentMediaItemIndex, actual = this.currentMediaItemIndex)
    assertEquals(expected = currentPosition, actual = this.currentPosition)
  }

  private class FakeSleepTimer : SleepTimer {
    override val state: StateFlow<SleepTimerState>
      get() = stateFlow

    private val stateFlow = MutableStateFlow<SleepTimerState>(SleepTimerState.Disabled)

    override fun enable(mode: SleepTimerMode) {
      stateFlow.value = when (mode) {
        is SleepTimerMode.TimedWithDuration -> SleepTimerState.Enabled.WithDuration(mode.duration)
        SleepTimerMode.TimedWithDefault -> error("TimedWithDefault is not used in these tests")
        SleepTimerMode.EndOfChapter -> SleepTimerState.Enabled.WithEndOfChapter
      }
    }

    override fun disable() {
      stateFlow.value = SleepTimerState.Disabled
    }
  }
}
