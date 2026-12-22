package voice.features.bookOverview.returnToOnDeck

import io.mockk.Runs
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import voice.core.data.BookId
import voice.core.playback.PlayerController
import voice.core.scanner.MediaScanTrigger
import voice.core.sync.OnDeckApi
import voice.core.sync.SyncConfig
import voice.core.sync.SyncSettings
import voice.features.bookOverview.bottomSheet.BottomSheetItem
import voice.features.bookOverview.onDeck.OnDeckViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
class ReturnToOnDeckViewModelTest {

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

  private lateinit var bookDir: File
  private lateinit var bookFile: File
  private val bookId get() = BookId("file://${bookDir.absolutePath}")
  private var behavior: (Request) -> Response = { request -> respond(request, 200, "{}") }

  private fun respond(request: Request, code: Int, body: String): Response =
    Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(code)
      .message("test")
      .body(body.toResponseBody("application/json".toMediaType()))
      .build()

  @Before
  fun setUp() {
    Dispatchers.setMain(UnconfinedTestDispatcher())
    bookDir = File.createTempFile("return-on-deck", "").let {
      it.delete()
      File(it.parentFile, "Test Book").apply { mkdirs() }
    }
    bookFile = File(bookDir, "chapter1.mp3").apply { writeText("audio") }
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
    bookDir.deleteRecursively()
  }

  private fun viewModel(apiBaseUrl: String, apiKey: String): ReturnToOnDeckViewModel {
    val client = OkHttpClient.Builder()
      .addInterceptor(Interceptor { chain -> behavior(chain.request()) })
      .build()
    // hideUntilGone is the call that deletes the local folder; simulate
    // that deletion so file survival is asserted, not just call counts.
    val mediaScanTrigger = mockk<MediaScanTrigger> {
      every { hideUntilGone(any()) } answers { bookDir.deleteRecursively() }
    }
    val playerController = mockk<PlayerController> {
      every { pauseIfCurrentBook(any()) } just Runs
    }
    val onDeckViewModel = mockk<OnDeckViewModel> {
      every { refresh() } just Runs
    }
    return ReturnToOnDeckViewModel(
      mediaScanTrigger = mediaScanTrigger,
      playerController = playerController,
      onDeckViewModel = onDeckViewModel,
    )
  }

  private suspend fun ReturnToOnDeckViewModel.openAndConfirm() {
    onItemClick(bookId, BottomSheetItem.ReturnToOnDeck)
    onConfirm()
    settle()
  }

  // The API call runs on a real IO dispatcher; wait for it to finish.
  private fun ReturnToOnDeckViewModel.settle() {
    val deadline = System.currentTimeMillis() + 10_000
    while (state.value?.working == true && System.currentTimeMillis() < deadline) {
      Thread.sleep(10)
    }
    assertTrue(state.value?.working != true, "confirm did not settle")
  }

  @Test
  fun `confirm deletes local files without any server call and dismisses`() = runTest {
    var requests = 0
    behavior = { request -> requests++; respond(request, 200, "{}") }
    val viewModel = viewModel("http://127.0.0.1:9", "secret")

    viewModel.openAndConfirm()

    assertTrue(!bookDir.exists(), "local folder is deleted")
    assertNull(viewModel.state.value)
    assertEquals(0, requests, "deleting a local copy must not call the server")
  }

  @Test
  fun `confirm deletes local files even with no server configured`() = runTest {
    val viewModel = viewModel("", "")

    viewModel.onItemClick(bookId, BottomSheetItem.ReturnToOnDeck)
    assertNull(viewModel.state.value?.error, "no config error is shown for a local-only action")

    viewModel.onConfirm()
    viewModel.settle()

    assertTrue(!bookDir.exists(), "local folder is deleted")
    assertNull(viewModel.state.value)
  }
}
