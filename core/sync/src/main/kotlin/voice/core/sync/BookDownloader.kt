package voice.core.sync

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.logging.api.Logger
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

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
 *
 * The transfer itself runs inside [DownloadService], a foreground
 * service: [download] only records the intent to download and starts
 * the service, and the service drives [transfer] until every
 * download ends. That is what keeps a download alive when the user
 * leaves the app, which is exactly when a plain coroutine in the UI
 * layer dies.
 *
 * A running download can be cancelled with [cancel]: the transfer
 * stops, the partial copy is discarded, the book's download state is
 * cleared, and the row returns to the plain Download state. Cancels
 * are published on [cancellations] and completions on [completions],
 * one event per finished transfer; the library rescan that brings a
 * completed book into the local list hangs off [completions].
 */
@SingleIn(AppScope::class)
@Inject
public class BookDownloader(
  private val context: Context,
  private val api: OnDeckApi,
  private val storage: BookStorage,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  /** One active transfer per folder, so cancel and duplicate starts can find it. */
  private val jobs = ConcurrentHashMap<String, Job>()

  public val downloads: StateFlow<Map<String, DownloadState>>
    field = MutableStateFlow(emptyMap())

  /** Folder names whose download was cancelled by the user. */
  public val cancellations: SharedFlow<String>
    field = MutableSharedFlow(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

  /** Folder names whose download finished successfully, one event per
   *  transfer. The scan that lists the book locally collects this:
   *  events stay exact even when the [downloads] state keeps stale Done
   *  entries around, which a Done-edge observer would misread as "no
   *  new completion". */
  public val completions: SharedFlow<String>
    field = MutableSharedFlow(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)

  public fun isDownloaded(folderName: String): Boolean = storage.isDownloaded(folderName)

  public fun download(book: OnDeckBook) {
    val folderName = book.folderName
    if (downloads.value[folderName]?.status == DownloadStatus.Downloading) return
    update(folderName) { DownloadState(folderName = folderName) }
    // The transfer itself lives in the foreground service, so it keeps
    // running when the user leaves the app. The service shell is an app
    // module component; core.sync reaches it by action plus package.
    val intent = Intent(DownloadIntents.ACTION_START_DOWNLOAD)
      .setPackage(context.packageName)
      .putExtra(DownloadIntents.EXTRA_FOLDER_NAME, folderName)
      .putExtra(DownloadIntents.EXTRA_TITLE, book.title)
    // ContextCompat falls back to a plain startService below API 26,
    // where Context.startForegroundService does not exist; the service
    // still calls startForeground itself as soon as it runs.
    ContextCompat.startForegroundService(context, intent)
  }

  /**
   * Runs the transfer for [book], publishing progress in [downloads].
   * Called by [DownloadService], which stays foreground until every
   * transfer it started has ended. Returns the job, so the service can
   * hold its lifetime open until it completes.
   */
  public fun transfer(book: OnDeckBook): Job {
    val folderName = book.folderName
    jobs[folderName]?.takeIf { it.isActive }?.let { return it }
    update(folderName) { DownloadState(folderName = folderName) }
    val job = scope.launch {
      try {
        downloadNow(book)
        update(folderName) { it.copy(status = DownloadStatus.Done) }
        completions.tryEmit(folderName)
        notifyFinished(book.title, failed = false)
      } catch (e: CancellationException) {
        withContext(NonCancellable) {
          Logger.i("Download of $folderName cancelled; discarding the partial copy")
          // Delete the partial files first and only then clear the
          // download state: the row must never fall back to plain
          // Download while a partial copy the downloaded check would
          // mistake for the book is still on disk.
          storage.deleteLocal(folderName)
          downloads.value = downloads.value - folderName
        }
        cancellations.tryEmit(folderName)
        throw e
      } catch (e: Exception) {
        Logger.e(e, "Download of $folderName failed")
        update(folderName) {
          it.copy(status = DownloadStatus.Failed(e.message ?: e::class.java.simpleName))
        }
        notifyFinished(book.title, failed = true)
      } finally {
        jobs.remove(folderName)
      }
    }
    jobs[folderName] = job
    return job
  }

  /**
   * Cancels the download of [folderName]: stops the transfer, discards
   * the partial copy, clears the download state, and removes the
   * notification. The row returns to the plain Download state, and no
   * partial folder is left behind for the library or the downloaded
   * check to mistake for the book.
   */
  public fun cancel(folderName: String) {
    clearNotifications()
    jobs.remove(folderName)?.cancel()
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
    val coroutineContext = currentCoroutineContext()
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
        // Cooperative cancellation: cancel() must stop the blocking
        // read loop of the HTTP call, tear the connection down, and
        // leave the partial file for the cleanup to discard.
        coroutineContext.ensureActive()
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

  /**
   * Deletes the local copy, from whichever storage holds it, and
   * forgets any download state for the book. The server copy is
   * untouched. Returns true when anything was deleted.
   */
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

  /** The notification the foreground service shows for its lifetime. */
  public fun foregroundNotification(): Notification {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    return progressBuilder(DownloadState(folderName = ""), indeterminate = true, cancelAction = false)
      .build()
  }

  private fun progressBuilder(
    state: DownloadState,
    indeterminate: Boolean = false,
    cancelAction: Boolean = true,
  ): NotificationCompat.Builder {
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(android.R.drawable.stat_sys_download)
      .setContentTitle("Downloading book")
      .setOngoing(true)
      .setOnlyAlertOnce(true)
    if (cancelAction) {
      builder.addAction(
        android.R.drawable.ic_menu_close_clear_cancel,
        "Cancel",
        cancelPendingIntent(state.folderName),
      )
    }
    if (indeterminate || state.totalBytes <= 0) {
      builder.setProgress(0, 0, true)
    } else {
      builder.setProgress(1000, (state.fraction * 1000).toInt(), false)
        .setContentText("${(state.fraction * 100).toInt()}%")
    }
    return builder
  }

  private fun cancelPendingIntent(folderName: String): PendingIntent {
    val intent = Intent(DownloadIntents.ACTION_CANCEL_DOWNLOAD)
      .setPackage(context.packageName)
      .putExtra(DownloadIntents.EXTRA_FOLDER_NAME, folderName)
    return PendingIntent.getBroadcast(
      context,
      0,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun notifyProgress(state: DownloadState) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    manager.notify(NOTIFICATION_ID, progressBuilder(state).build())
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
    manager.notify(FINISHED_NOTIFICATION_ID, builder.build())
  }

  private fun clearNotifications() {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.cancel(NOTIFICATION_ID)
    manager.cancel(FINISHED_NOTIFICATION_ID)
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
    const val FINISHED_NOTIFICATION_ID = 4712
  }
}
