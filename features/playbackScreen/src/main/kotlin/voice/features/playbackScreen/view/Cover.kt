package voice.features.playbackScreen.view

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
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
import kotlinx.coroutines.withTimeoutOrNull
import voice.core.data.BookId
import voice.core.ui.sharedCoverElementModifier
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR

@Composable
internal fun Cover(
  bookId: BookId,
  onPlayPause: () -> Unit,
  cover: String?,
) {
  AsyncImage(
    modifier = Modifier
      .fillMaxSize()
      .sharedCoverElementModifier(bookId)
      .pointerInput(Unit) {
        detectCoverPlayPauseGestures(onPlayPause)
      }
      .clip(RoundedCornerShape(20.dp)),
    contentScale = ContentScale.Crop,
    model = cover,
    placeholder = painterResource(id = UiR.drawable.album_art),
    error = painterResource(id = UiR.drawable.album_art),
    contentDescription = stringResource(id = StringsR.string.cover_title),
  )
}

private data class CoverTap(
  val uptimeMillis: Long,
  val pointerCount: Int,
)

private suspend fun PointerInputScope.detectCoverPlayPauseGestures(
  onPlayPause: () -> Unit,
) {
  awaitEachGesture {
    val first = awaitCoverTap() ?: return@awaitEachGesture
    if (first.pointerCount >= 2) {
      onPlayPause()
      return@awaitEachGesture
    }
    if (awaitSecondCoverTap(first.uptimeMillis) == null) return@awaitEachGesture
    onPlayPause()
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
