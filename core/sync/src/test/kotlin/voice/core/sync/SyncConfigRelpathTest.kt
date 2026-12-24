package voice.core.sync

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.data.ChapterId
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class SyncConfigRelpathTest {

  private class FakeSettings : SyncSettings {
    override val deviceName: StateFlow<String> = MutableStateFlow("test")
    override val couchUrl: StateFlow<String> = MutableStateFlow("")
    override val couchDbName: StateFlow<String> = MutableStateFlow("")
    override val couchUser: StateFlow<String> = MutableStateFlow("")
    override val couchPassword: StateFlow<String> = MutableStateFlow("")
    override val apiBaseUrl: StateFlow<String> = MutableStateFlow("")
    override val apiKey: StateFlow<String> = MutableStateFlow("")
    override val diagnosticsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    override val useSdCard: StateFlow<Boolean> = MutableStateFlow(false)
    override fun syncConfigured(): Boolean = false
    override fun apiConfigured(): Boolean = false
    override fun setDeviceName(name: String) = Unit
    override fun setCouchUrl(url: String) = Unit
    override fun setCouchDbName(db: String) = Unit
    override fun setCouchUser(user: String) = Unit
    override fun setCouchPassword(password: String) = Unit
    override fun setApiBaseUrl(base: String) = Unit
    override fun setApiKey(key: String) = Unit
    override fun setDiagnosticsEnabled(enabled: Boolean) = Unit
    override fun setUseSdCard(enabled: Boolean) = Unit
  }

  private val config = SyncConfig(FakeSettings())

  private fun chapter(uri: String) = ChapterId(uri)

  @Test
  fun `internal and sd app storage give the same progress key for a book`() {
    val internal = chapter(
      "file:///data/user/0/com.connor.audiobook_player/files/books/Test%20Book/01.mp3",
    )
    val sd = chapter(
      "file:///storage/1234-5678/Android/data/com.connor.audiobook_player/files/books/Test%20Book/01.mp3",
    )
    assertEquals("Test Book/01.mp3", config.relpathFor(internal))
    assertEquals(config.relpathFor(internal), config.relpathFor(sd))
  }

  @Test
  fun `the old synced folder still maps to the same key`() {
    val synced = chapter(
      "content://com.android.externalstorage.documents/tree/primary%3Async%2Faudiobooks" +
        "/document/primary%3Async%2Faudiobooks%2FTest%20Book%2F01.mp3",
    )
    assertEquals("Test Book/01.mp3", config.relpathFor(synced))
  }
}
