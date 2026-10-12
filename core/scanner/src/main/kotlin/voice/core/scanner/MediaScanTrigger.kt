package voice.core.scanner

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.os.Build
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
import voice.core.data.isAudioFile
import voice.core.data.folders.AudiobookFolders
import voice.core.data.folders.FolderType
import voice.core.data.repo.BookRepository
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory
import voice.core.documentfile.FileBasedDocumentFile
import voice.core.logging.api.Logger
import voice.core.sync.CouchSync
import voice.core.sync.Telemetry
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
  private val telemetry: Telemetry,
) {

  public val scannerActive: Flow<Boolean>
    field = MutableStateFlow(false)

  /** True when /sdcard/sync/audiobooks exists but no audio is visible to the
   *  File API and All Files Access is missing — the UI offers the grant. */
  public val defaultFolderNeedsAllFilesAccess: Flow<Boolean>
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
              val defaultFolder = File(Environment.getExternalStorageDirectory(), "sync/audiobooks")
              probeDefaultFolder(defaultFolder)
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

  /**
   * The default-folder fallback reads the the file sync tool folder via the raw File
   * API. On Android 11+ that path is MediaStore-filtered and .m4b is not
   * indexed as audio, so READ_MEDIA_AUDIO holders cannot see the books;
   * only All Files Access lifts the filter. Record what the probe saw
   * (telemetry) and tell the UI when the grant is the missing piece.
   */
  private fun probeDefaultFolder(defaultFolder: File) {
    val allFilesAccess = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
    val audioPermission = if (Build.VERSION.SDK_INT >= 33) {
      Manifest.permission.READ_MEDIA_AUDIO
    } else {
      Manifest.permission.READ_EXTERNAL_STORAGE
    }
    val audioPermissionGranted = application.checkSelfPermission(audioPermission) ==
      PackageManager.PERMISSION_GRANTED
    val bookDirs = defaultFolder.listFiles()
    val visibleAudioCount = bookDirs?.sumOf { dir ->
      if (dir.isDirectory) {
        dir.listFiles().orEmpty().count { FileBasedDocumentFile(it).isAudioFile() }
      } else {
        0
      }
    } ?: -1
    defaultFolderNeedsAllFilesAccess.value = defaultFolder.isDirectory &&
      visibleAudioCount == 0 &&
      !allFilesAccess
    telemetry.event(
      "default_folder_probe",
      mapOf(
        "path" to defaultFolder.absolutePath,
        "dirExists" to defaultFolder.isDirectory,
        "bookDirCount" to bookDirs?.size,
        "visibleAudioCount" to visibleAudioCount,
        "audioPermissionGranted" to audioPermissionGranted,
        "allFilesAccess" to allFilesAccess,
      ),
    )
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
