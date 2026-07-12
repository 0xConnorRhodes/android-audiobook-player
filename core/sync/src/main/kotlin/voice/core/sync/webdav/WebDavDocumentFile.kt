package voice.core.sync.webdav

import android.net.Uri
import okhttp3.OkHttpClient
import okhttp3.Request
import voice.core.documentfile.CachedDocumentFile
import voice.core.documentfile.CachedDocumentFileFactory

public class WebDavDocumentFileFactory(
    private val client: OkHttpClient,
    private val davAuth: String,
) : CachedDocumentFileFactory {
    override fun create(uri: Uri): CachedDocumentFile {
        return WebDavDocumentFile(client, davAuth, uri, null)
    }
}

public class WebDavDocumentFile(
    private val client: OkHttpClient,
    private val davAuth: String,
    override val uri: Uri,
    private val preloaded: WebDavParser.ParsedEntry?,
) : CachedDocumentFile {

    private var cachedChildren: List<CachedDocumentFile>? = null
    private var cachedSelf: WebDavParser.ParsedEntry? = preloaded

    private fun ensureLoaded() {
        if (cachedSelf != null) return
        val req = Request.Builder()
            .url(uri.toString())
            .method("PROPFIND", null)
            .addHeader("Authorization", davAuth)
            .addHeader("Depth", "0")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return
            val entries = WebDavParser.parse(resp.body.string(), uri.toString())
            cachedSelf = entries.firstOrNull()
        }
    }

    override val name: String?
        get() { ensureLoaded(); return cachedSelf?.name }

    override val isDirectory: Boolean
        get() { ensureLoaded(); return cachedSelf?.isDirectory ?: false }

    override val isFile: Boolean
        get() { ensureLoaded(); return cachedSelf?.isDirectory == false && cachedSelf != null }

    override val length: Long
        get() { ensureLoaded(); return cachedSelf?.length ?: 0L }

    override val lastModified: Long
        get() { ensureLoaded(); return cachedSelf?.lastModified ?: 0L }

    override val children: List<CachedDocumentFile>
        get() {
            if (cachedChildren != null) return cachedChildren!!
            val req = Request.Builder()
                .url(uri.toString())
                .method("PROPFIND", null)
                .addHeader("Authorization", davAuth)
                .addHeader("Depth", "1")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    cachedChildren = emptyList()
                    return cachedChildren!!
                }
                val entries = WebDavParser.parse(resp.body.string(), uri.toString())
                cachedChildren = entries.drop(1).map { e ->
                    WebDavDocumentFile(client, davAuth, Uri.parse(e.href), e)
                }
            }
            return cachedChildren!!
        }
}