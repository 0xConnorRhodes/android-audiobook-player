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
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import voice.core.data.BookId
import voice.core.logging.api.Logger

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
private data class PhoneSyncBody(
  @SerialName("folder_name") val folderName: String,
  val onPhone: Boolean,
)

public class OnDeckApiException(
  public val code: Int,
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

  public val apiKey: String get() = config.apiKey

  public fun absoluteCoverUrl(coverUrl: String?): String? {
    if (coverUrl.isNullOrBlank()) return null
    return config.apiBaseUrl.trimEnd('/') + coverUrl
  }

  public suspend fun listOnDeck(): List<OnDeckBook> {
    if (!config.apiConfigured()) return emptyList()
    val body = get("/audiobooks?location=server")
    return json.decodeFromString<OnDeckListResponse>(body).books
  }

  public suspend fun setOnPhone(
    folderName: String,
    onPhone: Boolean,
  ) {
    if (!config.apiConfigured()) return
    val payload = json.encodeToString(
      PhoneSyncBody.serializer(),
      PhoneSyncBody(folderName = folderName, onPhone = onPhone),
    )
    post("/audiobooks/phone_sync", payload)
  }

  public suspend fun setNext(
    folderName: String,
    next: Boolean,
  ) {
    if (!config.apiConfigured()) return
    val payload = json.encodeToString(
      NextBody.serializer(),
      NextBody(folderName = folderName, next = next),
    )
    post("/audiobooks/next", payload)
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
