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
import kotlinx.coroutines.delay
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
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

public sealed interface DownloadStatus {
  public data object Downloading : DownloadStatus
  public data object Done : DownloadStatus
  public data class Failed(val error: String) : DownloadStatus
}

public data class DownloadState(
  val folderName: String,
  val title: String = "",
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
 * leaves a corrupt book behind. A transient failure (a dropped
 * connection, a stalled network, a server that hung up early) is not
 * the end of a download: the transfer automatically resumes from the
 * partial file with a Range request, backing off between attempts,
 * instead of failing outright and waiting for a manual Retry. Only a
 * failure that survives every attempt, or one no retry can fix (a bad
 * API key, a missing file), ends the download as Failed. Progress is
 * published in [downloads] for the in-app UI and mirrored to a system
 * notification carrying the book title while a download runs.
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
    update(folderName) { DownloadState(folderName = folderName, title = book.title) }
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
    update(folderName) { DownloadState(folderName = folderName, title = book.title) }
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
        notifyFinished(book.title, failed = true, error = e.message)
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

  /** Thrown when the server closed the stream before the file was
   *  complete. An IOException, so the transfer treats it as transient
   *  and resumes from the partial file. */
  private class TruncatedDownloadException(name: String, written: Long, size: Long) :
    IOException("Download of $name stopped at $written of $size bytes.")

  /** A failure the transfer can recover from by resuming: the socket
   *  dropped, the read timed out on a stalled network, the server hung
   *  up early, or it answered 5xx or 429. HTTP client errors (a bad
   *  key, a missing file) are not transient; retrying them only delays
   *  the same answer. */
  private fun isTransient(e: Exception): Boolean =
    e is IOException || (e is OnDeckApiException && (e.code >= 500 || e.code == 429))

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
    var attempt = 0
    while (true) {
      attempt++
      // Fresh every attempt: each retry continues from whatever the
      // previous attempt left on disk, so a failure in the middle of a
      // large file costs nothing but the wait.
      val resumeFrom = if (partFile.isFile) partFile.length() else 0L
      var written = 0L
      var output: FileOutputStream? = null
      try {
        api.downloadFile(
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
        if (file.size > 0 && written != file.size) {
          // Keep the partial file: the next attempt resumes from it.
          throw TruncatedDownloadException(file.name, written, file.size)
        }
        output?.close()
        output = null
        check(partFile.renameTo(finalFile)) { "Could not finish downloading ${file.name}." }
        return written
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        if (attempt > RETRY_DELAYS_MS.size || !isTransient(e)) throw e
        val waitMs = RETRY_DELAYS_MS[attempt - 1]
        Logger.w(
          e,
          "Download of ${file.name} failed at $written of ${file.size} bytes " +
            "(attempt $attempt); resuming in $waitMs ms",
        )
        delay(waitMs)
      } finally {
        output?.close()
      }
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
      .setContentTitle(state.title.ifBlank { "Downloading book" })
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
    // The read loop reports every 8 KB chunk; coalescing keeps the
    // notification current without flooding SystemUI with an update
    // per chunk for an 880 MB book.
    val now = System.currentTimeMillis()
    if (now - lastProgressNotifyAt < PROGRESS_NOTIFY_MIN_INTERVAL_MS) return
    lastProgressNotifyAt = now
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    manager.notify(NOTIFICATION_ID, progressBuilder(state).build())
  }

  private var lastProgressNotifyAt = 0L

  private fun notifyFinished(
    title: String,
    failed: Boolean,
    error: String? = null,
  ) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureChannel(manager)
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(
        if (failed) android.R.drawable.stat_notify_error else android.R.drawable.stat_sys_download_done,
      )
      .setContentTitle(title)
      .setContentText(
        when {
          failed && error != null -> "Download failed: $error"
          failed -> "Download failed"
          else -> "Download finished"
        },
      )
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

    /** Waits between automatic resume attempts: after attempt 1 the
     *  transfer waits 2 s, after attempt 2 4 s, and so on. Six attempts
     *  in all, so a network that stays broken for a minute still ends
     *  in one download. */
    val RETRY_DELAYS_MS = longArrayOf(2_000L, 4_000L, 8_000L, 16_000L, 30_000L)
    const val PROGRESS_NOTIFY_MIN_INTERVAL_MS = 500L
  }
}
