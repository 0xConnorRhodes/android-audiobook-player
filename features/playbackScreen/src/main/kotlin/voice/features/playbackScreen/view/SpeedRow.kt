package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.DecimalFormat
import voice.core.strings.R
import voice.core.ui.icons.VoiceIcons

/**
 * Playback speed button shown below the cover art. Tapping toggles a persistent
 * full-width slider (mirrors the podcast player's speed control).
 */
@Composable
internal fun SpeedRow(
  speed: Float,
  expanded: Boolean,
  onToggle: () -> Unit,
  onSpeedChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  val speedFormatter = remember { DecimalFormat("0.00x") }
  Column(
    modifier = modifier,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    IconButton(onClick = onToggle) {
      Icon(
        imageVector = VoiceIcons.Speed,
        contentDescription = stringResource(id = R.string.playback_speed_title),
      )
    }
    Text(
      text = speedFormatter.format(speed),
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    AnimatedVisibility(visible = expanded) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        var localValue by remember { mutableFloatStateOf(speed) }
        val interactionSource = remember { MutableInteractionSource() }
        val dragging by interactionSource.collectIsDraggedAsState()
        val maxSpeed = if (speed < 2F) 2F else 3.5F
        val valueRange = 0.5F..maxSpeed
        val rangeSize = valueRange.endInclusive - valueRange.start
        val stepSize = 0.05
        val steps = (rangeSize / stepSize).toInt() - 1
        Slider(
          modifier = Modifier
            .weight(1F)
            .padding(horizontal = 12.dp),
          interactionSource = interactionSource,
          steps = steps,
          valueRange = valueRange,
          value = if (dragging) {
            localValue
          } else {
            speed.coerceIn(valueRange)
          },
          onValueChange = {
            localValue = it
            onSpeedChange(it)
          },
        )
        Text(
          text = speedFormatter.format(if (dragging) localValue else speed),
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.width(48.dp),
        )
      }
    }
  }
}
