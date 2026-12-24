package voice.core.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * The settings bundle: parse (format, app-id rejection, scalar
 * coercion) and apply through a SyncSettings double (the same
 * interface the settings card's rows write).
 */
class SettingsImportTest {

  private class FakeSyncSettings : SyncSettings {
    val values = mutableMapOf<String, String>()
    private fun flow(value: String) = kotlinx.coroutines.flow.MutableStateFlow(value)
    override val deviceName: kotlinx.coroutines.flow.StateFlow<String> = flow("test-device")
    override val couchUrl: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val couchDbName: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val couchUser: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val couchPassword: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val apiBaseUrl: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val apiKey: kotlinx.coroutines.flow.StateFlow<String> = flow("")
    override val diagnosticsEnabled: kotlinx.coroutines.flow.StateFlow<Boolean> =
      kotlinx.coroutines.flow.MutableStateFlow(false)

    // Read through the same map the setters write (the real store
    // updates its flows; the fake keeps one source of truth).
    override fun syncConfigured(): Boolean =
      (values["couchUrl"] ?: "").isNotBlank() && (values["couchDbName"] ?: "").isNotBlank() &&
        (values["couchUser"] ?: "").isNotBlank() && (values["couchPassword"] ?: "").isNotBlank()

    override fun apiConfigured(): Boolean =
      (values["apiBaseUrl"] ?: "").isNotBlank() && (values["apiKey"] ?: "").isNotBlank()

    override fun setDeviceName(name: String) { values["deviceName"] = name }
    override fun setCouchUrl(url: String) { values["couchUrl"] = url }
    override fun setCouchDbName(db: String) { values["couchDbName"] = db }
    override fun setCouchUser(user: String) { values["couchUser"] = user }
    override fun setCouchPassword(password: String) { values["couchPassword"] = password }
    override fun setApiBaseUrl(base: String) { values["apiBaseUrl"] = base }
    override fun setApiKey(key: String) { values["apiKey"] = key }
    override fun setDiagnosticsEnabled(enabled: Boolean) { values["diagnostics"] = enabled.toString() }
    override val useSdCard: kotlinx.coroutines.flow.StateFlow<Boolean> =
      kotlinx.coroutines.flow.MutableStateFlow(false)
    override fun setUseSdCard(enabled: Boolean) { values["useSdCard"] = enabled.toString() }
  }

  private fun bundle(fields: String, appId: String = SettingsImport.APP_ID) = """
    {"appId": "$appId", "formatVersion": 1, "fields": {$fields}}
  """.trimIndent()

  @Test
  fun parseValidBundle() {
    val parsed = SettingsImport.parse(
      bundle("\"Sync server URL\": \"https://db.example.com\", \"Sync username\": \"ab\""),
    )
    assertEquals(SettingsImport.APP_ID, parsed.appId)
    assertEquals(1, parsed.formatVersion)
    assertEquals("https://db.example.com", parsed.fields["Sync server URL"])
    assertEquals("ab", parsed.fields["Sync username"])
  }

  @Test
  fun legacyAppIdStillImports() {
    // Bundles written before the applicationId moved to
    // com.connor.audiobook_player carry the old id; Connor's saved
    // settings file is one of them and must keep importing.
    val parsed = SettingsImport.parse(
      bundle("\"Sync server URL\": \"https://db.example.com\"", appId = "de.ph1b.audiobook"),
    )
    assertEquals("de.ph1b.audiobook", parsed.appId)
    assertEquals("https://db.example.com", parsed.fields["Sync server URL"])
  }

  @Test
  fun wrongAppIsRejectedByName() {
    val exception = assertFailsWith<WrongAppException> {
      SettingsImport.parse(bundle("\"Sync server URL\": \"x\"", appId = "com.connor.notes"))
    }
    assertEquals("com.connor.notes", exception.bundleAppId)
    assertTrue(exception.message!!.contains("com.connor.notes"))
  }

  @Test
  fun malformedAndUnversionedFilesAreRefused() {
    for (text in listOf(
      "not json at all",
      "{\"fields\": {}}",
      "{\"appId\": \"${SettingsImport.APP_ID}\"}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 2, \"fields\": {}}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1, " +
        "\"fields\": {\"Sync password\": {\"nested\": true}}}",
    )) {
      try {
        SettingsImport.parse(text)
        error("expected InvalidBundleException for: $text")
      } catch (expected: InvalidBundleException) {
        // one of the six malformed shapes above
      } catch (wrong: WrongAppException) {
        error("wrong-app rejection must not fire for: $text")
      }
    }
  }

  @Test
  fun scalarCoercion() {
    val parsed = SettingsImport.parse(bundle("\"futureFlag\": true, \"futureCount\": 3"))
    assertEquals("true", parsed.fields["futureFlag"])
    assertEquals("3", parsed.fields["futureCount"])
  }

  @Test
  fun applyWritesTheSameStoreTheSettingsCardWrites() {
    val settings = FakeSyncSettings()
    val parsed = SettingsImport.parse(
      bundle(
        "\"Sync server URL\": \"https://db.example.com\"," +
          "\"Sync database name\": \"ab-database\"," +
          "\"Sync username\": \"ab-user\"," +
          "\"Sync password\": \"pw-123\"," +
          "\"On-deck API URL\": \"https://api.example.com\"," +
          "\"On-deck API key\": \"key-1\"," +
          "\"Use SD card for downloads\": \"true\"," +
          "\"futureField\": \"ignored\"",
      ),
    )
    val applied = SettingsImport.apply(parsed, settings)
    // The field order inside the bundle is not part of the contract;
    // only the SET of applied fields is.
    assertEquals(
      setOf(
        "Sync server URL",
        "Sync database name",
        "Sync username",
        "Sync password",
        "On-deck API URL",
        "On-deck API key",
        "Use SD card for downloads",
      ),
      applied.toSet(),
    )
    assertEquals("true", settings.values["useSdCard"])
    assertEquals("https://db.example.com", settings.values["couchUrl"])
    assertEquals("ab-database", settings.values["couchDbName"])
    assertEquals("ab-user", settings.values["couchUser"])
    assertEquals("pw-123", settings.values["couchPassword"])
    assertEquals("https://api.example.com", settings.values["apiBaseUrl"])
    assertEquals("key-1", settings.values["apiKey"])
    assertTrue(settings.syncConfigured())
    assertTrue(settings.apiConfigured())
  }

  @Test
  fun fieldSectionsCoverEveryKnownField() {
    assertEquals(
      setOf(
        "Sync server URL",
        "Sync database name",
        "Sync username",
        "Sync password",
        "On-deck API URL",
        "On-deck API key",
        "Use SD card for downloads",
      ),
      SettingsImport.FIELD_SECTIONS.keys,
    )
    assertEquals(
      setOf("Playback sync", "On-deck catalog", "Downloads"),
      SettingsImport.FIELD_SECTIONS.values.toSet(),
    )
  }
}
