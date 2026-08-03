package voice.features.playbackScreen.view

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.strings.R
import kotlin.math.roundToInt
import kotlin.time.Duration

@Composable
internal fun BookPlayProgressRow(
  bookPosition: Duration,
  bookDuration: Duration,
  modifier: Modifier = Modifier,
) {
  val remaining = (bookDuration - bookPosition).coerceAtLeast(Duration.ZERO)
  val progress = if (bookDuration > Duration.ZERO) {
    (bookPosition / bookDuration).toFloat().coerceIn(0F, 1F)
  } else {
    0F
  }
  Row(
    modifier = modifier
      .fillMaxWidth()
      .padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
  ) {
    Text(
      text = stringResource(
        R.string.playback_progress_played_remaining,
        bookPosition.formatHours(),
        remaining.formatHours(),
      ),
      style = MaterialTheme.typography.labelMedium,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (progress > 0F) {
      Text(
        text = "${(progress * 100).roundToInt()}%",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

internal fun Duration.formatHours(): String {
  val hours = inWholeMilliseconds / 3_600_000.0
  return "%.1fh".format(hours)
}
