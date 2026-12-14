package voice.core.sync

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import voice.core.data.BookId
import voice.core.data.Bookmark
import voice.core.data.ChapterId
import java.time.Instant

public interface CouchSync {
    public suspend fun pushProgress(
        bookId: BookId,
        chapterId: ChapterId,
        positionMs: Long,
        speed: Float,
        finished: Boolean,
    )

    public suspend fun pullProgress(
        chapters: List<ChapterId>,
    ): Map<ChapterId, ProgressResult>

    public suspend fun pushBookmark(
        bookId: BookId,
        chapterId: ChapterId,
        bookmark: Bookmark,
    )

    public suspend fun pullBookmarks(
        bookId: BookId,
        chapters: List<ChapterId>,
    ): List<PulledBookmark>

    public suspend fun reconcileLegacyDocs()
}

public data class ProgressResult(
    val positionMs: Long,
    val speed: Float,
    val finished: Boolean,
    val updatedAt: String,
)

@Serializable
public data class PulledBookmark(
    val chapterId: ChapterId,
    val positionMs: Long,
    val title: String?,
    val notes: String?,
    val createdAt: String,
    val device: String,
)

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
public class CouchSyncImpl(
    private val client: OkHttpClient,
    private val config: SyncConfig,
    private val syncLogger: SyncLogger,
    private val telemetry: Telemetry,
) : CouchSync {

    private val json = Json { ignoreUnknownKeys = true }
    private val dbUrl: String get() = "${config.couchUrl}/${config.couchDb}"
    private val jsonMedia = "application/json".toMediaType()
    private val syncMutex = Mutex()

    // Fire-and-forget progress pushes: only the newest position matters, so a
    // CONFLATED channel drops stale intermediate positions instead of queueing
    // them behind a slow push. A hung network can never stall callers, and the
    // local position (persisted by callers before pushing) stays authoritative;
    // the server converges on the next successful push or resume-time pull.
    private val pushScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pendingPush = Channel<PendingPush>(Channel.CONFLATED)

    private data class PendingPush(
        val bookId: BookId,
        val chapterId: ChapterId,
        val positionMs: Long,
        val speed: Float,
        val finished: Boolean,
    )

    init {
        pushScope.launch {
            for (push in pendingPush) {
                pushProgressNow(push)
            }
        }
    }

    override suspend fun pushProgress(
        bookId: BookId,
        chapterId: ChapterId,
        positionMs: Long,
        speed: Float,
        finished: Boolean,
    ) {
        pendingPush.trySend(PendingPush(bookId, chapterId, positionMs, speed, finished))
    }

    /** Sync stays a no-op until the server settings are filled in. */
    private fun syncReady(): Boolean = config.configured()

    private suspend fun pushProgressNow(push: PendingPush) {
        if (!syncReady()) return
        val relpath = relpathOrSkip("Push progress", push.chapterId) ?: return
        val id = config.docId(relpath)
        val started = System.nanoTime()
        val ok = try {
            record("Push progress") {
                withContext(Dispatchers.IO) {
                    syncMutex.withLock {
                        val now = Instant.now().toString()
                        val existing = getDoc(id)
                        val bookmarks = existing?.get("bookmarks")?.jsonArray ?: JsonArray(emptyList())
                        val body = buildJsonObject {
                            if (existing != null) {
                                put("_rev", existing["_rev"]!!.jsonPrimitive.content)
                            }
                            put("relpath", relpath)
                            put("positionMs", push.positionMs)
                            put("speed", push.speed)
                            put("device", config.device)
                            put("updatedAt", now)
                            put("finished", push.finished)
                            put("bookmarks", bookmarks)
                        }.toString()
                        putRequest("$dbUrl/$id", body)
                    }
                }
            }
            true
        } catch (e: Exception) {
            false
        }
        telemetry.recordSyncPush((System.nanoTime() - started) / 1_000_000L, ok)
    }

    private fun relpathOrSkip(action: String, chapterId: ChapterId): String? {
        val relpath = config.relpathFor(chapterId)
        if (relpath == null) {
            syncLogger.log(
                action = action,
                success = false,
                detail = "no relpath for $chapterId",
            )
        }
        return relpath
    }

    override suspend fun pullProgress(chapters: List<ChapterId>): Map<ChapterId, ProgressResult> {
        if (!syncReady()) return emptyMap()
        val relpaths: Map<ChapterId, String> = chapters.mapNotNull { ch ->
            config.relpathFor(ch)?.let { ch to it }
        }.toMap()
        if (relpaths.isEmpty()) {
            syncLogger.log(
                action = "Pull progress",
                success = false,
                detail = "no relpaths for ${chapters.size} chapters",
            )
            return emptyMap()
        }
        return record("Pull progress") {
            withContext(Dispatchers.IO) {
                val results = mutableMapOf<ChapterId, ProgressResult>()
                for ((chapter, relpath) in relpaths) {
                    val doc = getDoc(config.docId(relpath)) ?: continue
                    results[chapter] = ProgressResult(
                        positionMs = doc["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        speed = doc["speed"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 1f,
                        finished = doc["finished"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false,
                        updatedAt = doc["updatedAt"]?.jsonPrimitive?.contentOrNull ?: "",
                    )
                }
                results
            }
        }
    }

    override suspend fun pushBookmark(
        bookId: BookId,
        chapterId: ChapterId,
        bookmark: Bookmark,
    ) {
        if (!syncReady()) return
        val relpath = relpathOrSkip("Push bookmark", chapterId) ?: return
        val id = config.docId(relpath)
        record("Push bookmark") {
            withContext(Dispatchers.IO) {
                syncMutex.withLock {
                    val now = Instant.now().toString()
                    val existing = getDoc(id)
                    val newBookmark = buildJsonObject {
                        put("positionMs", bookmark.time)
                        put("title", bookmark.title ?: "")
                        put("notes", bookmark.notes)
                        put("createdAt", bookmark.addedAt.toString())
                        put("device", config.device)
                    }
                    val body = buildJsonObject {
                        if (existing != null) {
                            put("_rev", existing["_rev"]!!.jsonPrimitive.content)
                            val existingBookmarks = existing["bookmarks"]?.jsonArray ?: JsonArray(emptyList())
                            put("relpath", relpath)
                            put("positionMs", existing["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L)
                            put("speed", existing["speed"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 1f)
                            put("device", config.device)
                            put("updatedAt", now)
                            put("finished", existing["finished"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false)
                            put("bookmarks", JsonArray(existingBookmarks + newBookmark))
                        } else {
                            put("relpath", relpath)
                            put("positionMs", 0)
                            put("speed", 1f)
                            put("device", config.device)
                            put("updatedAt", now)
                            put("finished", false)
                            put("bookmarks", JsonArray(listOf(newBookmark)))
                        }
                    }.toString()
                    putRequest("$dbUrl/$id", body)
                }
            }
        }
    }

    override suspend fun pullBookmarks(
        bookId: BookId,
        chapters: List<ChapterId>,
    ): List<PulledBookmark> {
        if (!syncReady()) return emptyList()
        val relpaths: Map<ChapterId, String> = chapters.mapNotNull { ch ->
            config.relpathFor(ch)?.let { ch to it }
        }.toMap()
        if (relpaths.isEmpty()) {
            syncLogger.log(
                action = "Pull bookmarks",
                success = false,
                detail = "no relpaths for ${chapters.size} chapters",
            )
            return emptyList()
        }
        return record("Pull bookmarks") {
            withContext(Dispatchers.IO) {
                val results = mutableListOf<PulledBookmark>()
                for ((chapter, relpath) in relpaths) {
                    val doc = getDoc(config.docId(relpath)) ?: continue
                    for (bm in doc["bookmarks"]?.jsonArray ?: emptyList()) {
                        val bmObj = bm.jsonObject
                        results.add(PulledBookmark(
                            chapterId = chapter,
                            positionMs = bmObj["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                            title = bmObj["title"]?.jsonPrimitive?.contentOrNull,
                            notes = bmObj["notes"]?.jsonPrimitive?.contentOrNull,
                            createdAt = bmObj["createdAt"]?.jsonPrimitive?.contentOrNull ?: "",
                            device = bmObj["device"]?.jsonPrimitive?.contentOrNull ?: "",
                        ))
                    }
                }
                results
            }
        }
    }

    override suspend fun reconcileLegacyDocs() {
        if (!syncReady()) return
        record("Reconcile legacy docs") {
            withContext(Dispatchers.IO) {
                syncMutex.withLock {
                    val all = allDocs()
                    if (all.isEmpty()) return@withLock
                    // Group every doc by the canonical _id its relpath maps to.
                    val byCanonicalId = mutableMapOf<String, MutableList<JsonObject>>()
                    for (doc in all) {
                        val currentId = doc["_id"]!!.jsonPrimitive.content
                        if (currentId.startsWith("_design/")) continue
                        val relpath = doc["relpath"]?.jsonPrimitive?.contentOrNull
                        if (relpath == null) continue
                        val canonicalId = config.docId(relpath)
                        byCanonicalId.getOrPut(canonicalId) { mutableListOf() }.add(doc)
                    }
                    var migrated = 0
                    var deleted = 0
                    for ((canonicalId, group) in byCanonicalId) {
                        val alreadyCanonical = group.any { it["_id"]!!.jsonPrimitive.content == canonicalId }
                        if (alreadyCanonical && group.size == 1) continue
                        val winner = pickWinner(group)
                        val canonicalRelpath = config.canonicalRelpath(
                            winner["relpath"]?.jsonPrimitive?.contentOrNull ?: "",
                        )
                        // PUT the winner under the canonical _id. If a canonical doc
                        // already exists, fetch its rev so the PUT updates rather
                        // than conflicts.
                        val canonicalExisting = getDoc(canonicalId)
                        val body = winner.toString().let {
                            val obj = json.parseToJsonElement(it).jsonObject.toMutableMap()
                            obj.remove("_id")
                            obj["relpath"] = JsonPrimitive(canonicalRelpath)
                            if (canonicalExisting != null) {
                                obj["_rev"] = canonicalExisting["_rev"]!!
                            } else {
                                obj.remove("_rev")
                            }
                            JsonObject(obj).toString()
                        }
                        runCatching { putRequest("$dbUrl/$canonicalId", body) }
                            .onSuccess { migrated++ }
                            .onFailure {
                                syncLogger.log(
                                    action = "Reconcile legacy docs",
                                    success = false,
                                    detail = "failed to migrate to $canonicalId: ${it.message}",
                                )
                            }
                        // Delete every doc in the group whose _id is not the
                        // canonical _id (these are the legacy UUID docs).
                        for (doc in group) {
                            val id = doc["_id"]!!.jsonPrimitive.content
                            if (id == canonicalId) continue
                            val rev = doc["_rev"]!!.jsonPrimitive.content
                            runCatching { deleteDoc(id, rev) }
                                .onSuccess { deleted++ }
                                .onFailure {
                                    // 404 means another caller already deleted it; treat as success.
                                }
                        }
                    }
                    if (migrated > 0 || deleted > 0) {
                        syncLogger.log(
                            action = "Reconcile legacy docs",
                            success = true,
                            detail = "migrated $migrated doc(s), deleted $deleted legacy doc(s)",
                        )
                    }
                }
            }
        }
    }

    private fun pickWinner(docs: List<JsonObject>): JsonObject {
        // Most recent updatedAt wins; ties broken by larger positionMs,
        // then by lexicographic _id for stable ordering across calls.
        return docs.maxWithOrNull(
            compareBy(
                { it["updatedAt"]?.jsonPrimitive?.contentOrNull ?: "" },
                { it["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L },
                { it["_id"]?.jsonPrimitive?.contentOrNull ?: "" },
            ),
        ) ?: docs.first()
    }

    private fun allDocs(): List<JsonObject> {
        val req = Request.Builder()
            .url("$dbUrl/_all_docs?include_docs=true&limit=10000")
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = json.parseToJsonElement(resp.body.string()).jsonObject
            return root["rows"]?.jsonArray
                ?.mapNotNull { it.jsonObject["doc"]?.jsonObject }
                ?: emptyList()
        }
    }

    private fun getDoc(id: String): JsonObject? {
        // Resolve via POST /db/_all_docs (id in the body) instead of GET /db/{id}.
        // The reverse proxy in front of CouchDB decodes %2F in the URL path, so
        // GET-by-_id 404s for the relpath:... ids (every chapter id contains an
        // encoded '/'); pushes then PUT without a _rev and 409. The stored _id is
        // the URL-decoded form, so decode and pass it in the request body. See
        // apps/tui/audiobook_player/learnings/caddy-decodes-percent-encoded-slashes.md.
        val storedId = Uri.decode(id)
        val body = buildJsonObject {
            putJsonArray("keys") {
                add(storedId)
            }
        }.toString()
        val req = Request.Builder()
            .url("$dbUrl/_all_docs?include_docs=true")
            .post(body.toRequestBody(jsonMedia))
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val row = json.parseToJsonElement(resp.body.string())
                .jsonObject["rows"]
                ?.jsonArray
                ?.firstOrNull()
                ?.jsonObject ?: return null
            return row["doc"]?.jsonObject
        }
    }

    private fun deleteDoc(id: String, rev: String) {
        val req = Request.Builder()
            .url("$dbUrl/$id?rev=$rev")
            .delete()
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { }
    }

    private fun putRequest(url: String, body: String) {
        val req = Request.Builder()
            .url(url)
            .put(body.toRequestBody(jsonMedia))
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { }
    }

    private suspend fun <T> record(action: String, block: suspend () -> T): T {
        return try {
            val result = block()
            syncLogger.log(action = action, success = true)
            result
        } catch (e: Exception) {
            syncLogger.log(action = action, success = false, detail = e.message ?: e.javaClass.simpleName)
            throw e
        }
    }
}
