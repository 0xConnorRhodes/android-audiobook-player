package voice.features.playbackScreen.view

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationEndReason
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.graphics.res.animatedVectorResource
import androidx.compose.animation.graphics.res.rememberAnimatedVectorPainter
import androidx.compose.animation.graphics.vector.AnimatedImageVector
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import voice.core.data.BookId
import voice.core.ui.sharedCoverElementModifier
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@Composable
internal fun Cover(
  bookId: BookId,
  playing: Boolean,
  onPlayPause: () -> Unit,
  cover: String?,
) {
  var burstKey by remember { mutableIntStateOf(0) }
  var coverPulseKey by remember { mutableIntStateOf(0) }
  var burstShowsPause by remember { mutableStateOf(false) }
  val overlayAlpha = remember { Animatable(0f) }
  val overlayScale = remember { Animatable(0.75f) }
  val coverScale = remember { Animatable(1f) }

  LaunchedEffect(burstKey) {
    if (burstKey == 0) return@LaunchedEffect
    overlayAlpha.snapTo(0.95f)
    overlayScale.snapTo(0.72f)
    coroutineScope {
      val scaleAnim = launch {
        overlayScale.animateTo(
          targetValue = 1.18f,
          animationSpec = tween(durationMillis = 450, easing = FastOutSlowInEasing),
        )
      }
      val fadeAnim = launch {
        overlayAlpha.animateTo(
          targetValue = 0f,
          animationSpec = tween(
            durationMillis = 400,
            delayMillis = 140,
            easing = FastOutLinearInEasing,
          ),
        )
      }
      scaleAnim.join()
      fadeAnim.join()
    }
  }

  LaunchedEffect(coverPulseKey) {
    if (coverPulseKey == 0) return@LaunchedEffect
    coverScale.snapTo(1f)
    val pressed = coverScale.animateTo(
      targetValue = 0.92f,
      animationSpec = tween(durationMillis = 80, easing = FastOutSlowInEasing),
    )
    if (pressed.endReason != AnimationEndReason.Finished) {
      coverScale.snapTo(1f)
      return@LaunchedEffect
    }
    val released = coverScale.animateTo(
      targetValue = 1f,
      animationSpec = spring(
        dampingRatio = Spring.DampingRatioMediumBouncy,
        stiffness = Spring.StiffnessMedium,
      ),
    )
    if (released.endReason != AnimationEndReason.Finished) {
      coverScale.snapTo(1f)
    }
  }

  Box(
    modifier = Modifier
      .fillMaxSize()
      .graphicsLayer {
        scaleX = coverScale.value
        scaleY = coverScale.value
      }
      .pointerInput(playing, onPlayPause) {
        detectCoverPlayPauseGestures { twoFinger ->
          if (twoFinger) {
            coverPulseKey += 1
          } else {
            burstShowsPause = playing
            burstKey += 1
          }
          onPlayPause()
        }
      }
      .clip(RoundedCornerShape(20.dp)),
  ) {
    AsyncImage(
      modifier = Modifier
        .fillMaxSize()
        .sharedCoverElementModifier(bookId),
      contentScale = ContentScale.Crop,
      model = cover,
      placeholder = painterResource(id = UiR.drawable.album_art),
      error = painterResource(id = UiR.drawable.album_art),
      contentDescription = stringResource(id = StringsR.string.cover_title),
    )
    Box(
      modifier = Modifier
        .align(Alignment.Center)
        .size(88.dp)
        .graphicsLayer {
          alpha = overlayAlpha.value
          scaleX = overlayScale.value
          scaleY = overlayScale.value
        }
        .background(Color(0x99000000), CircleShape),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        modifier = Modifier.size(44.dp),
        painter = rememberAnimatedVectorPainter(
          animatedImageVector = AnimatedImageVector.animatedVectorResource(
            id = UiR.drawable.avd_pause_to_play,
          ),
          atEnd = !burstShowsPause,
        ),
        contentDescription = null,
        tint = Color.White,
      )
    }
  }
}

private data class CoverTap(
  val uptimeMillis: Long,
  val pointerCount: Int,
)

private suspend fun PointerInputScope.detectCoverPlayPauseGestures(
  onPlayPause: (twoFinger: Boolean) -> Unit,
) {
  awaitEachGesture {
    val first = awaitCoverTap() ?: return@awaitEachGesture
    if (first.pointerCount >= 2) {
      onPlayPause(true)
      return@awaitEachGesture
    }
    if (awaitSecondCoverTap(first.uptimeMillis) == null) return@awaitEachGesture
    onPlayPause(false)
  }
}

private suspend fun AwaitPointerEventScope.awaitCoverTap(): CoverTap? {
  while (true) {
    val event = awaitPointerEvent()
    if (event.changes.any { it.changedToDown() }) {
      return finishCoverTap(event)
    }
  }
}

private suspend fun AwaitPointerEventScope.awaitSecondCoverTap(
  firstUpUptime: Long,
): CoverTap? {
  val minUptime = firstUpUptime + viewConfiguration.doubleTapMinTimeMillis
  return withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) {
    var event: PointerEvent
    do {
      event = awaitPointerEvent()
    } while (event.changes.none { it.changedToDown() && it.uptimeMillis >= minUptime })
    finishCoverTap(event)
  }
}

private suspend fun AwaitPointerEventScope.finishCoverTap(
  initialEvent: PointerEvent,
): CoverTap? {
  val slop = viewConfiguration.touchSlop
  val origins = mutableMapOf<PointerId, Offset>()
  var maxPointers = 0
  var moved = false
  var lastUptime = 0L

  fun consider(event: PointerEvent) {
    maxPointers = maxOf(maxPointers, event.changes.count { it.pressed })
    for (change in event.changes) {
      lastUptime = maxOf(lastUptime, change.uptimeMillis)
      val origin = origins.getOrPut(change.id) { change.position }
      if ((change.position - origin).getDistance() > slop) {
        moved = true
      }
    }
  }

  consider(initialEvent)
  if (initialEvent.changes.none { it.pressed }) {
    return if (moved) null else CoverTap(lastUptime, maxPointers)
  }
  while (true) {
    val event = awaitPointerEvent()
    consider(event)
    if (event.changes.none { it.pressed }) {
      return if (moved) null else CoverTap(lastUptime, maxPointers)
    }
  }
}
