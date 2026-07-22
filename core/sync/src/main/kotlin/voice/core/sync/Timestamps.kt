package voice.core.sync

import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

/**
 * Parse an ISO-8601 instant from a CouchDB progress doc's `updatedAt` field.
 *
 * The sync clients write timestamps in two different (but both valid ISO-8601)
 * shapes:
 *  - Android (`java.time.Instant.toString`): `2026-07-15T01:19:54.766027Z`
 *  - Emacs / mpv Lua (manual format):        `2026-07-22T20:46:10+00:00`
 *
 * String-comparing these is **wrong** once the two fall in the same whole-second
 * window, because the trailing characters differ: `"...10+00:00"` vs
 * `"...10.500Z"` — `'+'` (0x2B) sorts *before* `'.'` (0x2E), so a genuinely-newer
 * Emacs timestamp gets treated as older and the local (Android) copy wins.
 * Always parse to an [Instant] and compare numerically instead.
 */
public fun parseSyncTimestamp(raw: String): Instant? {
  if (raw.isBlank()) return null
  // OffsetDateTime.parse uses ISO_OFFSET_DATE_TIME, which accepts both the
  // `Z` and the `+00:00` offset spellings as well as optional fractional seconds.
  return try {
    OffsetDateTime.parse(raw).toInstant()
  } catch (e: DateTimeParseException) {
    try {
      Instant.parse(raw)
    } catch (e2: DateTimeParseException) {
      null
    }
  }
}

/**
 * True when [remoteUpdatedAt] (a CouchDB `updatedAt` string) is strictly newer
 * than [localLastPlayedAt] (the local book's `lastPlayedAt`).
 *
 * A blank or unparseable remote timestamp is treated as "not newer" so a
 * malformed/missing doc can never clobber fresh local state.
 */
public fun isRemoteNewer(remoteUpdatedAt: String, localLastPlayedAt: Instant): Boolean {
  val remote = parseSyncTimestamp(remoteUpdatedAt) ?: return false
  return remote.isAfter(localLastPlayedAt)
}
