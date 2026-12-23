package voice.core.sync

import android.app.Notification
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The download logic behind [DownloadService], in a directly
 * constructible form so tests can drive it. One [onStartCommand] call
 * mirrors one service start command: it launches the transfer for the
 * book the command carries and keeps the service alive (through the
 * [stop] callback) until every transfer has ended. The controller owns
 * no UI or composition scope — the service shell is the only thing
 * tied to Android's lifecycle, which is what keeps a download running
 * when the user leaves the app.
 */
@SingleIn(AppScope::class)
@Inject
public class DownloadServiceController(private val downloader: BookDownloader) {

  /** The live download states, for tests and status surfaces. */
  public val downloads: StateFlow<Map<String, DownloadState>> get() = downloader.downloads

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private var lastStartId: Int = Int.MIN_VALUE

  /** The notification the foreground service must show immediately. */
  public fun foregroundNotification(): Notification = downloader.foregroundNotification()

  /** Handles one service start command. [stop] runs `stopSelf` when the
   *  queue drains; pass the service's stopSelf bound to the last start
   *  id so a newer command always wins over the stop. */
  public fun onStartCommand(
    intent: Intent?,
    startId: Int,
    stop: () -> Unit,
  ) {
    lastStartId = startId
    val folderName = intent?.getStringExtra(DownloadIntents.EXTRA_FOLDER_NAME)
    val title = intent?.getStringExtra(DownloadIntents.EXTRA_TITLE) ?: folderName
    if (folderName == null) {
      stopIfIdle(stop)
      return
    }
    // downloadNow only reads the folder name and title, so the minimal
    // catalog entry the intent carries is enough for the transfer.
    val job = downloader.transfer(
      OnDeckBook(
        folderName = folderName,
        phoneName = folderName,
        title = title ?: folderName,
        author = "",
        location = "server",
      ),
    )
    scope.launch {
      job.join()
      stopIfIdle(stop)
    }
  }

  private fun stopIfIdle(stop: () -> Unit) {
    val downloading = downloader.downloads.value.values.any {
      it.status == DownloadStatus.Downloading
    }
    if (!downloading) {
      stop()
    }
  }

  public fun destroy() {
    scope.cancel()
  }
}
