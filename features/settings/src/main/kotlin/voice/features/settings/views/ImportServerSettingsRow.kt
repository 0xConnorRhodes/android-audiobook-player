package voice.features.settings.views

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import voice.core.sync.ImportSectionResult
import voice.core.sync.InvalidBundleException
import voice.core.sync.SettingsImport
import voice.core.sync.WrongAppException
import voice.features.settings.SettingsListener

/**
 * Settings import: selecting a bundle from the synced settings
 * folder applies it in the same step, then both sections are probed
 * with the raw outcomes shown. Values are never displayed: the
 * results name sections. A wrong-app or unreadable file shows its
 * error and nothing is applied.
 */
@Composable
fun ImportServerSettingsRow(
  pendingImportUri: Uri?,
  onImportConsumed: () -> Unit,
  listener: SettingsListener,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var results by remember { mutableStateOf<List<ImportSectionResult>?>(null) }
  var skipped by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }

  fun loadBundle(uri: Uri) {
    scope.launch {
      try {
        val text = withContext(Dispatchers.IO) {
          context.contentResolver.openInputStream(uri)
            ?.bufferedReader()?.use { it.readText() }
            ?: throw InvalidBundleException(
              "Could not read the selected file.",
            )
        }
        val parsed = SettingsImport.parse(text)
        if (parsed.fields.keys.none { it in SettingsImport.FIELD_SECTIONS }) {
          results = null
          skipped = null
          error = "No fields this app uses."
          return@launch
        }
        error = null
        skipped = parsed.fields.keys
          .filter { it !in SettingsImport.FIELD_SECTIONS }
          .takeIf { it.isNotEmpty() }
          ?.joinToString(", ")
        results = listener.importServerSettings(parsed.fields)
      } catch (e: WrongAppException) {
        results = null
        skipped = null
        error = e.message
      } catch (e: Exception) {
        results = null
        skipped = null
        error = e.message ?: e.toString()
      }
    }
  }

  // A bundle opened from outside arrives as the pending Uri; take it
  // once and clear the hand-off.
  LaunchedEffect(pendingImportUri) {
    if (pendingImportUri != null) {
      loadBundle(pendingImportUri)
      onImportConsumed()
    }
  }

  val picker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument(),
  ) { uri -> if (uri != null) loadBundle(uri) }

  ListItem(
    modifier = Modifier.clickable { picker.launch(IMPORT_MIME_TYPES) },
    headlineContent = { Text("Import settings") },
    supportingContent = {
      Text("From a settings file in the synced settings folder")
    },
  )

  results?.let { probes ->
    Column {
      probes.forEach { line ->
        Text(
          "${line.section}: ${line.detail}",
          style = MaterialTheme.typography.bodySmall,
          fontFamily = FontFamily.Monospace,
          color = if (line.ok) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(start = 16.dp),
        )
      }
    }
    Spacer(Modifier.height(8.dp))
    skipped?.let {
      Text(
        "Not used by this app: $it",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp),
      )
    }
    Text(
      "Choose another settings file",
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier
        .clickable { picker.launch(IMPORT_MIME_TYPES) }
        .padding(vertical = 8.dp, horizontal = 16.dp),
    )
  }

  error?.let { message ->
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
      modifier = Modifier.padding(start = 16.dp),
    )
  }
}

// */* on purpose: pickers that filter strictly by the provider-reported
// MIME type (EMUI) hide .json files whose provider doesn't declare
// application/json. The import path validates the picked file anyway.
private val IMPORT_MIME_TYPES = arrayOf("*/*")
