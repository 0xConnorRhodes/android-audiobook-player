package voice.features.playbackScreen.view

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import voice.core.strings.R
import voice.core.ui.icons.VoiceIcons
import voice.features.playbackScreen.BookPlayViewState
import voice.features.playbackScreen.SeekHistoryMenuItem

@Composable
internal fun BookPlayAppBar(
  viewState: BookPlayViewState,
  onSleepTimerClick: () -> Unit,
  seekHistoryItems: List<SeekHistoryMenuItem>?,
  onSeekHistoryClick: () -> Unit,
  onSeekHistoryEntrySelected: (SeekHistoryMenuItem) -> Unit,
  onSeekHistoryDismiss: () -> Unit,
  onBookmarkClick: () -> Unit,
  onBookmarkLongClick: () -> Unit,
  onClipClick: () -> Unit,
  onSkipSilenceClick: () -> Unit,
  onSkipSilenceLongClick: () -> Unit,
  onVolumeAdjustClick: () -> Unit,
  onToggleFullscreenClick: () -> Unit,
  onCloseClick: () -> Unit,
  useLandscapeLayout: Boolean,
) {
  val appBarActions: @Composable RowScope.() -> Unit = {
    Box {
      IconButton(onClick = onSeekHistoryClick) {
        Icon(
          imageVector = VoiceIcons.History,
          contentDescription = stringResource(id = R.string.playback_seek_history_action_open),
        )
      }
      DropdownMenu(
        expanded = seekHistoryItems != null,
        onDismissRequest = onSeekHistoryDismiss,
      ) {
        val items = seekHistoryItems.orEmpty()
        if (items.isEmpty()) {
          Text(
            modifier = Modifier.padding(16.dp),
            text = stringResource(id = R.string.playback_seek_history_empty),
          )
        } else {
          items.forEach { item ->
            DropdownMenuItem(
              text = { Text(item.timeLabel) },
              onClick = { onSeekHistoryEntrySelected(item) },
            )
          }
        }
      }
    }
    IconButton(onClick = onSleepTimerClick) {
      val sleepTimerIcon = if (viewState.sleepTimerState is BookPlayViewState.SleepTimerViewState.Disabled) {
        VoiceIcons.Bedtime
      } else {
        VoiceIcons.BedtimeOff
      }
      Icon(
        imageVector = sleepTimerIcon,
        contentDescription = stringResource(id = R.string.sleep_timer_action_open),
      )
    }
    Box(
      modifier = Modifier
        .size(40.dp)
        .combinedClickable(
          onClick = onBookmarkClick,
          onLongClick = onBookmarkLongClick,
          indication = ripple(bounded = false, radius = 20.dp),
          interactionSource = remember { MutableInteractionSource() },
        ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = VoiceIcons.CollectionsBookmark,
        contentDescription = stringResource(id = R.string.bookmark_title),
      )
    }
    IconButton(onClick = onClipClick) {
      Icon(
        imageVector = VoiceIcons.ContentCut,
        contentDescription = stringResource(id = R.string.clip_action_open),
      )
    }
    // Skip silence toggle, icon only, matching Movie Player: tap
    // toggles, long press opens the tuning sheet. Hearing icon when
    // on, HearingDisabled when off. Like Movie Player, the on state
    // also fills the background behind the icon (primary circle,
    // onPrimary glyph); off is the plain icon, no fill.
    Box(
      modifier = Modifier
        .size(40.dp)
        .then(
          if (viewState.skipSilence) {
            Modifier
              .clip(CircleShape)
              .background(MaterialTheme.colorScheme.primary)
          } else {
            Modifier
          },
        )
        .semantics {
          contentDescription = if (viewState.skipSilence) {
            "Skip silence on"
          } else {
            "Skip silence off"
          }
          toggleableState = ToggleableState(viewState.skipSilence)
        }
        .combinedClickable(
          onClick = onSkipSilenceClick,
          onLongClick = onSkipSilenceLongClick,
          indication = ripple(bounded = false, radius = 20.dp),
          interactionSource = remember { MutableInteractionSource() },
        ),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = if (viewState.skipSilence) Icons.Filled.Hearing else Icons.Filled.HearingDisabled,
        contentDescription = null,
        tint = if (viewState.skipSilence) {
          MaterialTheme.colorScheme.onPrimary
        } else {
          LocalContentColor.current
        },
      )
    }
    OverflowMenu(
      skipSilence = viewState.skipSilence,
      onSkipSilenceClick = onSkipSilenceClick,
      onVolumeAdjustClick = onVolumeAdjustClick,
      onToggleFullscreenClick = onToggleFullscreenClick,
    )
  }
  if (useLandscapeLayout) {
    TopAppBar(
      navigationIcon = {
        CloseIcon(onCloseClick)
      },
      actions = appBarActions,
      title = {
        AppBarTitle(viewState.title)
      },
    )
  } else {
    LargeTopAppBar(
      navigationIcon = {
        CloseIcon(onCloseClick)
      },
      actions = appBarActions,
      title = {
        AppBarTitle(viewState.title)
      },
    )
  }
}
