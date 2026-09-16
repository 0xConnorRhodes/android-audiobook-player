package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import java.text.DecimalFormat
import voice.core.strings.R
import voice.core.ui.icons.VoiceIcons

/** Speed delta applied by the arrow buttons flanking the active speed tool. */
private const val SPEED_STEP = 0.05F
private const val MIN_SPEED = 0.5F
private const val MAX_SPEED = 3.5F

/** Identity of the speed tool in the [ToolRow]. Future tools get their own objects. */
private object SpeedTool

/**
 * Playback speed tool shown below the cover art. Tapping the speed button
 * toggles [expanded]: the speed button centers itself in the tool row with
 * arrow buttons (± [SPEED_STEP]) growing in on either side, and a persistent
 * full-width slider appears below the row.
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
    ToolRow(
      items = listOf(SpeedTool),
      active = if (expanded) SpeedTool else null,
    ) { _, isActive ->
      ToolCompanionVisibility(visible = isActive) {
        OutlinedIconButton(onClick = { onSpeedChange((speed - SPEED_STEP).coerceAtLeast(MIN_SPEED)) }) {
          Icon(
            imageVector = VoiceIcons.ChevronLeft,
            contentDescription = stringResource(id = R.string.playback_speed_decrease),
          )
        }
      }
      OutlinedButton(onClick = onToggle) {
        Text(
          text = speedFormatter.format(speed),
          style = MaterialTheme.typography.bodyLarge,
        )
      }
      ToolCompanionVisibility(visible = isActive) {
        OutlinedIconButton(onClick = { onSpeedChange((speed + SPEED_STEP).coerceAtMost(MAX_SPEED)) }) {
          Icon(
            imageVector = VoiceIcons.ChevronRight,
            contentDescription = stringResource(id = R.string.playback_speed_increase),
          )
        }
      }
    }
    AnimatedVisibility(visible = expanded) {
      var localValue by remember { mutableFloatStateOf(speed) }
      val interactionSource = remember { MutableInteractionSource() }
      val dragging by interactionSource.collectIsDraggedAsState()
      val maxSpeed = if (speed < 2F) 2F else 3.5F
      val valueRange = 0.5F..maxSpeed
      val rangeSize = valueRange.endInclusive - valueRange.start
      val stepSize = 0.05
      val steps = (rangeSize / stepSize).toInt() - 1
      Slider(
        modifier = Modifier.fillMaxWidth(),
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
    }
  }
}
