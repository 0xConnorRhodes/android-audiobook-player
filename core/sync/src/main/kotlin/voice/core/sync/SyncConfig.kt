package voice.core.sync

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import voice.core.data.ChapterId
import java.io.File

public data class SyncConfig(
    val couchUrl: String,
    val couchDb: String,
    val couchAuth: String,
    val davBaseUrl: String,
    val davAuth: String,
    val device: String,
) {
    public fun relpathFor(chapterId: ChapterId): String? {
        val uri = chapterId.value
        val davPrefix = davBaseUrl.trimEnd('/')
        if (uri.startsWith(davPrefix)) {
            return decode(uri.removePrefix(davPrefix).trimStart('/'))
        }
        val externalRoot = android.os.Environment.getExternalStorageDirectory()
        val localRoot = File(externalRoot, "Music/Audiobooks").absolutePath
        if (uri.startsWith("file://$localRoot/")) {
            return decode(uri.removePrefix("file://$localRoot/"))
        }
        if (uri.startsWith("content://com.android.externalstorage.documents/")) {
            // The SAF document segment is volume-relative (e.g. "primary:Music/Audiobooks/<book>/<file>"),
            // so strip the full volume-relative root — not just its last path component.
            val relRoot = localRoot.removePrefix(externalRoot.absolutePath).trimStart('/')
            return safRelpath(uri, relRoot)
        }
        return null
    }

    private fun decode(relpath: String): String {
        return try {
            Uri.decode(relpath)
        } catch (e: Exception) {
            relpath
        }
    }

    private fun safRelpath(uriString: String, relRoot: String): String? {
        val parsed = Uri.parse(uriString)
        val doc = parsed.lastPathSegment ?: return null
        val decoded = Uri.decode(doc)
        val afterVolume = decoded.substringAfter(':', decoded)
        val relpath = afterVolume.removePrefix("/$relRoot/").removePrefix("$relRoot/")
        return relpath.ifEmpty { null }
    }
}

@ContributesTo(AppScope::class)
public interface SyncConfigModule {
    @Provides
    @SingleIn(AppScope::class)
    public fun provideSyncConfig(): SyncConfig {
        val couchCred = android.util.Base64.encodeToString(
            "connor:REDACTED".toByteArray(),
            android.util.Base64.NO_WRAP,
        )
        val davCred = android.util.Base64.encodeToString(
            "connor:78kPCSlnPYlqE3v3fpoqe1Oc9Fpk".toByteArray(),
            android.util.Base64.NO_WRAP,
        )
        return SyncConfig(
            couchUrl = "https://db.example.invalid",
            couchDb = "audiobook-player-sync",
            couchAuth = "Basic $couchCred",
            davBaseUrl = "https://dav.example.invalid",
            davAuth = "Basic $davCred",
            device = "voice",
        )
    }
}