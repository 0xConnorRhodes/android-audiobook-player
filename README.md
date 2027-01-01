# Audiobook Player

Audiobook player for Android: chapters, bookmarks, sleep timer, skip
silence, clip export, Wear transport, and optional per-chapter position
sync over your own CouchDB.

The project began as a fork of Paul Woitaschek's Voice and is released
under the same GPL-3.0 licence (see LICENSE.md).

## What it does

- **Playback** — Media3/ExoPlayer playback of m4b/mp3/... audiobooks
  with embedded or sidecar chapter marks, per-book speed, auto rewind,
  and gapless chapter transitions. Single-file books with embedded
  chapters are played as a chapter list without re-encoding.
- **Library** — grid or list book overview, folder-based scanning (SAF),
  cover art, search, current-book resume.
- **Bookmarks** — per-book bookmarks, synced alongside positions.
- **Sleep timer** — manual and automatic (time-of-day window) sleep
  timers, including end-of-chapter stops.
- **Skip silence** — tunable silence skipping (silence kept / shortest
  pause, presets) applied in the audio chain while playing.
- **Clip export** — trim a book segment and export it as an m4a file.
- **Wear OS** — the phone's media session drives the watch's media card,
  including working skip forward/back for single-chapter books.
- **Position sync** — per-chapter playback positions and bookmarks sync
  through a CouchDB database you provide, so several devices stay in
  step. Off until you configure it.
- **On deck** — an optional server catalog ("on deck" books from your
  server, next-in-series queue) over its HTTP API. Off until you
  configure it.
- **Remote play** — an exported, signature-permission-protected
  activity that an external launcher can fire to resume the current
  book.
- **Diagnostics** — opt-in, local-only event/crash log (nothing leaves
  the device).

## Building

Needs JDK 21 and an Android SDK (platform 37; the Gradle wrapper pins
Gradle 9.6.1). With Nix, `nix-shell` in this repo provides both;
otherwise point `ANDROID_HOME` at your SDK and use your own JDK 21.

A machine-local config file is required before anything builds:

```
cp local.properties.example ~/.config/audiobook-player/local.properties
# then edit it: point audiobook.debugKeystore at a real keystore
```

It names the signing keystore for all build variants. It lives outside
the repository (never committed) and the build refuses to run without
it, so a checkout can never silently build against placeholder values.

```
./gradlew :app:assembleFreeDebug   # app/build/outputs/apk/free/debug/app-free-debug.apk
./gradlew testDebugUnitTest        # library module JVM tests
./gradlew :app:testFreeDebugUnitTest
```

## Settings import over ADB

The same settings bundle the sync & services card takes can be
applied over adb, so a script or agent can bootstrap a fresh install
without touching the screen. Two surfaces, both explicit component
only (no intent filters):

```sh
# silent path (needs the one-time grant; result bundle + logcat):
adb shell content call --uri content://com.connor.audiobook_player.adbimport \
    --method import --arg "$(cat settings-blob.json)"

# or the approval screen (field names only, one Import tap):
adb shell am start -n com.connor.audiobook_player/voice.app.adb.AdbImportActivity \
    --es content "$(cat settings-blob.json)"

adb logcat -d -s AdbSettingsImport
```

Only the adb shell (or root) can reach the silent path — a provider
call carries the sender's Binder uid and every other app is refused
outright — and it additionally needs the one-time grant ("Allow
future ADB imports without asking", Allow/Revoke in the import
section), flipped in person once. Without the grant the provider
refuses with `reason=needs_grant`, and the screen always shows the
field-names-only summary and the same one approval tap as the in-app
import. Values never reach the screen or the log; the content call
returns `result=applied|rejected`, `reason=…`, `fields=…` (sorted),
and `test.<section>=ok|fail`.

Threat model, plainly: ADB access on an unlocked, authorized device
is already game over for anything on it, so the gate is not against
adb itself — it is against every other app on the device (which can
never reach this surface) and against a rogue adb host applying
settings silently (which needs the grant, granted on the screen, in
person). Rotate a token, revoke the grant, and a stale host is back
to needing the tap.

## Server features

Nothing in the build talks to a server. The sync and on-deck features
are configured in the app under **Settings > Sync & services**, where
you enter the values for your own infrastructure:

- sync server URL, database name, username and password (CouchDB);
- on-deck API base URL and API key;
- a device name used in sync docs;
- the local diagnostics toggle.

The password and API key are stored Keystore-encrypted on the device;
the features stay off until their fields are filled in, and the values
survive app updates.

## TLS on old Android

Android 7.0 through 9 (API 24-28) cannot negotiate the TLS that
current server certificates are issued with: their platform stack
fails the handshake before any HTTP is sent, and their built-in root
store predates several current certificate authorities. On those
Android levels the app bundles a modern TLS stack instead:

- Conscrypt (`org.conscrypt:conscrypt-android`), inserted as the
  highest-priority security provider at app start, before anything can
  open a connection;
- the Mozilla root certificate set (the bundle Firefox ships, as
  published weekly by curl at <https://curl.se/ca/cacert.pem>),
  downloaded over HTTPS, verified against curl's published SHA-256
  file, stripped to bare certificate blocks, and shipped as
  `core/ui/src/main/assets/tls/mozilla-roots.pem` with the upstream
  bundle's checksum alongside in the `.sha256` sidecar. Every HTTP
  client the app builds (sync, on-deck, connection tests, cover
  downloads, image loads) anchors on exactly that set; hostname
  verification stays strict and there is no accept-all path anywhere.

On Android 10 (API 29) and above neither piece applies: the platform
TLS stack and root store stay in use exactly as they are.

The bundled roots go stale as authorities rotate. Refresh them by
running `scripts/refresh-mozilla-roots.sh`, which re-downloads the
curl bundle, verifies the publisher's checksum (a mismatch installs
nothing), strips the header the JVM certificate parser chokes on, and
replaces the asset and sidecar. Review the diff, then build and
release as usual; no code changes are needed.

## Releases and updates

Releases are built on the maintainer's machines (the version is
assigned from the highest version already published, the APK is signed
with the same key as the deployed app, and both facts are verified
before upload) and published as GitHub Releases here, with the APK
attached.
