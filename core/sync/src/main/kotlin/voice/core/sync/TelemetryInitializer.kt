package voice.core.sync

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import voice.core.initializer.AppInitializer

/**
 * Ensures the telemetry DB exists, installs crash capture, and emits an
 * `app_start` event on launch so each session is identifiable in CouchDB
 * by its `session` id.
 */
@ContributesIntoSet(AppScope::class)
@Inject
public class TelemetryInitializer(
  private val telemetry: Telemetry,
) : AppInitializer {

  override fun onAppStart(application: Application) {
    telemetry.attachCrashStore(application.filesDir)
    telemetry.installCrashHandler()
    telemetry.installAnrWatcher()
    telemetry.flushPendingCrash()
    telemetry.flushPendingAnr()
    telemetry.ensureDb()
    val versionName = runCatching {
      application.packageManager
        .getPackageInfo(application.packageName, 0)
        .versionName
    }.getOrNull()
    telemetry.event(
      "app_start",
      mapOf(
        "versionName" to versionName,
        "package" to application.packageName,
      ),
    )
  }
}
