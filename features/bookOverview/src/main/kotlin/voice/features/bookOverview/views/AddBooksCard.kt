package voice.features.bookOverview.views

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import voice.core.strings.R as StringsR

@Composable
internal fun AddBooksCard(onAddBooksCardClick: () -> Unit) {
  Card(
    Modifier
      .padding(horizontal = 8.dp)
      .fillMaxWidth(),
  ) {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp)) {
      Text(text = stringResource(id = StringsR.string.library_add_books_title), style = MaterialTheme.typography.titleLarge)
      Spacer(modifier = Modifier.size(4.dp))
      Text(text = stringResource(id = StringsR.string.library_add_books_message))
      Spacer(modifier = Modifier.size(16.dp))
      Button(
        onClick = onAddBooksCardClick,
      ) {
        Text(text = stringResource(id = StringsR.string.library_add_books_action))
      }
    }
  }
}

@Composable
@Preview
private fun AddBooksCardPreview() {
  AddBooksCard(onAddBooksCardClick = {})
}
