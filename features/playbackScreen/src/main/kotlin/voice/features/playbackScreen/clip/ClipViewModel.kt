package voice.features.playbackScreen.clip

import android.net.Uri
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.media3.transformer.ExportException
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.markForPosition
import voice.core.data.repo.BookRepository
import voice.core.data.repo.BookmarkRepo
import voice.core.data.toUri
import voice.core.logging.api.Logger
import java.io.IOException
import voice.core.playback.CurrentBookResolver
import voice.core.playback.LivePlaybackState
import voice.core.playback.PlayerController
import voice.core.sync.Telemetry

internal sealed interface ClipViewEffect {
  data object Saved : ClipViewEffect

  /** [reason] is a short technical cause (e.g. "I/O error 2005") or null when unknown. */
  data class SaveFailed(val reason: String? = null) : ClipViewEffect
}

private const val DEFAULT_PREVIEW_SPEED = 2F
private const val POLL_INTERVAL_MS = 250L

@AssistedInject
class ClipViewModel(
  private val bookRepository: BookRepository,
  private val currentBookResolver: CurrentBookResolver,
  private val player: PlayerController,
  private val bookmarkRepository: BookmarkRepo,
  private val audiobookFolders: AudiobookFolders,
  private val exporter: ClipExporter,
  private val telemetry: Telemetry,
  dispatcherProvider: DispatcherProvider,
  @Assisted
  private val bookId: BookId,
) {

  private val scope = MainScope(dispatcherProvider)

  internal val viewEffects: Flow<ClipViewEffect>
    field = MutableSharedFlow<ClipViewEffect>(extraBufferCapacity = 1)

  internal val clipState: State<ClipViewState?>
    field = mutableStateOf<ClipViewState?>(null)

  internal val dialogState: State<ClipDialogViewState>
    field = mutableStateOf<ClipDialogViewState>(ClipDialogViewState.None)

  private var pollJob: Job? = null
  private var prePreviewPosition: ClipPosition? = null
  private var prePreviewSpeed: Float? = null
  private var previewArmed = false

  fun toggleClipMode() {
    if (clipState.value != null) {
      close()
      return
    }
    scope.launch {
      val position = currentPosition() ?: return@launch
      val chapter = currentBookResolver.book(bookId)?.chapters
        ?.find { it.id == position.chapterId }
        ?: return@launch
      clipState.value = ClipViewState(
        chapterId = position.chapterId,
        chapterDurationMs = chapter.duration,
        startMs = position.positionMs.coerceIn(0L, chapter.duration),
        endMs = null,
        nowMs = position.positionMs,
        nowInClipChapter = true,
        previewing = false,
        previewSpeed = DEFAULT_PREVIEW_SPEED,
        saving = false,
      )
      startPolling()
    }
  }

  fun close() {
    stopPreview(restore = true)
    dialogState.value = ClipDialogViewState.None
    clipState.value = null
    pollJob?.cancel()
    pollJob = null
  }

  /** Called when the playback screen leaves composition: stops the position
   * poll loop and preview so no background work outlives the screen. */
  fun onScreenDisposed() {
    if (clipState.value != null) {
      close()
    }
  }

  fun setStartFromCurrentPosition() {
    scope.launch {
      val position = currentPosition() ?: return@launch
      setStart(position)
    }
  }

  fun setEndFromCurrentPosition() {
    scope.launch {
      val state = clipState.value ?: return@launch
      val position = currentPosition() ?: return@launch
      if (position.chapterId != state.chapterId) return@launch
      val endMs = position.positionMs.coerceIn(state.startMs + 1, state.chapterDurationMs)
      clipState.value = state.copy(endMs = endMs)
    }
  }

  fun adjustStart(deltaMs: Long) {
    val state = clipState.value ?: return
    val maxStart = ((state.endMs ?: state.chapterDurationMs) - 1)
      .coerceAtLeast(0L)
    val newStart = (state.startMs + deltaMs).coerceIn(0L, maxStart)
    clipState.value = state.copy(startMs = newStart)
  }

  fun adjustEnd(deltaMs: Long) {
    val state = clipState.value ?: return
    val baseEnd = state.endMs ?: state.startMs
    val newEnd = (baseEnd + deltaMs)
      .coerceIn(state.startMs + 1, state.chapterDurationMs)
    clipState.value = state.copy(endMs = newEnd)
  }

  fun setPreviewSpeed(speed: Float) {
    val state = clipState.value ?: return
    if (!state.previewing) {
      clipState.value = state.copy(previewSpeed = speed)
    }
  }

  fun openStartBookmarkPicker() = openBookmarkPicker(forEnd = false)

  fun openEndBookmarkPicker() = openBookmarkPicker(forEnd = true)

  private fun openBookmarkPicker(forEnd: Boolean) {
    scope.launch {
      val book = currentBookResolver.book(bookId) ?: return@launch
      val clipChapterId = clipState.value?.chapterId
      val items = bookmarkRepository.bookmarks(book.content)
        .mapNotNull { bookmark ->
          val chapterIndex = book.chapters.indexOfFirst { it.id == bookmark.chapterId }
          if (chapterIndex < 0) {
            null
          } else {
            val chapter = book.chapters[chapterIndex]
            val bookOffsetMs = book.chapters.take(chapterIndex).sumOf { it.duration }
            ClipDialogViewState.PickBookmark.Item(
              bookmark = bookmark,
              title = bookmark.title
                ?: chapter.markForPosition(bookmark.time).name
                ?: "",
              timeMs = bookmark.time,
              bookPositionMs = bookOffsetMs + bookmark.time,
              sameChapterAsClip = bookmark.chapterId == clipChapterId,
            )
          }
        }
        .sortedBy { it.bookPositionMs }
      dialogState.value = ClipDialogViewState.PickBookmark(
        forEnd = forEnd,
        items = items,
      )
    }
  }

  fun setFromBookmark(id: Bookmark.Id) {
    val wasForEnd = (dialogState.value as? ClipDialogViewState.PickBookmark)?.forEnd == true
    dialogState.value = ClipDialogViewState.None
    scope.launch {
      val book = currentBookResolver.book(bookId) ?: return@launch
      val bookmark = bookmarkRepository.bookmarks(book.content).find { it.id == id }
        ?: return@launch
      val chapter = book.chapters.find { it.id == bookmark.chapterId } ?: return@launch
      val time = bookmark.time.coerceIn(0L, chapter.duration)
      if (wasForEnd) {
        val state = clipState.value ?: return@launch
        if (chapter.id != state.chapterId) return@launch
        clipState.value = state.copy(endMs = time.coerceAtLeast(state.startMs + 1))
      } else {
        setStart(ClipPosition(chapter.id, time))
      }
    }
  }

  fun dismissDialog() {
    dialogState.value = ClipDialogViewState.None
  }

  fun openSaveDialog() {
    scope.launch {
      val state = clipState.value ?: return@launch
      val book = currentBookResolver.book(bookId) ?: return@launch
      val fileName = defaultClipFileName(book.content.name, state.startMs, state.endMs)
      val folders = audiobookFolders.all().first()
        .filterNot { it.key == FolderType.SingleFile }
        .values.flatten()
        .map { folder ->
          ClipDialogViewState.FolderOption(
            name = folder.documentFile.name ?: folder.uri.lastPathSegment ?: folder.uri.toString(),
            uri = folder.uri,
          )
        }
      dialogState.value = ClipDialogViewState.Save(fileName = fileName, folders = folders)
    }
  }

  fun saveClip(folderUri: Uri, fileName: String) {
    val state = clipState.value ?: return
    val endMs = state.endMs ?: return
    dialogState.value = ClipDialogViewState.None
    val startMs = state.startMs
    telemetry.event(
      "clip_export_started",
      mapOf(
        "bookId" to bookId.value,
        "chapterId" to state.chapterId.value,
        "startMs" to startMs,
        "endMs" to endMs,
      ),
    )
    scope.launch {
      clipState.value = clipState.value?.copy(saving = true)
      val result = try {
        Result.success(
          exporter.export(
            sourceUri = state.chapterId.toUri(),
            startMs = startMs,
            endMs = endMs,
            folderUri = folderUri,
            fileName = fileName,
          ),
        )
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Logger.w(e, "Clip export failed")
        telemetry.event(
          "clip_export_failed",
          mapOf(
            "bookId" to bookId.value,
            "chapterId" to state.chapterId.value,
            "startMs" to startMs,
            "endMs" to endMs,
            "errorCode" to (e as? ExportException)?.errorCode,
            "errorType" to exportErrorReason(e),
            "message" to e.message,
            "cause" to e.cause?.toString(),
          ),
        )
        Result.failure(e)
      }
      if (result.isSuccess) {
        telemetry.event("clip_export_saved", mapOf("bookId" to bookId.value))
      }
      clipState.value = clipState.value?.copy(saving = false)
      viewEffects.tryEmit(
        if (result.isSuccess) {
          ClipViewEffect.Saved
        } else {
          ClipViewEffect.SaveFailed(exportErrorReason(result.exceptionOrNull()!!))
        },
      )
    }
  }

  /** Short technical cause for snackbars/telemetry, e.g. "I/O error 2005". */
  private fun exportErrorReason(e: Exception): String? = when (e) {
    is ExportException -> {
      val category = when (e.errorCode) {
        in 2000..2099 -> "I/O error"
        in 3000..3999 -> "decoder error"
        in 4000..4999 -> "encoder error"
        in 5000..6999 -> "processing error"
        in 7000..7999 -> "muxer error"
        else -> "transformer error"
      }
      "$category ${e.errorCode}"
    }
    is IOException -> "I/O error"
    else -> null
  }
  }

  fun preview() {
    val state = clipState.value ?: return
    val endMs = state.endMs ?: return
    if (state.previewing || state.saving || endMs <= state.startMs) return
    scope.launch {
      val position = currentPosition() ?: return@launch
      val liveSpeed = player.livePlaybackState(bookId)?.playbackSpeed
      val fallbackSpeed = bookRepository.get(bookId)?.content?.playbackSpeed
      prePreviewPosition = position
      prePreviewSpeed = liveSpeed ?: fallbackSpeed ?: 1F
      previewArmed = false
      clipState.value = clipState.value?.copy(previewing = true)
      player.setPosition(state.startMs, state.chapterId)
      player.setSpeed(state.previewSpeed)
      player.play()
    }
  }

  fun stopPreview() = stopPreview(restore = true)

  private fun stopPreview(restore: Boolean) {
    val state = clipState.value ?: return
    if (!state.previewing) return
    clipState.value = state.copy(previewing = false)
    scope.launch {
      player.pauseIfCurrentBook(bookId)
      if (restore) {
        prePreviewPosition?.let { player.setPosition(it.positionMs, it.chapterId) }
        prePreviewSpeed?.let { player.setSpeed(it) }
      }
      prePreviewPosition = null
      prePreviewSpeed = null
    }
  }

  private suspend fun setStart(position: ClipPosition) {
    val book = currentBookResolver.book(bookId) ?: return
    val chapter = book.chapters.find { it.id == position.chapterId } ?: return
    val state = clipState.value ?: return
    val newStart = position.positionMs.coerceIn(0L, chapter.duration)
    clipState.value = if (position.chapterId == state.chapterId) {
      state.copy(startMs = newStart)
    } else {
      state.copy(
        chapterId = position.chapterId,
        chapterDurationMs = chapter.duration,
        startMs = newStart,
        endMs = null,
      )
    }
  }

  private fun startPolling() {
    pollJob?.cancel()
    pollJob = scope.launch {
      while (isActive && clipState.value != null) {
        val state = clipState.value
        if (state != null) {
          val live = player.livePlaybackState(bookId)
          if (live != null) {
            if (state.previewing) {
              handlePreviewTick(state, live)
            } else {
              clipState.value = state.copy(
                nowMs = if (live.chapterId == state.chapterId) live.positionMs else null,
                nowInClipChapter = live.chapterId == state.chapterId,
              )
            }
          }
        }
        delay(POLL_INTERVAL_MS)
      }
    }
  }

  private fun handlePreviewTick(state: ClipViewState, live: LivePlaybackState) {
    val endMs = state.endMs
    if (!previewArmed) {
      // Ignore stale reads from before the seek to the clip start took effect.
      if (live.isPlaying && live.chapterId == state.chapterId && live.positionMs < (endMs ?: Long.MAX_VALUE)) {
        previewArmed = true
      }
      return
    }
    if (!live.isPlaying || live.chapterId != state.chapterId || (endMs != null && live.positionMs >= endMs)) {
      stopPreview(restore = true)
    }
  }

  private suspend fun currentPosition(): ClipPosition? {
    player.livePlaybackState(bookId)?.let {
      return ClipPosition(it.chapterId, it.positionMs)
    }
    val book = bookRepository.get(bookId) ?: return null
    return ClipPosition(book.currentChapter.id, book.content.positionInChapter)
  }

  @AssistedFactory
  interface Factory {
    fun create(bookId: BookId): ClipViewModel
  }
}
