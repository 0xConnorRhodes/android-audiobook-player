package voice.features.settings.views

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import voice.core.sync.AdbImport
import voice.core.sync.ImportBundle
import voice.core.sync.InvalidBundleException
import voice.core.sync.SettingsImport
import voice.core.sync.SyncSettings
import voice.core.sync.WrongAppException

/**
 * Settings import: pick (or be handed) a settings bundle from the
 * synced settings folder, see which sections it fills, approve once,
 * and every value lands in the same store the settings page writes,
 * then the per-section probes run (the same calls the Test connection
 * buttons make) with the raw outcomes shown. Values are never
 * displayed: the summary names fields, the results name sections.
 * One approval tap stands between the file and the store, and a
 * bundle addressed to another app is refused outright. The bottom row
 * is the ADB pairing (see voice.core.sync.AdbImport).
 */
@Composable
fun ImportSection(
  syncSettings: SyncSettings,
  connectionTester: voice.core.sync.ConnectionTester,
  pendingUri: android.net.Uri? = null,
  onPendingConsumed: () -> Unit = {},
  onApplied: () -> Unit = {},
) {
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  var bundle by remember { mutableStateOf<ImportBundle?>(null) }
  var error by remember { mutableStateOf<String?>(null) }
  var applying by remember { mutableStateOf(false) }
  var results by remember { mutableStateOf<List<voice.core.sync.ImportSectionResult>?>(null) }

  suspend fun loadBundle(uri: android.net.Uri) {
    try {
      val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        context.contentResolver.openInputStream(uri)
          ?.bufferedReader()?.use { it.readText() }
          ?: throw InvalidBundleException("Could not read the selected file.")
      }
      val parsed = SettingsImport.parse(text)
      error = null
      results = null
      bundle = parsed
    } catch (e: WrongAppException) {
      bundle = null
      results = null
      error = e.message
    } catch (e: Exception) {
      bundle = null
      results = null
      error = e.message ?: e.toString()
    }
  }

  LaunchedEffect(pendingUri) {
    if (pendingUri != null) {
      loadBundle(pendingUri)
      onPendingConsumed()
    }
  }

  val picker = rememberLauncherForActivityResult(
    ActivityResultContracts.OpenDocument()
  ) { uri -> if (uri != null) scope.launch { loadBundle(uri) } }

  Text("Import settings", style = MaterialTheme.typography.titleMedium)
  Spacer(Modifier.height(4.dp))
  Text(
    "Fill the connection sections from a settings file in your synced " +
      "folder. You approve what it changes before anything is written.",
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
  )
  Spacer(Modifier.height(8.dp))

  if (bundle == null && error == null && results == null) {
    Text(
      "Choose settings file",
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier
        .clickable { picker.launch(IMPORT_MIME_TYPES) }
        .padding(vertical = 8.dp, horizontal = 4.dp),
    )
  }

  bundle?.let { parsed ->
    Spacer(Modifier.height(4.dp))
    val bySection: Map<String?, List<String>> = parsed.fields.entries.groupBy(
      { entry -> SettingsImport.FIELD_SECTIONS[entry.key] },
      { entry -> entry.key },
    )
    val sections = bySection.keys.filterNotNull()
    if (sections.isNotEmpty()) {
      Text(
        "Fills: " + sections.joinToString(", "),
        style = MaterialTheme.typography.bodySmall,
      )
      bySection[null]?.let { skipped ->
        Text(
          "Not used by this app: " + skipped.joinToString(", "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    } else {
      Text(
        "No fields this app uses.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
      )
    }
    Spacer(Modifier.height(8.dp))
    androidx.compose.foundation.layout.Row {
      Button(
        onClick = {
          if (applying) return@Button
          applying = true
          scope.launch {
            val b = bundle
            if (b != null) {
              val (applied, probes) = AdbImport.applyAndProbe(
                syncSettings = syncSettings,
                connectionTester = connectionTester,
                bundle = b,
              )
              results = probes
              bundle = null
              if (applied.isNotEmpty()) onApplied()
            }
            applying = false
          }
        },
        enabled = !applying && sections.isNotEmpty(),
      ) {
        Text(if (applying) "Importing…" else "Import")
      }
      Spacer(Modifier.width(12.dp))
      OutlinedButton(onClick = {
        bundle = null
        error = null
      }) {
        Text("Cancel")
      }
    }
  }

  error?.let { message ->
    Spacer(Modifier.height(4.dp))
    Text(
      message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
    Text(
      "Choose a different file",
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier
        .clickable { picker.launch(IMPORT_MIME_TYPES) }
        .padding(vertical = 8.dp, horizontal = 4.dp),
    )
  }

  results?.let { lines ->
    Spacer(Modifier.height(8.dp))
    Column {
      lines.forEach { line ->
        Text(
          "${line.section}: ${line.detail}",
          style = MaterialTheme.typography.bodySmall,
          color = if (line.ok) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.error,
        )
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(
      "Choose another settings file",
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier
        .clickable { picker.launch(IMPORT_MIME_TYPES) }
        .padding(vertical = 8.dp, horizontal = 4.dp),
    )
  }

  // The ADB pairing: when allowed, an adb shell can apply a bundle
  // for this app without the tap (voice.core.sync.AdbImport). Toggled
  // here so it can also be revoked without touching app data.
  var adbAllowed by remember { mutableStateOf(AdbImport.approved(context)) }
  Spacer(Modifier.height(4.dp))
  androidx.compose.foundation.layout.Row {
    Text(
      "ADB import: " + if (adbAllowed) "always allowed" else "asks every time",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp),
    )
    Text(
      if (adbAllowed) "Revoke" else "Allow",
      color = MaterialTheme.colorScheme.primary,
      fontWeight = FontWeight.Medium,
      modifier = Modifier
        .clickable {
          AdbImport.setApproved(context, !adbAllowed)
          adbAllowed = !adbAllowed
        }
        .padding(vertical = 8.dp, horizontal = 4.dp),
    )
  }
}

private val IMPORT_MIME_TYPES =
  arrayOf("application/json", "text/plain", "application/octet-stream")
