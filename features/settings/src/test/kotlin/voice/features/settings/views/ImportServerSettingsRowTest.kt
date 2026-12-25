package voice.features.settings.views

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows
import voice.core.sync.ImportSectionResult
import voice.features.settings.SettingsListener

@RunWith(AndroidJUnit4::class)
class ImportServerSettingsRowTest {

  @get:Rule
  val rule = createComposeRule()

  private class RecordingListener : SettingsListener by SettingsListener.noop() {
    val imported = mutableListOf<Map<String, String>>()
    override suspend fun importServerSettings(
      fields: Map<String, String>,
    ): List<ImportSectionResult> {
      imported += fields
      return listOf(
        ImportSectionResult("Playback sync", ok = true, detail = "OK (HTTP 200)"),
      )
    }
  }

  private fun registerStream(uri: Uri, text: String) {
    val resolver =
      ApplicationProvider.getApplicationContext<Context>().contentResolver
    Shadows.shadowOf(resolver).registerInputStream(
      uri,
      text.byteInputStream(),
    )
  }

  @Test
  fun pendingBundleAppliesImmediatelyAndShowsProbes() {
    val uri = Uri.parse("content://import/bundle.json")
    registerStream(
      uri,
      """
      {"appId": "com.connor.audiobook_player", "formatVersion": 1,
       "fields": {"Sync server URL": "https://couch.example",
                  "Sync database name": "books"}}
      """.trimIndent(),
    )
    val listener = RecordingListener()
    var consumed = false

    rule.setContent {
      ImportServerSettingsRow(
        pendingImportUri = uri,
        onImportConsumed = { consumed = true },
        listener = listener,
      )
    }

    rule.waitUntil(5_000) {
      rule.onAllNodesWithText("Playback sync: OK (HTTP 200)")
        .fetchSemanticsNodes().isNotEmpty()
    }
    rule.onNodeWithText("Playback sync: OK (HTTP 200)").assertIsDisplayed()
    check(listener.imported.single()["Sync server URL"] == "https://couch.example")
    check(consumed)
    // The intermediate confirmation is gone: no bare Import button.
    rule.onAllNodesWithText("Import").assertCountEquals(0)
    rule.onAllNodesWithText("Fills: Playback sync").assertCountEquals(0)
  }

  @Test
  fun wrongAppBundleShowsErrorAndAppliesNothing() {
    val uri = Uri.parse("content://import/foreign.json")
    registerStream(
      uri,
      """
      {"appId": "com.other.app", "formatVersion": 1,
       "fields": {"Sync server URL": "https://couch.example"}}
      """.trimIndent(),
    )
    val listener = RecordingListener()

    rule.setContent {
      ImportServerSettingsRow(
        pendingImportUri = uri,
        onImportConsumed = {},
        listener = listener,
      )
    }

    rule.waitUntil(5_000) {
      rule.onAllNodesWithText(
        "This settings file is for com.other.app, not for this app.",
      ).fetchSemanticsNodes().isNotEmpty()
    }
    check(listener.imported.isEmpty())
  }

  @Test
  fun unreadableFileShowsErrorAndAppliesNothing() {
    val uri = Uri.parse("content://import/empty.json")
    registerStream(uri, "")
    val listener = RecordingListener()

    rule.setContent {
      ImportServerSettingsRow(
        pendingImportUri = uri,
        onImportConsumed = {},
        listener = listener,
      )
    }

    rule.waitUntil(5_000) {
      rule.onAllNodesWithText("Not a settings file", substring = true)
        .fetchSemanticsNodes().isNotEmpty()
    }
    check(listener.imported.isEmpty())
  }
}
