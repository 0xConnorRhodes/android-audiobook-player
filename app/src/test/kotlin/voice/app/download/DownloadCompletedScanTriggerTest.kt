package voice.app.download

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.BookDownloader
import voice.core.sync.BookStorage
import voice.core.sync.OnDeckApi
import voice.core.sync.OnDeckBook
import voice.core.sync.SyncConfig
import voice.core.sync.SyncSettings
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlin.test.Test

/**
 * Regression for the v98 defect: a completed download stayed off the
 * local books list. The scan that lists it lived in the On deck
 * view-model behind a "first Done" latch, so only the first download
 * of a process lifetime ever triggered it (and a plain scan dropped
 * when another scan was in flight). The trigger now owns the hand-off:
 * every completion must produce a library scan with restart semantics.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadCompletedScanTriggerTest {

  private class FakeSettings : SyncSettings {
    override val deviceName: StateFlow<String> = MutableStateFlow("test")
    override val couchUrl: StateFlow<String> = MutableStateFlow("")
    override val couchDbName: StateFlow<String> = MutableStateFlow("")
    override val couchUser: StateFlow<String> = MutableStateFlow("")
    override val couchPassword: StateFlow<String> = MutableStateFlow("")
    override val apiBaseUrl: StateFlow<String> = MutableStateFlow("http://127.0.0.1:9")
    override val apiKey: StateFlow<String> = MutableStateFlow("secret")
    override val diagnosticsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    override val useSdCard: StateFlow<Boolean> = MutableStateFlow(false)
    override fun syncConfigured(): Boolean = false
    override fun apiConfigured(): Boolean = true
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

  private fun respond(request: Request): Response {
    val path = request.url.encodedPath
    val body = when {
      path.startsWith("/audiobooks/files/") ->
        """{"files":[{"name":"01.mp3","size":10}]}"""
      path.startsWith("/audiobooks/file/") -> "0123456789"
      else -> "{}"
    }
    val media = if (path.startsWith("/audiobooks/files/")) {
      "application/json".toMediaType()
    } else {
      "application/octet-stream".toMediaType()
    }
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(200)
      .message("test")
      .body(body.toResponseBody(media))
      .build()
  }

  private fun downloader(): BookDownloader {
    val client = OkHttpClient.Builder()
      .addInterceptor(Interceptor { chain -> respond(chain.request()) })
      .build()
    val settings = FakeSettings()
    val api = OnDeckApi(client, SyncConfig(settings))
    val storage = BookStorage(RuntimeEnvironment.getApplication(), settings)
    return BookDownloader(RuntimeEnvironment.getApplication(), api, storage)
  }

  private fun book() = OnDeckBook(
    folderName = "Test Book",
    phoneName = "Test Book",
    title = "Test Book",
    author = "Author",
    location = "server",
  )

  @Test
  fun `every completed download triggers a restarting library scan`() = runTest {
    val dl = downloader()
    val mediaScanTrigger = mockk<MediaScanTrigger> {
      every { scan(any()) } just runs
    }
    DownloadCompletedScanTrigger(dl, mediaScanTrigger)
      .onAppStart(ApplicationProvider.getApplicationContext<Application>())

    // Two completions in one process lifetime: both must reach the
    // scanner. The old latch scanned only after the first.
    runBlocking(Dispatchers.IO) {
      dl.transfer(book()).join()
      dl.transfer(book()).join()
    }

    verify(timeout = 10_000, exactly = 2) {
      mediaScanTrigger.scan(restartIfScanning = true)
    }
  }
}
