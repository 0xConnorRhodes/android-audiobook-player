package voice.features.playbackScreen.clip

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import voice.core.data.Bookmark
import voice.core.strings.R
import voice.core.ui.formatTime

@Composable
internal fun ClipBookmarkPickerDialog(
  dialogState: ClipDialogViewState.PickBookmark,
  onPick: (Bookmark.Id) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.clip_from_bookmark)) },
    text = {
      if (dialogState.items.isEmpty()) {
        Text(stringResource(R.string.clip_no_bookmarks))
      } else {
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp),
        ) {
          items(dialogState.items) { item ->
            val enabled = !dialogState.forEnd || item.sameChapterAsClip
            ListItem(
              modifier = Modifier.clickable(enabled = enabled) { onPick(item.bookmark.id) },
              headlineContent = {
                Text(
                  text = item.title.ifBlank {
                    stringResource(R.string.bookmark_title)
                  },
                )
              },
              supportingContent = {
                Text(
                  text = formatTime(item.bookPositionMs),
                  style = MaterialTheme.typography.labelMedium,
                )
              },
              trailingContent = if (!item.sameChapterAsClip) {
                {
                    Text(
                      text = formatTime(item.timeMs),
                      style = MaterialTheme.typography.labelMedium,
                    )
                }
              } else {
                null
              },
            )
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.common_dialog_cancel))
      }
    },
  )
}

@Composable
internal fun SaveClipDialog(
  dialogState: ClipDialogViewState.Save,
  onSave: (folderUri: android.net.Uri, fileName: String) -> Unit,
  onDismiss: () -> Unit,
) {
  var fileName by remember { mutableStateOf(dialogState.fileName) }
  var selectedFolder by remember { mutableStateOf(dialogState.folders.firstOrNull()?.uri) }
  val chooseFolderLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    if (uri != null) {
      selectedFolder = uri
    }
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.clip_save)) },
    text = {
      Column {
        OutlinedTextField(
          value = fileName,
          onValueChange = { fileName = it },
          label = { Text(stringResource(R.string.clip_file_name_label)) },
          suffix = { Text(".m4a") },
          singleLine = true,
          modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        )
        Text(
          text = stringResource(R.string.clip_folder_label),
          style = MaterialTheme.typography.labelLarge,
        )
        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 240.dp),
        ) {
          items(dialogState.folders) { folder ->
            ListItem(
              modifier = Modifier.clickable { selectedFolder = folder.uri },
              leadingContent = {
                RadioButton(
                  selected = selectedFolder == folder.uri,
                  onClick = { selectedFolder = folder.uri },
                )
              },
              headlineContent = { Text(folder.name) },
            )
          }
          item {
            HorizontalDivider()
            ListItem(
              modifier = Modifier.clickable { chooseFolderLauncher.launch(null) },
              headlineContent = {
                Text(stringResource(R.string.clip_folder_choose))
              },
            )
          }
        }
      }
    },
    confirmButton = {
      val folder = selectedFolder
      Button(
        onClick = { folder?.let { onSave(it, fileName.trim()) } },
        enabled = fileName.isNotBlank() && folder != null,
      ) {
        Text(stringResource(R.string.clip_save))
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.common_dialog_cancel))
      }
    },
  )
}
