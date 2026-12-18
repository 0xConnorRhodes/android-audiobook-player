package voice.core.playback.session

import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.ChapterMark

/**
 * A playable playlist entry = one physical audio file ([Chapter]), NOT one
 * embedded chapter mark. Collapsing a single-file `.m4b` (many embedded marks,
 * one file) to a single un-clipped [MediaItem][androidx.media3.common.MediaItem]
 * is what makes playback gapless: Media3 no longer tears down and re-opens the
 * source at every chapter-mark boundary (which intermittently failed and always
 * rebuffered from zero — see `learnings/chapter-boundary-pause-clipped-source-reopen.md`).
 *
 * Chapter marks survive as pure seek / navigation / display aids; see
 * [flattenedMarks] and [voice.core.playback.player.VoicePlayer].
 */
internal data class PlaybackItem(
  val index: Int,
  val bookId: BookId,
  val chapter: Chapter,
) {
  /**
   * Index in the actual player playlist. The playlist leads with the Wear
   * before-sentinel (see MediaItemProvider.playbackItems), so playlist
   * space is chapter space + 1. Every seek into the player / controller
   * must use this, never [index]: using [index] lands one file early
   * (file 0 only appeared to work because WearSessionPlayer clamps the
   * sentinel index 0 to the first chapter).
   */
  val playlistIndex: Int
    get() = index + 1

  val mediaId: MediaId.Chapter
    get() = MediaId.Chapter(bookId = bookId, chapterId = chapter.id)
}

/**
 * The media item spans the whole file, so a file-absolute position maps
 * 1:1 onto the media-item position (clamped to the last playable ms).
 */
internal fun PlaybackItem.positionInMediaItem(positionInChapterMs: Long): Long {
  return positionInChapterMs.coerceIn(0L, (chapter.duration - 1).coerceAtLeast(0L))
}

internal fun Book.playbackItems(): List<PlaybackItem> {
  return chapters.mapIndexed { index, chapter ->
    PlaybackItem(
      index = index,
      bookId = id,
      chapter = chapter,
    )
  }
}

internal fun Book.playbackItemForPosition(
  chapterId: ChapterId,
  positionInChapterMs: Long,
): PlaybackItem? {
  val index = chapters.indexOfFirst { it.id == chapterId }
  if (index == -1) return null
  return PlaybackItem(
    index = index,
    bookId = id,
    chapter = chapters[index],
  )
}

/**
 * Every chapter mark in the book, in playback order, paired with the playlist
 * ([PlaybackItem.index]) of the file it lives in. Used by mark-based navigation
 * (skip-to-next/previous chapter) and the end-of-chapter sleep timer, which
 * previously rode on per-mark AUTO media-item transitions.
 */
internal data class FlatMark(
  val chapterIndex: Int,
  val mark: ChapterMark,
)

internal fun Book.flattenedMarks(): List<FlatMark> {
  return chapters.flatMapIndexed { chapterIndex, chapter ->
    chapter.chapterMarks.map { mark -> FlatMark(chapterIndex, mark) }
  }
}

internal val MediaId.bookId: BookId?
  get() = when (this) {
    is MediaId.Book -> id
    is MediaId.Chapter -> bookId
    is MediaId.ChapterMark -> bookId
    MediaId.Recent,
    MediaId.Root,
    -> null
  }

internal val MediaId.realChapterId: ChapterId?
  get() = when (this) {
    is MediaId.Chapter -> chapterId
    is MediaId.ChapterMark -> chapterId
    is MediaId.Book,
    MediaId.Recent,
    MediaId.Root,
    -> null
  }

internal fun MediaId.positionInChapter(positionInCurrentMediaItemMs: Long): Long? {
  return when (this) {
    // A playlist media item is one whole file, so the media-item position is
    // already file-absolute (= positionInChapter).
    is MediaId.Chapter -> positionInCurrentMediaItemMs
    // ChapterMark media items are clipped browse entries (Android Auto); keep
    // translating their in-clip offset back to file-absolute for safety.
    is MediaId.ChapterMark -> startMs + positionInCurrentMediaItemMs
    is MediaId.Book,
    MediaId.Recent,
    MediaId.Root,
    -> null
  }
}
