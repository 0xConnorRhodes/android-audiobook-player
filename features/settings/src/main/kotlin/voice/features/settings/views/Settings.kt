package voice.features.settings.views

import android.content.ClipData
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.retain.retain
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.content.FileProvider
import androidx.navigation3.runtime.NavEntry
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.IntoSet
import dev.zacsweers.metro.Provides
import voice.core.common.rootGraphAs
import voice.core.ui.VoiceTheme
import voice.core.ui.icons.VoiceIcons
import voice.features.settings.SettingsListener
import voice.features.settings.SettingsViewEffect
import voice.features.settings.SettingsViewModel
import voice.features.settings.SettingsViewState
import voice.features.settings.views.sleeptimer.AutoSleepTimerCard
import voice.navigation.Destination
import voice.navigation.NavEntryProvider
import voice.core.strings.R as StringsR

import android.content.Context
import android.content.Intent
import java.io.File

@Composable
@Preview
private fun SettingsPreview() {
  VoiceTheme {
    Settings(
      SettingsViewState.preview(),
      SettingsListener.noop(),
    )
  }
}

@Composable
private fun Settings(
  viewState: SettingsViewState,
  listener: SettingsListener,
  snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
  pendingImportUri: android.net.Uri? = null,
  onImportConsumed: () -> Unit = {},
) {
  val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
  Scaffold(
    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    snackbarHost = {
      SnackbarHost(hostState = snackbarHostState)
    },
    topBar = {
      TopAppBar(
        scrollBehavior = scrollBehavior,
        title = {
          Text(stringResource(StringsR.string.settings_action_open))
        },
        navigationIcon = {
          IconButton(
            onClick = {
              listener.close()
            },
          ) {
            Icon(
              imageVector = VoiceIcons.Close,
              contentDescription = stringResource(StringsR.string.common_action_close),
            )
          }
        },
      )
    },
  ) { contentPadding ->
    LazyColumn(contentPadding = contentPadding) {
      if (viewState.showDeveloperMenu && !viewState.kioskMode) {
        item {
          DeveloperMenuItem(
            onClick = listener::openDeveloperMenu,
          )
        }
      }
      item {
        ListItem(
          modifier = Modifier.clickable { listener.openFolderPicker() },
          leadingContent = {
            Icon(
              imageVector = VoiceIcons.Book,
              contentDescription = stringResource(StringsR.string.library_folders_title),
            )
          },
          headlineContent = {
            Text(stringResource(StringsR.string.library_folders_title))
          },
          supportingContent = {
            Text(stringResource(StringsR.string.settings_library_folders_summary))
          },
        )
      }
      item {
        ListItem(
          modifier = Modifier.clickable { listener.openOnDeck() },
          leadingContent = {
            Icon(
              imageVector = VoiceIcons.LibraryBooks,
              contentDescription = stringResource(StringsR.string.on_deck_title),
            )
          },
          headlineContent = {
            Text(stringResource(StringsR.string.on_deck_title))
          },
          supportingContent = {
            Text(stringResource(StringsR.string.settings_on_deck_summary))
          },
        )
      }
      item {
        ThemeModeRow(viewState.themeMode, listener::onThemeModeRowClick)
      }
      if (viewState.showThemeColorSchemePref) {
        item {
          ThemeColorSchemeRow(viewState.themeColorScheme, listener::onThemeColorSchemeRowClick)
        }
      }
      if (viewState.showAnalyticSetting && !viewState.kioskMode) {
        item {
          AnalyticsRow(analyticsEnabled = viewState.analyticsEnabled, toggle = listener::toggleAnalytics)
        }
      }
      item {
        ListItem(
          modifier = Modifier.clickable { listener.toggleGrid() },
          leadingContent = {
            val icon = if (viewState.useGrid) {
              VoiceIcons.GridView
            } else {
              VoiceIcons.ViewList
            }
            Icon(
              imageVector = icon,
              contentDescription = stringResource(StringsR.string.settings_library_use_grid_title),
            )
          },
          headlineContent = { Text(stringResource(StringsR.string.settings_library_use_grid_title)) },
          trailingContent = {
            Switch(
              checked = viewState.useGrid,
              onCheckedChange = {
                listener.toggleGrid()
              },
            )
          },
        )
      }

      item {
        SeekTimeRow(viewState.seekTimeInSeconds) {
          listener.onSeekAmountRowClick()
        }
      }

      item {
        SwipeDownDismissRow(viewState.swipeDownDismissDp) {
          listener.onSwipeDownDismissRowClick()
        }
      }

      item {
        AutoRewindRow(viewState.autoRewindInSeconds) {
          listener.onAutoRewindRowClick()
        }
      }

      item {
        AutoSleepTimerCard(viewState.autoSleepTimer, listener)
      }

      item {
        ImportServerSettingsRow(
          pendingImportUri = pendingImportUri,
          onImportConsumed = onImportConsumed,
          listener = listener,
        )
      }

      item {
        SyncServerCard(viewState.syncServer, listener)
      }

      item {
        ImportServerSettingsRow(
          pendingImportUri = pendingImportUri,
          onImportConsumed = onImportConsumed,
          listener = listener,
        )
      }

      item {
        SyncLogCard(
          events = viewState.syncEvents,
          onClear = listener::clearSyncLog,
        )
      }

      item {
        AppVersion(
          appVersion = viewState.appVersion,
          onClick = listener::onAppVersionClick,
        )
      }
      if (viewState.kioskMode) {
        if (viewState.showAnalyticSetting) {
          item {
            AnalyticsRow(analyticsEnabled = viewState.analyticsEnabled, toggle = listener::toggleAnalytics)
          }
        }
        if (viewState.showDeveloperMenu) {
          item {
            DeveloperMenuItem(
              onClick = listener::openDeveloperMenu,
            )
          }
        }
      }
    }
    Dialog(viewState, listener)
  }
}

@Composable
private fun AnalyticsRow(
  analyticsEnabled: Boolean,
  toggle: () -> Unit,
) {
  ListItem(
    modifier = Modifier.clickable { toggle() },
    leadingContent = {
      Icon(
        imageVector = VoiceIcons.Analytics,
        contentDescription = null,
      )
    },
    headlineContent = {
      Text(text = stringResource(StringsR.string.settings_analytics_consent_title))
    },
    supportingContent = {
      Text(text = stringResource(StringsR.string.settings_analytics_consent_description))
    },
    trailingContent = {
      Switch(
        checked = analyticsEnabled,
        onCheckedChange = { toggle() },
      )
    },
  )
}

@ContributesTo(AppScope::class)
interface SettingsGraph {
  val settingsViewModel: SettingsViewModel
}

@ContributesTo(AppScope::class)
interface SettingsProvider {

  @Provides
  @IntoSet
  fun settingsNavEntryProvider(): NavEntryProvider<*> = NavEntryProvider<Destination.Settings> { key ->
    NavEntry(key) {
      Settings()
    }
  }
}

@Composable
fun Settings() {
  val viewModel = retain<SettingsViewModel> { rootGraphAs<SettingsGraph>().settingsViewModel }
  val snackbarHostState = remember { SnackbarHostState() }
  val viewState = viewModel.viewState()
  val context = LocalContext.current
  val currentDeveloperMenuUnlockedMessage = rememberUpdatedState("Developer Menu unlocked")
  LaunchedEffect(viewModel) {
    viewModel.viewEffects.collect { viewEffect ->
      when (viewEffect) {
        SettingsViewEffect.DeveloperMenuUnlocked -> {
          snackbarHostState.showSnackbar(currentDeveloperMenuUnlockedMessage.value)
        }
        SettingsViewEffect.NoDiagnosticsFile -> {
          snackbarHostState.showSnackbar(
            context.getString(StringsR.string.settings_share_diagnostics_missing),
          )
        }
        is SettingsViewEffect.ShareDiagnostics -> {
          shareDiagnosticsFile(context, viewEffect.file)
        }
      }
    }
  }
  val pendingImport = voice.core.sync.SettingsImportState.pendingUri
  Settings(
    viewState,
    viewModel,
    snackbarHostState,
    pendingImportUri = pendingImport,
    onImportConsumed = { voice.core.sync.SettingsImportState.pendingUri = null },
  )
}

@Composable
private fun Dialog(
  viewState: SettingsViewState,
  listener: SettingsListener,
) {
  val dialog = viewState.dialog ?: return
  when (dialog) {
    SettingsViewState.Dialog.AutoRewindAmount -> {
      AutoRewindAmountDialog(
        currentSeconds = viewState.autoRewindInSeconds,
        onSecondsConfirm = listener::autoRewindAmountChang,
        onDismiss = listener::dismissDialog,
      )
    }
    SettingsViewState.Dialog.SeekTime -> {
      SeekAmountDialog(
        currentSeconds = viewState.seekTimeInSeconds,
        onSecondsConfirm = listener::seekAmountChanged,
        onDismiss = listener::dismissDialog,
      )
    }
    SettingsViewState.Dialog.SwipeDownDismiss -> {
      SwipeDownDismissDialog(
        currentDistanceDp = viewState.swipeDownDismissDp,
        onDistanceConfirm = listener::swipeDownDismissChanged,
        onDismiss = listener::dismissDialog,
      )
    }
    SettingsViewState.Dialog.Theme -> {
      ThemeModeDialog(
        selectedThemeMode = viewState.themeMode,
        onThemeModeSelect = listener::setThemeMode,
        onDismiss = listener::dismissDialog,
      )
    }
    SettingsViewState.Dialog.ColorScheme -> {
      ThemeColorSchemeDialog(
        selectedThemeColorScheme = viewState.themeColorScheme,
        onThemeColorSchemeSelect = listener::setThemeColorScheme,
        onDismiss = listener::dismissDialog,
      )
    }
    SettingsViewState.Dialog.SyncDeviceName,
    SettingsViewState.Dialog.SyncCouchUrl,
    SettingsViewState.Dialog.SyncCouchDbName,
    SettingsViewState.Dialog.SyncCouchUser,
    SettingsViewState.Dialog.SyncCouchPassword,
    SettingsViewState.Dialog.SyncApiBaseUrl,
    SettingsViewState.Dialog.SyncApiKey,
    -> {
      SyncServerValueDialog(dialog, listener)
    }
  }
}

/**
 * Opens the share sheet for the local diagnostics events file. The
 * authority matches the FileProvider in the app manifest
 * (${applicationId}.diagnosticsprovider).
 */
private fun shareDiagnosticsFile(context: Context, file: File) {
  context.startActivity(
    diagnosticsShareIntent(
      file,
      context.packageName + ".diagnosticsprovider",
      context,
    ),
  )
}

/**
 * The ACTION_SEND intent for the diagnostics events file, wrapped in
 * the chooser. The URI also rides in the ClipData: the share sheet
 * reads the preview's name and size from the clip and hands the clip
 * grant to every target in the chain (the platform logs
 * "If a preview is desired, call Intent#setClipData()" for a stream
 * sent without it).
 */
public fun diagnosticsShareIntent(
  file: File,
  authority: String,
  context: Context,
): Intent {
  val uri = FileProvider.getUriForFile(context, authority, file)
  val send = Intent(Intent.ACTION_SEND)
    .setType("application/json")
    .putExtra(Intent.EXTRA_STREAM, uri)
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  send.clipData = ClipData.newRawUri(file.name, uri)
  return Intent.createChooser(send, null)
}
