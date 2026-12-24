# audiobook player (Android, Kotlin)

An audiobook player: chapters, bookmarks, a sleep timer, skip silence,
variable speed, clip export, a Wear OS transport, per-chapter
playback-position sync over CouchDB, an on-deck catalog API client, and
a signed-permission remote "play" command an external launcher can
fire. `applicationId com.connor.audiobook_player` (the install identity —
it must never change again, or installs stop being updates). Connor
moved it here from the inherited upstream `de.ph1b.audiobook` to match
his other apps' `com.connor.*` convention; that one-time move was a
fresh install, but from now on the id is frozen.

The project began as a fork of Paul Woitaschek's Voice and keeps its
GPL-3.0 licence; see README.md.

## Layout

```
app/                   # the app entry point, navigation, DI graph,
                       # RemoteCommandActivity (the signed-permission
                       # "play" trampoline an external launcher can fire)
core/                  # playback, scanner, data stores, strings, sync,
                       # sleep timer, logging, feature flags
features/              # settings, playback screen (clips, skip silence
                       # tuning), book overview (on deck), folder picker,
                       # bookmark, widget, cover, onboarding, sleep timer
plugins/               # the Gradle convention plugins (voice.app,
                       # voice.library, compose, ktlint)
scripts/android-e2e/   # e2e scenarios (lib.sh is the shared helper
                       # library; fixtures are fully local: a fake
                       # CouchDB, a synthesized media library, a loopback
                       # http server)
scripts/bin/run-checks # the push gate: the repo-local no-fabricated-
                       # timeline check plus a thin pointer to the
                       # central check suite
```

## Invariants worth keeping

- `applicationId com.connor.audiobook_player` and the signing key are
  the install identity: changing either turns every update into a
  fresh install and wipes on-device data. The id follows Connor's
  `com.connor.*` convention for his own apps; the inherited
  `de.ph1b.audiobook` is gone except where settings import still
  accepts old bundles (SettingsImport.LEGACY_APP_IDS).
- The build bakes no server settings. CouchDB sync and the on-deck API
  are user-entered in Settings > Sync & services (password/API key
  Keystore-encrypted); anything that needs a server must follow that
  pattern, not add a BuildConfig field.
- Telemetry (core/sync Telemetry.kt) has no network client: events and
  crash records go to files/telemetry/events.jsonl on the device only,
  behind the off-by-default Settings toggle.
- Sync is best-effort and stays a no-op until the settings are filled
  in; pushes are fire-and-forget with only the newest position queued,
  and the local position stays authoritative.
- Production code never fabricates a media3 Timeline (or its
  Window/Period): the Wear companion's bridged-session recompute only
  credits real playlist windows, so a hand-built timeline greys out the
  watch's skip forward (the v78 defect). Sentinels are real playlist
  items; test sources may use Media3's test fakes. Enforced by
  scripts/bin/check-no-fabricated-timeline on every push.
- The e2e fixtures are fully local (127.0.0.1 over adb reverse); a
  scenario that reaches any real server is a bug.

## Working on it

The machine-local build config (`~/.config/audiobook-player/
local.properties`, template: `local.properties.example`) carries the
signing keystore; the build fails while it is missing.

```
./gradlew :app:assembleFreeDebug        # the shipping APK
./gradlew testDebugUnitTest             # the JVM suite (libraries)
./gradlew :app:testFreeDebugUnitTest    # the app module's suite
scripts/bin/run-checks                  # the push gate (full check on demand)
```

JDK 21 is required (AGP 9.x). `shell.nix` pins a JDK and an Android SDK
matching the wrapper's Gradle for reproducible builds:

```
nix-shell --run './gradlew :app:assembleFreeDebug'
```

Version lives in `version.properties` at the repo root (untracked
machine-local build state; releases stamp it through the estate's
release tooling, which also commits the changelog entry). Without it a
local build falls back to a low development versionCode.

Changelog: CHANGELOG.org, newest first, one entry per shipped change.
