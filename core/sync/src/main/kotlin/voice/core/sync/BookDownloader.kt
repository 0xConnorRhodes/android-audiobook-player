package voice.core.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.logging.api.Logger
import java.io.File
import java.io.FileOutputStream

public sealed interface DownloadStatus {
  public data object Downloading : DownloadStatus
  public data object Done : DownloadStatus
  public data class Failed(val error: String) : DownloadStatus
}

public data class DownloadState(
  val folderName: String,
  val downloadedBytes: Long = 0,
  val totalBytes: Long = 0,
  val status: DownloadStatus = DownloadStatus.Downloading,
) {
  public val fraction: Float
    get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
}

/**
 * Downloads books from the on-deck server into app storage.
 *
 * Each file is written to a ".part" sibling first and renamed into
 * place only when it is complete, so an interrupted download never
 * leaves a corrupt book behind: the next attempt resumes from the
 * partial file with a Range request, or restarts that one file
 * cleanly when the server does not honor ranges. Progress is
 * published in [downloads] for the in-app UI and mirrored to a
 * system notification while a download runs.
 */
@SingleIn(AppScope::class)
@Inject
public class BookDownloader(
  private val context: Context,
  private val api: OnDeckApi,
  private val storage: BookStorage,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  public val downloads: StateFlow<Map<String, DownloadState>>
    field = MutableStateFlow(emptyMap())

  public fun isDownloaded(folderName: String): Boolean = storage.isDownloaded(folderName)

  public fun download(book: OnDeckBook) {
    val folderName = book.folderName
    if (downloads.value[folderName]?.status == DownloadStatus.Downloading) return
    update(folderName) { DownloadState(folderName = folderName) }
    scope.launch {
      try {
        downloadNow(book)
        update(folderName) { it.copy(status = DownloadStatus.Done) }
        notifyFinished(book.title, failed = false)
      } catch (e: Exception) {
        Logger.e(e, "Download of $folderName failed")
        update(folderName) {
          it.copy(status = DownloadStatus.Failed(e.message ?: e::class.java.simpleName))
        }
        notifyFinished(book.title, failed = true)
      }
    }
  }

  /** Downloads every file of the book. Visible for tests. */
  public suspend fun downloadNow(book: OnDeckBook) {
    val folderName = book.folderName
    val targetDir = storage.newBookDir(folderName)
    val files = api.listFiles(folderName)
    require(files.isNotEmpty()) { "The server listed no files for this book." }
    val total = files.sumOf { it.size }
    update(folderName) { it.copy(totalBytes = total, downloadedBytes = 0) }
    var done = 0L
    for (file in files) {
      done += downloadFile(targetDir, folderName, file) { written ->
        val base = done
        update(folderName) { it.copy(downloadedBytes = base + written) }
      }
      update(folderName) { it.copy(downloadedBytes = done) }
    }
  }

  private suspend fun downloadFile(
    targetDir: File,
    folderName: String,
    file: OnDeckFile,
    onProgress: (Long) -> Unit,
  ): Long {
    val finalFile = File(targetDir, file.name)
    if (finalFile.isFile && (file.size == 0L || finalFile.length() == file.size)) {
      onProgress(finalFile.length())
      return finalFile.length()
    }
    targetDir.mkdirs()
    val partFile = File(targetDir, file.name + BookStorageRoots.PART_SUFFIX)
    val resumeFrom = if (partFile.isFile) partFile.length() else 0L
    var written = 0L
    var output: FileOutputStream? = null
    try {
      val result = api.downloadFile(
        folderName = folderName,
        fileName = file.name,
        resumeFrom = resumeFrom,
        onResponse = { resumed ->
          // The partial file is only appended to when the server
          // honored the Range request; otherwise it starts over.
          val append = resumed && resumeFrom > 0
          written = if (append) resumeFrom else 0L
          output = FileOutputStream(partFile, append)
        },
      ) { buffer, count ->
        val out = output ?: FileOutputStream(partFile, false).also { output = it }
        out.write(buffer, 0, count)
        written += count
        onProgress(written)
      }
      output?.close()
      output = null
      if (file.size > 0 && written != file.size) {
        // Keep the partial file: the next attempt resumes from it.
        throw IllegalStateException(
          "Download of ${file.name} stopped at $written of ${file.size} bytes.",
        )
      }
      check(partFile.renameTo(finalFile)) { "Could not finish downloading ${file.name}." }
      return written
    } finally {
      output?.close()
    }
  }

  /** Deletes the local copy, from whichever storage holds it. The server copy is untouched. */
  public suspend fun deleteLocal(folderName: String): Boolean = withContext(Dispatchers.IO) {
    val deleted = storage.deleteLocal(folderName)
    downloads.value = downloads.value - folderName
    deleted
  }

  private fun update(
    folderName: String,
    transform: (DownloadState) -> DownloadState,
  ) {
    val current = downloads.value
    val state = transform(current[folderName] ?: DownloadState(folderName = folderName))
    downloads.value = current + (folderName to state)
    if (state.status == DownloadStatus.Downloading) {
      notifyProgress(state)
    }
  }

  private fun notifyProgress(state: DownloadState) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle("Downloading book")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
    if (state.totalBytes > 0) {
      builder.setProgress(1000, (state.fraction * 1000).toInt(), false)
        .setContentText("${(state.fraction * 100).toInt()}%")
    } else {
      builder.setProgress(0, 0, true)
    }
    manager.notify(NOTIFICATION_ID, builder.build())
  }

  private fun notifyFinished(
    title: String,
    failed: Boolean,
  ) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(
        if (failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done,
      )
      .setContentTitle(if (failed) "Download failed" else "Download finished")
      .setContentText(title)
      .setOngoing(false)
    manager.notify(NOTIFICATION_ID, builder.build())
  }

  private fun ensureChannel(manager: NotificationManager) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      manager.createNotificationChannel(
        NotificationChannel(CHANNEL_ID, "Book downloads", NotificationManager.IMPORTANCE_LOW),
      )
    }
  }

  private companion object {
    const val CHANNEL_ID = "book_downloads"
    const val NOTIFICATION_ID = 4711
  }
}
