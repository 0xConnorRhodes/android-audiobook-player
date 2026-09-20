package voice.core.sync

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.Dispatcher
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.time.Instant
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Best-effort telemetry into `telemetry-local`.
 *
 * [event] only enqueues on the caller. JSON + CouchDB `_bulk_docs` run on a
 * dedicated thread so playback / the 400ms-class position loop never share
 * Dispatchers.IO with a telemetry POST. Playback-state events still all land;
 * the hot [recordSyncPush] path stays in-memory and emits [sync_push_rollup].
 * [installAnrWatcher] adds main-thread stall (`anr`) detection on top.
 */
@SingleIn(AppScope::class)
@Inject
public class Telemetry(
  config: SyncConfig,
) {

  private val scope = CoroutineScope(SupervisorJob() + telemetryDispatcher)
  private val rng = SecureRandom()
  private val queue = ConcurrentLinkedQueue<PendingEvent>()
  private val wake = Channel<Unit>(Channel.CONFLATED)
  private val workerStarted = AtomicBoolean(false)
  private val anrWatcherStarted = AtomicBoolean(false)

  private val endpoint: String = "${config.couchUrl.trimEnd('/')}/$DB_NAME"
  private val auth: String = config.couchAuth
  private val device: String = config.device
  private val session: String = newId()
  private var filesDir: File? = null

  private val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .connectTimeout(4, TimeUnit.SECONDS)
      .readTimeout(6, TimeUnit.SECONDS)
      .writeTimeout(6, TimeUnit.SECONDS)
      .dispatcher(
        Dispatcher().apply {
          maxRequests = 2
          maxRequestsPerHost = 2
        },
      )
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

  init {
    startWorker()
  }

  /** Persist crash reports under [dir] and install the uncaught handler. */
  public fun attachCrashStore(dir: File) {
    filesDir = dir
  }

  public fun installCrashHandler() {
    val previous = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
      try {
        reportCrash(thread, throwable)
      } catch (_: Exception) {
      }
      previous?.uncaughtException(thread, throwable)
    }
  }

  /**
   * Watchdog for main-thread stalls ("app isn't responding" / ANR). A daemon
   * thread posts a latch to the main looper every [ANR_POLL_INTERVAL_MS]. If
   * the post isn't processed in time AND the main thread is not parked in
   * `MessageQueue.next` (idle, or process-frozen while cached — neither is a
   * stall), the stall is recorded together with the main thread's stack. A
   * snapshot is persisted + sent as soon as the stall exceeds
   * [ANR_REPORT_THRESHOLD_MS] (so a stall ended by process death still leaves
   * a trace); when the main thread recovers, a final `anr` event is emitted
   * with the blocked duration and the sampled stack, so repeated ANR dialogs
   * can be diagnosed from telemetry.
   */
  public fun installAnrWatcher() {
    if (!anrWatcherStarted.compareAndSet(false, true)) return
    val mainHandler = Handler(Looper.getMainLooper())
    Thread({
      var stuckSinceMs = 0L
      var stuckStack: String? = null
      var snapshotSent = false
      while (true) {
        val latch = CountDownLatch(1)
        mainHandler.post { latch.countDown() }
        val responsive = latch.await(ANR_POLL_INTERVAL_MS, TimeUnit.MILLISECONDS)
        // Monotonic: a wall-clock jump mid-stall would corrupt blockedMs.
        val now = SystemClock.elapsedRealtime()
        if (responsive) {
          val blockedMs = now - stuckSinceMs
          if (stuckSinceMs != 0L && blockedMs >= ANR_REPORT_THRESHOLD_MS) {
            event(
              "anr",
              mapOf(
                "phase" to "recovered",
                "blockedMs" to blockedMs,
                "stack" to stuckStack,
                "threads" to threadSnapshot(),
              ),
            )
            clearPendingAnr()
          }
          stuckSinceMs = 0L
          stuckStack = null
          snapshotSent = false
        } else {
          if (stuckSinceMs == 0L) {
            val main = mainStackEntry()
            // Idle only when the TOP frame is MessageQueue.next (epoll wait);
            // the class also appears mid-stack on real stalls via
            // enqueueMessage, which must not be mistaken for idle.
            val parkedIdle = main != null &&
              main.value.firstOrNull()?.className == "android.os.MessageQueue"
            if (!parkedIdle) {
              stuckSinceMs = now
              stuckStack = main?.value?.joinToString("\n") { "  at $it" } ?: "main thread not found"
            }
          } else if (!snapshotSent && now - stuckSinceMs >= ANR_REPORT_THRESHOLD_MS) {
            // Persist + send while still stuck: if the user closes the app
            // from the ANR dialog the process dies before the recovery event
            // can fire, and the stall would leave no trace at all.
            snapshotSent = true
            val blockedSoFarMs = now - stuckSinceMs
            persistAnr(blockedSoFarMs, stuckStack)
            event(
              "anr",
              mapOf(
                "phase" to "snapshot",
                "blockedMs" to blockedSoFarMs,
                "stack" to stuckStack,
                "threads" to threadSnapshot(),
              ),
            )
          }
        }
      }
    }, "anr-watcher").apply {
      isDaemon = true
      priority = Thread.NORM_PRIORITY - 1
      start()
    }
  }

  private fun mainStackEntry(): Map.Entry<Thread, Array<StackTraceElement>>? =
    Thread.getAllStackTraces().entries.firstOrNull { it.key.name == "main" }

  /** Write the stall snapshot to disk and try to send it immediately. */
  private fun persistAnr(blockedMs: Long, stack: String?) {
    val payload = JSONObject().apply {
      put("phase", "snapshot")
      put("blockedMs", blockedMs)
      put("stack", stack ?: "")
      put("threads", threadSnapshot())
    }
    val doc = baseDoc("anr", Instant.now().toString(), payload).apply {
      put("_id", "anr-${System.currentTimeMillis()}-${newId()}")
    }
    try {
      val f = File(filesDir, ANR_FILE)
      f.parentFile?.mkdirs()
      f.writeText(doc.toString())
    } catch (_: Exception) {
    }
    putDoc("$endpoint/${enc(doc.optString("_id"))}", doc)
  }

  private fun clearPendingAnr() {
    try {
      File(filesDir, ANR_FILE).delete()
    } catch (_: Exception) {
    }
  }

  /** One `name: state` line per thread; BLOCKED threads also get a short stack. */
  private fun threadSnapshot(): String =
    Thread.getAllStackTraces().entries
      .joinToString("\n") { (thread, frames) ->
        buildString {
          append(thread.name)
          append(": ")
          append(thread.state)
          if (thread.state == Thread.State.BLOCKED) {
            frames.take(5).forEach {
              append("\n  at ")
              append(it)
            }
          }
        }
      }

  /** Create the DB if missing (idempotent; 412 if it already exists). */
  public fun ensureDb() {
    scope.launch {
      ensureDbBlocking()
    }
  }

  /** Fire-and-forget event. Safe to call from the main / player thread. */
  public fun event(type: String, payload: Map<String, Any?> = emptyMap()) {
    queue.add(
      PendingEvent(
        type = type,
        payload = if (payload.isEmpty()) emptyMap() else HashMap(payload),
        ts = Instant.now().toString(),
      ),
    )
    wake.trySend(Unit)
  }

  public fun reportCrash(thread: Thread, throwable: Throwable) {
    val payload = JSONObject().apply {
      put("thread", thread.name)
      put("exception", throwable.javaClass.name)
      put("message", throwable.message ?: "")
      put("stack", throwable.stackTraceToString())
    }
    val doc = baseDoc("crash", Instant.now().toString(), payload).apply {
      put("_id", "crash-${System.currentTimeMillis()}-${newId()}")
    }
    try {
      val f = File(filesDir, CRASH_FILE)
      f.parentFile?.mkdirs()
      f.writeText(doc.toString())
    } catch (_: Exception) {
    }
    val id = doc.optString("_id")
    putDoc("$endpoint/${enc(id)}", doc)
    Log.e(TAG, "crash on ${thread.name}: $throwable")
  }

  public fun flushPendingCrash() {
    val dir = filesDir ?: return
    scope.launch {
      val f = File(dir, CRASH_FILE)
      if (!f.exists()) return@launch
      try {
        val doc = JSONObject(f.readText())
        val id = doc.optString("_id", "crash-${newId()}")
        putDoc("$endpoint/${enc(id)}", doc)
        f.delete()
        return@launch
      } catch (_: Exception) {
      }
    }
  }

  /** Re-send an ANR snapshot persisted by a process that died mid-stall. */
  public fun flushPendingAnr() {
    val dir = filesDir ?: return
    scope.launch {
      val f = File(dir, ANR_FILE)
      if (!f.exists()) return@launch
      try {
        val doc = JSONObject(f.readText())
        val id = doc.optString("_id", "anr-${newId()}")
        putDoc("$endpoint/${enc(id)}", doc)
        f.delete()
        return@launch
      } catch (_: Exception) {
      }
    }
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

  private fun startWorker() {
    if (!workerStarted.compareAndSet(false, true)) return
    scope.launch {
      for (signal in wake) {
        delay(COALESCE_MS)
        flushQueue()
      }
    }
  }

  private fun flushQueue() {
    while (true) {
      val batch = ArrayList<PendingEvent>(MAX_BATCH)
      while (batch.size < MAX_BATCH) {
        val next = queue.poll() ?: break
        batch.add(next)
      }
      if (batch.isEmpty()) return
      if (!postBulk(batch)) {
        for (e in batch) post(docFrom(e))
      }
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

  private fun ensureDbBlocking() {
    try {
      val req = Request.Builder().url(endpoint)
        .header("Authorization", auth)
        .put(EMPTY_BODY.toRequestBody(JSON))
        .build()
      client.newCall(req).execute().close()
    } catch (e: Exception) {
    }
  }

  private fun docFrom(event: PendingEvent): JSONObject =
    baseDoc(event.type, event.ts, toJson(event.payload).takeIf { event.payload.isNotEmpty() })

  private fun baseDoc(type: String, ts: String, payloadJson: JSONObject?): JSONObject {
    val doc = JSONObject()
    doc.put("type", type)
    doc.put("device", device)
    doc.put("session", session)
    doc.put("ts", ts)
    if (payloadJson != null) doc.put("payload", payloadJson)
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

  private fun postBulk(batch: List<PendingEvent>): Boolean {
    val docs = JSONArray()
    for (e in batch) docs.put(docFrom(e))
    val body = JSONObject().put("docs", docs)
    var code = httpPost("$endpoint/_bulk_docs", body) ?: return false
    if (code == 404) {
      ensureDbBlocking()
      code = httpPost("$endpoint/_bulk_docs", body) ?: return false
    }
    return code in 200..299
  }

  private fun post(doc: JSONObject) {
    var code = httpPost(endpoint, doc) ?: return
    if (code == 404) {
      ensureDbBlocking()
      httpPost(endpoint, doc)
    }
  }

  @IgnorableReturnValue
  private fun httpPost(url: String, doc: JSONObject): Int? {
    return try {
      val req = Request.Builder().url(url)
        .header("Authorization", auth)
        .header("Content-Type", "application/json; charset=utf-8")
        .post(doc.toString().toRequestBody(JSON))
        .build()
      client.newCall(req).execute().use { it.code }
    } catch (e: Exception) {
      null
    }
  }

  private fun putDoc(url: String, doc: JSONObject) {
    try {
      val req = Request.Builder().url(url)
        .header("Authorization", auth)
        .header("Content-Type", "application/json; charset=utf-8")
        .put(doc.toString().toRequestBody(JSON))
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

  private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

  private data class PendingEvent(
    val type: String,
    val payload: Map<String, Any?>,
    val ts: String,
  )

  private companion object {
    const val TAG = "Telemetry"
    const val DB_NAME = "telemetry-local"
    const val CRASH_FILE = "last_crash.json"
    const val ANR_FILE = "last_anr.json"
    const val ROLLUP_INTERVAL_MS = 60_000L
    const val COALESCE_MS = 75L
    const val ANR_POLL_INTERVAL_MS = 2_000L
    const val ANR_REPORT_THRESHOLD_MS = 4_000L
    const val MAX_BATCH = 64
    const val EMPTY_BODY = ""
    val JSON = "application/json; charset=utf-8".toMediaType()
    val telemetryDispatcher = Executors.newSingleThreadExecutor { r ->
      Thread(r, "telemetry").apply {
        isDaemon = true
        priority = Thread.NORM_PRIORITY - 1
      }
    }.asCoroutineDispatcher()
  }
}
