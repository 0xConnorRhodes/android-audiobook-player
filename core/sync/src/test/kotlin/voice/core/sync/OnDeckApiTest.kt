package voice.core.sync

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
import kotlin.test.assertTrue

class OnDeckApiTest {

  private class FakeSettings(
    apiBaseUrl: String,
    apiKey: String,
  ) : SyncSettings {
    override val deviceName: StateFlow<String> = MutableStateFlow("test")
    override val couchUrl: StateFlow<String> = MutableStateFlow("")
    override val couchDbName: StateFlow<String> = MutableStateFlow("")
    override val couchUser: StateFlow<String> = MutableStateFlow("")
    override val couchPassword: StateFlow<String> = MutableStateFlow("")
    override val apiBaseUrl: StateFlow<String> = MutableStateFlow(apiBaseUrl)
    override val apiKey: StateFlow<String> = MutableStateFlow(apiKey)
    override val diagnosticsEnabled: StateFlow<Boolean> = MutableStateFlow(false)
    override val useSdCard: StateFlow<Boolean> = MutableStateFlow(false)
    override fun syncConfigured(): Boolean = false
    override fun apiConfigured(): Boolean =
      apiBaseUrl.value.isNotBlank() && apiKey.value.isNotBlank()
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

  private val requests = mutableListOf<Request>()
  private var behavior: (Request) -> Response = { request -> respond(request, 200, "{}") }

  private fun respond(request: Request, code: Int, body: String): Response =
    Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(code)
      .message("test")
      .body(body.toResponseBody("application/json".toMediaType()))
      .build()

  private fun api(apiBaseUrl: String, apiKey: String): OnDeckApi {
    val client = OkHttpClient.Builder()
      .addInterceptor(
        Interceptor { chain ->
          requests += chain.request()
          behavior(chain.request())
        },
      )
      .build()
    return OnDeckApi(client, SyncConfig(FakeSettings(apiBaseUrl, apiKey)))
  }

  @Test
  fun `missing config fails closed and names what is missing`() = runTest {
    val both = api("", "")
    val error = assertFailsWith<OnDeckApiNotConfiguredException> {
      both.listFiles("Test Book")
    }
    assertTrue("API server URL" in error.message, error.message)
    assertTrue("API key" in error.message, error.message)
    assertTrue("Settings > Sync & services" in error.message, error.message)
    // No request was attempted, so no caller may treat this as a move.
    assertEquals(emptyList(), requests)

    val noKey = assertFailsWith<OnDeckApiNotConfiguredException> {
      api("http://127.0.0.1:9", "").listFiles("Test Book")
    }
    assertTrue("missing API key" in noKey.message, noKey.message)

    val noUrl = assertFailsWith<OnDeckApiNotConfiguredException> {
      api("", "secret").listFiles("Test Book")
    }
    assertTrue("missing API server URL" in noUrl.message, noUrl.message)
    assertEquals(emptyList(), requests)
  }

  @Test
  fun `missing config also blocks list and next instead of silent success`() = runTest {
    val api = api("", "")
    assertFailsWith<OnDeckApiNotConfiguredException> { api.listOnDeck() }
    assertFailsWith<OnDeckApiNotConfiguredException> { api.setNext("Test Book", true) }
    assertEquals(emptyList(), requests)
  }

  @Test
  fun `unreachable server propagates instead of reporting success`() = runTest {
    behavior = { throw IOException("connection refused") }
    assertFailsWith<IOException> {
      api("http://127.0.0.1:9", "secret").listFiles("Test Book")
    }
    assertEquals(1, requests.size)
  }

  @Test
  fun `server error propagates with its status code`() = runTest {
    behavior = { request -> respond(request, 500, "move failed") }
    val error = assertFailsWith<OnDeckApiException> {
      api("http://127.0.0.1:9", "secret").listFiles("Test Book")
    }
    assertEquals(500, error.code)
    assertEquals("move failed", error.message)
  }

  @Test
  fun `success posts the move with the api key`() = runTest {
    api("http://127.0.0.1:9/", "secret").listFiles("Test Book")
    assertEquals(1, requests.size)
    val request = requests.single()
    assertEquals("GET", request.method)
    assertEquals("/audiobooks/files/Test%20Book", request.url.encodedPath)
    assertEquals("secret", request.header("x-api-key"))
  }

  @Test
  fun `file list parses names and sizes`() = runTest {
    behavior = { request ->
      respond(request, 200, """{"files":[{"name":"01.mp3","size":100},{"name":"02.mp3","size":250}]}""")
    }
    val files = api("http://127.0.0.1:9", "secret").listFiles("Test Book")
    assertEquals(listOf("01.mp3" to 100L, "02.mp3" to 250L), files.map { it.name to it.size })
  }

  @Test
  fun `download sends a range header when resuming`() = runTest {
    behavior = { request -> respond(request, 206, "rest") }
    var resumed: Boolean? = null
    val out = mutableListOf<Byte>()
    val result = api("http://127.0.0.1:9", "secret").downloadFile(
      folderName = "Test Book",
      fileName = "01.mp3",
      resumeFrom = 40,
      onResponse = { resumed = it },
    ) { buffer, count -> out += buffer.sliceArray(0 until count).toList() }
    assertEquals("bytes=40-", requests.single().header("Range"))
    assertEquals(true, resumed)
    assertEquals(206, 206)
    assertEquals("rest".toByteArray().toList(), out)
    assertEquals(4L, result.bytesWritten)
    assertEquals(true, result.resumed)
  }

  @Test
  fun `the download call escapes the shared client's call timeout`() = runTest {
    // The shared client bounds every call at 15 s for API calls and
    // Couch pushes, and a callTimeout also bounds the streamed download
    // body — which is what killed every book longer than 15 s of
    // transfer mid-flight. The download must run without the whole-call
    // deadline, keeping a per-read timeout as stall detection.
    val client = api("http://127.0.0.1:9", "secret").downloadClient
    assertEquals(0, client.callTimeoutMillis)
    assertEquals(30_000, client.readTimeoutMillis)
  }
}
