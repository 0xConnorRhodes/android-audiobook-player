package voice.core.sync.webdav

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoSet
import dev.zacsweers.metro.Inject
import android.app.Application
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import voice.core.data.BookContent
import voice.core.data.BookId
import voice.core.data.Chapter
import voice.core.data.ChapterId
import voice.core.data.repo.BookContentRepo
import voice.core.data.repo.ChapterRepo
import voice.core.initializer.AppInitializer
import voice.core.logging.api.Logger
import voice.core.sync.SyncConfig
import java.time.Instant

@ContributesIntoSet(AppScope::class)
@Inject
public class WebDavScannerInitializer(
    private val client: OkHttpClient,
    private val config: SyncConfig,
    private val bookContentRepo: BookContentRepo,
    private val chapterRepo: ChapterRepo,
) : AppInitializer {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val audioExtensions = setOf(".mp3", ".m4a", ".m4b", ".ogg", ".opus", ".wma", ".flac")

    override fun onAppStart(application: Application) {
        scope.launch {
            try {
                scan()
            } catch (e: Exception) {
                Logger.w("WebDAV scan failed: ${e.message}")
            }
        }
    }

    private suspend fun scan() {
        val baseUrl = config.davBaseUrl.trimEnd('/')
        val auth = config.davAuth

        val rootEntries = propfind(baseUrl, auth, depth = 1)
        val bookDirs = rootEntries.drop(1).filter { it.isDirectory }

        for (bookDir in bookDirs) {
            val bookName = bookDir.name
            val bookUri = bookDir.href
            val bookId = BookId(Uri.parse(bookUri))

            val fileEntries = propfind(bookUri, auth, depth = 1)
            val audioFiles = fileEntries.drop(1).filter { !it.isDirectory && hasAudioExtension(it.name) }

            if (audioFiles.isEmpty()) continue

            val chapterIds = audioFiles.map { ChapterId(Uri.parse(it.href)) }

            for (i in audioFiles.indices) {
                val entry = audioFiles[i]
                val chapterId = chapterIds[i]
                val existing = chapterRepo.get(chapterId)
                if (existing == null) {
                    val chapter = Chapter(
                        id = chapterId,
                        name = entry.name,
                        duration = 0L,
                        fileLastModified = Instant.ofEpochMilli(entry.lastModified),
                        fileSize = entry.length,
                        markData = emptyList(),
                    )
                    chapterRepo.put(chapter)
                }
            }

            val existingBook = bookContentRepo.get(bookId)
            if (existingBook == null) {
                val content = BookContent(
                    id = bookId,
                    playbackSpeed = 1f,
                    skipSilence = false,
                    isActive = true,
                    lastPlayedAt = Instant.EPOCH,
                    author = null,
                    name = bookName,
                    addedAt = Instant.now(),
                    chapters = chapterIds,
                    currentChapter = chapterIds.first(),
                    positionInChapter = 0L,
                    cover = null,
                    gain = 0f,
                    genre = null,
                    narrator = null,
                    series = null,
                    part = null,
                )
                bookContentRepo.put(content)
                Logger.d("WebDAV scan: added book '$bookName' with ${chapterIds.size} chapters")
            } else {
                if (existingBook.chapters != chapterIds) {
                    val updated = existingBook.copy(
                        chapters = chapterIds,
                        isActive = true,
                        currentChapter = chapterIds.first { it == existingBook.currentChapter || it == chapterIds.first() },
                    )
                    bookContentRepo.put(updated)
                }
            }
        }
        Logger.d("WebDAV scan: complete")
    }

    private fun propfind(url: String, auth: String, depth: Int): List<WebDavParser.ParsedEntry> {
        val req = Request.Builder()
            .url(url)
            .method("PROPFIND", null)
            .addHeader("Authorization", auth)
            .addHeader("Depth", depth.toString())
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            return WebDavParser.parse(resp.body.string(), url)
        }
    }

    private fun hasAudioExtension(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in
            audioExtensions.map { it.removePrefix(".") }
}