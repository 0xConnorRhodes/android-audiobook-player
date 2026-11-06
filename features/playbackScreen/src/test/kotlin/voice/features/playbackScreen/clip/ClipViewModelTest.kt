package voice.features.playbackScreen.clip

import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verifyOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import voice.core.common.DispatcherProvider
import voice.core.data.Book
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.MarkData
import voice.core.data.folders.DocumentFileWithUri
import voice.core.data.folders.FolderType
import voice.core.playback.LivePlaybackState
import voice.core.playback.PlayerController
import voice.core.sync.Telemetry
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class ClipViewModelTest {

  private val scope = TestScope()
  private val book = book()
  private val live = MutableStateFlow<LivePlaybackState?>(null)

  private val player = mockk<PlayerController> {
    coEvery { livePlaybackState(book.id) } answers { live.value }
    every { setPosition(any(), any()) } just Runs
    every { setSpeed(any()) } just Runs
    every { play() } just Runs
    every { pauseIfCurrentBook(book.id) } just Runs
  }
  private val exporter = FakeClipExporter()
  private val telemetryEvents = mutableListOf<Pair<String, Map<String, Any?>>>()
  private val telemetry = mockk<Telemetry> {
    every { event(any(), any()) } answers {
      telemetryEvents += firstArg<String>() to secondArg<Map<String, Any?>>()
    }
  }

  private val bookmarkInChapter1 = Bookmark(
    bookId = book.id,
    chapterId = book.chapters[0].id,
    time = 1.minutes.inWholeMilliseconds,
    addedAt = Instant.EPOCH,
    setBySleepTimer = false,
    title = "First",
    id = Bookmark.Id(Uuid.random()),
  )
  private val bookmarkInChapter2 = Bookmark(
    bookId = book.id,
    chapterId = book.chapters[1].id,
    time = 3.minutes.inWholeMilliseconds,
    addedAt = Instant.EPOCH,
    setBySleepTimer = false,
    title = "Second",
    id = Bookmark.Id(Uuid.random()),
  )

  private val viewModel = ClipViewModel(
    bookRepository = mockk {
      coEvery { get(book.id) } returns book
    },
    currentBookResolver = mockk {
      coEvery { book(book.id) } returns book
    },
    player = player,
    bookmarkRepository = mockk {
      coEvery { bookmarks(book.content) } returns listOf(bookmarkInChapter2, bookmarkInChapter1)
    },
    audiobookFolders = mockk {
      every { all() } returns MutableStateFlow(
        mapOf(
          FolderType.Root to listOf(
            DocumentFileWithUri(
              documentFile = mockk { every { name } returns "Audiobooks" },
              uri = mockk(),
            ),
          ),
        ),
      )
    },
    exporter = exporter,
    telemetry = telemetry,
    bookId = book.id,
    dispatcherProvider = DispatcherProvider(
      scope.coroutineContext,
      scope.coroutineContext,
      scope.coroutineContext,
    ),
  )

  private fun liveState(
    positionMs: Long,
    playing: Boolean = true,
    speed: Float = 1F,
  ): LivePlaybackState {
    return LivePlaybackState(
      bookId = book.id,
      chapterId = book.chapters[1].id,
      positionMs = positionMs,
      isPlaying = playing,
      playbackSpeed = speed,
    )
  }

  @Test
  fun `toggleClipMode starts clip at current position`() = scope.runTest {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)

    viewModel.toggleClipMode()
    runCurrent()

    val state = assertNotNull(viewModel.clipState.value)
    assertEquals(expected = book.chapters[1].id, actual = state.chapterId)
    assertEquals(expected = 2.5.minutes.inWholeMilliseconds, actual = state.startMs)
    assertNull(state.endMs)

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `adjust end is clamped and nudges from start when unset`() = scope.runTest {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    viewModel.toggleClipMode()
    runCurrent()

    viewModel.adjustEnd(10_000L)
    assertEquals(
      expected = 2.5.minutes.inWholeMilliseconds + 10.seconds.inWholeMilliseconds,
      actual = viewModel.clipState.value?.endMs,
    )

    viewModel.adjustEnd(10.minutes.inWholeMilliseconds)
    assertEquals(
      expected = 5.minutes.inWholeMilliseconds,
      actual = viewModel.clipState.value?.endMs,
    )

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `set end from current position is ignored in other chapter`() = scope.runTest {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    viewModel.toggleClipMode()
    runCurrent()

    live.value = liveState(4.minutes.inWholeMilliseconds).copy(chapterId = book.chapters[0].id)
    viewModel.setEndFromCurrentPosition()
    runCurrent()

    assertNull(viewModel.clipState.value?.endMs)

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `start from bookmark in other chapter resets end`() = scope.runTest {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    viewModel.toggleClipMode()
    runCurrent()
    viewModel.setEndFromCurrentPosition()
    live.value = liveState(4.minutes.inWholeMilliseconds)
    runCurrent()
    viewModel.setEndFromCurrentPosition()
    runCurrent()
    assertEquals(expected = 4.minutes.inWholeMilliseconds, actual = viewModel.clipState.value?.endMs)

    viewModel.openStartBookmarkPicker()
    runCurrent()
    viewModel.setFromBookmark(bookmarkInChapter1.id)
    runCurrent()

    val state = assertNotNull(viewModel.clipState.value)
    assertEquals(expected = book.chapters[0].id, actual = state.chapterId)
    assertEquals(expected = 1.minutes.inWholeMilliseconds, actual = state.startMs)
    assertNull(state.endMs)

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `preview seeks to start plays fast and restores`() = scope.runTest {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    viewModel.toggleClipMode()
    runCurrent()

    live.value = liveState(4.minutes.inWholeMilliseconds)
    viewModel.setEndFromCurrentPosition()
    runCurrent()

    viewModel.preview()
    runCurrent()
    assertTrue(viewModel.clipState.value?.previewing == true)

    // seek to clip start reflected in live state; poll arms
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    advanceTimeBy(250)
    runCurrent()
    assertTrue(viewModel.clipState.value?.previewing == true)

    // clip end reached
    live.value = liveState(4.minutes.inWholeMilliseconds)
    advanceTimeBy(250)
    runCurrent()

    assertTrue(viewModel.clipState.value?.previewing == false)
    verifyOrder {
      player.setPosition(2.5.minutes.inWholeMilliseconds, book.chapters[1].id)
      player.setSpeed(2F)
      player.play()
      player.pauseIfCurrentBook(book.id)
      player.setPosition(4.minutes.inWholeMilliseconds, book.chapters[1].id)
      player.setSpeed(1F)
    }

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `saveClip exports range and emits saved`() = scope.runTest {
    startClipModeWithEnd()
    val recordedEffects = recordEffects()

    viewModel.saveClip(mockk(), "my clip")
    runCurrent()

    val call = exporter.calls.single()
    assertEquals(expected = 2.5.minutes.inWholeMilliseconds, actual = call.startMs)
    assertEquals(expected = 4.minutes.inWholeMilliseconds, actual = call.endMs)
    assertEquals(expected = "my clip", actual = call.fileName)
    assertEquals(expected = false, actual = viewModel.clipState.value?.saving)
    assertEquals(expected = listOf<ClipViewEffect>(ClipViewEffect.Saved), actual = recordedEffects)

    viewModel.close()
    runCurrent()
  }

  @Test
  fun `saveClip emits save failed with reason on error`() = scope.runTest {
    startClipModeWithEnd()
    val recordedEffects = recordEffects()

    exporter.error = IllegalStateException("boom")
    viewModel.saveClip(mockk(), "my clip")
    runCurrent()

    val effect = assertNotNull(recordedEffects.single()) as ClipViewEffect.SaveFailed
    assertNull(effect.reason)
    assertTrue(telemetryEvents.any { (type, _) -> type == "clip_export_started" })
    val failure = telemetryEvents.filter { (type, _) -> type == "clip_export_failed" }.single()
    assertEquals(expected = book.id.value, actual = failure.second["bookId"])

    viewModel.close()
    runCurrent()
  }

  private fun startClipModeWithEnd() {
    live.value = liveState(2.5.minutes.inWholeMilliseconds)
    viewModel.toggleClipMode()
    scope.runCurrent()
    live.value = liveState(4.minutes.inWholeMilliseconds)
    viewModel.setEndFromCurrentPosition()
    scope.runCurrent()
  }

  private fun recordEffects(): MutableList<ClipViewEffect> {
    val effects = mutableListOf<ClipViewEffect>()
    scope.backgroundScope.launch {
      viewModel.viewEffects.collect { effects += it }
    }
    scope.runCurrent()
    return effects
  }

  @Test
  fun `default file name contains book title and times`() {
    val name = defaultClipFileName(
      bookTitle = "My: Book?",
      startMs = 3_723_000L,
      endMs = 3_784_000L,
    )
    assertEquals(expected = "My_ Book_ 1h2m3s-1h3m4s", actual = name)
  }
}

private class FakeClipExporter : ClipExporter {
  data class Call(
    val startMs: Long,
    val endMs: Long,
    val fileName: String,
  )

  val calls = mutableListOf<Call>()
  var error: Exception? = null

  override suspend fun export(
    sourceUri: Uri,
    startMs: Long,
    endMs: Long,
    folderUri: Uri,
    fileName: String,
  ): Uri {
    error?.let { throw it }
    calls += Call(startMs, endMs, fileName)
    return mockk()
  }
}

private fun book(): Book {
  val chapters = listOf(chapter(), chapter())
  return Book(
    content = BookContent(
      id = BookId(Uuid.random().toString()),
      playbackSpeed = 1F,
      skipSilence = false,
      isActive = true,
      lastPlayedAt = Instant.EPOCH,
      author = null,
      name = "TestBook",
      addedAt = Instant.EPOCH,
      chapters = chapters.map { it.id },
      currentChapter = chapters[1].id,
      positionInChapter = 2.5.minutes.inWholeMilliseconds,
      cover = null,
      gain = 0F,
      genre = null,
      narrator = null,
      series = null,
      part = null,
    ),
    chapters = chapters,
  )
}

private fun chapter(): Chapter {
  return Chapter(
    id = ChapterId("content://book/${Uuid.random()}"),
    duration = 5.minutes.inWholeMilliseconds,
    fileLastModified = Instant.EPOCH,
    name = "chapter",
    fileSize = 0,
    markData = listOf(
      MarkData(startMs = 0L, name = "Chapter Start"),
      MarkData(startMs = 2.minutes.inWholeMilliseconds, name = "Middle Section"),
    ),
  )
}
