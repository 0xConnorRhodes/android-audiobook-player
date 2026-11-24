package voice.features.bookOverview.views

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.text.toUpperCase
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import voice.core.data.BookId
import voice.core.ui.sharedCoverElementModifier
import voice.core.ui.icons.VoiceIcons
import voice.features.bookOverview.overview.BookOverviewCategory
import voice.features.bookOverview.overview.BookOverviewItemViewState
import voice.core.strings.R as StringsR
import voice.core.ui.R as UiR
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun ListBooks(
  books: Map<BookOverviewCategory, Map<BookId, State<BookOverviewItemViewState>>>,
  onBookClick: (BookId) -> Unit,
  onBookLongClick: (BookId) -> Unit,
  onBookStarToggle: (BookId) -> Unit,
  showPermissionBugCard: Boolean,
  onPermissionBugCardClick: () -> Unit,
  showAddBooksCard: Boolean,
  onAddBooksCardClick: () -> Unit,
) {
  LazyColumn(
    verticalArrangement = Arrangement.spacedBy(12.dp),
    contentPadding = PaddingValues(top = 24.dp, start = 8.dp, end = 8.dp, bottom = 16.dp),
  ) {
    if (showPermissionBugCard) {
      item {
        PermissionBugCard(onPermissionBugCardClick)
      }
    }
    if (showAddBooksCard) {
      item {
        AddBooksCard(onAddBooksCardClick)
      }
    }
    books.forEach { (category, books) ->
      if (books.isEmpty()) return@forEach
      stickyHeader(
        key = category,
        contentType = "header",
      ) {
        Header(
          modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(vertical = 8.dp, horizontal = 8.dp),
          category = category,
        )
      }
      items(
        items = books.toList(),
        key = { (bookId, _) -> bookId.value },
        contentType = { "item" },
      ) { (_, bookState) ->
        ListBookRow(
          book = bookState.value,
          onBookClick = onBookClick,
          onBookLongClick = onBookLongClick,
          onSwipeToStar = { onBookStarToggle(bookState.value.id) },
        )
      }
      item {
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.systemBars))
      }
    }
  }
}

@Composable
internal fun ListBookRow(
  book: BookOverviewItemViewState,
  onBookClick: (BookId) -> Unit,
  onBookLongClick: (BookId) -> Unit,
  modifier: Modifier = Modifier,
  onSwipeToStar: (() -> Unit)? = null,
) {
  val density = LocalDensity.current
  val revealPx = with(density) { SwipeRevealWidth.toPx() }
  val dragX = remember { Animatable(0f) }
  val scope = rememberCoroutineScope()

  Box(modifier) {
    Box(
      Modifier.matchParentSize(),
      contentAlignment = Alignment.CenterStart,
    ) {
      Icon(
        imageVector = VoiceIcons.Star,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier
          .padding(start = 28.dp)
          .graphicsLayer { alpha = (dragX.value / revealPx).coerceIn(0f, 1f) },
      )
    }
    BookCard(
      bookId = book.id,
      onBookClick = onBookClick,
      onBookLongClick = onBookLongClick,
      modifier = Modifier
        .offset { IntOffset(dragX.value.roundToInt(), 0) }
        .pointerInput(revealPx) {
          // Direction-aware swipe-to-star: claims only RIGHTWARD drags so
          // the leftward drag stays free for the library pager's tab
          // switch. detectHorizontalDragGestures claims horizontal slop in
          // both directions and would eat the pager gesture.
          awaitEachGesture {
            println("PROBE gesture-scope entered")
            val down = awaitFirstDown(requireUnconsumed = false)
            println("PROBE down id=${down.id} pos=${down.position}")
            var xAccum = 0f
            var yAccum = 0f
            var claimed = false
            var completed = false
            // Sync mirror of the finger position while claimed: the commit
            // decision at pointer-up must not depend on queued snapTo
            // coroutines having run yet.
            var claimedDrag = 0f
            while (true) {
              val event = awaitPointerEvent()
              val change = event.changes.firstOrNull { it.id == down.id } ?: run { println("PROBE break no-change"); break }
              println("PROBE claimed=$claimed consumed=${change.isConsumed} drag=${change.positionChange()} pressed=${change.pressed}")
              val drag = change.positionChange()
              if (!claimed) {
                xAccum += drag.x
                yAccum += drag.y
                val slop = viewConfiguration.touchSlop
                if (xAccum > slop && xAccum > abs(yAccum)) {
                  if (onSwipeToStar == null) break
                  claimed = true
                } else if (yAccum > slop || abs(yAccum) > slop || -xAccum > slop) {
                  // Vertical scroll or a leftward drag: leave it unconsumed
                  // for the LazyColumn / pager.
                  break
                }
              }
              if (claimed) {
                if (drag.x != 0f) {
                  claimedDrag = (claimedDrag + drag.x).coerceIn(0f, revealPx)
                  scope.launch { dragX.snapTo(claimedDrag) }
                }
                change.consume()
              }
              if (!change.pressed) break
            }
            if (claimed) {
              if (claimedDrag >= revealPx / 2f) {
                onSwipeToStar?.invoke()
                completed = true
              }
              scope.launch {
                if (completed) {
                  dragX.animateTo(0f, tween(250, easing = FastOutSlowInEasing))
                } else {
                  dragX.animateTo(0f, spring())
                }
              }
            }
          }
        },
    ) {
      Column(Modifier.padding(bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          CoverImage(book.id, book.cover)

          Column(
            Modifier
              .padding(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)
              .weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            if (book.author != null) {
              Text(
                text = book.author.toUpperCase(LocaleList.current),
                style = MaterialTheme.typography.labelLarge.let { style ->
                  style.copy(fontSize = style.fontSize * 1.25f)
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
              )
            }

            Text(
              text = book.name,
              style = MaterialTheme.typography.titleLarge.let { style ->
                style.copy(fontSize = style.fontSize * 1.4f)
              },
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 2,
            )

            BookRemainingProgressRow(
              remainingTime = book.remainingTime,
              progress = book.progress,
              remainingTimeMaxLines = 1,
              progressMaxLines = 1,
              textStyle = MaterialTheme.typography.bodyLarge.let { style ->
                style.copy(fontSize = style.fontSize * 1.6f)
              },
            )
          }

          if (book.starred) {
            Icon(
              imageVector = VoiceIcons.Star,
              contentDescription = stringResource(StringsR.string.book_star_content_description),
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier
                .padding(top = 10.dp, end = 16.dp)
                .size(24.dp),
            )
          }
        }

        if (book.progress > 0.05f) {
          BookProgressIndicator(
            progress = book.progress,
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 8.dp)
              .clip(MaterialTheme.shapes.small)
              .height(6.dp),
            color = MaterialTheme.colorScheme.primary,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
          )
        }
      }
    }
  }
}

private val SwipeRevealWidth = 96.dp

@Composable
private fun CoverImage(
  bookId: BookId,
  cover: String?,
) {
  val startPadding = 16.dp
  val endPadding = 16.dp
  AsyncImage(
    modifier = Modifier
      .padding(top = 10.dp, start = 10.dp, bottom = 10.dp)
      .size(96.dp)
      .sharedCoverElementModifier(bookId)
      .clip(RoundedCornerShape(topStart = startPadding, bottomStart = startPadding, topEnd = endPadding, bottomEnd = endPadding)),
    model = cover,
    placeholder = painterResource(id = UiR.drawable.album_art),
    error = painterResource(id = UiR.drawable.album_art),
    contentScale = ContentScale.Crop,
    contentDescription = null,
  )
}

@Composable
@Preview
private fun ListBookRowPreviewWithProgress() {
  ListBookRow(BookOverviewPreviewParameterProvider().book().copy(progress = 0.6f), {}, {})
}

@Composable
@Preview
private fun ListBookRowPreviewWithoutProgress() {
  ListBookRow(BookOverviewPreviewParameterProvider().book().copy(progress = 0f), {}, {})
}
