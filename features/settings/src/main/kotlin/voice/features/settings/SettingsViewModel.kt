package voice.features.settings

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import voice.core.common.AppInfoProvider
import voice.core.common.DispatcherProvider
import voice.core.common.MainScope
import voice.core.data.GridMode
import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.data.store.AnalyticsConsentStore
import voice.core.data.store.AutoRewindAmountStore
import voice.core.data.store.DeveloperMenuUnlockedStore
import voice.core.data.store.GridModeStore
import voice.core.data.store.PlayerDismissSwipeDistanceStore
import voice.core.data.store.SeekTimeStore
import voice.core.data.store.SleepTimerPreferenceStore
import voice.core.data.store.ThemeColorSchemeStore
import voice.core.data.store.ThemeModeStore
import voice.core.featureflag.FeatureFlag
import voice.core.featureflag.KioskModeFeatureFlagQualifier
import voice.core.ui.DynamicColorAvailability
import voice.core.ui.GridCount
import voice.navigation.Destination
import voice.navigation.LibraryPage
import voice.navigation.LibraryPageController
import voice.navigation.Navigator
import voice.core.sync.ConnectionTester
import voice.core.sync.SyncLogger
import voice.core.sync.SyncSettings
import java.time.LocalTime

@Inject
class SettingsViewModel(
  @ThemeModeStore
  private val themeModeStore: DataStore<ThemeMode>,
  @ThemeColorSchemeStore
  private val themeColorSchemeStore: DataStore<ThemeColorScheme>,
  @AutoRewindAmountStore
  private val autoRewindAmountStore: DataStore<Int>,
  @SeekTimeStore
  private val seekTimeStore: DataStore<Int>,
  private val navigator: Navigator,
  private val libraryPageController: LibraryPageController,
  private val appInfoProvider: AppInfoProvider,
  @GridModeStore
  private val gridModeStore: DataStore<GridMode>,
  @PlayerDismissSwipeDistanceStore
  private val playerDismissSwipeDistanceStore: DataStore<Int>,
  @SleepTimerPreferenceStore
  private val sleepTimerPreferenceStore: DataStore<SleepTimerPreference>,
  @AnalyticsConsentStore
  private val analyticsConsentStore: DataStore<Boolean>,
  private val gridCount: GridCount,
  @KioskModeFeatureFlagQualifier
  private val kioskModeFeatureFlag: FeatureFlag<Boolean>,
  @DeveloperMenuUnlockedStore
  private val developerMenuUnlockedStore: DataStore<Boolean>,
  private val dynamicColorAvailability: DynamicColorAvailability,
  private val syncLogger: SyncLogger,
  private val syncSettings: SyncSettings,
  private val connectionTester: ConnectionTester,
  dispatcherProvider: DispatcherProvider,
) : SettingsListener {

  private val mainScope = MainScope(dispatcherProvider)
  internal val viewEffects: SharedFlow<SettingsViewEffect>
    field = MutableSharedFlow<SettingsViewEffect>(extraBufferCapacity = 1)
  private val dialog = mutableStateOf<SettingsViewState.Dialog?>(null)
  private val syncTest = mutableStateOf(SettingsViewState.ConnectionTestViewState())
  private val apiTest = mutableStateOf(SettingsViewState.ConnectionTestViewState())
  private var appVersionTapCount = 0

  @Composable
  fun viewState(): SettingsViewState {
    val themeMode by remember { themeModeStore.data }.collectAsState(initial = ThemeMode.FollowSystem)
    val themeColorScheme by remember { themeColorSchemeStore.data }.collectAsState(initial = ThemeColorScheme.VoiceBlue)
    val autoRewindAmount by remember { autoRewindAmountStore.data }.collectAsState(initial = 0)
    val seekTime by remember { seekTimeStore.data }.collectAsState(initial = 0)
    val swipeDownDismissDp by remember { playerDismissSwipeDistanceStore.data }
      .collectAsState(initial = 150)
    val gridMode by remember { gridModeStore.data }.collectAsState(initial = GridMode.GRID)
    val autoSleepTimer by remember { sleepTimerPreferenceStore.data }.collectAsState(
      initial = SleepTimerPreference.Default,
    )
    val analyticsEnabled by remember { analyticsConsentStore.data }.collectAsState(initial = false)
    val kioskMode = remember {
      kioskModeFeatureFlag.get()
    }
    val showDeveloperMenu by remember { developerMenuUnlockedStore.data }.collectAsState(initial = false)
    val showThemeColorSchemePref = remember {
      dynamicColorAvailability.isSupported()
    }
    val syncEvents by remember { syncLogger.events }.collectAsState(initial = emptyList())
    val syncServer = SettingsViewState.SyncServerViewState(
      deviceName = remember { syncSettings.deviceName }.collectAsState().value,
      couchUrl = remember { syncSettings.couchUrl }.collectAsState().value,
      couchDbName = remember { syncSettings.couchDbName }.collectAsState().value,
      couchUser = remember { syncSettings.couchUser }.collectAsState().value,
      couchPassword = remember { syncSettings.couchPassword }.collectAsState().value,
      apiBaseUrl = remember { syncSettings.apiBaseUrl }.collectAsState().value,
      apiKey = remember { syncSettings.apiKey }.collectAsState().value,
      diagnosticsEnabled = remember { syncSettings.diagnosticsEnabled }.collectAsState().value,
      syncTest = syncTest.value,
      apiTest = apiTest.value,
    )
    return SettingsViewState(
      themeMode = themeMode,
      themeColorScheme = themeColorScheme,
      showThemeColorSchemePref = showThemeColorSchemePref,
      seekTimeInSeconds = seekTime,
      swipeDownDismissDp = swipeDownDismissDp,
      autoRewindInSeconds = autoRewindAmount,
      dialog = dialog.value,
      appVersion = appInfoProvider.versionName,
      useGrid = when (gridMode) {
        GridMode.LIST -> false
        GridMode.GRID -> true
        GridMode.FOLLOW_DEVICE -> gridCount.useGridAsDefault()
      },
      autoSleepTimer = SettingsViewState.AutoSleepTimerViewState(
        enabled = autoSleepTimer.autoSleepTimerEnabled,
        startTime = autoSleepTimer.autoSleepStartTime,
        endTime = autoSleepTimer.autoSleepEndTime,
      ),
      analyticsEnabled = analyticsEnabled,
      showAnalyticSetting = appInfoProvider.analyticsIncluded,
      showDeveloperMenu = showDeveloperMenu,
      showSupportDevelopment = appInfoProvider.supportDevelopmentIncluded,
      kioskMode = kioskMode,
      syncEvents = syncEvents,
      syncServer = syncServer,
    )
  }

  override fun close() {
    navigator.goBack()
  }

  override fun onThemeModeRowClick() {
    dialog.value = SettingsViewState.Dialog.Theme
  }

  override fun onThemeColorSchemeRowClick() {
    dialog.value = SettingsViewState.Dialog.ColorScheme
  }

  override fun setThemeMode(themeMode: ThemeMode) {
    mainScope.launch {
      themeModeStore.updateData { themeMode }
    }
    dialog.value = null
  }

  override fun setThemeColorScheme(themeColorScheme: ThemeColorScheme) {
    mainScope.launch {
      themeColorSchemeStore.updateData { themeColorScheme }
    }
    dialog.value = null
  }

  override fun toggleGrid() {
    mainScope.launch {
      gridModeStore.updateData { currentMode ->
        when (currentMode) {
          GridMode.LIST -> GridMode.GRID
          GridMode.GRID -> GridMode.LIST
          GridMode.FOLLOW_DEVICE -> if (gridCount.useGridAsDefault()) {
            GridMode.LIST
          } else {
            GridMode.GRID
          }
        }
      }
    }
  }

  override fun seekAmountChanged(seconds: Int) {
    mainScope.launch {
      seekTimeStore.updateData { seconds }
    }
  }

  override fun swipeDownDismissChanged(distanceDp: Int) {
    mainScope.launch {
      playerDismissSwipeDistanceStore.updateData { distanceDp }
    }
  }

  override fun onSeekAmountRowClick() {
    dialog.value = SettingsViewState.Dialog.SeekTime
  }

  override fun onSwipeDownDismissRowClick() {
    dialog.value = SettingsViewState.Dialog.SwipeDownDismiss
  }

  override fun autoRewindAmountChang(seconds: Int) {
    mainScope.launch {
      autoRewindAmountStore.updateData { seconds }
    }
  }

  override fun onAutoRewindRowClick() {
    dialog.value = SettingsViewState.Dialog.AutoRewindAmount
  }

  override fun dismissDialog() {
    dialog.value = null
  }

  override fun getSupport() {
    navigator.goTo(Destination.Website("https://github.com/PaulWoitaschek/Voice/discussions/categories/q-a"))
  }

  override fun suggestIdea() {
    navigator.goTo(Destination.Website("https://github.com/PaulWoitaschek/Voice/discussions/categories/ideas"))
  }

  override fun openBugReport() {
    val url = "https://github.com/PaulWoitaschek/Voice/issues/new".toUri()
      .buildUpon()
      .appendQueryParameter("template", "bug.yml")
      .appendQueryParameter("version", appInfoProvider.versionName)
      .appendQueryParameter("androidversion", Build.VERSION.SDK_INT.toString())
      .appendQueryParameter("device", Build.MODEL)
      .toString()
    navigator.goTo(Destination.Website(url))
  }

  override fun openTranslations() {
    dismissDialog()
    navigator.goTo(Destination.Website("https://hosted.weblate.org/engage/voice/"))
  }

  override fun openFaq() {
    navigator.goTo(Destination.Website("https://voice.woitaschek.de/faq/"))
  }

  override fun openSupportVoice() {
    navigator.goTo(Destination.SupportVoice)
  }

  override fun openFolderPicker() {
    navigator.goTo(Destination.FolderPicker)
  }

  override fun openOnDeck() {
    libraryPageController.setPage(LibraryPage.OnDeck)
    navigator.goBack()
  }

  override fun setAutoSleepTimer(checked: Boolean) {
    mainScope.launch {
      sleepTimerPreferenceStore.updateData { currentPrefs ->
        currentPrefs.copy(autoSleepTimerEnabled = checked)
      }
    }
  }

  override fun setAutoSleepTimerStart(time: LocalTime) {
    mainScope.launch {
      sleepTimerPreferenceStore.updateData { currentPrefs ->
        currentPrefs.copy(autoSleepStartTime = time)
      }
    }
  }

  override fun setAutoSleepTimerEnd(time: LocalTime) {
    mainScope.launch {
      sleepTimerPreferenceStore.updateData { currentPrefs ->
        currentPrefs.copy(autoSleepEndTime = time)
      }
    }
  }

  override fun toggleAnalytics() {
    mainScope.launch {
      analyticsConsentStore.updateData { !it }
    }
  }

  override fun onAppVersionClick() {
    mainScope.launch {
      if (developerMenuUnlockedStore.data.first()) {
        return@launch
      }
      if (++appVersionTapCount >= 13) {
        developerMenuUnlockedStore.updateData { true }
        viewEffects.emit(SettingsViewEffect.DeveloperMenuUnlocked)
      }
    }
  }

  override fun openDeveloperMenu() {
    navigator.goTo(Destination.DeveloperSettings)
  }

  override fun clearSyncLog() {
    syncLogger.clear()
  }

  override fun onSyncServerRowClick(dialog: SettingsViewState.Dialog) {
    this.dialog.value = dialog
  }

  override fun setSyncServerValue(dialog: SettingsViewState.Dialog, value: String) {
    when (dialog) {
      SettingsViewState.Dialog.SyncDeviceName -> syncSettings.setDeviceName(value)
      SettingsViewState.Dialog.SyncCouchUrl -> syncSettings.setCouchUrl(value)
      SettingsViewState.Dialog.SyncCouchDbName -> syncSettings.setCouchDbName(value)
      SettingsViewState.Dialog.SyncCouchUser -> syncSettings.setCouchUser(value)
      SettingsViewState.Dialog.SyncCouchPassword -> syncSettings.setCouchPassword(value)
      SettingsViewState.Dialog.SyncApiBaseUrl -> syncSettings.setApiBaseUrl(value)
      SettingsViewState.Dialog.SyncApiKey -> syncSettings.setApiKey(value)
      else -> {}
    }
    // A shown result belongs to the values it tested; editing a value
    // in that section clears it so a stale OK never sits next to new
    // values.
    when (dialog) {
      SettingsViewState.Dialog.SyncCouchUrl,
      SettingsViewState.Dialog.SyncCouchDbName,
      SettingsViewState.Dialog.SyncCouchUser,
      SettingsViewState.Dialog.SyncCouchPassword -> syncTest.value = SettingsViewState.ConnectionTestViewState()
      SettingsViewState.Dialog.SyncApiBaseUrl,
      SettingsViewState.Dialog.SyncApiKey -> apiTest.value = SettingsViewState.ConnectionTestViewState()
      else -> {}
    }
    dismissDialog()
  }

  override suspend fun importServerSettings(
    fields: Map<String, String>,
  ): List<voice.core.sync.ImportSectionResult> {
    val parsed = voice.core.sync.ImportBundle(
      appId = voice.core.sync.SettingsImport.APP_ID,
      formatVersion = voice.core.sync.SettingsImport.FORMAT_VERSION,
      fields = fields,
    )
    val applied = voice.core.sync.SettingsImport.apply(parsed, syncSettings)
    val results = mutableListOf<voice.core.sync.ImportSectionResult>()
    val sections = applied.mapNotNull { voice.core.sync.SettingsImport.FIELD_SECTIONS[it] }.toSet()
    if ("Playback sync" in sections) {
      val detail = if (!syncSettings.syncConfigured()) {
        "Failed: sync server URL, database name, username, and password are all needed."
      } else {
        when (val r = connectionTester.testSync(
          syncSettings.couchUrl.value,
          syncSettings.couchDbName.value,
          syncSettings.couchUser.value,
          syncSettings.couchPassword.value,
        )) {
          is voice.core.sync.ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
          is voice.core.sync.ConnectionTestResult.Failure -> r.message
        }
      }
      results += voice.core.sync.ImportSectionResult(
        "Playback sync",
        detail.startsWith("OK"),
        detail,
      )
    }
    if ("On-deck catalog" in sections) {
      val detail = if (!syncSettings.apiConfigured()) {
        "Failed: on-deck API URL and key are both needed."
      } else {
        when (val r = connectionTester.testOnDeck(
          syncSettings.apiBaseUrl.value,
          syncSettings.apiKey.value,
        )) {
          is voice.core.sync.ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
          is voice.core.sync.ConnectionTestResult.Failure -> r.message
        }
      }
      results += voice.core.sync.ImportSectionResult(
        "On-deck catalog",
        detail.startsWith("OK"),
        detail,
      )
    }
    return results
  }

  override fun toggleDiagnostics(checked: Boolean) {
    syncSettings.setDiagnosticsEnabled(checked)
  }

  override fun testSyncConnection() {
    if (syncTest.value.testing) return
    syncTest.value = SettingsViewState.ConnectionTestViewState(testing = true)
    mainScope.launch {
      // Tests the values the rows show: each edit dialog saves on
      // confirm, so the store holds exactly what is on screen.
      val result = connectionTester.testSync(
        couchUrl = syncSettings.couchUrl.value,
        couchDbName = syncSettings.couchDbName.value,
        couchUser = syncSettings.couchUser.value,
        couchPassword = syncSettings.couchPassword.value,
      )
      syncTest.value = SettingsViewState.ConnectionTestViewState(result = result)
    }
  }

  override fun testApiConnection() {
    if (apiTest.value.testing) return
    apiTest.value = SettingsViewState.ConnectionTestViewState(testing = true)
    mainScope.launch {
      val result = connectionTester.testOnDeck(
        apiBaseUrl = syncSettings.apiBaseUrl.value,
        apiKey = syncSettings.apiKey.value,
      )
      apiTest.value = SettingsViewState.ConnectionTestViewState(result = result)
    }
  }
}
