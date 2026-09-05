package voice.features.playbackScreen.clip

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.strings.R
import voice.core.ui.formatTime
import voice.core.ui.icons.VoiceIcons

private val NUDGE_STEPS_MS = listOf(-60_000L, -10_000L, 10_000L, 60_000L)
private val PREVIEW_SPEEDS = listOf(1.5F, 2F, 3F, 4F)

/**
 * Panel shown on the playback screen while a clip is being selected. The
 * surrounding playback controls stay usable so the current position can be
 * moved with the regular seek and play controls.
 */
@Composable
internal fun ClipSheet(
  viewState: ClipViewState,
  onSetStartFromCurrent: () -> Unit,
  onSetEndFromCurrent: () -> Unit,
  onAdjustStart: (Long) -> Unit,
  onAdjustEnd: (Long) -> Unit,
  onOpenStartBookmarkPicker: () -> Unit,
  onOpenEndBookmarkPicker: () -> Unit,
  onPreview: () -> Unit,
  onStopPreview: () -> Unit,
  onPreviewSpeedSelected: (Float) -> Unit,
  onSave: () -> Unit,
  onClose: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ElevatedCard(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp, vertical = 8.dp),
  ) {
    Column(
      modifier = Modifier.padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = stringResource(R.string.clip_title),
          style = MaterialTheme.typography.titleMedium,
          modifier = Modifier.weight(1F),
        )
        if (viewState.saving) {
          CircularProgressIndicator(
            modifier = Modifier.size(20.dp),
            strokeWidth = 2.dp,
          )
        } else {
          IconButton(onClick = onClose) {
            Icon(
              imageVector = VoiceIcons.Close,
              contentDescription = stringResource(R.string.common_action_close),
            )
          }
        }
      }

      ClipPointRow(
        label = stringResource(R.string.clip_start_label),
        timeMs = viewState.startMs,
        onNudge = onAdjustStart,
        onUseCurrent = onSetStartFromCurrent,
        onPickBookmark = onOpenStartBookmarkPicker,
        useCurrentEnabled = true,
      )
      ClipPointRow(
        label = stringResource(R.string.clip_end_label),
        timeMs = viewState.endMs,
        onNudge = onAdjustEnd,
        onUseCurrent = onSetEndFromCurrent,
        onPickBookmark = onOpenEndBookmarkPicker,
        useCurrentEnabled = viewState.canSetEndFromCurrent,
      )

      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
      ) {
        val length = viewState.lengthMs
        Text(
          text = when {
            viewState.endMs == null -> stringResource(R.string.clip_end_not_set)
            length == null -> stringResource(R.string.clip_end_after_start)
            else -> "${stringResource(R.string.clip_length_label)}: ${formatTime(length)}"
          },
          style = MaterialTheme.typography.labelMedium,
          color = if (length == null) {
            MaterialTheme.colorScheme.error
          } else {
            MaterialTheme.colorScheme.onSurfaceVariant
          },
          modifier = Modifier.weight(1F),
        )
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text(
          text = stringResource(R.string.clip_preview_speed),
          style = MaterialTheme.typography.labelMedium,
          modifier = Modifier.padding(end = 4.dp),
        )
        PREVIEW_SPEEDS.forEach { speed ->
          FilterChip(
            selected = speed == viewState.previewSpeed,
            onClick = { onPreviewSpeedSelected(speed) },
            enabled = !viewState.previewing,
            label = {
              Text(text = formatPreviewSpeed(speed))
            },
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        TextButton(
          onClick = if (viewState.previewing) onStopPreview else onPreview,
          enabled = viewState.previewing || viewState.canPreview,
        ) {
          Text(
            text = stringResource(
              if (viewState.previewing) R.string.clip_preview_stop else R.string.clip_preview,
            ),
          )
        }
        TextButton(
          onClick = onSave,
          enabled = viewState.canSave,
        ) {
          Text(text = stringResource(R.string.clip_save))
        }
      }
    }
  }
}

private fun formatPreviewSpeed(speed: Float): String {
  return if (speed % 1F == 0F) "${speed.toInt()}x" else "${speed}x"
}

@Composable
private fun ClipPointRow(
  label: String,
  timeMs: Long?,
  onNudge: (Long) -> Unit,
  onUseCurrent: () -> Unit,
  onPickBookmark: () -> Unit,
  useCurrentEnabled: Boolean,
) {
  Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = label,
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.padding(end = 8.dp),
      )
      Text(
        text = timeMs?.let { formatTime(it) } ?: "–",
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.weight(1F),
      )
      OutlinedButton(onClick = onUseCurrent, enabled = useCurrentEnabled) {
        Text(text = stringResource(R.string.clip_set_from_current))
      }
      IconButton(onClick = onPickBookmark) {
        Icon(
          imageVector = VoiceIcons.CollectionsBookmark,
          contentDescription = stringResource(R.string.clip_from_bookmark),
        )
      }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
      NUDGE_STEPS_MS.forEach { step ->
        AssistChip(
          onClick = { onNudge(step) },
          label = {
            Text(text = if (step > 0) "+${step / 1000}s" else "${step / 1000}s")
          },
        )
      }
    }
  }
}
