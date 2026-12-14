package voice.core.sync

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import voice.core.initializer.AppInitializer

/**
 * Installs crash capture and the ANR watcher, flushes any pending crash
 * or ANR snapshot into the local diagnostics file, and emits an `app_start`
 * event so each session is identifiable by its `session` id. Everything is
 * local-only (see [Telemetry]); with diagnostics off, nothing is recorded.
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
