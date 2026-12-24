package voice.features.settings

import androidx.datastore.core.DataStore
import app.cash.molecule.RecompositionMode
import app.cash.molecule.launchMolecule
import app.cash.turbine.test
import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import voice.core.common.AppInfoProvider
import voice.core.common.DispatcherProvider
import voice.core.data.GridMode
import voice.core.data.ThemeColorScheme
import voice.core.data.ThemeMode
import voice.core.data.sleeptimer.SleepTimerPreference
import voice.core.featureflag.MemoryFeatureFlag
import voice.core.ui.DynamicColorAvailability
import voice.core.ui.GridCount
import voice.core.sync.ConnectionTestResult
import voice.core.sync.ConnectionTester
import voice.core.sync.SyncSettings
import voice.core.sync.SyncLogger
import voice.core.sync.Telemetry
import voice.navigation.Destination
import voice.navigation.LibraryPage
import voice.navigation.LibraryPageController
import voice.navigation.Navigator
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Instant

class SettingsViewModelTest {

  private val scope = TestScope()
  private val themeModeStore = MemoryDataStore(ThemeMode.FollowSystem)
  private val themeColorSchemeStore = MemoryDataStore(ThemeColorScheme.VoiceBlue)
  private val autoRewindAmountStore = MemoryDataStore(10)
  private val seekTimeStore = MemoryDataStore(30)
  private val gridModeStore = MemoryDataStore(GridMode.GRID)
  private val sleepTimerPreferenceStore = MemoryDataStore(SleepTimerPreference.Default)
  private val analyticsConsentStore = MemoryDataStore(false)
  private val developerMenuUnlockedStore = MemoryDataStore(false)
  private val navigator = mockk<Navigator> {
    every { goTo(any()) } just Runs
    every { goBack() } just Runs
  }
  private val libraryPageController = LibraryPageController()
  private val appInfoProvider = mockk<AppInfoProvider> {
    every { versionName } returns "1.2.3"
    every { analyticsIncluded } returns true
    every { supportDevelopmentIncluded } returns true
    every { installTime } returns Instant.parse("2026-06-01T00:00:00Z")
  }
  private val gridCount = mockk<GridCount> {
    every { useGridAsDefault() } returns true
  }
  private val kioskModeFeatureFlag = MemoryFeatureFlag(false)
  private val dynamicColorAvailability = mockk<DynamicColorAvailability> {
    every { isSupported() } returns true
  }
  private val syncSettings = FakeSyncSettings()
  private val connectionTester = FakeConnectionTester()
  private val telemetry = mockk<Telemetry> {
    every { eventsFile() } returns null
  }

  private val viewModel = SettingsViewModel(
    themeModeStore = themeModeStore,
    themeColorSchemeStore = themeColorSchemeStore,
    autoRewindAmountStore = autoRewindAmountStore,
    seekTimeStore = seekTimeStore,
    navigator = navigator,
    libraryPageController = libraryPageController,
    appInfoProvider = appInfoProvider,
    gridModeStore = gridModeStore,
    playerDismissSwipeDistanceStore = MemoryDataStore(150),
    sleepTimerPreferenceStore = sleepTimerPreferenceStore,
    analyticsConsentStore = analyticsConsentStore,
    gridCount = gridCount,
    kioskModeFeatureFlag = kioskModeFeatureFlag,
    developerMenuUnlockedStore = developerMenuUnlockedStore,
    dynamicColorAvailability = dynamicColorAvailability,
    syncLogger = SyncLogger(),
    syncSettings = syncSettings,
    telemetry = telemetry,
    bookStorage = mockk { every { sdAvailable() } returns false },
    connectionTester = connectionTester,
    dispatcherProvider = DispatcherProvider(scope.coroutineContext, scope.coroutineContext, scope.coroutineContext),
  )

  @Test
  fun `view state defaults to follow system and voice blue`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem().let {
        assertEquals(expected = ThemeMode.FollowSystem, actual = it.themeMode)
        assertEquals(expected = ThemeColorScheme.VoiceBlue, actual = it.themeColorScheme)
      }
    }
  }

  @Test
  fun `theme mode changes update view state`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = ThemeMode.FollowSystem, actual = awaitItem().themeMode)

      viewModel.setThemeMode(ThemeMode.Dark)
      assertEquals(expected = ThemeMode.Dark, actual = awaitItem().themeMode)

      viewModel.setThemeMode(ThemeMode.Light)
      assertEquals(expected = ThemeMode.Light, actual = awaitItem().themeMode)

      viewModel.setThemeMode(ThemeMode.FollowSystem)
      assertEquals(expected = ThemeMode.FollowSystem, actual = awaitItem().themeMode)
    }
  }

  @Test
  fun `color scheme setting is visible when dynamic color is supported`() = scope.runTest {
    every { dynamicColorAvailability.isSupported() } returns true

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = true, actual = awaitItem().showThemeColorSchemePref)
    }
  }

  @Test
  fun `color scheme setting is hidden when dynamic color is unsupported`() = scope.runTest {
    every { dynamicColorAvailability.isSupported() } returns false

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = false, actual = awaitItem().showThemeColorSchemePref)
    }
  }

  @Test
  fun `selecting dynamic color updates view state`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = ThemeColorScheme.VoiceBlue, actual = awaitItem().themeColorScheme)

      viewModel.setThemeColorScheme(ThemeColorScheme.Dynamic)

      assertEquals(expected = ThemeColorScheme.Dynamic, actual = awaitItem().themeColorScheme)
    }
  }

  @Test
  fun `developer menu is hidden until app version tapped 13 times`() = scope.runTest {
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = false, actual = awaitItem().showDeveloperMenu)

      repeat(13) {
        viewModel.onAppVersionClick()
      }

      assertEquals(expected = true, actual = awaitItem().showDeveloperMenu)
    }
  }

  @Test
  fun `developer menu unlock emits snackbar effect`() = scope.runTest {
    viewModel.viewEffects.test {
      repeat(13) {
        viewModel.onAppVersionClick()
      }

      assertIs<SettingsViewEffect.DeveloperMenuUnlocked>(awaitItem())
    }
  }

  @Test
  fun `openDeveloperMenu navigates to developer settings`() {
    viewModel.openDeveloperMenu()

    verify(exactly = 1) {
      navigator.goTo(Destination.DeveloperSettings)
    }
  }

  @Test
  fun `openSupportVoice navigates to support screen`() {
    viewModel.openSupportVoice()

    verify(exactly = 1) {
      navigator.goTo(Destination.SupportVoice)
    }
  }

  @Test
  fun `openFolderPicker navigates to folder picker`() {
    viewModel.openFolderPicker()

    verify(exactly = 1) {
      navigator.goTo(Destination.FolderPicker)
    }
  }

  @Test
  fun `openOnDeck switches to the on-deck library tab`() {
    viewModel.openOnDeck()

    assertEquals(LibraryPage.OnDeck, libraryPageController.page.value)
    verify(exactly = 1) {
      navigator.goBack()
    }
  }

  @Test
  fun `view state shows support development when included`() = scope.runTest {
    every { appInfoProvider.supportDevelopmentIncluded } returns true

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = true, actual = awaitItem().showSupportDevelopment)
    }
  }

  @Test
  fun `view state hides support development when not included`() = scope.runTest {
    every { appInfoProvider.supportDevelopmentIncluded } returns false

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      assertEquals(expected = false, actual = awaitItem().showSupportDevelopment)
    }
  }

  @Test
  fun `view state exposes kiosk mode`() = scope.runTest {
    kioskModeFeatureFlag.value = true

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem().let {
        assertEquals(expected = true, actual = it.kioskMode)
      }
    }
  }

  @Test
  fun `sync server values write through to the settings store`() = scope.runTest {
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchUrl, "https://couch.example.invalid ")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchDbName, "positions")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchUser, "audiobook")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchPassword, "secret")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncApiBaseUrl, "https://api.example.invalid")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncApiKey, "key")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncDeviceName, "device-1")

    assertEquals(expected = "https://couch.example.invalid", actual = syncSettings.couchUrl.value)
    assertEquals(expected = "positions", actual = syncSettings.couchDbName.value)
    assertEquals(expected = "audiobook", actual = syncSettings.couchUser.value)
    assertEquals(expected = "secret", actual = syncSettings.couchPassword.value)
    assertEquals(expected = "https://api.example.invalid", actual = syncSettings.apiBaseUrl.value)
    assertEquals(expected = "key", actual = syncSettings.apiKey.value)
    assertEquals(expected = "device-1", actual = syncSettings.deviceName.value)
    assertEquals(expected = true, actual = syncSettings.syncConfigured())
    assertEquals(expected = true, actual = syncSettings.apiConfigured())
  }

  @Test
  fun `diagnostics toggle writes through to the settings store`() = scope.runTest {
    viewModel.toggleDiagnostics(true)
    assertEquals(expected = true, actual = syncSettings.diagnosticsEnabled.value)
    viewModel.toggleDiagnostics(false)
    assertEquals(expected = false, actual = syncSettings.diagnosticsEnabled.value)
  }

  @Test
  fun `shareDiagnostics without an events file emits the missing-file effect`() = scope.runTest {
    every { telemetry.eventsFile() } returns null

    viewModel.viewEffects.test {
      viewModel.shareDiagnostics()

      assertIs<SettingsViewEffect.NoDiagnosticsFile>(awaitItem())
    }
  }

  @Test
  fun `shareDiagnostics emits the events file to share`() = scope.runTest {
    val events = Files.createTempDirectory("diagnostics")
      .resolve("telemetry")
      .resolve("events.jsonl")
      .toFile()
    every { telemetry.eventsFile() } returns events

    viewModel.viewEffects.test {
      viewModel.shareDiagnostics()

      val effect = awaitItem()
      assertIs<SettingsViewEffect.ShareDiagnostics>(effect)
      assertEquals(expected = events, actual = effect.file)
    }
  }

  @Test
  fun `test sync connection probes the shown values and shows success`() = scope.runTest {
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchUrl, "https://couch.example.invalid")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchDbName, "positions")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchUser, "audiobook")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchPassword, "secret")
    connectionTester.syncResult = ConnectionTestResult.Success(200)

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.testSyncConnection()
      var state = awaitItem()
      while (state.syncServer.syncTest.result == null) {
        state = awaitItem()
      }
      assertEquals(
        expected = ConnectionTestResult.Success(200),
        actual = state.syncServer.syncTest.result,
      )
      assertEquals(expected = false, actual = state.syncServer.syncTest.testing)
    }
    assertEquals(
      expected = listOf("https://couch.example.invalid", "positions", "audiobook", "secret"),
      actual = connectionTester.lastSyncArgs,
    )
  }

  @Test
  fun `test api connection shows the raw failure`() = scope.runTest {
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncApiBaseUrl, "https://api.example.invalid")
    viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncApiKey, "key")
    connectionTester.apiResult = ConnectionTestResult.Failure("HTTP 401 Unauthorized: bad key")

    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.testApiConnection()
      var state = awaitItem()
      while (state.syncServer.apiTest.result == null) {
        state = awaitItem()
      }
      assertEquals(
        expected = ConnectionTestResult.Failure("HTTP 401 Unauthorized: bad key"),
        actual = state.syncServer.apiTest.result,
      )
    }
    assertEquals(
      expected = listOf("https://api.example.invalid", "key"),
      actual = connectionTester.lastApiArgs,
    )
  }

  @Test
  fun `editing a value clears that section test result`() = scope.runTest {
    connectionTester.syncResult = ConnectionTestResult.Success(200)
    backgroundScope.launchMolecule(RecompositionMode.Immediate) {
      viewModel.viewState()
    }.test {
      awaitItem()
      viewModel.testSyncConnection()
      var state = awaitItem()
      while (state.syncServer.syncTest.result == null) {
        state = awaitItem()
      }
      assertEquals(
        expected = ConnectionTestResult.Success(200),
        actual = state.syncServer.syncTest.result,
      )
      viewModel.setSyncServerValue(SettingsViewState.Dialog.SyncCouchPassword, "new-secret")
      assertEquals(
        expected = null,
        actual = awaitItem().syncServer.syncTest.result,
      )
    }
  }

  @Test
  fun `unconfigured settings keep both server features off`() {
    val empty = FakeSyncSettings()
    assertEquals(expected = false, actual = empty.syncConfigured())
    assertEquals(expected = false, actual = empty.apiConfigured())
  }
}

private class MemoryDataStore<T>(initial: T) : DataStore<T> {

  private val value = MutableStateFlow(initial)

  override val data: Flow<T> get() = value

  override suspend fun updateData(transform: suspend (t: T) -> T): T {
    return value.updateAndGet { transform(it) }
  }
}

private class FakeSyncSettings : SyncSettings {

  private val _deviceName = MutableStateFlow("voice")
  private val _couchUrl = MutableStateFlow("")
  private val _couchDbName = MutableStateFlow("")
  private val _couchUser = MutableStateFlow("")
  private val _couchPassword = MutableStateFlow("")
  private val _apiBaseUrl = MutableStateFlow("")
  private val _apiKey = MutableStateFlow("")
  private val _diagnosticsEnabled = MutableStateFlow(false)
  private val _useSdCard = MutableStateFlow(false)

  override val deviceName: StateFlow<String> get() = _deviceName
  override val couchUrl: StateFlow<String> get() = _couchUrl
  override val couchDbName: StateFlow<String> get() = _couchDbName
  override val couchUser: StateFlow<String> get() = _couchUser
  override val couchPassword: StateFlow<String> get() = _couchPassword
  override val apiBaseUrl: StateFlow<String> get() = _apiBaseUrl
  override val apiKey: StateFlow<String> get() = _apiKey
  override val diagnosticsEnabled: StateFlow<Boolean> get() = _diagnosticsEnabled
  override val useSdCard: StateFlow<Boolean> get() = _useSdCard

  override fun syncConfigured(): Boolean =
    _couchUrl.value.isNotBlank() && _couchDbName.value.isNotBlank() &&
      _couchUser.value.isNotBlank() && _couchPassword.value.isNotBlank()

  override fun apiConfigured(): Boolean =
    _apiBaseUrl.value.isNotBlank() && _apiKey.value.isNotBlank()

  override fun setDeviceName(name: String) {
    _deviceName.value = name.trim().ifEmpty { "voice" }
  }

  override fun setCouchUrl(url: String) {
    _couchUrl.value = url.trim().trimEnd('/')
  }

  override fun setCouchDbName(db: String) {
    _couchDbName.value = db.trim()
  }

  override fun setCouchUser(user: String) {
    _couchUser.value = user.trim()
  }

  override fun setCouchPassword(password: String) {
    _couchPassword.value = password
  }

  override fun setApiBaseUrl(base: String) {
    _apiBaseUrl.value = base.trim().trimEnd('/')
  }

  override fun setApiKey(key: String) {
    _apiKey.value = key
  }

  override fun setDiagnosticsEnabled(enabled: Boolean) {
    _diagnosticsEnabled.value = enabled
  }

  override fun setUseSdCard(enabled: Boolean) {
    _useSdCard.value = enabled
  }
}

private class FakeConnectionTester : ConnectionTester {

  var syncResult: ConnectionTestResult = ConnectionTestResult.Success(200)
  var apiResult: ConnectionTestResult = ConnectionTestResult.Success(200)
  var lastSyncArgs: List<String>? = null
  var lastApiArgs: List<String>? = null

  override suspend fun testSync(
    couchUrl: String,
    couchDbName: String,
    couchUser: String,
    couchPassword: String,
  ): ConnectionTestResult {
    lastSyncArgs = listOf(couchUrl, couchDbName, couchUser, couchPassword)
    return syncResult
  }

  override suspend fun testOnDeck(
    apiBaseUrl: String,
    apiKey: String,
  ): ConnectionTestResult {
    lastApiArgs = listOf(apiBaseUrl, apiKey)
    return apiResult
  }
}
