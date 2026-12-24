package voice.features.settings.views

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import voice.core.sync.ConnectionTestResult
import voice.core.ui.icons.VoiceIcons
import voice.features.settings.SettingsListener
import voice.features.settings.SettingsViewState
import voice.core.strings.R as StringsR

/**
 * The user-entered server settings (CouchDB playback sync, the on-deck
 * API, local diagnostics). Every value is entered on the device and
 * stored app-privately; secrets are Keystore-encrypted at rest. Nothing
 * here is baked into the build, and the features stay off until the
 * fields are filled in.
 */
@Composable
fun SyncServerCard(
  state: SettingsViewState.SyncServerViewState,
  listener: SettingsListener,
) {
  ListItem(
    headlineContent = {
      Text(stringResource(StringsR.string.settings_sync_server_title))
    },
    supportingContent = {
      Text(stringResource(StringsR.string.settings_sync_server_summary))
    },
    leadingContent = {
      Icon(imageVector = VoiceIcons.Settings, contentDescription = null)
    },
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_device),
    value = state.deviceName,
    dialog = SettingsViewState.Dialog.SyncDeviceName,
    listener = listener,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_couch_url),
    value = state.couchUrl,
    dialog = SettingsViewState.Dialog.SyncCouchUrl,
    listener = listener,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_couch_db),
    value = state.couchDbName,
    dialog = SettingsViewState.Dialog.SyncCouchDbName,
    listener = listener,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_couch_user),
    value = state.couchUser,
    dialog = SettingsViewState.Dialog.SyncCouchUser,
    listener = listener,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_couch_password),
    value = state.couchPassword,
    dialog = SettingsViewState.Dialog.SyncCouchPassword,
    listener = listener,
    secret = true,
  )
  TestConnectionRow(
    label = stringResource(StringsR.string.settings_sync_server_test_sync),
    state = state.syncTest,
    onClick = listener::testSyncConnection,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_api_url),
    value = state.apiBaseUrl,
    dialog = SettingsViewState.Dialog.SyncApiBaseUrl,
    listener = listener,
  )
  SyncServerRow(
    label = stringResource(StringsR.string.settings_sync_server_api_key),
    value = state.apiKey,
    dialog = SettingsViewState.Dialog.SyncApiKey,
    listener = listener,
    secret = true,
  )
  TestConnectionRow(
    label = stringResource(StringsR.string.settings_sync_server_test_api),
    state = state.apiTest,
    onClick = listener::testApiConnection,
  )
  ListItem(
    modifier = if (state.sdCardAvailable) {
      Modifier.clickable { listener.toggleSdCard(!state.useSdCard) }
    } else {
      Modifier
    },
    headlineContent = {
      Text(stringResource(StringsR.string.settings_downloads_sd_card))
    },
    supportingContent = {
      Text(
        stringResource(
          if (state.sdCardAvailable) {
            StringsR.string.settings_downloads_sd_card_summary
          } else {
            StringsR.string.settings_downloads_sd_card_absent
          },
        ),
      )
    },
    trailingContent = {
      Switch(
        checked = state.useSdCard && state.sdCardAvailable,
        enabled = state.sdCardAvailable,
        onCheckedChange = { listener.toggleSdCard(it) },
      )
    },
  )
  ListItem(
    modifier = Modifier.clickable { listener.toggleDiagnostics(!state.diagnosticsEnabled) },
    headlineContent = {
      Text(stringResource(StringsR.string.settings_sync_server_diagnostics))
    },
    supportingContent = {
      Text(stringResource(StringsR.string.settings_sync_server_diagnostics_summary))
    },
    trailingContent = {
      Switch(
        checked = state.diagnosticsEnabled,
        onCheckedChange = { listener.toggleDiagnostics(it) },
      )
    },
  )
  ListItem(
    modifier = Modifier.clickable { listener.shareDiagnostics() },
    headlineContent = {
      Text(stringResource(StringsR.string.settings_sync_server_share_diagnostics))
    },
    supportingContent = {
      Text(stringResource(StringsR.string.settings_sync_server_share_diagnostics_summary))
    },
  )
}

/**
 * One section's test-connection button, matching the pattern in the
 * other apps: the button reads "Testing…" while the probe runs, then
 * the raw result sits next to it, "OK (HTTP 200)" on success or the
 * unedited error text on failure. The note states what is tested:
 * the values shown in the rows above (each edit dialog saves on
 * confirm, so there is no separate unsaved state to test).
 */
@Composable
private fun TestConnectionRow(
  label: String,
  state: SettingsViewState.ConnectionTestViewState,
  onClick: () -> Unit,
) {
  ListItem(
    headlineContent = {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Button(
          onClick = onClick,
          enabled = !state.testing,
        ) {
          Text(
            if (state.testing) {
              stringResource(StringsR.string.settings_sync_server_testing)
            } else {
              label
            },
          )
        }
        state.result?.let { result ->
          Spacer(Modifier.width(12.dp))
          Text(
            when (result) {
              is ConnectionTestResult.Success -> "OK (HTTP ${result.code})"
              is ConnectionTestResult.Failure -> result.message
            },
            style = MaterialTheme.typography.bodySmall,
            color = when (result) {
              is ConnectionTestResult.Success -> MaterialTheme.colorScheme.primary
              is ConnectionTestResult.Failure -> MaterialTheme.colorScheme.error
            },
            modifier = Modifier.weight(1f),
          )
        }
      }
    },
    supportingContent = {
      Text(
        stringResource(StringsR.string.settings_sync_server_test_note),
        style = MaterialTheme.typography.bodySmall,
      )
    },
  )
}

@Composable
private fun SyncServerRow(
  label: String,
  value: String,
  dialog: SettingsViewState.Dialog,
  listener: SettingsListener,
  secret: Boolean = false,
) {
  ListItem(
    modifier = Modifier.clickable { listener.onSyncServerRowClick(dialog) },
    headlineContent = {
      Text(label)
    },
    supportingContent = {
      val shown = when {
        value.isBlank() -> stringResource(StringsR.string.common_not_set)
        secret -> "••••••••"
        else -> value
      }
      Text(shown, style = MaterialTheme.typography.bodySmall)
    },
  )
}

@Composable
fun SyncServerValueDialog(
  dialog: SettingsViewState.Dialog,
  listener: SettingsListener,
) {
  var text by remember(dialog) { mutableStateOf("") }
  val secret = dialog == SettingsViewState.Dialog.SyncCouchPassword ||
    dialog == SettingsViewState.Dialog.SyncApiKey
  AlertDialog(
    onDismissRequest = { listener.dismissDialog() },
    title = {
      Text(stringResource(StringsR.string.settings_sync_server_edit_title))
    },
    text = {
      OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        visualTransformation = if (secret) {
          PasswordVisualTransformation()
        } else {
          VisualTransformation.None
        },
        singleLine = true,
      )
    },
    dismissButton = {
      TextButton(onClick = { listener.dismissDialog() }) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
    confirmButton = {
      TextButton(onClick = { listener.setSyncServerValue(dialog, text) }) {
        Text(stringResource(StringsR.string.common_dialog_confirm))
      }
    },
  )
}
