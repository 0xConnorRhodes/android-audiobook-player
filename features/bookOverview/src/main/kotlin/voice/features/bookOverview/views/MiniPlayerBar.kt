package voice.features.bookOverview.views

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import voice.features.bookOverview.overview.BookOverviewViewState
import voice.core.ui.icons.VoiceIcons
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

/**
 * Podcasts-style mini player bar, docked between the library content and the
 * On phone / On deck tab bar: cover art, book title over the current chapter,
 * a bare play/pause button, and a hairline progress bar directly under the
 * text row showing book-level progress. Tapping anywhere on the row reopens
 * the full player; the play/pause button toggles playback without opening it.
 */
@Composable
internal fun MiniPlayerBar(
  state: BookOverviewViewState.MiniPlayer,
  onOpenPlayer: () -> Unit,
  onPlayPauseClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    tonalElevation = 2.dp,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .fillMaxWidth()
          .height(76.dp)
          .clickable(onClick = onOpenPlayer)
          .padding(horizontal = 12.dp),
      ) {
        val context = LocalContext.current
        AsyncImage(
          model = ImageRequest.Builder(context)
            .data(state.coverUrl)
            .crossfade(true)
            .build(),
          placeholder = painterResource(id = UiR.drawable.album_art),
          error = painterResource(id = UiR.drawable.album_art),
          contentScale = ContentScale.Crop,
          contentDescription = null,
          modifier = Modifier
            .size(56.dp)
            .clip(RoundedCornerShape(8.dp)),
        )
        Column(
          Modifier
            .weight(1f)
            .padding(horizontal = 12.dp),
        ) {
          Text(
            text = state.title,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium,
          )
          if (state.chapter != null) {
            Text(
              text = state.chapter,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        IconButton(onClick = onPlayPauseClick) {
          Icon(
            imageVector = if (state.isPlaying) VoiceIcons.Pause else VoiceIcons.PlayArrow,
            contentDescription = stringResource(
              if (state.isPlaying) StringsR.string.playback_action_pause else StringsR.string.playback_action_play,
            ),
          )
        }
      }
      // Progress hairline sits under the text row (no time labels), matching
      // the podcasts miniplayer. The track is the bar's own surface so only
      // the filled part is visible.
      LinearProgressIndicator(
        progress = { state.progress },
        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
          .fillMaxWidth()
          .height(3.dp),
      )
    }
  }
}
