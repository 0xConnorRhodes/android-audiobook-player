package voice.app.download

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import voice.core.initializer.AppInitializer
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.BookDownloader

/**
 * Rescans the library after a cancelled download. The cancel discards
 * the partial folder, but a scan that ran mid-download may already
 * have catalogued it as a book; this trigger is what makes a cancelled
 * book disappear from the On phone library instead of lingering as a
 * dead entry until the next scan.
 */
@ContributesIntoSet(AppScope::class)
@Inject
public class DownloadCancelScanTrigger(
  private val downloader: BookDownloader,
  private val mediaScanTrigger: MediaScanTrigger,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(Dispatchers.IO).launch {
      downloader.cancellations.collect {
        mediaScanTrigger.scan()
      }
    }
  }
}
