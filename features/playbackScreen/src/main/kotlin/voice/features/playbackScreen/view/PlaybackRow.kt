package voice.features.playbackScreen.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import voice.core.ui.PlayButton
import voice.core.ui.playButtonSharedBoundsModifier
import kotlin.time.Duration

@Composable
internal fun PlaybackRow(
  playing: Boolean,
  bookPosition: Duration,
  bookDuration: Duration,
  onPlayClick: () -> Unit,
  onRewindClick: () -> Unit,
  onFastForwardClick: () -> Unit,
) {
  val remaining = (bookDuration - bookPosition).coerceAtLeast(Duration.ZERO)
  val progress = if (bookDuration > Duration.ZERO) {
    (bookPosition / bookDuration).toFloat().coerceIn(0F, 1F)
  } else {
    0F
  }
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = "${bookPosition.formatHours()}|${remaining.formatHours()}",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(start = 16.dp),
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
      SkipButton(forward = false, onClick = onRewindClick)
      Spacer(modifier = Modifier.size(16.dp))

      PlayButton(
        playing = playing,
        fabSize = 80.dp,
        iconSize = 36.dp,
        onPlayClick = onPlayClick,
        sharedElementModifier = Modifier.playButtonSharedBoundsModifier(),
      )
      Spacer(modifier = Modifier.size(16.dp))
      SkipButton(forward = true, onClick = onFastForwardClick)
    }
    Text(
      text = "${(progress * 100).toInt()}%",
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.padding(end = 16.dp),
    )
  }
}

internal fun Duration.formatHours(): String {
  val hours = inWholeMilliseconds / 3_600_000.0
  return "%.1fh".format(hours)
}
