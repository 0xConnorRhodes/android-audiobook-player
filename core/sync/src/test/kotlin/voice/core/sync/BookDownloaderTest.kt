package voice.core.sync

import android.content.Context
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.buffer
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

  /** How many times the fake served the file endpoint. */
  private var fileAttempts = 0

  /** When set, the (non-range) file response ends after this many bytes,
   *  simulating a server that hangs up mid-file. */
  private var truncateFileBodyAt: Int = 0

  /** When set, the file endpoint answers with this HTTP code. */
  private var fileHttpError: Int = 0

  /** When set, the (non-range) file response blocks mid-body on [latch]
   *  so the test can cancel a running transfer. */
  private var blockFileBody: Boolean = false
  private val latch = CountDownLatch(1)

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
        fileAttempts++
        if (failOnFile) throw IOException("network lost")
        if (fileHttpError > 0) {
          return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(fileHttpError)
            .message("test")
            .body("{\"error\":\"nope\"}".toResponseBody("application/json".toMediaType()))
            .build()
        }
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
        val responseBody: okhttp3.ResponseBody =
          when {
            blockFileBody -> BlockingBody(fileBytes, latch)
            truncateFileBodyAt > 0 -> fileBytes.sliceArray(0 until truncateFileBodyAt)
              .toResponseBody("audio/mpeg".toMediaType())
            else -> fileBytes.toResponseBody("audio/mpeg".toMediaType())
          }
        return Response.Builder()
          .request(request)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("test")
          .body(responseBody)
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

  /** Serves the first half, waits on [latch], then the rest — holds
   *  the transfer mid-file so the test can cancel it. */
  private class BlockingBody(
    private val bytes: ByteArray,
    private val latch: CountDownLatch,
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
  fun `a complete book outside the download roots is not reported downloaded`() = runTest {
    // The pre-flow library folders: a book the phone already had before
    // the download flow existed lives in a folder picked by hand, which
    // is outside both download roots. The storage probe only sees the
    // download roots, so the downloaded row state cannot ride on it
    // alone — the view model matches against the local library too.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val elsewhere = java.nio.file.Files.createTempDirectory("old-library").toFile()
    File(elsewhere, "Test Book").apply { mkdirs() }.resolve("01.mp3").writeBytes(fileBytes)
    assertFalse(dl.isDownloaded("Test Book"))
    dl.downloadNow(book())
    assertTrue(dl.isDownloaded("Test Book"))
  }

  @Test
  fun `download hands the transfer to the foreground service`() = runTest {
    // The transfer must live in the foreground service, not in a
    // view-model or composition scope: leaving the app must not fail a
    // running download. download() only records the state and starts
    // the service; nothing runs in-process here.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val context = RuntimeEnvironment.getApplication()
    dl.download(book())
    val started = shadowOf(context as android.app.Application).nextStartedService
    assertEquals(DownloadIntents.ACTION_START_DOWNLOAD, started.action)
    assertEquals(context.packageName, started.getPackage())
    assertEquals("Test Book", started.getStringExtra(DownloadIntents.EXTRA_FOLDER_NAME))
    assertEquals("Test Book", started.getStringExtra(DownloadIntents.EXTRA_TITLE))
    assertTrue(dl.downloads.value["Test Book"]?.status == DownloadStatus.Downloading)
    assertFalse(File(internal, "Test Book").exists(), "no transfer runs outside the service")
  }

  @Test
  @Config(sdk = [24])
  fun `download starts the service on API 24`() = runTest {
    // Regression: download() used to call Context.startForegroundService,
    // which does not exist below API 26, so a tap-to-download crashed on
    // API 24. The start must fall back to a plain service start carrying
    // the same intent; the service still calls startForeground itself
    // once it runs.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val context = RuntimeEnvironment.getApplication()
    dl.download(book())
    val started = shadowOf(context as android.app.Application).nextStartedService
    assertEquals(DownloadIntents.ACTION_START_DOWNLOAD, started.action)
    assertEquals(context.packageName, started.getPackage())
    assertEquals("Test Book", started.getStringExtra(DownloadIntents.EXTRA_FOLDER_NAME))
    assertTrue(dl.downloads.value["Test Book"]?.status == DownloadStatus.Downloading)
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
  fun `a finished transfer announces itself once on completions`() = runTest {
    // The scan that lists the book locally hangs off completions, one
    // event per finished transfer. The downloads STATE keeps the Done
    // entry around after the transfer ends, so an edge observer would
    // see the first completion forever and miss every later one — the
    // v98 defect that left a finished download off the local list.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val completions = mutableListOf<String>()
    val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
      dl.completions.collect { completions.add(it) }
    }
    dl.transfer(book()).join()
    dl.transfer(book()).join()
    collectJob.cancel()
    assertEquals(listOf("Test Book", "Test Book"), completions)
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

  @Test
  fun `cancel stops the transfer, discards the partial copy and clears the state`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val cancellations = mutableListOf<String>()
    val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
      dl.cancellations.collect { cancellations.add(it) }
    }
    blockFileBody = true
    val job = dl.transfer(book())
    // Wait until the transfer is mid-file: the partial file has bytes.
    awaitUntil { (File(internal, "Test Book/01.mp3.part").length()) > 0 }
    dl.cancel("Test Book")
    // Let the blocked response body finish so the read loop resumes and
    // observes the cancellation on its next chunk.
    latch.countDown()
    job.join()
    collectJob.cancel()
    assertFalse(File(internal, "Test Book").exists(), "the partial download is discarded")
    assertFalse(dl.isDownloaded("Test Book"))
    assertTrue(dl.downloads.value.isEmpty(), "the download state is cleared")
    assertEquals(listOf("Test Book"), cancellations)
  }

  @Test
  fun `a transient failure resumes automatically and completes without a manual retry`() = runTest {
    // The phone defect: a network gap killed the transfer and the
    // download sat on Failed until Retry was tapped. Here the server
    // hangs up mid-file; the very next attempt must resume from the
    // partial file on its own and finish the book.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    truncateFileBodyAt = 4
    dl.downloadNow(book())
    assertEquals(2, fileAttempts, "one truncation, one resuming attempt")
    assertEquals("bytes=4-", ranges.last())
    assertEquals(fileBytes.toList(), File(internal, "Test Book/01.mp3").readBytes().toList())
    assertFalse(File(internal, "Test Book/01.mp3.part").exists())
  }

  @Test
  fun `an http client error fails the download without retrying`() = runTest {
    // A bad key or a missing file answers the same way every time; the
    // transfer must surface it instead of burning the backoff schedule.
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    fileHttpError = 404
    assertFailsWith<OnDeckApiException> { dl.downloadNow(book()) }
    assertEquals(1, fileAttempts)
  }

  @Test
  fun `the progress notification carries the book title`() = runTest {
    val internal = java.nio.file.Files.createTempDirectory("internal").toFile()
    val dl = downloader(sdToggle = false, internal = internal, sd = null)
    val context = RuntimeEnvironment.getApplication()
    blockFileBody = true
    val job = dl.transfer(book())
    awaitUntil { (File(internal, "Test Book/01.mp3.part").length()) > 0 }
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
    // 4711: BookDownloader.NOTIFICATION_ID, the progress notification.
    val progress = shadowOf(manager).getNotification(4711)
    assertEquals("Test Book", shadowOf(progress).contentTitle.toString())
    assertTrue(shadowOf(progress).isOngoing())
    // Cancel path cleanup, so no partial copy or blocked job leaks.
    dl.cancel("Test Book")
    latch.countDown()
    job.join()
  }

  private fun awaitUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + timeoutMs
    while (!condition() && System.currentTimeMillis() < deadline) {
      Thread.sleep(10)
    }
    assertTrue(condition(), "condition not met within $timeoutMs ms")
  }
}
