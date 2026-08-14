package voice.features.bookOverview.views

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import voice.core.ui.icons.VoiceIcons
import voice.core.strings.R as StringsR

@Composable
internal fun OnDeckIcon(onClick: () -> Unit) {
  IconButton(onClick) {
    Icon(
      imageVector = VoiceIcons.LibraryBooks,
      contentDescription = stringResource(StringsR.string.on_deck_action_open),
    )
  }
}
