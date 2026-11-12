package voice.features.settings.views

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.ui.icons.VoiceIcons
import voice.core.strings.R as StringsR

/** Swipe-down distance options for dismissing the player, most sensitive first. */
internal val SwipeDownDismissOptions = intArrayOf(50, 100, 150, 200)

@Composable
internal fun SwipeDownDismissRow(
  distanceDp: Int,
  openDialog: () -> Unit,
) {
  ListItem(
    modifier = Modifier
      .clickable {
        openDialog()
      }
      .fillMaxWidth(),
    leadingContent = {
      Icon(
        imageVector = VoiceIcons.ArrowForward,
        contentDescription = stringResource(StringsR.string.settings_swipe_down_dismiss_title),
      )
    },
    headlineContent = {
      Text(text = stringResource(StringsR.string.settings_swipe_down_dismiss_title))
    },
    supportingContent = {
      Text(text = stringResource(StringsR.string.settings_swipe_down_dismiss_summary, distanceDp))
    },
  )
}

@Composable
internal fun SwipeDownDismissDialog(
  currentDistanceDp: Int,
  onDistanceConfirm: (Int) -> Unit,
  onDismiss: () -> Unit,
) {
  var temporarySelection by remember(currentDistanceDp) {
    mutableIntStateOf(currentDistanceDp)
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(stringResource(StringsR.string.settings_swipe_down_dismiss_title))
    },
    text = {
      Column {
        SwipeDownDismissOptions.forEachIndexed { index, distanceDp ->
          val labelRes = when (index) {
            0 -> StringsR.string.settings_swipe_down_dismiss_option_most
            SwipeDownDismissOptions.size - 1 -> StringsR.string.settings_swipe_down_dismiss_option_least
            else -> StringsR.string.settings_swipe_down_dismiss_option
          }
          SelectionDialogItem(
            text = stringResource(labelRes, distanceDp),
            selected = distanceDp == temporarySelection,
            onClick = {
              temporarySelection = distanceDp
            },
          )
        }
      }
    },
    confirmButton = {
      TextButton(
        onClick = {
          onDistanceConfirm(temporarySelection)
          onDismiss()
        },
        content = {
          Text(stringResource(StringsR.string.common_dialog_confirm))
        },
      )
    },
  )
}
