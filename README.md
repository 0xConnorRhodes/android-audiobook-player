# Audiobook Player

An Android audiobook player: chapters, bookmarks, sleep timer, skip
silence, clip export, a Wear OS transport, and optional per-chapter
playback-position sync over your own CouchDB.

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

## Releases and updates

Releases are built on the maintainer's machines (the version is
assigned from the highest version already published, the APK is signed
with the same key as the deployed app, and both facts are verified
before upload) and published as GitHub Releases here, with the APK
attached.
