package voice.features.playbackScreen

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import voice.core.playback.RemotePositionPrompter
import voice.core.strings.R as StringsR
import voice.core.ui.formatTime

@Composable
internal fun RemotePositionDialog(
  prompt: RemotePositionPrompter.Prompt,
  onRespond: (seek: Boolean) -> Unit,
) {
  val position = formatTime(prompt.positionMs)
  val chapterName = prompt.chapterName
  val text = if (chapterName.isNullOrBlank()) {
    stringResource(StringsR.string.remote_position_dialog_text_no_chapter, position)
  } else {
    stringResource(StringsR.string.remote_position_dialog_text, position, chapterName)
  }
  AlertDialog(
    onDismissRequest = { onRespond(false) },
    title = { Text(stringResource(StringsR.string.remote_position_dialog_title)) },
    text = { Text(text) },
    confirmButton = {
      TextButton(onClick = { onRespond(true) }) {
        Text(stringResource(StringsR.string.remote_position_dialog_seek))
      }
    },
    dismissButton = {
      TextButton(onClick = { onRespond(false) }) {
        Text(stringResource(StringsR.string.remote_position_dialog_keep_local))
      }
    },
  )
}
