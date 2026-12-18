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
      both.setOnPhone("Test Book", false)
    }
    assertTrue("API server URL" in error.message, error.message)
    assertTrue("API key" in error.message, error.message)
    assertTrue("Settings > Sync & services" in error.message, error.message)
    // No request was attempted, so no caller may treat this as a move.
    assertEquals(emptyList(), requests)

    val noKey = assertFailsWith<OnDeckApiNotConfiguredException> {
      api("http://127.0.0.1:9", "").setOnPhone("Test Book", false)
    }
    assertTrue("missing API key" in noKey.message, noKey.message)

    val noUrl = assertFailsWith<OnDeckApiNotConfiguredException> {
      api("", "secret").setOnPhone("Test Book", true)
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
      api("http://127.0.0.1:9", "secret").setOnPhone("Test Book", false)
    }
    assertEquals(1, requests.size)
  }

  @Test
  fun `server error propagates with its status code`() = runTest {
    behavior = { request -> respond(request, 500, "move failed") }
    val error = assertFailsWith<OnDeckApiException> {
      api("http://127.0.0.1:9", "secret").setOnPhone("Test Book", false)
    }
    assertEquals(500, error.code)
    assertEquals("move failed", error.message)
  }

  @Test
  fun `success posts the move with the api key`() = runTest {
    api("http://127.0.0.1:9/", "secret").setOnPhone("Test Book", false)
    assertEquals(1, requests.size)
    val request = requests.single()
    assertEquals("POST", request.method)
    assertEquals("/audiobooks/phone_sync", request.url.encodedPath)
    assertEquals("secret", request.header("x-api-key"))
  }
}
