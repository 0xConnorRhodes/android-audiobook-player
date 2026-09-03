package voice.core.sync

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import voice.core.initializer.AppInitializer

@ContributesIntoSet(AppScope::class)
@Inject
public class OnDeckCatalogInitializer(
  private val catalog: OnDeckCatalog,
  private val nextQueue: OnDeckNextQueue,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    catalog.prefetch()
    // Push next-tag toggles queued while the app was offline or killed.
    nextQueue.drain()
  }
}
