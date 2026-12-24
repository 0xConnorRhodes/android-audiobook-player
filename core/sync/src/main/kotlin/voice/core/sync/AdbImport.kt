package voice.core.sync

import android.content.Context

/**
 * ADB settings import: the same settings bundle the in-app import
 * takes, delivered straight to the app over adb, so a script or agent
 * can bootstrap a device without touching the screen. Two exported
 * surfaces in the app module (explicit component only — no intent
 * filters):
 *
 *  - `AdbImportProvider`, driven with `adb shell content call --uri
 *    content://com.connor.audiobook_player.adbimport --method import --arg
 *    '<blob json>'`. A provider call carries the sender's Binder uid,
 *    so the provider can VERIFY the caller: only the adb shell (2000)
 *    or root (0) gets anything, every other app is refused outright.
 *    With the one-time grant on, this is the silent path: apply +
 *    probe with no screen and no tap; the outcome comes back as the
 *    call's result bundle (and to logcat). Without the grant it
 *    refuses with reason=needs_grant.
 *  - `AdbImportActivity`, driven with `adb shell am start --es
 *    content '<blob json>'`. The screen twin of the in-app import:
 *    field-names-only summary, one approval tap (plus the "Allow
 *    future ADB imports" checkbox that arms the grant), raw results.
 *    An activity cannot verify who started it (the launching uid is
 *    only reliably visible to the system, not the launched app), so
 *    this surface NEVER applies silently — the tap is the gate.
 *
 * Security model (README, "Settings import over ADB"):
 *
 *  - The silent path needs BOTH a verified adb caller (provider) and
 *    the one-time grant ("Allow future ADB imports without asking",
 *    flipped on the activity's approval screen or toggled in the
 *    import section). Revoke any time; the silent path is refused
 *    until it is armed again.
 *  - The tap path writes nothing until the Import button; a refused
 *    blob (another app's id, malformed, no known fields) shows its
 *    raw reason and writes nothing.
 *  - Secrets never reach the screen or the log: summaries name
 *    fields, results name sections plus the raw probe outcome the
 *    section's own Test connection button would show. A malformed
 *    file's error is shown raw on screen (it may quote the file) but
 *    the logcat line carries the reason only.
 *
 * Result over adb: the provider call's result bundle
 * (result=applied|rejected, reason=…, fields=… sorted,
 * test.<section>=ok|fail) and logcat, tag AdbSettingsImport, lines
 * "RESULT APPLIED fields=a,b" / "TEST <section> ok|fail" /
 * "RESULT REJECTED reason=...". After the command,
 * `adb logcat -d -s AdbSettingsImport` reads them back.
 *
 * Pure (no Android types) so the gate's security legs are plain JVM
 * unit tests; the uid constants are the well-known shell (2000) and
 * root (0) values.
 */
public object AdbImport {

  public const val TAG: String = "AdbSettingsImport"
  public const val EXTRA_CONTENT: String = "content"
  public const val EXTRA_PATH: String = "path"
  public const val UID_SHELL: Int = 2000
  public const val UID_ROOT: Int = 0

  private const val PREFS_FILE: String = "adb_import"
  private const val KEY_APPROVED: String = "approved"

  /** The one-time grant: the verified adb provider may import
   *  without any screen. Revoking (import section, or the activity's
   *  checkbox) returns the app to the tap path. Lives in its own
   *  prefs file — outside the settings store — so granting or
   *  revoking never touches connection values, and a settings import
   *  can never grant itself. */
  public fun approved(context: Context): Boolean =
    context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
      .getBoolean(KEY_APPROVED, false)

  public fun setApproved(context: Context, value: Boolean) {
    context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)
      .edit().putBoolean(KEY_APPROVED, value).commit()
  }

  /** The uids an adb-driven call carries: the shell, or root when
   *  the command ran through su. Everything else is refused. */
  public fun isAdbCaller(uid: Int): Boolean =
    uid == UID_SHELL || uid == UID_ROOT

  /** What one import attempt does. Pure, so the security legs are
   *  unit tests: a valid blob applies (silently only through the
   *  uid-verified provider with the grant on), another app's blob
   *  is refused by name, a malformed blob is refused, and neither
   *  the grant-less provider nor the untapped activity writes
   *  anything. [fromVerifiedAdb] is true only when the caller's
   *  identity was already checked (the provider's Binder uid). */
  public sealed class Gate {
    /** Parse ok; apply now ([silent] when no tap is needed). */
    public data class Ready(val bundle: ImportBundle, val silent: Boolean) : Gate()

    /** Parse ok; show the summary and wait for the approval tap. */
    public data class Confirm(val bundle: ImportBundle) : Gate()

    /** Refused: nothing was written. [detail] is shown raw on
     *  screen; [logDetail] is safe for logcat (null when the
     *  detail could quote blob contents). */
    public data class Refused(
      val reason: String,
      val detail: String,
      val logDetail: String?,
    ) : Gate()
  }

  public fun gate(fromVerifiedAdb: Boolean, blobText: String?, approved: Boolean): Gate {
    if (blobText.isNullOrEmpty()) {
      return Gate.Refused(
        "no_blob",
        "No settings blob. Start the activity (or call the provider) " +
          "with --es content \"$(cat blob.json)\" (or --es path <file>).",
        null,
      )
    }
    val parsed = try {
      SettingsImport.parse(blobText)
    } catch (e: WrongAppException) {
      // The message names app ids only — safe to log.
      val msg = e.message ?: "This settings file is for another app."
      return Gate.Refused("wrong_app", msg, msg)
    } catch (e: InvalidBundleException) {
      // The parse error may quote the file; screen only.
      return Gate.Refused(
        "malformed",
        e.message ?: "Not a settings bundle.",
        null,
      )
    }
    val known = parsed.fields.keys.any { SettingsImport.FIELD_SECTIONS.containsKey(it) }
    if (!known) {
      val msg = "No fields this app uses."
      return Gate.Refused("no_known_fields", msg, msg)
    }
    return when {
      fromVerifiedAdb && approved -> Gate.Ready(parsed, silent = true)
      fromVerifiedAdb -> Gate.Refused(
        "needs_grant",
        "ADB import is not armed. Open this app's import screen and " +
          "approve once with \"Allow future ADB imports without " +
          "asking\", or use am start on .AdbImportActivity to tap " +
          "the approval there.",
        null,
      )
      else -> Gate.Confirm(parsed)
    }
  }

  /** Applies and probes. probe=false skips the connection probes
   *  (unit tests: no network); the ADB surfaces always probe. The
   *  probes are the exact calls the import row makes after its
   *  approval tap — one implementation, shared by the in-app import
   *  and both ADB surfaces so they can never drift. */
  public suspend fun applyAndProbe(
    syncSettings: SyncSettings,
    connectionTester: ConnectionTester,
    bundle: ImportBundle,
    probe: Boolean = true,
  ): Pair<List<String>, List<ImportSectionResult>> {
    val applied = SettingsImport.apply(bundle, syncSettings)
    val tests = if (probe) probeSections(syncSettings, connectionTester, applied) else emptyList()
    return applied to tests
  }

  /** The per-section probes for the applied fields: the section's
   *  own Test connection call, with the raw outcome. Sections the
   *  import did not fill are not probed. */
  public suspend fun probeSections(
    syncSettings: SyncSettings,
    connectionTester: ConnectionTester,
    applied: List<String>,
  ): List<ImportSectionResult> {
    val results = mutableListOf<ImportSectionResult>()
    val sections = applied.mapNotNull { SettingsImport.FIELD_SECTIONS[it] }.toSet()
    if ("Playback sync" in sections) {
      val detail = if (!syncSettings.syncConfigured()) {
        "Failed: sync server URL, database name, username, and password are all needed."
      } else {
        when (val r = connectionTester.testSync(
          syncSettings.couchUrl.value,
          syncSettings.couchDbName.value,
          syncSettings.couchUser.value,
          syncSettings.couchPassword.value,
        )) {
          is ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
          is ConnectionTestResult.Failure -> r.message
        }
      }
      results += ImportSectionResult(
        "Playback sync",
        detail.startsWith("OK"),
        detail,
      )
    }
    if ("On-deck catalog" in sections) {
      val detail = if (!syncSettings.apiConfigured()) {
        "Failed: on-deck API URL and key are both needed."
      } else {
        when (val r = connectionTester.testOnDeck(
          syncSettings.apiBaseUrl.value,
          syncSettings.apiKey.value,
        )) {
          is ConnectionTestResult.Success -> "OK (HTTP ${r.code})"
          is ConnectionTestResult.Failure -> r.message
        }
      }
      results += ImportSectionResult(
        "On-deck catalog",
        detail.startsWith("OK"),
        detail,
      )
    }
    return results
  }
}
