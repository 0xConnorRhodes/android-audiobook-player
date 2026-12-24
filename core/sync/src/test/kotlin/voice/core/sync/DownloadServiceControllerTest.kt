package voice.core.sync

import android.app.Application
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The download work must run inside the foreground service for its
 * whole duration, never in a view-model or composition scope: leaving
 * the app must end with the download completed (or still running with
 * honest progress), never failed for the act of leaving. These tests
 * drive the service's controller directly and assert the transfer
 * completes and the service stops only when the queue drains.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadServiceControllerTest {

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

  private val fileBytes = "0123456789".toByteArray()
  private val fileRequests = AtomicInteger(0)

  /** When non-null, the file response for this folder blocks on it —
   *  holds that transfer mid-download so the test can interleave a
   *  second start command. */
  @Volatile
  private var holdFolder: String? = null
  private val holdLatch = java.util.concurrent.CountDownLatch(1)

  private fun respond(request: Request): Response {
    val path = request.url.encodedPath
    val body: okhttp3.ResponseBody = when {
      path.startsWith("/audiobooks/files/") ->
        """{"files":[{"name":"01.mp3","size":${fileBytes.size}}]}"""
          .toResponseBody("application/json".toMediaType())
      path.startsWith("/audiobooks/file/") -> {
        fileRequests.incrementAndGet()
        val folder = java.net.URLDecoder.decode(path.split("/")[3], "UTF-8")
        if (folder == holdFolder) {
          HoldBody(fileBytes, holdLatch)
        } else {
          fileBytes.toResponseBody("application/octet-stream".toMediaType())
        }
      }
      else -> "{}".toResponseBody("application/json".toMediaType())
    }
    return Response.Builder()
      .request(request)
      .protocol(Protocol.HTTP_1_1)
      .code(200)
      .message("test")
      .body(body)
      .build()
  }

  /** Serves the first half, waits on [latch], then the rest. */
  private class HoldBody(
    private val bytes: ByteArray,
    private val latch: java.util.concurrent.CountDownLatch,
  ) : okhttp3.ResponseBody() {
    override fun contentType(): okhttp3.MediaType = "audio/mpeg".toMediaType()
    override fun contentLength(): Long = bytes.size.toLong()
    override fun source(): okio.BufferedSource {
      val stalled = object : okio.Source {
        var sent = 0
        override fun read(sink: okio.Buffer, byteCount: Long): Long {
          if (sent == 0) {
            val half = bytes.size / 2
            sink.write(bytes, 0, half)
            sent = half
            return half.toLong()
          }
          latch.await()
          if (sent < bytes.size) {
            val rest = bytes.size - sent
            sink.write(bytes, sent, rest)
            sent = bytes.size
            return rest.toLong()
          }
          return -1L
        }
        override fun timeout(): okio.Timeout = okio.Timeout.NONE
        override fun close() {}
      }
      return stalled.buffer()
    }
  }

  private fun controller(internal: File): DownloadServiceController {
    val client = OkHttpClient.Builder()
      .addInterceptor(Interceptor { chain -> respond(chain.request()) })
      .build()
    val settings = FakeSettings()
    val api = OnDeckApi(client, SyncConfig(settings))
    val storage = BookStorage(BookStorageRoots(internal, null), settings)
    val downloader = BookDownloader(RuntimeEnvironment.getApplication(), api, storage)
    return DownloadServiceController(downloader)
  }

  private fun command(folderName: String): Intent =
    Intent(DownloadIntents.ACTION_START_DOWNLOAD)
      .setPackage("com.connor.audiobook_player")
      .putExtra(DownloadIntents.EXTRA_FOLDER_NAME, folderName)
      .putExtra(DownloadIntents.EXTRA_TITLE, folderName)

  private fun awaitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < deadline) {
      Thread.sleep(10)
    }
    assertTrue(condition(), "condition not met within $timeoutMs ms")
  }

  @Test
  fun `the service drives the download to completion and stops when idle`() {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val controller = controller(internal)
    val stopRequests = AtomicInteger(0)

    controller.onStartCommand(command("Test Book"), startId = 1) { stopRequests.incrementAndGet() }

    awaitUntil { stopRequests.get() >= 1 }
    assertEquals(1, stopRequests.get(), "the service stops once the queue drains")
    assertTrue(controller.downloads.value["Test Book"]?.status == DownloadStatus.Done)
    assertTrue(File(internal, "Test Book/01.mp3").isFile)
    controller.destroy()
  }

  @Test
  fun `the service stays up while a second download runs`() {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val controller = controller(internal)
    val stopRequests = AtomicInteger(0)

    // Hold the first download mid-transfer.
    holdFolder = "First Book"
    controller.onStartCommand(command("First Book"), startId = 1) { stopRequests.incrementAndGet() }
    awaitUntil { fileRequests.get() >= 1 }

    // The second command must keep the service alive past the first.
    holdFolder = null
    controller.onStartCommand(command("Second Book"), startId = 2) { stopRequests.incrementAndGet() }
    assertEquals(0, stopRequests.get(), "no stop while a download runs")

    holdLatch.countDown()
    awaitUntil {
      controller.downloads.value.values.all { it.status == DownloadStatus.Done }
    }
    awaitUntil { stopRequests.get() >= 1 }
    assertTrue(File(internal, "First Book/01.mp3").isFile)
    assertTrue(File(internal, "Second Book/01.mp3").isFile)
    controller.destroy()
  }

  @Test
  fun `a command without a book stops the idle service`() {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val controller = controller(internal)
    val stopRequests = AtomicInteger(0)

    controller.onStartCommand(Intent(DownloadIntents.ACTION_CANCEL_DOWNLOAD), 1) {
      stopRequests.incrementAndGet()
    }
    assertEquals(1, stopRequests.get())
    controller.destroy()
  }
}
