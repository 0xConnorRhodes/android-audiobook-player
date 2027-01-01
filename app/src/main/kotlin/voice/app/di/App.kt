package voice.app.di

import android.app.Application
import dev.zacsweers.metro.HasMemberInjections
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.createGraphFactory
import voice.core.common.rootGraph
import voice.core.initializer.AppInitializer
import voice.core.ui.Tls

@HasMemberInjections
open class App : Application() {

  @Inject
  lateinit var appInitializers: Set<AppInitializer>

  override fun onCreate() {
    super.onCreate()

    // TLS first, before the graph or any initializer can touch the
    // network: below Android 10 this installs the bundled Conscrypt
    // provider and root store; on Android 10 and newer it is a
    // deliberate no-op and the platform stack stays exactly as it is.
    Tls.init(this)

    rootGraph = createGraph()
      .also { graph ->
        graph.inject(this)
      }

    appInitializers.forEach {
      it.onAppStart(this)
    }

    // The ADB import provider binds during app start: its calls can
    // outrun onCreate, so it waits on this.
    voice.app.adb.AdbInitLatch.countDown()
  }

  open fun createGraph(): AppGraph {
    return createGraphFactory<ProductionAppGraph.Factory>().create(this)
  }
}
