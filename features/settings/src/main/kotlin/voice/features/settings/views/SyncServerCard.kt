package voice.features.settings.views

import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
