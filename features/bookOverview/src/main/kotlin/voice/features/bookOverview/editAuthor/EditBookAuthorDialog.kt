package voice.features.bookOverview.editAuthor

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import voice.core.strings.R as StringsR

@Composable
internal fun EditBookAuthorDialog(
  onDismissEditAuthorClick: () -> Unit,
  onConfirmEditAuthor: () -> Unit,
  viewState: EditBookAuthorState,
  onUpdateEditAuthor: (String) -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismissEditAuthorClick,
    title = {
      Text(text = stringResource(StringsR.string.book_edit_author_title))
    },
    confirmButton = {
      Button(
        onClick = onConfirmEditAuthor,
        enabled = viewState.confirmButtonEnabled,
      ) {
        Text(stringResource(id = StringsR.string.common_dialog_confirm))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismissEditAuthorClick) {
        Text(stringResource(id = StringsR.string.common_dialog_cancel))
      }
    },
    text = {
      TextField(
        value = viewState.author,
        onValueChange = onUpdateEditAuthor,
        label = {
          Text(stringResource(StringsR.string.book_edit_author_label))
        },
      )
    },
  )
}
