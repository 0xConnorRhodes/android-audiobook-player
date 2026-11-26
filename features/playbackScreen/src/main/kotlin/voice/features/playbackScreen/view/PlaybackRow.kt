package voice.features.playbackScreen.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
  val fontSize = MaterialTheme.typography.labelMedium.fontSize * 2F
  Box(
    modifier = Modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.Center,
    ) {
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
    Column(
      modifier = Modifier
        .align(Alignment.CenterStart)
        .padding(start = 16.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = "${bookPosition.formatHoursMinutes()} played",
        style = MaterialTheme.typography.labelMedium,
        fontSize = fontSize,
        lineHeight = fontSize * 1.2F,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      Text(
        text = "${remaining.formatHoursMinutes()} remaining",
        style = MaterialTheme.typography.labelMedium,
        fontSize = fontSize,
        lineHeight = fontSize * 1.2F,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
    Text(
      text = "${(progress * 100).toInt()}%",
      style = MaterialTheme.typography.labelMedium,
      fontSize = fontSize,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier
        .align(Alignment.CenterEnd)
        .padding(end = 16.dp),
    )
  }
}

internal fun Duration.formatHoursMinutes(): String {
  val totalMinutes = inWholeMinutes
  return "%d:%02d".format(totalMinutes / 60, totalMinutes % 60)
}
