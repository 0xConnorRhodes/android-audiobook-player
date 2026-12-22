package voice.core.sync

import android.net.Uri
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import voice.core.data.ChapterId
import java.io.File

/**
 * The connection values the sync and on-deck clients use, read live from
 * [SyncSettingsStore] on every access: entering the values in Settings
 * turns the features on without a process restart. Everything here is
 * empty until the user fills the settings in; [configured]/[apiConfigured]
 * gate the clients so nothing runs against empty values.
 */
public class SyncConfig(
  private val settings: SyncSettings,
) {
  public val couchUrl: String get() = settings.couchUrl.value
  public val couchDb: String get() = settings.couchDbName.value
  public val couchAuth: String
    get() {
      val cred = android.util.Base64.encodeToString(
        "${settings.couchUser.value}:${settings.couchPassword.value}".toByteArray(),
        android.util.Base64.NO_WRAP,
      )
      return "Basic $cred"
    }
  public val apiBaseUrl: String get() = settings.apiBaseUrl.value
  public val apiKey: String get() = settings.apiKey.value
  public val device: String get() = settings.deviceName.value

  /** True when the CouchDB playback-position sync has everything it needs. */
  public fun configured(): Boolean = settings.syncConfigured()

  /** True when the on-deck API client has everything it needs. */
  public fun apiConfigured(): Boolean = settings.apiConfigured()

  public fun relpathFor(chapterId: ChapterId): String? {
    val raw = computeRawRelpath(chapterId.value) ?: return null
    return canonicalize(raw)
  }

  public fun docId(relpath: String): String {
    return ID_PREFIX + Uri.encode(canonicalize(relpath))
  }

  public fun canonicalRelpath(relpath: String): String {
    return canonicalize(relpath)
  }

  private fun canonicalize(relpath: String): String {
    var out = relpath
    for (prefix in LEAKED_ROOT_PREFIXES) {
      if (out.startsWith(prefix)) {
        out = out.removePrefix(prefix)
      }
    }
    return out.trimStart('/').ifEmpty { relpath.trimStart('/') }
  }

  private fun computeRawRelpath(uri: String): String? {
    // App-storage downloads: internal storage is
    // .../files/books/<book>/<file> and the SD card copy is
    // .../Android/data/<app>/files/books/<book>/<file>. Both carry
    // the same "/files/books/" marker, and the relpath after it is
    // the book folder and chapter file, the same key the old
    // synced folder produced. Progress therefore follows the
    // book, not the storage location it was downloaded to.
    if (uri.startsWith("file://")) {
      val marker = "/files/books/"
      val index = uri.indexOf(marker)
      if (index >= 0) {
        return decode(uri.substring(index + marker.length))
      }
    }
    val externalRoot = android.os.Environment.getExternalStorageDirectory()
    val localRoot = File(externalRoot, "sync/audiobooks").absolutePath
    if (uri.startsWith("file://$localRoot/")) {
      return decode(uri.removePrefix("file://$localRoot/"))
    }
    if (uri.startsWith("content://com.android.externalstorage.documents/")) {
      // The SAF document segment is volume-relative (e.g. "primary:sync/audiobooks/<book>/<file>"),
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

  private fun safRelpath(
    uriString: String,
    relRoot: String,
  ): String? {
    val parsed = Uri.parse(uriString)
    val doc = parsed.lastPathSegment ?: return null
    val decoded = Uri.decode(doc)
    val afterVolume = decoded.substringAfter(':', decoded)
    val relpath = afterVolume.removePrefix("/$relRoot/").removePrefix("$relRoot/")
    return relpath.ifEmpty { null }
  }

  private companion object {
    const val ID_PREFIX = "relpath:"
    // Legacy roots from before the default folder moved to sync/audiobooks.
    // Kept so old CouchDB docs with the leaked prefix canonicalize to the
    // same _id as docs written after the move.
    val LEAKED_ROOT_PREFIXES = listOf(
      "Music/Audiobooks/",
      "Audiobooks/",
    )
  }
}

@ContributesTo(AppScope::class)
public interface SyncConfigModule {
  @Provides
  @SingleIn(AppScope::class)
  public fun provideSyncConfig(settings: SyncSettings): SyncConfig =
    SyncConfig(settings)
}
