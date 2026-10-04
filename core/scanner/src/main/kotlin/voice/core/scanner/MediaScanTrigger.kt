package voice.core.scanner

import android.app.Application
import android.os.Environment
import androidx.documentfile.provider.DocumentFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.data.Book
import voice.core.data.BookId
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookRepository
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.logging.api.Logger
import voice.core.sync.CouchSync
import voice.core.sync.latestRemoteResume
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.measureTime

@SingleIn(AppScope::class)
@Inject
public class MediaScanTrigger
internal constructor(
  private val application: Application,
  private val audiobookFolders: AudiobookFolders,
  private val scanner: MediaScanner,
  private val coverScanner: CoverScanner,
  private val bookRepo: BookRepository,
  private val documentFileFactory: CachedDocumentFileFactory,
  private val couchSync: CouchSync,
) {

  public val scannerActive: Flow<Boolean>
    field = MutableStateFlow(false)

  private val scope = CoroutineScope(Dispatchers.IO)
  private var scanningJob: Job? = null
  private val hiddenUntilGone: MutableSet<BookId> = ConcurrentHashMap.newKeySet()

  // the file sync tool has not deleted the folder yet, so a scan would revive the book.
  public fun hideUntilGone(bookId: BookId) {
    hiddenUntilGone.add(bookId)
    scope.launch {
      bookRepo.updateBook(bookId) { it.copy(isActive = false) }
      deleteLocalFiles(bookId)
    }
  }

  public fun scan(restartIfScanning: Boolean = false) {
    Logger.i("scanForFiles with restartIfScanning=$restartIfScanning")
    if (scanningJob?.isActive == true && !restartIfScanning) {
      return
    }
    val oldJob = scanningJob
    scanningJob = scope.launch {
      scannerActive.value = true
      oldJob?.cancelAndJoin()

      measureTime {
        val folders: Map<FolderType, List<CachedDocumentFile>> = audiobookFolders.all()
          .first()
          .mapValues { (_, documentFilesWithUri) ->
            documentFilesWithUri.map {
              documentFileFactory.create(it.documentFile.uri)
            }
          }
          .let { safFolders ->
            if (safFolders.values.all { it.isEmpty() }) {
              val defaultFolder = File(Environment.getExternalStorageDirectory(), "Music/Audiobooks")
              if (defaultFolder.isDirectory) {
                val withDefault = safFolders.toMutableMap()
                withDefault[FolderType.Root] =
                  withDefault.getOrDefault(FolderType.Root, emptyList()) + FileBasedDocumentFile(defaultFolder)
                withDefault.toMap()
              } else {
                safFolders
              }
            } else {
              safFolders
            }
          }
        scanner.scan(folders, hiddenUntilGone.toSet())
        enforceHiddenUntilGone()
      }.also {
        Logger.i("scan took $it")
      }
      scannerActive.value = false

      val books = bookRepo.all()
      coverScanner.scan(books)
      try {
        couchSync.reconcileLegacyDocs()
      } catch (e: Exception) {
        Logger.w("CouchDB legacy doc reconcile failed: ${e.message}")
      }
      pullRemoteProgress(books)
    }
  }

  private suspend fun enforceHiddenUntilGone() {
    val gone = mutableListOf<BookId>()
    for (id in hiddenUntilGone) {
      bookRepo.updateBook(id) { it.copy(isActive = false) }
      if (!localBookExists(id)) {
        gone.add(id)
      }
    }
    hiddenUntilGone.removeAll(gone.toSet())
  }

  private fun deleteLocalFiles(bookId: BookId) {
    val uri = bookId.toUri()
    when (uri.scheme) {
      "file" -> {
        val path = uri.path ?: return
        val file = File(path)
        if (file.exists()) {
          val deleted = file.deleteRecursively()
          Logger.i("hideUntilGone deleted $path: $deleted")
        }
      }
      else -> {
        val deleted = DocumentFile.fromSingleUri(application, uri)?.delete() == true
        Logger.i("hideUntilGone deleted $uri: $deleted")
      }
    }
  }

  private fun localBookExists(bookId: BookId): Boolean {
    val uri = bookId.toUri()
    return when (uri.scheme) {
      "file" -> uri.path?.let { File(it).exists() } == true
      else -> DocumentFile.fromSingleUri(application, uri)?.exists() == true
    }
  }

  private suspend fun pullRemoteProgress(books: List<Book>) {
    for (book in books) {
      try {
        val chapterIds = book.chapters.map { it.id }
        val remote = couchSync.pullProgress(chapterIds)
        val latest = latestRemoteResume(remote, chapterIds, book.content.lastPlayedAt)
        if (latest != null && (latest.positionMs > book.content.positionInChapter ||
            latest.chapterId != book.content.currentChapter)) {
          // Stamp with the remote timestamp we just absorbed, not Instant.now():
          // claiming "now" would make subsequent pulls reject genuinely-fresher
          // updates from another device that landed in the meantime.
          bookRepo.updateBook(book.id) { content ->
            content.copy(
              currentChapter = latest.chapterId,
              positionInChapter = latest.positionMs,
              lastPlayedAt = latest.updatedAt,
            )
          }
          Logger.i("CouchDB sync: restored '${book.content.name}' to ${latest.positionMs}ms in ${latest.chapterId}")
        }
      } catch (e: Exception) {
        Logger.w("CouchDB sync failed for '${book.content.name}': ${e.message}")
      }
    }
  }
}
