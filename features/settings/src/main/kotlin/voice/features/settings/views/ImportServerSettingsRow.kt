package voice.features.settings.views

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import voice.core.sync.SettingsImport
import voice.features.settings.SettingsListener
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.launch

/**
 * Settings import: a bundle from the synced settings folder, one
 * approval tap, then every value lands through the same store
 * methods the rows above write, and both sections are probed with
 * the raw outcomes shown. Values are never displayed: the summary
 * names fields, the results name sections.
 */
@Composable
fun ImportServerSettingsRow(
  pendingImportUri: Uri?,
  onImportConsumed: () -> Unit,
  listener: SettingsListener,
  modifier: Modifier = Modifier,
) {
  val context = LocalContext.current
  val scope = androidx.compose.runtime.rememberCoroutineScope()

  var bundleText by remember { mutableStateOf<String?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var results by remember { mutableStateOf<List<voice.core.sync.ImportSectionResult>?>(null) }
  var applied by remember { mutableStateOf<List<voice.core.sync.ImportSectionResult>?>(null) }

  fun loadBundle(uri: Uri) {
    scope.launch {
      try {
        val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
          context.contentResolver.openInputStream(uri)
            ?.bufferedReader()?.use { it.readText() }
            ?: throw voice.core.sync.InvalidBundleException(
              "Could not read the selected file.",
            )
        }
        SettingsImport.parse(text) // validate first
        bundleText = text
        error = null
        results = null
        applied = null
      } catch (e: voice.core.sync.WrongAppException) {
        bundleText = null
        results = null
        applied = null
        error = e.message
      } catch (e: Exception) {
        bundleText = null
        results = null
        applied = null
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

  val bundle = bundleText?.let {
    try {
      SettingsImport.parse(it)
    } catch (_: Exception) {
      null
    }
  }

  ListItem(
    modifier = Modifier.clickable { picker.launch(IMPORT_MIME_TYPES) },
    headlineContent = { Text("Import settings") },
    supportingContent = {
      Text("From a settings file in the synced settings folder")
    },
  )

  bundle?.let { parsed ->
    val sections = parsed.fields.mapNotNull { SettingsImport.FIELD_SECTIONS[it.key] }
      .distinct()
    if (sections.isNotEmpty()) {
      Text(
        "Fills: " + sections.joinToString(", "),
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(start = 16.dp),
      )
      val skipped = parsed.fields.keys.filter { it !in SettingsImport.FIELD_SECTIONS }
      if (skipped.isNotEmpty()) {
        Text(
          "Not used by this app: " + skipped.joinToString(", "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(start = 16.dp),
        )
      }
      TextButton(
        onClick = {
          scope.launch {
            applied = listener.importServerSettings(parsed.fields)
            results = null
            bundleText = null
          }
        },
      ) { Text("Import") }
    } else {
      Text(
        "No fields this app uses.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 16.dp),
      )
    }
  }

  applied?.let { probes ->
    Column {
      probes.forEach { line ->
        Text(
          "${line.section}: ${line.detail}",
          style = MaterialTheme.typography.bodySmall,
          fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
          color = if (line.ok) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
          modifier = Modifier.padding(start = 16.dp),
        )
      }
    }
    Spacer(Modifier.height(8.dp))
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

  results?.let { lines ->
    Column(modifier = Modifier.padding(start = 16.dp)) {
      lines.forEach { line ->
        Text(
          "${line.section}: ${line.detail.replace("\n", " | ").take(200)}",
          style = MaterialTheme.typography.bodySmall,
          color = if (line.ok) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
        )
      }
    }
  }
}

// */* on purpose: pickers that filter strictly by the provider-reported
// MIME type (EMUI) hide .json files whose provider doesn't declare
// application/json. The import path validates the picked file anyway.
private val IMPORT_MIME_TYPES = arrayOf("*/*")
