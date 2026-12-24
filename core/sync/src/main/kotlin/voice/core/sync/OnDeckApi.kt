package voice.core.sync

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import voice.core.data.BookId
import voice.core.logging.api.Logger
import java.util.concurrent.TimeUnit

@Serializable
public data class OnDeckSeries(
  val name: String? = null,
  val place: Double? = null,
)

@Serializable
public data class OnDeckBook(
  @SerialName("folder_name") val folderName: String,
  @SerialName("phone_name") val phoneName: String,
  val title: String,
  val author: String,
  val series: OnDeckSeries? = null,
  val genre: String? = null,
  val location: String,
  val next: Boolean = false,
  @SerialName("has_cover") val hasCover: Boolean = false,
  @SerialName("cover_url") val coverUrl: String? = null,
)

@Serializable
private data class OnDeckListResponse(
  val books: List<OnDeckBook> = emptyList(),
)

@Serializable
private data class NextBody(
  @SerialName("folder_name") val folderName: String,
  val next: Boolean,
)

@Serializable
public data class OnDeckFile(
  val name: String,
  val size: Long = 0,
)

@Serializable
private data class OnDeckFilesResponse(
  val files: List<OnDeckFile> = emptyList(),
)

public class OnDeckApiException(
  public val code: Int,
  override val message: String,
) : RuntimeException(message)

/**
 * The on-deck API server URL or API key is missing from Settings.
 * Callers that move or delete local files after a server call must treat
 * this (and every other failure) as "the server did not confirm", and
 * leave local files untouched.
 */
public class OnDeckApiNotConfiguredException(
  override val message: String,
) : RuntimeException(message)

@SingleIn(AppScope::class)
@Inject
public class OnDeckApi(
  private val client: OkHttpClient,
  private val config: SyncConfig,
) {
  private val json = Json { ignoreUnknownKeys = true }
  private val jsonMedia = "application/json; charset=utf-8".toMediaType()

  /**
   * The client the download calls run on. The shared client bounds every
   * call with a 15 second callTimeout sized for API calls and Couch
   * pushes, and a callTimeout bounds the whole call including the
   * streamed body, so every book longer than 15 seconds of transfer
   * died mid-flight and only went on after a manual Retry. The download
   * client drops the whole-call deadline and keeps a per-read timeout
   * instead: it fires only when no bytes arrive for its full duration,
   * so a slow transfer survives and a stalled one is still caught.
   * newBuilder() shares the shared client's pool and dispatcher.
   */
  internal val downloadClient: OkHttpClient = client.newBuilder()
    .callTimeout(0, TimeUnit.MILLISECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

  public val apiKey: String get() = config.apiKey

  public fun absoluteCoverUrl(coverUrl: String?): String? {
    if (coverUrl.isNullOrBlank()) return null
    return config.apiBaseUrl.trimEnd('/') + coverUrl
  }

  /**
   * Null when the API is configured; otherwise a user-facing error naming
   * exactly which setting is missing. UI can show this before attempting
   * a server move, so the failure is visible before anything is touched.
   */
  public fun notConfiguredError(): String? {
    val missing = mutableListOf<String>()
    if (config.apiBaseUrl.isBlank()) missing += "API server URL"
    if (config.apiKey.isBlank()) missing += "API key"
    if (missing.isEmpty()) return null
    return "On-deck API is not configured: missing ${missing.joinToString(" and ")}. " +
      "Enter it in Settings > Sync & services. Nothing was moved or deleted."
  }

  // Fail closed: never report success for a server move that never
  // happened. A silent no-op here once let the return-to-on-deck caller
  // delete the local book folder believing the server had taken it.
  private fun requireConfigured() {
    notConfiguredError()?.let { throw OnDeckApiNotConfiguredException(it) }
  }

  public suspend fun listOnDeck(): List<OnDeckBook> {
    requireConfigured()
    val body = get("/audiobooks?location=server")
    return json.decodeFromString<OnDeckListResponse>(body).books
  }

  /**
   * The files that make up a book on the server. The book stays in
   * on-deck permanently; downloading copies its files to this device
   * and never moves, renames, or deletes the server copy.
   */
  public suspend fun listFiles(folderName: String): List<OnDeckFile> {
    requireConfigured()
    val body = getPath(listOf("audiobooks", "files", folderName))
    return json.decodeFromString<OnDeckFilesResponse>(body).files
  }

  /**
   * Streams one book file into [sink] on [downloadClient]. When
   * [resumeFrom] is positive a Range header asks the server for the
   * remaining bytes; the result says whether the server honored it (206)
   * or sent the whole file (200), so the caller can append or restart
   * accordingly. Returns the number of bytes written.
   */
  public suspend fun downloadFile(
    folderName: String,
    fileName: String,
    resumeFrom: Long,
    onResponse: (resumed: Boolean) -> Unit = {},
    sink: (ByteArray, Int) -> Unit,
  ): DownloadResult = withContext(Dispatchers.IO) {
    requireConfigured()
    val url = config.apiBaseUrl.trimEnd('/').toHttpUrl().newBuilder()
      .addPathSegment("audiobooks")
      .addPathSegment("file")
      .addPathSegment(folderName)
      .addPathSegment(fileName)
      .build()
    val builder = Request.Builder()
      .url(url)
      .header("x-api-key", config.apiKey)
      .get()
    if (resumeFrom > 0) {
      builder.header("Range", "bytes=$resumeFrom-")
    }
    downloadClient.newCall(builder.build()).execute().use { resp ->
      if (!resp.isSuccessful) {
        val body = resp.body.string()
        Logger.e("OnDeckApi download $folderName/$fileName failed: ${resp.code} $body")
        throw OnDeckApiException(resp.code, body.ifBlank { "HTTP ${resp.code}" })
      }
      val resumed = resp.code == 206
      onResponse(resumed)
      var written = 0L
      val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
      resp.body.byteStream().use { input ->
        while (true) {
          val read = input.read(buffer)
          if (read < 0) break
          sink(buffer, read)
          written += read
        }
      }
      DownloadResult(bytesWritten = written, resumed = resumed)
    }
  }

  public data class DownloadResult(
    val bytesWritten: Long,
    val resumed: Boolean,
  )

  public suspend fun setNext(
    folderName: String,
    next: Boolean,
  ) {
    requireConfigured()
    val payload = json.encodeToString(
      NextBody.serializer(),
      NextBody(folderName = folderName, next = next),
    )
    post("/audiobooks/next", payload)
  }

  private suspend fun getPath(segments: List<String>): String {
    val url = config.apiBaseUrl.trimEnd('/').toHttpUrl().newBuilder()
      .apply { segments.forEach { addPathSegment(it) } }
      .build()
    return execute(
      Request.Builder()
        .url(url)
        .header("x-api-key", config.apiKey)
        .get()
        .build(),
    )
  }

  private suspend fun get(path: String): String = execute(
    Request.Builder()
      .url(config.apiBaseUrl.trimEnd('/') + path)
      .header("x-api-key", config.apiKey)
      .get()
      .build(),
  )

  @IgnorableReturnValue
  private suspend fun post(
    path: String,
    payload: String,
  ): String = execute(
    Request.Builder()
      .url(config.apiBaseUrl.trimEnd('/') + path)
      .header("x-api-key", config.apiKey)
      .post(payload.toRequestBody(jsonMedia))
      .build(),
  )

  private suspend fun execute(request: Request): String = withContext(Dispatchers.IO) {
    client.newCall(request).execute().use { resp ->
      val body = resp.body.string()
      if (!resp.isSuccessful) {
        Logger.e("OnDeckApi ${request.method} ${request.url} failed: ${resp.code} $body")
        throw OnDeckApiException(resp.code, body.ifBlank { "HTTP ${resp.code}" })
      }
      body
    }
  }

  public companion object {
    public fun phoneFolderName(bookId: BookId): String? {
      val last = bookId.toUri().lastPathSegment ?: return null
      return Uri.decode(last)
        .removePrefix("primary:")
        .substringAfterLast('/')
        .trim()
        .ifEmpty { null }
    }
  }
}
