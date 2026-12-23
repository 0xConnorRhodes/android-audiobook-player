package voice.app.download

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import voice.core.common.rootGraph
import voice.core.sync.DownloadIntents
import voice.core.sync.DownloadServiceController

/**
 * The foreground service that owns book downloads for their whole
 * duration. [BookDownloader][voice.core.sync.BookDownloader.download]
 * records the download and starts this service; the service shows the
 * progress notification immediately (the startForegroundService
 * contract) and hands every command to [DownloadServiceController],
 * which drives the transfer until all downloads end. Because the work
 * runs under a foreground service instead of a view-model or
 * composition scope, leaving the app cannot fail a running download.
 */
public class DownloadService : Service() {

  @Inject
  public lateinit var controller: DownloadServiceController

  override fun onCreate() {
    super.onCreate()
    (rootGraph as DownloadServiceGraph).inject(this)
  }

  override fun onStartCommand(
    intent: Intent?,
    flags: Int,
    startId: Int,
  ): Int {
    ServiceCompat.startForeground(
      this,
      NOTIFICATION_ID,
      controller.foregroundNotification(),
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
      } else {
        0
      },
    )
    controller.onStartCommand(intent, startId) {
      stopSelf(startId)
    }
    return START_NOT_STICKY
  }

  override fun onBind(intent: Intent?): IBinder? = null

  override fun onDestroy() {
    controller.destroy()
    super.onDestroy()
  }

  public companion object {
    public const val NOTIFICATION_ID: Int = 4711
  }
}

@ContributesTo(AppScope::class)
public interface DownloadServiceGraph {
  public fun inject(service: DownloadService)
}
