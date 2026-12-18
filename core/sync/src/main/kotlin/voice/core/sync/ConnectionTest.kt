package voice.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request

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
    }
  }
}
