package voice.core.sync

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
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
        durationMs: Long,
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
}

public data class ProgressResult(
    val positionMs: Long,
    val durationMs: Long,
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
) : CouchSync {

    private val json = Json { ignoreUnknownKeys = true }
    private val dbUrl: String get() = "${config.couchUrl}/${config.couchDb}"
    private val jsonMedia = "application/json".toMediaType()
    private val syncMutex = Mutex()

    override suspend fun pushProgress(
        bookId: BookId,
        chapterId: ChapterId,
        positionMs: Long,
        durationMs: Long,
        speed: Float,
        finished: Boolean,
    ) {
        val relpath = relpathOrSkip("Push progress", chapterId) ?: return
        record("Push progress") {
            withContext(Dispatchers.IO) {
                syncMutex.withLock {
                    val now = Instant.now().toString()
                    val existing = findDoc(relpath)
                    val bookmarks = existing?.get("bookmarks")?.jsonArray ?: JsonArray(emptyList())
                    val body = buildJsonObject {
                        if (existing != null) {
                            put("_id", existing["_id"]!!.jsonPrimitive.content)
                            put("_rev", existing["_rev"]!!.jsonPrimitive.content)
                        }
                        put("relpath", relpath)
                        put("positionMs", positionMs)
                        put("durationMs", durationMs)
                        put("speed", speed)
                        put("device", config.device)
                        put("updatedAt", now)
                        put("finished", finished)
                        put("bookmarks", bookmarks)
                    }.toString()
                    if (existing != null) {
                        putRequest("$dbUrl/${existing["_id"]!!.jsonPrimitive.content}", body)
                    } else {
                        postRequest(dbUrl, body)
                    }
                }
            }
        }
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
                    val doc = findDoc(relpath) ?: continue
                    results[chapter] = ProgressResult(
                        positionMs = doc["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                        durationMs = doc["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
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
        val relpath = relpathOrSkip("Push bookmark", chapterId) ?: return
        record("Push bookmark") {
            withContext(Dispatchers.IO) {
                syncMutex.withLock {
                    val now = Instant.now().toString()
                    val existing = findDoc(relpath)
                    val newBookmark = buildJsonObject {
                        put("positionMs", bookmark.time)
                        put("title", bookmark.title ?: "")
                        put("notes", bookmark.notes)
                        put("createdAt", bookmark.addedAt.toString())
                        put("device", config.device)
                    }
                    val body = buildJsonObject {
                        if (existing != null) {
                            put("_id", existing["_id"]!!.jsonPrimitive.content)
                            put("_rev", existing["_rev"]!!.jsonPrimitive.content)
                            val existingBookmarks = existing["bookmarks"]?.jsonArray ?: JsonArray(emptyList())
                            put("relpath", relpath)
                            put("positionMs", existing["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L)
                            put("durationMs", existing["durationMs"]?.jsonPrimitive?.longOrNull ?: 0L)
                            put("speed", existing["speed"]?.jsonPrimitive?.contentOrNull?.toFloatOrNull() ?: 1f)
                            put("device", config.device)
                            put("updatedAt", now)
                            put("finished", existing["finished"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull() ?: false)
                            put("bookmarks", JsonArray(existingBookmarks + newBookmark))
                        } else {
                            put("relpath", relpath)
                            put("positionMs", 0)
                            put("durationMs", 0)
                            put("speed", 1f)
                            put("device", config.device)
                            put("updatedAt", now)
                            put("finished", false)
                            put("bookmarks", JsonArray(listOf(newBookmark)))
                        }
                    }.toString()
                    if (existing != null) {
                        putRequest("$dbUrl/${existing["_id"]!!.jsonPrimitive.content}", body)
                    } else {
                        postRequest(dbUrl, body)
                    }
                }
            }
        }
    }

    override suspend fun pullBookmarks(
        bookId: BookId,
        chapters: List<ChapterId>,
    ): List<PulledBookmark> {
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
                    val doc = findDoc(relpath) ?: continue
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

    private fun findDoc(relpath: String): JsonObject? {
        val body = """{"selector":{"relpath":"$relpath"},"limit":10}""".toRequestBody(jsonMedia)
        val req = Request.Builder()
            .url("$dbUrl/_find")
            .post(body)
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val root = json.parseToJsonElement(resp.body.string()).jsonObject
            val docs = root["docs"]?.jsonArray ?: return null
            if (docs.isEmpty()) return null
            if (docs.size == 1) return docs.first().jsonObject
            // Multiple docs for one relpath are orphaned leftovers from
            // find-then-POST races. Pick a deterministic winner and delete
            // the rest so future reads/writes converge on a single doc.
            val winner = pickWinner(docs.map { it.jsonObject })
            val winnerId = winner["_id"]!!.jsonPrimitive.content
            var deleted = 0
            for (doc in docs) {
                val id = doc.jsonObject["_id"]!!.jsonPrimitive.content
                if (id != winnerId) {
                    val rev = doc.jsonObject["_rev"]!!.jsonPrimitive.content
                    runCatching { deleteDoc(id, rev) }
                        .onSuccess { deleted++ }
                        .onFailure {
                            syncLogger.log(
                                action = "Reconcile duplicates",
                                success = false,
                                detail = "failed to delete $id: ${it.message}",
                            )
                        }
                }
            }
            syncLogger.log(
                action = "Reconcile duplicates",
                success = true,
                detail = "deleted $deleted of ${docs.size} dup(s) for $relpath, kept $winnerId",
            )
            return winner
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

    private fun postRequest(url: String, body: String) {
        val req = Request.Builder()
            .url(url)
            .post(body.toRequestBody(jsonMedia))
            .addHeader("Authorization", config.couchAuth)
            .build()
        client.newCall(req).execute().use { }
    }
}