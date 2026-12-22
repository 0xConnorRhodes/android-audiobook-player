package voice.core.sync

import android.content.Context
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class BookDownloaderTest {

  private class FakeSettings(
    private val sd: Boolean,
  ) : SyncSettings {
    override val deviceName: StateFlow<String> = MutableStateFlow("test")
    override val couchUrl: StateFlow<String> = MutableStateFlow("")
    override val couchDbName: StateFlow<String> = MutableStateFlow("")
    override val couchUser: StateFlow<String> = MutableStateFlow("")
    override val couchPassword: StateFlow<String> = MutableStateFlow("")
    override val apiBaseUrl: StateFlow<String> = MutableStateFlow("http://127.0.0.1:9")
    override val apiKey: StateFlow<String> = MutableStateFlow("secret")
    override val diagnosticsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    override val useSdCard: StateFlow<Boolean> = MutableStateFlow(sd)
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

  private val fileBytes = "0123456789".toByteArray()
  private var failOnFile: Boolean = false
  private val ranges = mutableListOf<String?>()

  private fun downloader(sdToggle: Boolean, internal: File, sd: File?): BookDownloader {
    val client = OkHttpClient.Builder()
      .addInterceptor(
        Interceptor { chain ->
          val request = chain.request()
          respond(request)
        },
      )
      .build()
    val settings = FakeSettings(sdToggle)
    val api = OnDeckApi(client, SyncConfig(settings))
    val storage = BookStorage(BookStorageRoots(internal, sd), settings)
    val context: Context = RuntimeEnvironment.getApplication()
    return BookDownloader(context, api, storage)
  }

  private fun respond(request: Request): Response {
    val path = request.url.encodedPath
    val body = when {
      path.startsWith("/audiobooks/files/") ->
        """{"files":[{"name":"01.mp3","size":${fileBytes.size}}]}"""
      path.startsWith("/audiobooks/file/") -> {
        if (failOnFile) throw IOException("network lost")
        ranges += request.header("Range")
        val range = request.header("Range")
        if (range != null) {
          val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
          return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(206)
            .message("test")
            .body(fileBytes.sliceArray(from until fileBytes.size).toResponseBody("audio/mpeg".toMediaType()))
            .build()
        }
        return Response.Builder()
          .request(request)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("test")
          .body(fileBytes.toResponseBody("audio/mpeg".toMediaType()))
          .build()
      }
      else -> "{}"
    }
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(200)
      .message("test")
      .body(body.toResponseBody("application/json".toMediaType()))
      .build()
  }

  private fun book() = OnDeckBook(
    folderName = "Test Book",
    phoneName = "Test Book",
    title = "Test Book",
    author = "Author",
    location = "server",
  )

  @Test
  fun `download writes the book into internal storage by default`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    dl.downloadNow(book())
    val file = File(internal, "Test Book/01.mp3")
    assertTrue(file.isFile)
    assertEquals(fileBytes.toList(), file.readBytes().toList())
    assertTrue(dl.isDownloaded("Test Book"))
  }

  @Test
  fun `download writes the book onto the sd card when the toggle is on`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val sd = java.nio.file.Files.createTempDirectory("sd").toFile()
    val dl = downloader(sdToggle = true, internal = internal, sd = sd)
    dl.downloadNow(book())
    assertTrue(File(sd, "Test Book/01.mp3").isFile)
    assertFalse(File(internal, "Test Book/01.mp3").exists())
  }

  @Test
  fun `an interrupted download resumes from the partial file`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    failOnFile = true
    assertFailsWith<IOException> { dl.downloadNow(book()) }
    // Simulate the partial bytes a real interruption would leave.
    val part = File(internal, "Test Book/01.mp3.part")
    part.parentFile?.mkdirs()
    part.writeBytes(fileBytes.sliceArray(0 until 4))
    failOnFile = false
    dl.downloadNow(book())
    assertEquals("bytes=4-", ranges.last())
    assertEquals(fileBytes.toList(), File(internal, "Test Book/01.mp3").readBytes().toList())
    assertFalse(part.exists())
  }

  @Test
  fun `delete local removes the sd card copy and leaves nothing behind`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val sd = java.nio.file.Files.createTempDirectory("sd").toFile()
    val dl = downloader(sdToggle = true, internal = internal, sd = sd)
    dl.downloadNow(book())
    assertTrue(dl.deleteLocal("Test Book"))
    assertFalse(File(sd, "Test Book").exists())
    assertFalse(dl.isDownloaded("Test Book"))
  }
}
