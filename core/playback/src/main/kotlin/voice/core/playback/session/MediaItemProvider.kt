package voice.core.playback.session

import android.app.Application
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MediaItem.ClippingConfiguration
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import voice.core.data.Book
import voice.core.data.BookComparator
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterMark
import voice.core.data.durationMs
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.BookRepository
import voice.core.data.repo.ChapterRepo
import voice.core.data.store.CurrentBookStore
import voice.core.data.toUri
import java.io.File
import voice.core.strings.R as StringsR

@Inject
class MediaItemProvider(
  private val bookRepository: BookRepository,
  private val application: Application,
  private val chapterRepo: ChapterRepo,
  private val contentRepo: BookContentRepo,
  private val imageFileProvider: ImageFileProvider,
  @CurrentBookStore
  private val currentBookStoreId: DataStore<BookId?>,
) {

  fun root(): MediaItem = MediaItem(
    title = application.getString(StringsR.string.media_session_library_root),
    browsable = true,
    isPlayable = false,
    mediaId = MediaId.Root,
    mediaType = MediaType.AudioBookRoot,
  )

  fun recent(): MediaItem? = MediaItem(
    title = application.getString(StringsR.string.media_session_library_recent),
    browsable = true,
    isPlayable = false,
    mediaId = MediaId.Recent,
    mediaType = MediaType.AudioBook,
  ).takeIf { runBlocking { currentBookStoreId.data.first() != null } }

  suspend fun item(id: String): MediaItem? {
    // The Wear sentinel windows are part of the session timeline (see
    // WearSessionPlayer). Anything that resolves the timeline's items
    // through the library (the Wear companion's bridging does) must be
    // able to resolve them too: an unresolvable item is dropped, the
    // bridged timeline loses the sentinel windows, and a single-file
    // book collapses to one window with no next item, greying out the
    // watch's forward arrow.
    if (id == SENTINEL_BEFORE_ID || id == SENTINEL_AFTER_ID) {
      return sentinelItem(id, wearSentinelUri(application.packageName))
    }
    val mediaId = id.toMediaIdOrNull() ?: return null
    return when (mediaId) {
      MediaId.Root -> root()
      is MediaId.Book -> {
        bookRepository.get(mediaId.id)?.let(::mediaItem)
      }
      is MediaId.Chapter -> {
        val content = contentRepo.get(mediaId.bookId) ?: return null
        chapterRepo.get(mediaId.chapterId)?.let {
          mediaItem(it, content)
        }
      }
      is MediaId.ChapterMark -> {
        // Browse-only entry (Android Auto chapter list): a clipped item scoped to
        // one embedded mark. The playback playlist is file-based (see
        // [playbackItems]); these clipped items are never the current media item.
        val content = contentRepo.get(mediaId.bookId) ?: return null
        val chapter = chapterRepo.get(mediaId.chapterId) ?: return null
        val mark = chapter.chapterMarks.getOrNull(mediaId.markIndex) ?: return null
        browseMarkItem(content, chapter, mediaId.markIndex, mark)
      }
      MediaId.Recent -> recent()
    }
  }

  // The sentinel branch above uses the shared sentinelItem builder (see
  // WearSessionPlayer.kt), so the item resolved through the library is
  // identical to the playlist entry: the same media id, playable URI and
  // the browsable/playable metadata flags LibraryResult requires of items
  // returned through the library (an item without them is rejected with
  // "mediaMetadata must specify isBrowsable").

  fun mediaItemsWithStartPosition(book: Book): MediaItemsWithStartPosition {
    return MediaItemsWithStartPosition(
      listOf(mediaItem(book)),
      C.INDEX_UNSET,
      C.TIME_UNSET,
    )
  }

  suspend fun mediaItemsWithStartPosition(id: String): MediaItemsWithStartPosition? {
    return when (val mediaId = id.toMediaIdOrNull()) {
      is MediaId.Book -> {
        val book = bookRepository.get(mediaId.id) ?: return null
        mediaItemsWithStartPosition(book)
      }
      is MediaId.Chapter, is MediaId.ChapterMark, MediaId.Root, MediaId.Recent, null -> null
    }
  }

  /**
   * The chapter list shown when browsing a book (e.g. Android Auto). Kept at
   * mark granularity so a single-file `.m4b` still exposes its embedded
   * chapters in the browser — independent of the file-based playback playlist.
   */
  suspend fun chapters(bookId: BookId): List<MediaItem>? {
    val book = bookRepository.get(bookId) ?: return null
    return browseMarkItems(book)
  }

  /**
   * The playback playlist: **one un-clipped [MediaItem] per file** ([Chapter]),
   * wrapped in the two Wear sentinel items.
   * One physical `.m4b` is therefore a single media item regardless of how many
   * embedded marks it has, so Media3 never tears down / re-opens the source at a
   * chapter-mark boundary — playback is gapless. (See
   * `learnings/chapter-boundary-pause-clipped-source-reopen.md`.)
   *
   * The sentinels are real playlist items, the shape that works in the
   * Podcasts app: the Wear companion's bridged-timeline recompute only
   * credits real playlist windows, so the fabricated-timeline sentinels of
   * v75 to v77 never enabled the watch's skip arrows. VoicePlayer
   * translates between chapter space and playlist space (chapter index
   * + 1) everywhere it touches the inner player. (See
   * `learnings/wear-sentinel-windows-must-be-real-playlist-items.md`.)
   */
  internal fun playbackItems(book: Book): List<MediaItem> {
    val sentinelUri = wearSentinelUri(application.packageName)
    return listOf(sentinelItem(SENTINEL_BEFORE_ID, sentinelUri)) +
      book.chapters.map { chapter -> mediaItem(chapter, book.content) } +
      listOf(sentinelItem(SENTINEL_AFTER_ID, sentinelUri))
  }

  suspend fun children(id: String): List<MediaItem>? {
    val mediaId = id.toMediaIdOrNull() ?: return null
    return when (mediaId) {
      MediaId.Root -> {
        bookRepository.all()
          .sortedWith(BookComparator.ByLastPlayed)
          .map { book ->
            mediaItem(book)
          }
      }
      is MediaId.Book -> chapters(mediaId.id)
      is MediaId.Chapter, is MediaId.ChapterMark -> null
      MediaId.Recent -> {
        val bookId = currentBookStoreId.data.first() ?: return null
        val book = bookRepository.get(bookId) ?: return null
        listOf(mediaItem(book))
      }
    }
  }

  fun mediaItem(book: Book): MediaItem = MediaItem(
    title = book.content.name,
    mediaId = MediaId.Book(book.id),
    browsable = false,
    isPlayable = true,
    imageUri = book.content.cover?.toProvidedUri(),
    mediaType = MediaType.AudioBook,
  )

  private fun mediaItem(
    chapter: Chapter,
    content: BookContent,
  ) = MediaItem(
    title = chapter.name ?: chapter.id.value,
    mediaId = MediaId.Chapter(bookId = content.id, chapterId = chapter.id),
    browsable = false,
    isPlayable = true,
    sourceUri = chapter.id.toUri(),
    imageUri = content.cover?.toProvidedUri(),
    // The book title rides as the album title so the system now-playing
    // surfaces (media notification, Wear OS card, lock screen) can show
    // which book the chapter belongs to, next to the chapter title.
    album = content.name,
    artist = content.author,
    // Exposed via mediaMetadata.durationMs so rewind that crosses into the
    // previous file knows each file's length (see VoicePlayer.seekBackBy).
    durationMs = chapter.duration,
    mediaType = MediaType.AudioBookChapter,
  )

  private fun browseMarkItems(book: Book): List<MediaItem> {
    return book.chapters.flatMap { chapter ->
      chapter.chapterMarks.mapIndexed { markIndex, mark ->
        browseMarkItem(book.content, chapter, markIndex, mark)
      }
    }
  }

  private fun browseMarkItem(
    content: BookContent,
    chapter: Chapter,
    markIndex: Int,
    mark: ChapterMark,
  ) = MediaItem(
    title = mark.name
      ?: chapter.name
      ?: chapter.id.value,
    mediaId = MediaId.ChapterMark(
      bookId = content.id,
      chapterId = chapter.id,
      markIndex = markIndex,
      startMs = mark.startMs,
      endMs = mark.endMs,
    ),
    browsable = false,
    isPlayable = true,
    sourceUri = chapter.id.toUri(),
    imageUri = content.cover?.toProvidedUri(),
    album = content.name,
    artist = content.author,
    durationMs = mark.durationMs,
    clippingConfiguration = ClippingConfiguration.Builder()
      .setStartPositionMs(mark.startMs)
      .setEndPositionMs(mark.endMs)
      .build(),
    mediaType = MediaType.AudioBookChapter,
  )

  private fun File.toProvidedUri(): Uri = imageFileProvider.uri(this)
}
