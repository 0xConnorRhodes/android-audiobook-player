package voice.app.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import voice.core.common.rootGraph
import voice.core.sync.BookDownloader
import voice.core.sync.DownloadIntents

/**
 * The download notification's Cancel action. Cancels the download of
 * the extra folder: the transfer stops, the partial copy is discarded,
 * the download state is cleared, and the notification is removed. The
 * rescan after the cancel is driven through
 * [BookDownloader.cancellations] so the library never keeps a
 * cancelled book visible.
 */
public class DownloadCancelReceiver : BroadcastReceiver() {

  @Inject
  public lateinit var downloader: BookDownloader

  override fun onReceive(
    context: Context,
    intent: Intent?,
  ) {
    (rootGraph as DownloadCancelReceiverGraph).inject(this)
    val folderName = intent?.getStringExtra(DownloadIntents.EXTRA_FOLDER_NAME) ?: return
    downloader.cancel(folderName)
  }
}

@ContributesTo(AppScope::class)
public interface DownloadCancelReceiverGraph {
  public fun inject(receiver: DownloadCancelReceiver)
}
