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
 * Scans the library after a completed download.
 *
 * The transfer writes the book's files into app storage, but the local
 * books list is built by the scanner, so the book only appears once a
 * scan runs over the download roots. This trigger turns every
 * completion on [BookDownloader.completions] into that scan, at the
 * app layer, so listing never depends on any screen being open.
 *
 * The scan uses restartIfScanning: a startup or screen-open scan must
 * not silently swallow the hand-off just because the transfer ended
 * while it was in flight. The restart re-scans from scratch, which is
 * idempotent — chapters and positions are kept by the repos.
 *
 * This used to live in the On deck view-model, watching the downloads
 * state for a "first Done" edge. Two ways to lose the listing came
 * with that: the stale Done entry of an earlier download kept the edge
 * from ever firing again in the same process (every download after the
 * first completed without a scan and stayed off the local list), and
 * the plain scan was dropped whenever another scan was mid-flight.
 * The per-completion event plus the restart semantics close both.
 */
@ContributesIntoSet(AppScope::class)
@Inject
public class DownloadCompletedScanTrigger(
  private val downloader: BookDownloader,
  private val mediaScanTrigger: MediaScanTrigger,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    CoroutineScope(Dispatchers.IO).launch {
      downloader.completions.collect {
        mediaScanTrigger.scan(restartIfScanning = true)
      }
    }
  }
}
