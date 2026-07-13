package voice.features.settings.views

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import voice.core.sync.SyncEvent
import voice.core.ui.icons.VoiceIcons
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import voice.core.strings.R as StringsR

private val EventTimeFormatter: DateTimeFormatter =
  DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault())

private const val MAX_DISPLAYED_EVENTS = 30

@Composable
internal fun SyncLogCard(
  events: List<SyncEvent>,
  onClear: () -> Unit,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }

  Column(Modifier.fillMaxWidth()) {
    ListItem(
      modifier = Modifier.fillMaxWidth(),
      leadingContent = {
        Icon(
          imageVector = VoiceIcons.History,
          contentDescription = stringResource(StringsR.string.settings_sync_log_title),
        )
      },
      headlineContent = {
        Text(stringResource(StringsR.string.settings_sync_log_title))
      },
      supportingContent = {
        Text(stringResource(StringsR.string.settings_sync_log_summary))
      },
      trailingContent = {
        TextButton(onClick = { expanded = !expanded }) {
          Text(if (expanded) "Hide" else "Show")
        }
      },
    )

    if (expanded) {
      Card(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 8.dp),
      ) {
        if (events.isEmpty()) {
          Text(
            text = stringResource(StringsR.string.settings_sync_log_empty),
            modifier = Modifier.padding(16.dp),
            color = LocalContentColor.current.copy(alpha = 0.6f),
          )
        } else {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(12.dp),
          ) {
            events
              .takeLast(MAX_DISPLAYED_EVENTS)
              .asReversed()
              .forEach { event ->
                SyncEventRow(event)
              }
            TextButton(
              onClick = onClear,
              modifier = Modifier.padding(top = 4.dp),
            ) {
              Text(stringResource(StringsR.string.settings_sync_log_clear))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SyncEventRow(event: SyncEvent) {
  val statusColor = if (event.success) {
    MaterialTheme.colorScheme.primary
  } else {
    MaterialTheme.colorScheme.error
  }
  Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
    Text(
      text = EventTimeFormatter.format(event.timestamp),
      style = MaterialTheme.typography.bodySmall,
      fontFamily = FontFamily.Monospace,
      color = LocalContentColor.current.copy(alpha = 0.7f),
    )
    Text(
      text = "  " + if (event.success) "OK" else "FAIL",
      style = MaterialTheme.typography.bodySmall,
      fontFamily = FontFamily.Monospace,
      color = statusColor,
    )
    Text(
      text = "  ${event.action}" +
        if (event.detail.isNotEmpty()) "  (${event.detail})" else "",
      style = MaterialTheme.typography.bodySmall,
      fontFamily = FontFamily.Monospace,
      color = LocalContentColor.current.copy(alpha = 0.8f),
    )
  }
}
