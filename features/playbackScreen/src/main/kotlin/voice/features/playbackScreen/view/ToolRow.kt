package voice.features.playbackScreen.view

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandIn
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

private const val TOOL_ANIMATION_MILLIS = 220

/**
 * A row of tool buttons, centered on screen.
 *
 * Collapsed ([active] is null): every tool in [items] is shown. Active: the
 * selected tool's siblings shrink to nothing while the selected one glides to
 * the center — everything is always centered between two equal weighted
 * spacers — and its companion buttons grow in on either side.
 *
 * Add future tools by appending to [items]; selecting one hides the rest
 * automatically.
 */
@Composable
internal fun <T> ToolRow(
  items: List<T>,
  active: T?,
  modifier: Modifier = Modifier,
  itemContent: @Composable (item: T, isActive: Boolean) -> Unit,
) {
  Row(
    modifier = modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Spacer(Modifier.weight(1F))
    items.forEach { item ->
      val isActiveItem = item == active
      AnimatedVisibility(
        visible = active == null || isActiveItem,
        enter = scaleIn(animationSpec = tween(TOOL_ANIMATION_MILLIS)) +
          fadeIn(tween(TOOL_ANIMATION_MILLIS)),
        exit = scaleOut(targetScale = 0F, animationSpec = tween(TOOL_ANIMATION_MILLIS)) +
          fadeOut(tween(TOOL_ANIMATION_MILLIS)),
      ) {
        // AnimatedVisibility stacks its children in a Box — lay the tool and
        // its companions out side by side explicitly.
        Row(
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          itemContent(item, isActiveItem)
        }
      }
    }
    Spacer(Modifier.weight(1F))
  }
}

/**
 * Companion button slot next to an active tool: grows from nothing when the
 * tool becomes active, shrinks back to nothing when it collapses.
 */
@Composable
internal fun ToolCompanionVisibility(
  visible: Boolean,
  content: @Composable () -> Unit,
) {
  AnimatedVisibility(
    visible = visible,
    enter = expandIn(animationSpec = tween(TOOL_ANIMATION_MILLIS)) +
      scaleIn(animationSpec = tween(TOOL_ANIMATION_MILLIS)),
    exit = shrinkOut(animationSpec = tween(TOOL_ANIMATION_MILLIS)) +
      scaleOut(targetScale = 0F, animationSpec = tween(TOOL_ANIMATION_MILLIS)),
  ) {
    content()
  }
}
