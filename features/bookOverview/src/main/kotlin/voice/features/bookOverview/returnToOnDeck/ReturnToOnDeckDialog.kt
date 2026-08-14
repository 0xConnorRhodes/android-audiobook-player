package voice.features.bookOverview.returnToOnDeck

import androidx.compose.material3.AlertDialog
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
      Text(
        stringResource(
          StringsR.string.book_return_to_on_deck_dialog_message,
        ) + "\n\n" + viewState.folderName,
      )
    },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text(stringResource(StringsR.string.book_return_to_on_deck_dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(StringsR.string.common_dialog_cancel))
      }
    },
  )
}
