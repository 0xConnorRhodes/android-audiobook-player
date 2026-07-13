package voice.core.sync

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
            return uri.removePrefix(davPrefix).trimStart('/')
        }
        val localRoot = File(
            android.os.Environment.getExternalStorageDirectory(),
            "Music/Audiobooks",
        ).absolutePath
        if (uri.startsWith("file://$localRoot/")) {
            return uri.removePrefix("file://$localRoot/")
        }
        return null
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
            couchDb = "media-audiobook_playback",
            couchAuth = "Basic $couchCred",
            davBaseUrl = "https://dav.example.invalid",
            davAuth = "Basic $davCred",
            device = "voice",
        )
    }
}