package voice.features.playbackScreen

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.playback.misc.Decibel
import voice.core.strings.R as StringsR
import kotlin.math.abs

@Composable
internal fun VolumeGainDialog(
  dialogState: BookPlayDialogViewState.VolumeGainDialog,
  viewModel: BookPlayViewModel,
) {
  val hapticFeedback = LocalHapticFeedback.current
  AlertDialog(
    onDismissRequest = { viewModel.dismissDialog() },
    confirmButton = {},
    text = {
      Column {
        Text(stringResource(id = StringsR.string.playback_option_volume_adjust) + ": " + dialogState.valueFormatted)
        VolumeGainSlider(
          gain = dialogState.gain,
          minGain = dialogState.minGain,
          maxGain = dialogState.maxGain,
          onGainChanged = { viewModel.onVolumeGainChanged(Decibel(it)) },
          onZeroTap = {
            hapticFeedback.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            viewModel.onVolumeGainChanged(Decibel.Zero)
          },
        )
      }
    },
  )
}

@Composable
private fun VolumeGainSlider(
  gain: Decibel,
  minGain: Decibel,
  maxGain: Decibel,
  onGainChanged: (Float) -> Unit,
  onZeroTap: () -> Unit,
) {
  val zeroFraction = (Decibel.Zero.value - minGain.value) / (maxGain.value - minGain.value)
  // The slider's tap-jump rewrites dialog state mid-gesture, which hands this
  // composable a fresh onZeroTap lambda. Keying pointerInput on that lambda
  // would restart the detector coroutine and cancel the in-flight gesture.
  // Read the callback through state instead, and key only on zeroFraction.
  val currentOnZeroTap by rememberUpdatedState(onZeroTap)
  // True while the finger is down, stationary, inside the divider strip. The
  // slider reports the tap's raw position (±3 dB inside the strip) whenever
  // it likes — down, up, or both — and while armed every such value is
  // forced to exactly zero, so the snap can't lose a write-ordering race.
  val dividerTapArmed = remember { mutableStateOf(false) }
  Box(
    Modifier
      .fillMaxWidth()
      .pointerInput(zeroFraction) {
        val touchSlop = viewConfiguration.touchSlop
        val halfStrip = 22.dp.toPx()
        awaitEachGesture {
          val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
          val centerX = zeroFraction * size.width
          if (abs(down.position.x - centerX) > halfStrip) return@awaitEachGesture
          dividerTapArmed.value = true
          while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id }
            if (change == null) {
              dividerTapArmed.value = false
              return@awaitEachGesture
            }
            if (abs(change.position.x - down.position.x) > touchSlop) {
              dividerTapArmed.value = false // became a drag; slider takes over
              return@awaitEachGesture
            }
            if (change.changedToUp()) {
              awaitPointerEvent(PointerEventPass.Final) // after the slider's Main pass
              dividerTapArmed.value = false
              currentOnZeroTap() // snap + haptic backstop
              return@awaitEachGesture
            }
          }
        }
      },
  ) {
    Slider(
      value = gain.value,
      valueRange = minGain.value..maxGain.value,
      onValueChange = {
        if (dividerTapArmed.value) {
          onGainChanged(Decibel.Zero.value)
        } else {
          onGainChanged(it)
        }
      },
    )
    // Drawn after the slider so the opaque track doesn't cover it.
    CenterTick(Modifier.matchParentSize(), zeroFraction)
  }
}

/**
 * Hairline standing across the track at 0 dB. The range is symmetric, so the
 * middle of the track is the no-adjustment position; the tick marks it and
 * gives the thumb a home to snap back to.
 */
@Composable
private fun CenterTick(
  modifier: Modifier,
  zeroFraction: Float,
) {
  val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
  Canvas(modifier) {
    val x = zeroFraction * size.width
    val centerY = size.height / 2f
    val halfLength = size.height / 2f - 7.dp.toPx()
    drawLine(
      color = color,
      start = Offset(x, centerY - halfLength),
      end = Offset(x, centerY + halfLength),
      strokeWidth = 2.5.dp.toPx(),
      cap = StrokeCap.Round,
    )
  }
}
