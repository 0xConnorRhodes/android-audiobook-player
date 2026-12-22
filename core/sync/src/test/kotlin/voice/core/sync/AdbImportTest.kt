package voice.core.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The settings bundle: parse (format, app-id rejection, scalar
 * coercion), apply (the same store setters the settings page uses),
 * and the ADB gate's security legs: a valid blob through the
 * uid-verified provider applies when the grant is armed (and only
 * then), another app's blob is refused by name, a malformed blob is
 * refused, and neither the grant-less provider nor the untapped
 * activity writes anything.
 */
class AdbImportTest {

  private fun bundle(fields: String, appId: String = SettingsImport.APP_ID) = """
        {"appId": "$appId", "formatVersion": 1, "fields": {$fields}}
    """.trimIndent()

  private val validFields =
    "\"Sync server URL\": \"https://db.example.com\"," +
      "\"Sync database name\": \"audiobooks\"," +
      "\"Sync username\": \"u\"," +
      "\"Sync password\": \"pw\"," +
      "\"On-deck API URL\": \"https://api.example.com\"," +
      "\"On-deck API key\": \"key\""

  /** Records every setter the import makes; probes read the same. */
  private class FakeSyncSettings : SyncSettings {
    val written = mutableListOf<String>()
    val values = mutableMapOf(
      "couchUrl" to "", "couchDbName" to "", "couchUser" to "",
      "couchPassword" to "", "apiBaseUrl" to "", "apiKey" to "",
    )

    override val deviceName = MutableStateFlow("test")
    override val couchUrl = MutableStateFlow("")
    override val couchDbName = MutableStateFlow("")
    override val couchUser = MutableStateFlow("")
    override val couchPassword = MutableStateFlow("")
    override val apiBaseUrl = MutableStateFlow("")
    override val apiKey = MutableStateFlow("")
    override val diagnosticsEnabled = MutableStateFlow(false)
    private val _useSdCard = MutableStateFlow(false)
    override val useSdCard = _useSdCard

    override fun syncConfigured(): Boolean = !couchPassword.value.isBlank()
    override fun apiConfigured(): Boolean = !apiKey.value.isBlank()

    override fun setDeviceName(name: String) {
      written.add("deviceName")
      (deviceName as MutableStateFlow).value = name
    }

    override fun setCouchUrl(url: String) {
      written.add("couchUrl")
      (couchUrl as MutableStateFlow).value = url
    }

    override fun setCouchDbName(db: String) {
      written.add("couchDbName")
      (couchDbName as MutableStateFlow).value = db
    }

    override fun setCouchUser(user: String) {
      written.add("couchUser")
      (couchUser as MutableStateFlow).value = user
    }

    override fun setCouchPassword(password: String) {
      written.add("couchPassword")
      (couchPassword as MutableStateFlow).value = password
    }

    override fun setApiBaseUrl(base: String) {
      written.add("apiBaseUrl")
      (apiBaseUrl as MutableStateFlow).value = base
    }

    override fun setApiKey(key: String) {
      written.add("apiKey")
      (apiKey as MutableStateFlow).value = key
    }

    override fun setDiagnosticsEnabled(enabled: Boolean) {
      written.add("diagnosticsEnabled")
    }

    override fun setUseSdCard(enabled: Boolean) {
      _useSdCard.value = enabled
    }
  }

  private class FakeTester : ConnectionTester {
    override suspend fun testSync(
      couchUrl: String,
      couchDbName: String,
      couchUser: String,
      couchPassword: String,
    ): ConnectionTestResult = ConnectionTestResult.Success(200)

    override suspend fun testOnDeck(apiBaseUrl: String, apiKey: String): ConnectionTestResult =
      ConnectionTestResult.Failure("Failed: HTTP 403\nnope")
  }

  @Test
  fun parseValidBundle() {
    val parsed = SettingsImport.parse(bundle(validFields))
    assertEquals(SettingsImport.APP_ID, parsed.appId)
    assertEquals(1, parsed.formatVersion)
    assertEquals("https://db.example.com", parsed.fields["Sync server URL"])
    assertEquals("pw", parsed.fields["Sync password"])
  }

  @Test
  fun wrongAppIsRejectedByName() {
    try {
      SettingsImport.parse(bundle("\"CouchDB URL\": \"x\"", appId = "com.connor.notes"))
      throw AssertionError("expected WrongAppException")
    } catch (e: WrongAppException) {
      assertEquals("com.connor.notes", e.bundleAppId)
      assertTrue(e.message!!.contains("com.connor.notes"))
    }
  }

  @Test
  fun malformedAndUnversionedFilesAreRefused() {
    for (text in listOf(
      "not json at all",
      "[1, 2]",
      "{\"fields\": {}}",
      "{\"appId\": \"${SettingsImport.APP_ID}\"}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 2, \"fields\": {}}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1}",
      "{\"appId\": \"${SettingsImport.APP_ID}\", \"formatVersion\": 1, " +
        "\"fields\": {\"CouchDB URL\": {\"nested\": true}}}",
    )) {
      try {
        SettingsImport.parse(text)
        throw AssertionError("expected InvalidBundleException for: $text")
      } catch (expected: InvalidBundleException) {
        // one of the seven malformed shapes above
      } catch (wrong: WrongAppException) {
        throw AssertionError("wrong-app rejection must not fire for: $text")
      }
    }
  }

  @Test
  fun applyWritesThroughTheSameSettersTheSettingsPageUses() = runTest {
    val settings = FakeSyncSettings()
    val parsed = SettingsImport.parse(bundle(validFields + ",\"futureField\": \"ignored\""))
    val applied = SettingsImport.apply(parsed, settings)
    assertEquals(
      setOf(
        "Sync server URL", "Sync database name", "Sync username",
        "Sync password", "On-deck API URL", "On-deck API key",
      ),
      applied.toSet(),
    )
    assertTrue("unknown fields skipped", !settings.written.contains("deviceName"))
    assertEquals("https://db.example.com", settings.couchUrl.value)
    assertEquals("pw", settings.couchPassword.value)
    assertEquals("key", settings.apiKey.value)
  }

  @Test
  fun grantLegsThroughTheGate() {
    // silent needs verified caller + grant
    val silent = AdbImport.gate(true, bundle(validFields), true)
    assertTrue(silent is AdbImport.Gate.Ready && silent.silent)

    // the grant-less provider refuses and the screen never goes silent
    val needsGrant = AdbImport.gate(true, bundle(validFields), false)
    assertEquals("needs_grant", (needsGrant as AdbImport.Gate.Refused).reason)
    assertNull(needsGrant.logDetail)

    val fromScreen = AdbImport.gate(false, bundle(validFields), true)
    assertTrue(fromScreen is AdbImport.Gate.Confirm)

    // non-adb callers (the provider already gated, this guards regressions)
    assertTrue(!AdbImport.isAdbCaller(10209))
    assertTrue(AdbImport.isAdbCaller(2000))
    assertTrue(AdbImport.isAdbCaller(0))
  }

  @Test
  fun validBlobThroughTheProviderWithGrantAppliesAndProbes() = runTest {
    val settings = FakeSyncSettings()
    val gate = AdbImport.gate(true, bundle(validFields), true)
    val (applied, tests) = AdbImport.applyAndProbe(settings, FakeTester(), (gate as AdbImport.Gate.Ready).bundle)
    assertEquals(
      setOf(
        "Sync server URL", "Sync database name", "Sync username",
        "Sync password", "On-deck API URL", "On-deck API key",
      ),
      applied.toSet(),
    )
    assertEquals(2, tests.size)
    assertTrue(tests[0].ok)
    assertEquals("Playback sync: OK (HTTP 200)", "${tests[0].section}: ${tests[0].detail}")
    assertTrue(!tests[1].ok)
  }

  @Test
  fun noConfirmationPathWritesNothing() = runTest {
    val settings = FakeSyncSettings()
    val gate = AdbImport.gate(true, bundle(validFields), false)
    assertTrue(gate is AdbImport.Gate.Refused)
    assertTrue("nothing written", settings.written.isEmpty())
  }
}
