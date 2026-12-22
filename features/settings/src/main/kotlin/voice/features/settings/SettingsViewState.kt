package voice.features.settings

import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.sync.ConnectionTestResult
import voice.core.sync.SyncEvent
import java.time.LocalTime

data class SettingsViewState(
  val themeMode: ThemeMode,
  val themeColorScheme: ThemeColorScheme,
  val showThemeColorSchemePref: Boolean,
  val seekTimeInSeconds: Int,
  val autoRewindInSeconds: Int,
  val swipeDownDismissDp: Int,
  val appVersion: String,
  val dialog: Dialog?,
  val useGrid: Boolean,
  val autoSleepTimer: AutoSleepTimerViewState,
  val showAnalyticSetting: Boolean,
  val analyticsEnabled: Boolean,
  val showDeveloperMenu: Boolean,
  val showSupportDevelopment: Boolean,
  val kioskMode: Boolean,
  val syncEvents: List<SyncEvent>,
  val syncServer: SyncServerViewState = SyncServerViewState(),
) {

  enum class Dialog {
    AutoRewindAmount,
    SeekTime,
    Theme,
    ColorScheme,
    SwipeDownDismiss,
    SyncDeviceName,
    SyncCouchUrl,
    SyncCouchDbName,
    SyncCouchUser,
    SyncCouchPassword,
    SyncApiBaseUrl,
    SyncApiKey,
  }

  companion object {
    fun preview(): SettingsViewState {
      return SettingsViewState(
        themeMode = ThemeMode.FollowSystem,
        themeColorScheme = ThemeColorScheme.VoiceBlue,
        showThemeColorSchemePref = true,
        seekTimeInSeconds = 42,
        autoRewindInSeconds = 12,
        swipeDownDismissDp = 150,
        dialog = null,
        appVersion = "1.2.3",
        useGrid = true,
        autoSleepTimer = AutoSleepTimerViewState.preview(),
        analyticsEnabled = false,
        showAnalyticSetting = true,
        showDeveloperMenu = true,
        showSupportDevelopment = true,
        kioskMode = false,
        syncEvents = emptyList(),
      )
    }
  }

  data class AutoSleepTimerViewState(
    val enabled: Boolean,
    val startTime: LocalTime,
    val endTime: LocalTime,
  ) {
    companion object {
      fun preview(): AutoSleepTimerViewState {
        return AutoSleepTimerViewState(
          enabled = false,
          startTime = LocalTime.of(22, 0),
          endTime = LocalTime.of(6, 0),
        )
      }
    }
  }

  /** The user-entered server settings (Settings > Sync & services). */
  data class SyncServerViewState(
    val deviceName: String = "",
    val couchUrl: String = "",
    val couchDbName: String = "",
    val couchUser: String = "",
    val couchPassword: String = "",
    val apiBaseUrl: String = "",
    val apiKey: String = "",
    val diagnosticsEnabled: Boolean = false,
    val useSdCard: Boolean = false,
    val sdCardAvailable: Boolean = false,
    val syncTest: ConnectionTestViewState = ConnectionTestViewState(),
    val apiTest: ConnectionTestViewState = ConnectionTestViewState(),
  )

  /** One section's test-connection button state. */
  data class ConnectionTestViewState(
    val testing: Boolean = false,
    val result: ConnectionTestResult? = null,
  )
}
