package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
 * arrow buttons (± [SPEED_STEP]) growing in on either side.
 *
 * The slider lives in [SpeedSlider] so callers can host it in a slot that
 * grows into the cover area instead of pushing the controls below it out of
 * a small (split-screen) window.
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
  ToolRow(
    items = listOf(SpeedTool),
    active = if (expanded) SpeedTool else null,
    modifier = modifier,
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
}

/**
 * Full-width playback speed slider that animates in and out with [expanded].
 * Host it in a container whose height can give way (for example inside the
 * weighted cover region above [SpeedRow]) so expanding the slider shrinks
 * the cover and never moves the controls below it.
 */
@Composable
internal fun SpeedSlider(
  speed: Float,
  expanded: Boolean,
  onSpeedChange: (Float) -> Unit,
  modifier: Modifier = Modifier,
) {
  AnimatedVisibility(visible = expanded, modifier = modifier) {
    var localValue by remember { mutableFloatStateOf(speed) }
    val interactionSource = remember { MutableInteractionSource() }
    val dragging by interactionSource.collectIsDraggedAsState()
    val maxSpeed = if (speed < 2F) 2F else 3.5F
    val valueRange = 0.5F..maxSpeed
    val rangeSize = valueRange.endInclusive - valueRange.start
    val stepSize = 0.05
    val steps = (rangeSize / stepSize).toInt() - 1
    // Opaque strip matching the screen background so the slider stays
    // readable when it overlays the cover art.
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .background(MaterialTheme.colorScheme.background),
    ) {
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
