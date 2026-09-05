package voice.features.playbackScreen.clip

import androidx.compose.runtime.Immutable
import voice.core.data.Bookmark
import voice.core.data.ChapterId

@Immutable
internal data class ClipViewState(
  val chapterId: ChapterId,
  val chapterDurationMs: Long,
  val startMs: Long,
  val endMs: Long?,
  val nowMs: Long?,
  val nowInClipChapter: Boolean,
  val previewing: Boolean,
  val previewSpeed: Float,
  val saving: Boolean,
) {
  val lengthMs: Long?
    get() = endMs?.let { it - startMs }?.takeIf { it > 0 }

  val canSave: Boolean
    get() = lengthMs != null && !saving

  val canPreview: Boolean
    get() = lengthMs != null && !previewing && !saving

  val canSetEndFromCurrent: Boolean
    get() = nowInClipChapter && (nowMs == null || nowMs > startMs)
}

internal sealed interface ClipDialogViewState {
  data object None : ClipDialogViewState

  data class PickBookmark(
    val forEnd: Boolean,
    val items: List<Item>,
  ) : ClipDialogViewState {

    data class Item(
      val bookmark: Bookmark,
      val title: String,
      val timeMs: Long,
      val bookPositionMs: Long,
      val sameChapterAsClip: Boolean,
    )
  }

  data class Save(
    val fileName: String,
    val folders: List<FolderOption>,
  ) : ClipDialogViewState

  data class FolderOption(
    val name: String,
    val uri: android.net.Uri,
  )
}

internal data class ClipPosition(
  val chapterId: ChapterId,
  val positionMs: Long,
)

internal fun defaultClipFileName(
  bookTitle: String,
  startMs: Long,
  endMs: Long?,
): String {
  val end = endMs?.let { "-${formatClipFileTime(it)}" } ?: ""
  return "${sanitizeFileNamePart(bookTitle)} ${formatClipFileTime(startMs)}$end"
}

internal fun formatClipFileTime(timeMs: Long): String {
  val totalSeconds = timeMs / 1000
  val hours = totalSeconds / 3600
  val minutes = (totalSeconds % 3600) / 60
  val seconds = totalSeconds % 60
  return buildString {
    if (hours > 0) append("${hours}h")
    if (hours > 0 || minutes > 0) append("${minutes}m")
    append("${seconds}s")
  }
}

internal fun sanitizeFileNamePart(name: String): String {
  val sanitized = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
  return sanitized.ifEmpty { "clip" }
}
