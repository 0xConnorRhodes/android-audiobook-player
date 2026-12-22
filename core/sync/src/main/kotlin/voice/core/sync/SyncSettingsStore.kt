package voice.core.sync

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The user-entered server settings (Settings > Sync & services): the CouchDB
 * playback-position sync and the on-deck API client. Values are entered
 * once in the app and persisted in app-private preferences; the password
 * and the API key are stored Keystore-encrypted at rest. Nothing personal
 * is baked into the build, and both features stay off until their fields
 * are filled in. The flag is re-read per use, so filling the fields in
 * turns a feature on without a process restart.
 */
public interface SyncSettings {
  /** Name this device writes into sync docs. */
  public val deviceName: StateFlow<String>
  public val couchUrl: StateFlow<String>
  public val couchDbName: StateFlow<String>
  public val couchUser: StateFlow<String>
  public val couchPassword: StateFlow<String>
  public val apiBaseUrl: StateFlow<String>
  public val apiKey: StateFlow<String>
  /** Local diagnostics: write to a file on the device only. Off by default. */
  public val diagnosticsEnabled: StateFlow<Boolean>

  /** Store new book downloads on the external SD card instead of internal storage. Off by default. */
  public val useSdCard: StateFlow<Boolean>

  /** True when the CouchDB sync has everything it needs. */
  public fun syncConfigured(): Boolean

  /** True when the on-deck API client has everything it needs. */
  public fun apiConfigured(): Boolean

  public fun setDeviceName(name: String)
  public fun setCouchUrl(url: String)
  public fun setCouchDbName(db: String)
  public fun setCouchUser(user: String)
  public fun setCouchPassword(password: String)
  public fun setApiBaseUrl(base: String)
  public fun setApiKey(key: String)
  public fun setDiagnosticsEnabled(enabled: Boolean)
  public fun setUseSdCard(enabled: Boolean)
}

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
public class SyncSettingsStore(
  context: Context,
  cipher: SecretCipher = KeystoreCipher(),
) : SyncSettings {

  private val prefs = context.applicationContext
    .getSharedPreferences("sync_settings", Context.MODE_PRIVATE)
  private val cipher: SecretCipher = cipher

  /** Name this device writes into sync docs. Editable; the default keeps
   *  the identity older builds used, so existing docs stay compatible. */
  private val _deviceName = MutableStateFlow(prefs.getString(KEY_DEVICE, DEFAULT_DEVICE)!!)
  override public val deviceName: StateFlow<String> = _deviceName

  // ---- CouchDB playback-position sync -----------------------------------
  private val _couchUrl = MutableStateFlow(prefs.getString(KEY_COUCH_URL, "").orEmpty())
  override public val couchUrl: StateFlow<String> = _couchUrl
  private val _couchDbName = MutableStateFlow(prefs.getString(KEY_COUCH_DB, "").orEmpty())
  override public val couchDbName: StateFlow<String> = _couchDbName
  private val _couchUser = MutableStateFlow(prefs.getString(KEY_COUCH_USER, "").orEmpty())
  override public val couchUser: StateFlow<String> = _couchUser
  private val _couchPassword = MutableStateFlow(decryptSecret(prefs.getString(KEY_COUCH_PASSWORD, null)))
  override public val couchPassword: StateFlow<String> = _couchPassword

  // ---- on-deck API --------------------------------------------------------
  private val _apiBaseUrl = MutableStateFlow(prefs.getString(KEY_API_BASE, "").orEmpty())
  override public val apiBaseUrl: StateFlow<String> = _apiBaseUrl
  private val _apiKey = MutableStateFlow(decryptSecret(prefs.getString(KEY_API_KEY, null)))
  override public val apiKey: StateFlow<String> = _apiKey

  /** Local diagnostics: app events and crash records appended to a file in
   *  the app's own storage. Nothing ever leaves the device. Off by default. */
  private val _diagnosticsEnabled = MutableStateFlow(prefs.getBoolean(KEY_DIAGNOSTICS, false))
  override public val diagnosticsEnabled: StateFlow<Boolean> = _diagnosticsEnabled

  private val _useSdCard = MutableStateFlow(prefs.getBoolean(KEY_USE_SD_CARD, false))
  override public val useSdCard: StateFlow<Boolean> = _useSdCard

  /** True when the CouchDB sync has everything it needs. */
  override public fun syncConfigured(): Boolean =
    _couchUrl.value.isNotBlank() && _couchDbName.value.isNotBlank() &&
      _couchUser.value.isNotBlank() && _couchPassword.value.isNotBlank()

  /** True when the on-deck API client has everything it needs. */
  override public fun apiConfigured(): Boolean =
    _apiBaseUrl.value.isNotBlank() && _apiKey.value.isNotBlank()

  override public fun setDeviceName(name: String) {
    _deviceName.value = name.trim().ifEmpty { DEFAULT_DEVICE }
    prefs.edit().putString(KEY_DEVICE, _deviceName.value).apply()
  }

  override public fun setCouchUrl(url: String) {
    _couchUrl.value = url.trim().trimEnd('/')
    prefs.edit().putString(KEY_COUCH_URL, _couchUrl.value).apply()
  }

  override public fun setCouchDbName(db: String) {
    _couchDbName.value = db.trim()
    prefs.edit().putString(KEY_COUCH_DB, _couchDbName.value).apply()
  }

  override public fun setCouchUser(user: String) {
    _couchUser.value = user.trim()
    prefs.edit().putString(KEY_COUCH_USER, _couchUser.value).apply()
  }

  override public fun setCouchPassword(password: String) {
    _couchPassword.value = password
    prefs.edit().putString(KEY_COUCH_PASSWORD, cipher.encrypt(password)).apply()
  }

  override public fun setApiBaseUrl(base: String) {
    _apiBaseUrl.value = base.trim().trimEnd('/')
    prefs.edit().putString(KEY_API_BASE, _apiBaseUrl.value).apply()
  }

  override public fun setApiKey(key: String) {
    _apiKey.value = key
    prefs.edit().putString(KEY_API_KEY, cipher.encrypt(key)).apply()
  }

  override public fun setDiagnosticsEnabled(enabled: Boolean) {
    _diagnosticsEnabled.value = enabled
    prefs.edit().putBoolean(KEY_DIAGNOSTICS, enabled).apply()
  }

  override public fun setUseSdCard(enabled: Boolean) {
    _useSdCard.value = enabled
    prefs.edit().putBoolean(KEY_USE_SD_CARD, enabled).apply()
  }

  /** A stored secret that fails to decrypt (a restored-from-backup prefs
   *  file, a Keystore reset) reads as unset, which just means the feature
   *  stays off until the value is entered again. */
  private fun decryptSecret(encoded: String?): String {
    if (encoded.isNullOrEmpty()) return ""
    return try {
      cipher.decrypt(encoded)
    } catch (_: Exception) {
      ""
    }
  }

  private companion object {
    const val KEY_DEVICE = "device_name"
    const val KEY_COUCH_URL = "couch_url"
    const val KEY_COUCH_DB = "couch_db"
    const val KEY_COUCH_USER = "couch_user"
    const val KEY_COUCH_PASSWORD = "couch_password"
    const val KEY_API_BASE = "api_base_url"
    const val KEY_API_KEY = "api_key"
    const val KEY_DIAGNOSTICS = "diagnostics_enabled"
    const val KEY_USE_SD_CARD = "use_sd_card"

    /** The device identity older builds wrote into sync docs. */
    const val DEFAULT_DEVICE = "voice"
  }
}

public fun defaultDeviceName(): String = "${Build.MODEL}"
