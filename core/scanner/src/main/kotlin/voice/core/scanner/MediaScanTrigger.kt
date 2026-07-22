package voice.core.scanner

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import android.os.Environment
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.data.Book
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookRepository
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.logging.api.Logger
import voice.core.sync.CouchSync
import voice.core.sync.isRemoteNewer
import voice.core.sync.parseSyncTimestamp
import java.io.File
import java.time.Instant
import kotlin.time.measureTime

@SingleIn(AppScope::class)
@Inject
public class MediaScanTrigger
internal constructor(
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
        scanner.scan(folders)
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

  private suspend fun pullRemoteProgress(books: List<Book>) {
    for (book in books) {
      try {
        val remote = couchSync.pullProgress(book.chapters.map { it.id })
        // Compare parsed Instants, not raw strings: the Android (`...Z`) and
        // Emacs/Lua (`...+00:00`) updatedAt formats don't sort consistently
        // within the same whole-second. See voice.core.sync.parseSyncTimestamp.
        val latest = remote.entries
          .filter { isRemoteNewer(it.value.updatedAt, book.content.lastPlayedAt) }
          .maxByOrNull { parseSyncTimestamp(it.value.updatedAt) ?: Instant.EPOCH }
        if (latest != null && (latest.value.positionMs > book.content.positionInChapter ||
            latest.key != book.content.currentChapter)) {
          val (chapterId, prog) = latest
          // Stamp with the remote timestamp we just absorbed, not Instant.now():
          // claiming "now" would make subsequent pulls reject genuinely-fresher
          // updates from another device that landed in the meantime.
          val remoteAt = parseSyncTimestamp(prog.updatedAt) ?: Instant.now()
          bookRepo.updateBook(book.id) { content ->
            content.copy(
              currentChapter = chapterId,
              positionInChapter = prog.positionMs,
              lastPlayedAt = remoteAt,
            )
          }
          Logger.i("CouchDB sync: restored '${book.content.name}' to ${prog.positionMs}ms in $chapterId")
        }
      } catch (e: Exception) {
        Logger.w("CouchDB sync failed for '${book.content.name}': ${e.message}")
      }
    }
  }
}
