package voice.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Best-effort telemetry into a dedicated CouchDB database
 * (`telemetry-local`), separate from the data DB
 * (`audiobook-player-sync`). Fire-and-forget on a private IO scope with a
 * short-timeout client, so it can never hang playback or sync.
 *
 * Added to diagnose periodic audio rebuffer pauses. Playback-state events are
 * emitted by `voice.core.playback.playstate.PlaybackTelemetry`; the hot 400ms
 * position-sync loop does NOT emit one document per push — instead
 * [recordSyncPush] folds each push into in-memory counters and a single
 * `sync_push_rollup` document is emitted every [ROLLUP_INTERVAL_MS] while
 * playback is active (see [setActive]).
 */
@SingleIn(AppScope::class)
@Inject
public class Telemetry(
  config: SyncConfig,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val rng = SecureRandom()

  private val endpoint: String = "${config.couchUrl.trimEnd('/')}/$DB_NAME"
  private val auth: String = config.couchAuth
  private val device: String = config.device
  private val session: String = newId()

  /** Separate client with short timeouts so telemetry never hangs anything. */
  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .writeTimeout(6, TimeUnit.SECONDS)
      .build()
  }

  // Aggregated sync-push metrics, flushed + reset on a timer.
  private val metricsLock = Any()
  private var pushCount = 0L
  private var pushOk = 0L
  private var pushFail = 0L
  private var pushDurationSumMs = 0L
  private var pushDurationMinMs = Long.MAX_VALUE
  private var pushDurationMaxMs = 0L

  private var rollupJob: Job? = null

  /** Create the DB if missing (idempotent; 412 if it already exists). */
  public fun ensureDb() {
    scope.launch {
      // Best-effort, fire-and-forget: swallow network errors so telemetry never hangs playback.
      try {
        val req = Request.Builder().url(endpoint)
          .header("Authorization", auth)
          .put(EMPTY_BODY.toRequestBody(JSON))
          .build()
        client.newCall(req).execute().close()
      } catch (e: Exception) {
      }
    }
  }

  /** Fire-and-forget event. One JSON document per call. */
  public fun event(type: String, payload: Map<String, Any?> = emptyMap()) {
    scope.launch { post(endpoint, baseDoc(type, payload)) }
  }

  /**
   * Fold a single [CouchSync.pushProgress] result into the rolling counters.
   * Cheap (one synchronized block); does no network. Flushed as a rollup by
   * [setActive]'s timer.
   */
  public fun recordSyncPush(durationMs: Long, success: Boolean) {
    synchronized(metricsLock) {
      pushCount++
      if (success) pushOk++ else pushFail++
      pushDurationSumMs += durationMs
      if (durationMs < pushDurationMinMs) pushDurationMinMs = durationMs
      if (durationMs > pushDurationMaxMs) pushDurationMaxMs = durationMs
    }
  }

  /**
   * Start (active = true) or stop (active = false) the periodic sync rollup.
   * Tie this to play/pause so rollups only accrue while the user is listening.
   * A final rollup is flushed on stop.
   */
  public fun setActive(active: Boolean) {
    if (active) {
      if (rollupJob?.isActive == true) return
      rollupJob = scope.launch {
        while (true) {
          delay(ROLLUP_INTERVAL_MS)
          emitRollup()
        }
      }
    } else {
      rollupJob?.cancel()
      rollupJob = null
      scope.launch { emitRollup() }
    }
  }

  private fun emitRollup() {
    val count: Long
    val ok: Long
    val fail: Long
    val sumMs: Long
    var minMs: Long
    var maxMs: Long
    synchronized(metricsLock) {
      count = pushCount
      ok = pushOk
      fail = pushFail
      sumMs = pushDurationSumMs
      minMs = pushDurationMinMs
      maxMs = pushDurationMaxMs
      pushCount = 0L
      pushOk = 0L
      pushFail = 0L
      pushDurationSumMs = 0L
      pushDurationMinMs = Long.MAX_VALUE
      pushDurationMaxMs = 0L
    }
    if (count == 0L) return
    if (minMs == Long.MAX_VALUE) minMs = 0L
    val avgMs = if (count > 0) sumMs / count else 0L
    event(
      "sync_push_rollup",
      mapOf(
        "count" to count,
        "ok" to ok,
        "fail" to fail,
        "avgMs" to avgMs,
        "minMs" to minMs,
        "maxMs" to maxMs,
        "windowMs" to ROLLUP_INTERVAL_MS,
      ),
    )
  }

  private fun baseDoc(type: String, payload: Map<String, Any?>): JSONObject {
    val doc = JSONObject()
    doc.put("type", type)
    doc.put("device", device)
    doc.put("session", session)
    doc.put("ts", Instant.now().toString())
    if (payload.isNotEmpty()) doc.put("payload", toJson(payload))
    return doc
  }

  private fun toJson(map: Map<String, Any?>): JSONObject {
    val o = JSONObject()
    for ((k, v) in map) {
      when (v) {
        null -> {}
        is Map<*, *> -> @Suppress("UNCHECKED_CAST") o.put(k, toJson(v as Map<String, Any?>))
        is List<*> -> o.put(k, JSONArray(v))
        is Number, is Boolean, is String -> o.put(k, v)
        else -> o.put(k, v.toString())
      }
    }
    return o
  }

  private fun post(url: String, doc: JSONObject) {
    // Best-effort, fire-and-forget: swallow network errors so telemetry never hangs playback.
    try {
      val req = Request.Builder().url(url)
        .header("Authorization", auth)
        .header("Content-Type", "application/json; charset=utf-8")
        .post(doc.toString().toRequestBody(JSON))
        .build()
      client.newCall(req).execute().close()
    } catch (e: Exception) {
    }
  }

  private fun newId(): String {
    val bytes = ByteArray(8)
    rng.nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
  }

  private companion object {
    const val DB_NAME = "telemetry-local"
    const val ROLLUP_INTERVAL_MS = 60_000L
    const val EMPTY_BODY = ""
    val JSON = "application/json; charset=utf-8".toMediaType()
  }
}
