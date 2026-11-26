package voice.features.bookOverview.views

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.launch
import voice.features.bookOverview.overview.BookOverviewViewState
import voice.core.ui.icons.VoiceIcons
import voice.navigation.PlaybackOpenDrag
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

/**
 * Podcasts-style mini player bar, docked between the library content and the
 * On phone / On deck tab bar: cover art, the book title alone (no subtitle
 * line), a bare play/pause button, and a hairline progress bar directly under the
 * text row showing book-level progress. Tapping anywhere on the row reopens
 * the full player. A vertical swipe UP on the row is the Podcasts
 * mini-player pull: the drag births the playback sheet at the finger's
 * position and the player tracks the finger continuously — the finger can
 * reverse mid-drag — and on release the sheet settles open or back down
 * into the bar by drag distance and fling velocity. The bar is docked
 * outside the scroll containers, so the gesture never competes with list
 * scrolling. The play/pause button keeps its own taps (the drag claims the
 * stream in the initial pointer pass only after touch slop, so a tap never
 * triggers the expand).
 */
@Composable
internal fun MiniPlayerBar(
  state: BookOverviewViewState.MiniPlayer,
  onOpenPlayer: () -> Unit,
  onPlayPauseClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalDensity.current
  val screenH = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
  val commitPx = with(density) { ExpandSwipeDistance.toPx() }
  val birthPx = with(density) { BirthDragDistance.toPx() }
  val flingPx = with(density) { ExpandFlingVelocity.toPx() }
  val scope = rememberCoroutineScope()
  val tracker = remember { VelocityTracker() }
  Surface(
    tonalElevation = 2.dp,
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
          .testTag("mini_player")
          .fillMaxWidth()
          .height(76.dp)
          .clickable(onClick = onOpenPlayer)
          .pointerInput(Unit) {
            awaitEachGesture {
              val down = awaitPointerEvent(PointerEventPass.Initial).changes
                .firstOrNull { it.pressed } ?: return@awaitEachGesture
              var total = 0f
              var claimed = false
              var driving = false
              tracker.resetTracking()
              while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                total += change.positionChange().y
                if (claimed) {
                  // Coalesced moves carry the intermediate events; without
                  // them the velocity tracker sees one sample and reports 0.
                  change.historical.forEach { h ->
                    tracker.addPosition(h.uptimeMillis, h.position)
                  }
                  tracker.addPosition(change.uptimeMillis, change.position)
                }
                if (!claimed && abs(total) > viewConfiguration.touchSlop) {
                  claimed = true
                }
                if (claimed) {
                  event.changes.forEach { it.consume() }
                  // Birth the playback sheet once the drag shows real
                  // upward intent; from then on the sheet tracks the finger
                  // through the shared fraction (the sheet scene mirrors it).
                  if (!driving && -total >= birthPx) {
                    driving = true
                    PlaybackOpenDrag.fraction.value = (1f + total / screenH).coerceIn(0f, 1f)
                    onOpenPlayer()
                  } else if (driving) {
                    PlaybackOpenDrag.fraction.value = (1f + total / screenH).coerceIn(0f, 1f)
                  }
                }
                if (!change.pressed) {
                  if (driving) {
                    // Settle by drag distance and fling velocity: past the
                    // commit distance (or a fast upward fling) the sheet
                    // rides the rest of the way open; otherwise it slides
                    // back down into the bar (spring, like Podcasts).
                    val velocity = tracker.calculateVelocity().y
                    val start = PlaybackOpenDrag.fraction.value ?: 1f
                    scope.launch {
                      val anim = Animatable(start)
                      val mirror = launch {
                        snapshotFlow { anim.value }.collect { PlaybackOpenDrag.fraction.value = it }
                      }
                      // start is a fraction of screen height; the commit
                      // distance is pixels — compare shown pixels to pixels.
                      val shownPx = (1f - start) * screenH
                      if (shownPx >= commitPx || velocity <= -flingPx) {
                        anim.animateTo(0f, tween(300, easing = FastOutSlowInEasing), initialVelocity = velocity)
                      } else {
                        anim.animateTo(1f, spring(stiffness = Spring.StiffnessMediumLow), initialVelocity = velocity)
                      }
                      mirror.cancel()
                      PlaybackOpenDrag.fraction.value = null
                    }
                  }
                  break
                }
              }
            }
          }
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
            // Deliberately a touch smaller than the book titles in the
            // library list rows (ListBooks: titleLarge scaled by 1.4).
            // Connor approved titleLarge scaled by 1.3 (28.6sp) for the
            // mini player only.
            style = MaterialTheme.typography.titleLarge.let { style ->
              style.copy(fontSize = style.fontSize * 1.3f)
            },
            color = MaterialTheme.colorScheme.onSurface,
          )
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

/** Upward drag distance (dp) at which the playback sheet is birthed to follow the finger. */
private val BirthDragDistance = 24.dp

/** Shown-sheet distance (dp) at which a released expand drag settles open. */
private val ExpandSwipeDistance = 40.dp

/** Upward fling velocity (dp/s) that settles a released expand drag open regardless of distance. */
private val ExpandFlingVelocity = 500.dp
