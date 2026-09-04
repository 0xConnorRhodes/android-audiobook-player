package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import java.text.DecimalFormat

/**
 * Playback speed button shown below the cover art. An outlined button displays the
 * current speed; tapping toggles a persistent full-width slider.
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
    OutlinedButton(onClick = onToggle) {
      Text(
        text = speedFormatter.format(speed),
        style = MaterialTheme.typography.bodyLarge,
      )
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
