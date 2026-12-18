package voice.features.bookOverview.returnToOnDeck

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import voice.core.strings.R as StringsR

@Composable
internal fun ReturnToOnDeckDialog(
  viewState: ReturnToOnDeckViewState,
  onDismiss: () -> Unit,
  onConfirm: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(stringResource(StringsR.string.book_return_to_on_deck_dialog_title))
    },
    text = {
      val message = stringResource(
        StringsR.string.book_return_to_on_deck_dialog_message,
      ) + "\n\n" + viewState.folderName
      if (viewState.error == null) {
        Text(message)
      } else {
        Text(message + "\n\n" + viewState.error, color = MaterialTheme.colorScheme.error)
      }
    },
    confirmButton = {
      TextButton(onClick = onConfirm, enabled = !viewState.working) {
        Text(stringResource(StringsR.string.book_return_to_on_deck_dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !viewState.working) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
  )
}
