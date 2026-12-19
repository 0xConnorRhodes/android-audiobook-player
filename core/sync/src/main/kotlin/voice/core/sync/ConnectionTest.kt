package voice.core.sync

<<<<<<< HEAD
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
=======
>>>>>>> 31972bc (wip: settings import for the sync and on-deck server settings)
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
<<<<<<< HEAD

/** Result of a settings connection test: the raw outcome, shown as-is
 *  in Settings. Failure carries the HTTP status line plus response
 *  body, or the exception text verbatim. Nothing is sanitized. */
public sealed interface ConnectionTestResult {
  public data class Success(public val code: Int) : ConnectionTestResult
  public data class Failure(public val message: String) : ConnectionTestResult
}

/**
 * One-shot connectivity probes for Settings > Sync & services. Each
 * takes the values as entered, so a paste can be verified against
 * exactly what the rows show. Both probes are harmless authenticated
 * reads: the sync probe GETs the CouchDB database itself, the on-deck
 * probe GETs the catalog list. Neither writes anything. Unlike the
 * sync calls, failures are not swallowed: the raw HTTP status and
 * body, or the exception text, comes back so the user can see
 * exactly what went wrong.
 */
public interface ConnectionTester {
  public suspend fun testSync(
    couchUrl: String,
    couchDbName: String,
    couchUser: String,
    couchPassword: String,
  ): ConnectionTestResult

  public suspend fun testOnDeck(
    apiBaseUrl: String,
    apiKey: String,
  ): ConnectionTestResult
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class HttpConnectionTester(
  private val client: OkHttpClient,
) : ConnectionTester {

  override suspend fun testSync(
    couchUrl: String,
    couchDbName: String,
    couchUser: String,
    couchPassword: String,
  ): ConnectionTestResult {
    val url = couchUrl.trim().trimEnd('/') + "/" + couchDbName.trim()
    return execute {
      Request.Builder()
        .url(url)
        .header("Authorization", Credentials.basic(couchUser.trim(), couchPassword))
        .get()
        .build()
    }
  }

  override suspend fun testOnDeck(
    apiBaseUrl: String,
    apiKey: String,
  ): ConnectionTestResult {
    val url = apiBaseUrl.trim().trimEnd('/') + "/audiobooks?location=server"
    return execute {
      Request.Builder()
        .url(url)
        .header("x-api-key", apiKey)
        .get()
        .build()
    }
  }

  private suspend fun execute(buildRequest: () -> Request): ConnectionTestResult = withContext(Dispatchers.IO) {
    try {
      client.newCall(buildRequest()).execute().use { resp ->
        if (resp.isSuccessful) {
          ConnectionTestResult.Success(resp.code)
        } else {
          val body = resp.body.string().trim()
          val status = "HTTP ${resp.code} ${resp.message}".trim()
          ConnectionTestResult.Failure(if (body.isEmpty()) status else "$status: $body")
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      ConnectionTestResult.Failure(e.toString())
=======
import java.util.concurrent.TimeUnit

/**
 * Settings "Test connection" probes: read-only authenticated requests
 * against the values as saved or typed, and a plain-text result for
 * the UI — the raw HTTP status and body, or the raw exception.
 */
public object ConnectionTest {

  private val httpClient = OkHttpClient.Builder()
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .build()

  /** GET the sync database info document with HTTP Basic auth — the
   *  same request shape the sync client uses. */
  public suspend fun couch(
    url: String,
    db: String,
    user: String,
    password: String,
  ): String {
    val missing = listOf(
      "server URL" to url,
      "database name" to db,
      "username" to user,
      "password" to password,
    ).filter { it.second.isBlank() }.map { it.first }
    if (missing.isNotEmpty()) {
      return "Failed: ${missing.joinToString(", ")} is blank. No request was sent."
    }
    return withContext(Dispatchers.IO) {
      try {
        val req = Request.Builder()
          .url("${url.trim().trimEnd('/')}/${db.trim()}")
          .header("Authorization", Credentials.basic(user.trim(), password))
          .header("Accept", "application/json")
          .get()
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty().take(300)
          val verdict = if (resp.isSuccessful) "OK" else "Failed"
          "$verdict: HTTP ${resp.code} ${resp.message}\n$body".trimEnd()
        }
      } catch (e: Exception) {
        "Failed: ${e.javaClass.name}: ${e.message}"
      }
    }
  }

  /** GET the on-deck catalog with the API key header — the same read
   *  the on-deck client makes. */
  public suspend fun onDeck(apiBaseUrl: String, apiKey: String): String {
    val missing = listOf(
      "on-deck API URL" to apiBaseUrl,
      "on-deck API key" to apiKey,
    ).filter { it.second.isBlank() }.map { it.first }
    if (missing.isNotEmpty()) {
      return "Failed: ${missing.joinToString(", ")} is blank. No request was sent."
    }
    return withContext(Dispatchers.IO) {
      try {
        val req = Request.Builder()
          .url("${apiBaseUrl.trim().trimEnd('/')}/audiobooks?location=server")
          .header("x-api-key", apiKey)
          .header("Accept", "application/json")
          .get()
          .build()
        httpClient.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty().take(300)
          val verdict = if (resp.isSuccessful) "OK" else "Failed"
          "$verdict: HTTP ${resp.code} ${resp.message}\n$body".trimEnd()
        }
      } catch (e: Exception) {
        "Failed: ${e.javaClass.name}: ${e.message}"
      }
>>>>>>> 31972bc (wip: settings import for the sync and on-deck server settings)
    }
  }
}
