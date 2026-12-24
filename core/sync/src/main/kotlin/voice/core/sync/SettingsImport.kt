package voice.core.sync

import org.json.JSONObject

/**
 * Settings import: a settings bundle is a small JSON file with this
 * app's server values, so first setup is one file open and one
 * approval tap instead of typing each value by hand. The file lives
 * in the synced settings folder and carries only the values the
 * Sync & services card stores.
 *
 * Format (generic across apps, version 1):
 *
 *     {
 *       "appId": "com.connor.audiobook_player",
 *       "formatVersion": 1,
 *       "fields": { "Sync server URL": "https://…", … }
 *     }
 *
 * Field keys are the settings-page labels, the same names the app's
 * Bitwarden item carries. A bundle for another app is rejected
 * outright: importing the wrong app's file would silently write
 * nonsense into the server settings. Bundles carrying the pre-rename
 * applicationId de.ph1b.audiobook (see [LEGACY_APP_IDS]) are still
 * accepted: files written before the applicationId moved keep
 * importing unchanged.
 */
public data class ImportBundle(
  public val appId: String,
  public val formatVersion: Int,
  public val fields: Map<String, String>,
)

/** The file exists but is not a readable settings bundle. */
public class InvalidBundleException(message: String) : Exception(message)

/** The bundle parses but belongs to a different app. */
public class WrongAppException(public val bundleAppId: String) : Exception(
  "This settings file is for $bundleAppId, not for this app."
)

public object SettingsImport {

  public const val FORMAT_VERSION: Int = 1
  public const val APP_ID: String = "com.connor.audiobook_player"

  /** App ids the import still accepts besides [APP_ID]: bundles
   *  written before the applicationId moved to Connor's convention
   *  carry the old id, and existing saved settings files keep
   *  importing instead of being refused as another app's bundle. */
  public val LEGACY_APP_IDS: Set<String> = setOf("de.ph1b.audiobook")

  /** The settings-page fields this app consumes, grouped by the
   *  section each one belongs to. The import summary and the
   *  per-section probes are driven from this. */
  public val FIELD_SECTIONS: Map<String, String> = mapOf(
    "Sync server URL" to "Playback sync",
    "Sync database name" to "Playback sync",
    "Sync username" to "Playback sync",
    "Sync password" to "Playback sync",
    "On-deck API URL" to "On-deck catalog",
    "On-deck API key" to "On-deck catalog",
    "Use SD card for downloads" to "Downloads",
  )

  /** Parses and validates bundle text. Throws [WrongAppException]
   *  for another app's bundle, [InvalidBundleException] for
   *  anything that is not a version-1 bundle at all. */
  public fun parse(text: String): ImportBundle {
    val root = try {
      JSONObject(text)
    } catch (e: Exception) {
      throw InvalidBundleException("Not a settings file: $e")
    }
    val appId = root.optString("appId", "")
    if (appId.isEmpty()) {
      throw InvalidBundleException("The settings file has no appId.")
    }
    if (appId != APP_ID && appId !in LEGACY_APP_IDS) {
      throw WrongAppException(appId)
    }
    val version = root.optInt("formatVersion", -1)
    if (version != FORMAT_VERSION) {
      throw InvalidBundleException(
        "Unsupported settings format version: $version",
      )
    }
    val fieldsJson = root.optJSONObject("fields")
      ?: throw InvalidBundleException("The settings file has no fields object.")
    val fields = LinkedHashMap<String, String>()
    for (key in fieldsJson.keys()) {
      when (val value = fieldsJson.get(key)) {
        is String -> fields[key] = value
        is Boolean -> fields[key] = value.toString()
        is Int -> fields[key] = value.toString()
        is Long -> fields[key] = value.toString()
        is Double -> fields[key] = value.toString()
        else -> throw InvalidBundleException(
          "Field \"$key\" is not a simple value.",
        )
      }
    }
    return ImportBundle(appId, version, fields)
  }

  /** Writes the bundle's known fields through the same store methods
   *  the settings card uses (the password and API key land
   *  Keystore-encrypted through them), and returns the applied field
   *  names. Unknown fields are skipped. Secrets never pass through
   *  any visible state: the section UI shows field names only. */
  public fun apply(bundle: ImportBundle, settings: SyncSettings): List<String> {
    val applied = mutableListOf<String>()
    for ((name, value) in bundle.fields) {
      when (name) {
        "Sync server URL" -> { settings.setCouchUrl(value.trim()); applied.add(name) }
        "Sync database name" -> { settings.setCouchDbName(value.trim()); applied.add(name) }
        "Sync username" -> { settings.setCouchUser(value.trim()); applied.add(name) }
        "Sync password" -> { settings.setCouchPassword(value); applied.add(name) }
        "On-deck API URL" -> { settings.setApiBaseUrl(value.trim()); applied.add(name) }
        "On-deck API key" -> { settings.setApiKey(value); applied.add(name) }
        "Use SD card for downloads" -> {
          settings.setUseSdCard(value.trim().equals("true", ignoreCase = true))
          applied.add(name)
        }
        else -> continue
      }
    }
    return applied
  }
}

/** One post-import probe outcome, shown verbatim: the same plain text
 *  a Test connection button would produce. */
public data class ImportSectionResult(
  public val section: String,
  public val ok: Boolean,
  public val detail: String,
)

/** App-scoped hand-off for a settings bundle opened from outside
 *  (the synced settings folder): the activity captures the VIEW
 *  intent here, navigation lands on Settings, and the import row
 *  takes the file with one approval tap, then this clears. */
public object SettingsImportState {
  public var pendingUri: android.net.Uri? = null
}
