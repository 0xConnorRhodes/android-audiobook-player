#!/usr/bin/env bash
# audiobook_player: tapping the playback notification must land on the player
# directly — no book-list detour, no sheet slide-up.
#
# Entry points that mean "open the current book" (the media notification's
# content intent, backed by MainActivity.goToBookIntent) launch MainActivity
# with the niGotoBook extra. The bug this guards against: when the task was
# gone (user swiped the app from recents / process restart), a cold activity
# start built the stack [BookOverview, Playback] and composed the playback
# sheet from Hidden — the user watched the book list first, then a slide-up
# onto the player. On a recreated activity the saveable back stack could even
# win over the intent (list-only, no playback at all).
#
#   1. start playing the fixture book, go home
#   2. warm tap: recreate a live activity — player must show (burst frames kept)
#   3. BACK to the list, tap again — restored-stack re-anchor path
#   4. BACK out of the app entirely (task removed, playback continues) —
#      COLD tap: the actual bug path. Pixel-asserts the burst frames: once
#      the launch transition settles, the player must cover the screen
#      immediately — no list frame, no partial sheet frame.
#   5. swipe-down on the direct-entry player must still dismiss to the library
#   6. BACK out again, then launch from the HOME-SCREEN ICON while playing —
#      the player must show here too (icon launch == notification launch).
#
# animator_duration_scale stays at 1 (Compose honors it — the M3 sheet slide
# is invisible at 0, which would neuter the cold-path assertion); only the
# window/transition scales are zeroed (uiautomator needs idle trees).
#
# Artifacts: shade screenshots, burst frames and screenrecord mp4s land in
# $E2E_OUT for visual review.
#
# Standalone run (multi-flavor app; build :app:assembleFreeDebug first):
#   ANDROID_SERIAL=emulator-5554 E2E_OUT=/tmp/ab-notif \
#     AB_APK=/path/to/app-free-debug.apk \
#     bash scripts/android-e2e/audiobook_player/40-notification-launch.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

notif_diag() { echo "[ab-notif] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# Center of the first node matching $1, as "x y". Empty when not found.
# Checks text AND content-desc, exact match preferred over substring (a
# substring hit grabs notification subtext / dialog copy instead of the title).
dump_and_find() {
  e2e_dump | E2E_T="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
exact = None
contains = None
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    dm = re.search(r" content-desc=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    texts = [tm.group(1) if tm else "", dm.group(1) if dm else ""]
    center = (int((int(bm.group(1)) + int(bm.group(3))) // 2), int((int(bm.group(2)) + int(bm.group(4))) // 2))
    if any(t.lower() == target for t in texts) and exact is None:
        exact = center
    if any(target in t.lower() for t in texts) and contains is None:
        contains = center
print(*(exact or contains or ()))'
}

tap_text() { # TEXT — poll for a node containing TEXT (up to 20s), tap it
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  notif_diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 3
}

NOTIF_TAP_X=540
NOTIF_TAP_Y=759

open_notification_and_tap_title() { # — expand shade, record, tap the media notification
  adb_e shell cmd statusbar expand-notifications >/dev/null
  sleep 2.5
  # No uiautomator here on purpose: while a book plays, the Android 13+ media
  # notification's progress bar ticks every second and the shade's a11y tree
  # never reaches idle ("could not get idle state"). On this fixture AVD the
  # playing media notification is the only notification, directly under the
  # QS tiles at [44,506][1036,1012] — the tap lands on its body, which is the
  # content intent we want (verified: the shade screenshot artifact).
  e2e_screenshot shade-open
  # Start the recorder covering the tap → launch window. Its indicator lands
  # in the status bar (visible in the video — harmless).
  adb_e shell rm -f /data/local/tmp/e2e_notif.mp4 >/dev/null 2>&1
  adb_e shell "screenrecord --time-limit 12 /data/local/tmp/e2e_notif.mp4" </dev/null >/dev/null 2>&1 &
  sleep 1.5
  notif_diag "tapping notification body at $NOTIF_TAP_X,$NOTIF_TAP_Y (screenrecord covers this)"
  adb_e shell input tap $NOTIF_TAP_X $NOTIF_TAP_Y
  sleep 1
  adb_e shell cmd statusbar collapse >/dev/null 2>&1 || true
}

# --- install + fresh app state + book fixture ----------------------------------
adb_e install -r "$APK" >/dev/null
adb_e shell am force-stop "$PKG" >/dev/null
# uiautomator dumps come back with an empty a11y tree while any animation is
# running (Compose screens never reach uiautomator's idle state); kill window
# and transition scales. animator_duration_scale STAYS at 1: Compose honors
# it, and the M3 sheet slide must stay observable for the cold-path check.
for s in window_animation_scale transition_animation_scale; do
  adb_e shell settings put global $s 0 >/dev/null
done
adb_e shell settings put global animator_duration_scale 1 >/dev/null
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
# Unique book directory per run: the system's media-session resumption record
# survives pm clear, so a reused book "resumes" at the previous run's end
# position and Play finishes instantly. A fresh book has no record to match.
BOOK="TestBook-$$"
# Wipe the fixture root: earlier runs' books otherwise re-import and their
# stale list rows win the exact-match tap (their resumption position sits at
# the end, so Play finishes instantly).
adb_e shell rm -rf /sdcard/Audiobooks/* >/dev/null
adb_e shell mkdir -p "/sdcard/Audiobooks/$BOOK"
# Push unconditionally (cached wav).
[ -f /tmp/e2e_tone2400.wav ] || {
    python3 - <<'EOF'
import wave, math, struct
# 441 Hz at 44100 = exactly 100 samples per period: precompute one period and
# tile it — a per-sample python loop over 2400s of audio takes minutes.
period = [int(22000 * math.sin(2 * math.pi * i / 100)) for i in range(100)]
n = 44100 * 2400
frames = struct.pack("<" + "h" * 100, *period) * (n // 100)
w = wave.open("/tmp/e2e_tone2400.wav", "w")
w.setnchannels(1); w.setsampwidth(2); w.setframerate(44100)
w.writeframes(frames); w.close()
EOF
}
adb_e push /tmp/e2e_tone2400.wav "/sdcard/Audiobooks/$BOOK/tone.wav" >/dev/null

adb_e shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
# onboarding: Choose audiobook folder -> Add -> Folder -> SAF: Audiobooks -> USE THIS FOLDER -> ALLOW
C=$(dump_and_find "Allow"); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
step() { tap_text "$1"; sleep 1; }
step "Choose audiobook folder"
step "Add"
step "Folder"    # Voice asks: single file or folder as book?
step "Audiobooks"
step "USE THIS FOLDER"
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 3
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 6
step "Add"   # confirm book-root mode
sleep 8
e2e_wait_text "TestBook" 30 || { echo "e2e: FAIL — book not in library after import" >&2; exit 1; }

# --- 1. open the book, start playback -------------------------------------------
tap_text "TestBook"   # opens the playback sheet over the list
sleep 2
tap_text "Play"   # FAB desc: Play (stopped) / Pause (playing)
sleep 2
# playing=true flips the FAB's content-desc to Pause
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started (no Pause control)" >&2; e2e_screenshot fail-not-playing; exit 1; }
notif_diag "playback started"

# Luminance strips of a screenshot: mean 0-255 over horizontal strips at 5,
# 30, 55, 75, 90% height. Pure-python PNG decode (no PIL on any build host);
# screencaps are 8-bit RGBA non-interlaced. Prints "s5 s30 s55 s75 s90".
# Vertical profile of dark pixels (the cover art is the only large dark
# region): prints "dark_frac dark_cy" — the fraction of sampled pixels darker
# than 100 luminance and their mean height as a fraction of the screen.
# Pure-python PNG decode (no PIL on any build host); screencaps are 8-bit
# RGBA non-interlaced.
dark_profile() { # FILE
  python3 - "$1" <<'PYEOF'
import struct, sys, zlib
def decode(fn):
    data = open(fn,'rb').read()
    pos = 8; w=h=None; ct=6; idat=b''
    while pos < len(data):
        ln, typ = struct.unpack('>I4s', data[pos:pos+8])
        chunk = data[pos+8:pos+8+ln]
        if typ==b'IHDR': w,h,bd,ct = struct.unpack('>IIBB', chunk[:10])
        elif typ==b'IDAT': idat += chunk
        pos += 12+ln
    raw = zlib.decompress(idat)
    bpp = 4 if ct==6 else 3
    out = bytearray(w*h*bpp); prev = bytearray(w*bpp); p = 0
    for y in range(h):
        f = raw[p]; p += 1
        line = bytearray(raw[p:p+w*bpp]); p += w*bpp
        if f==1:
            for i in range(bpp, len(line)): line[i] = (line[i]+line[i-bpp])&255
        elif f==2:
            for i in range(len(line)): line[i] = (line[i]+prev[i])&255
        elif f==3:
            for i in range(len(line)):
                a = line[i-bpp] if i>=bpp else 0
                line[i] = (line[i]+((a+prev[i])>>1))&255
        elif f==4:
            for i in range(len(line)):
                a = line[i-bpp] if i>=bpp else 0
                b = prev[i]; c = prev[i-bpp] if i>=bpp else 0
                pp = a+b-c; pa=abs(pp-a); pb=abs(pp-b); pc=abs(pp-c)
                pr = a if (pa<=pb and pa<=pc) else (b if pb<=pc else c)
                line[i] = (line[i]+pr)&255
        out[y*w*bpp:(y+1)*w*bpp] = line; prev = line
    return w,h,out,bpp
w,h,px,bpp = decode(sys.argv[1])
def lum(x, y):
    o=(y*w+x)*bpp
    return 0.299*px[o]+0.587*px[o+1]+0.114*px[o+2]
n = dark = 0; sy = 0; tot = 0
for y in range(150, h-150, 24):
    for x in range(100, w-100, 24):
        n += 1
        l = lum(x, y)
        tot += l
        if l < 100:
            dark += 1
            sy += y
frac = dark / n
cy = (sy / dark) / h if dark else 0.0
mean = tot / n
print(f'{frac:.3f} {cy:.3f} {mean:.0f}')
PYEOF
}

# The cold-tap assertion: after the launch transition settles, every captured
# frame must already show the player covering the screen. The player page is
# identified by its large dark cover block centered in the upper-middle of
# the screen (dark_cy 0.28-0.75, >=10% dark samples) on a light page (mean
# >= 100 — frames of the dark shade or the launch transition are skipped).
# A list detour shows as light frames (its cover thumbnails are ~1% of
# pixels); a sheet mid-slide pushes the dark block into the bottom quarter
# (dark_cy > 0.78). One light frame is tolerated — that is the activity
# window of the launch itself, dimmed or not.
assert_no_detour() { # FILE LIST (glob expanded by the caller)
  local f prof n=0 light_count=0
  for f in "$@"; do
    [ -f "$f" ] || continue
    n=$((n + 1)); [ "$n" -gt 14 ] && break
    prof=$(dark_profile "$f") || continue
    read -r FRAC CY MEAN <<< "$prof"
    if python3 -c "import sys; sys.exit(0 if $MEAN < 100 else 1)"; then
      continue  # dark shade / launch-transition frame
    fi
    if python3 -c "import sys; sys.exit(0 if $FRAC < 0.10 else 1)"; then
      light_count=$((light_count + 1))
      if [ "$light_count" -ge 2 ]; then
        echo "e2e: FAIL — $f: second light frame — a page without the player was visible" >&2
        return 1
      fi
      continue
    fi
    if python3 -c "import sys; sys.exit(0 if $CY > 0.78 else 1)"; then
      echo "e2e: FAIL — $f: dark block in the bottom quarter — the player was captured mid-slide" >&2
      return 1
    fi
    if python3 -c "import sys; sys.exit(0 if 0.28 <= $CY <= 0.75 else 1)"; then
      notif_diag "no-detour: player covers the screen at $f (dark $FRAC @ $CY, mean $MEAN)"
      return 0
    fi
  done
  echo "e2e: FAIL — no settled player frame in the capture window" >&2
  return 1
}

# --- 2. home, then record the notification tap ----------------------------------
adb_e shell input keyevent 3   # HOME
sleep 2

open_notification_and_tap_title

# burst-capture the launch window (~4s: cold/warm activity start + sheet birth)
for i in $(seq 1 10); do
  adb_e exec-out screencap -p > "$E2E_OUT/burst-$(printf '%02d' $i).png" 2>/dev/null
  sleep 0.35
done

# --- 3. deterministic: player screen is shown ------------------------------------
e2e_wait_text "More" 30 || { echo "e2e: FAIL — player screen not shown after notification tap" >&2; exit 1; }
if ! e2e_dump | grep -q 'class="android.widget.SeekBar"'; then
  echo "e2e: FAIL — player screen lacks its seek bar" >&2
  e2e_screenshot fail-no-seekbar
  exit 1
fi
notif_diag "player screen shown after notification tap"
e2e_screenshot 01-player-after-notification

# let the recorder hit its time limit and pull the video
adb_e shell "while pgrep -f 'screenrecord.*e2e_noti[f]' >/dev/null; do sleep 1; done" >/dev/null 2>&1
adb_e pull /data/local/tmp/e2e_notif.mp4 "$E2E_OUT/notification-tap.mp4" >/dev/null
notif_diag "video saved: $E2E_OUT/notification-tap.mp4"

# --- 4. BACK from the player returns to the book list ----------------------------
adb_e shell input keyevent 4   # BACK dismisses the sheet
sleep 2
e2e_wait_text "TestBook" 15 || { echo "e2e: FAIL — BACK from player did not show the book list" >&2; exit 1; }
notif_diag "sheet dismissed to list"
e2e_screenshot 02-list-after-back

# --- 5. second notification tap from the list (restored-stack path) --------------
adb_e shell input keyevent 3   # HOME
sleep 2
open_notification_and_tap_title
for i in $(seq 1 10); do
  adb_e exec-out screencap -p > "$E2E_OUT/burst2-$(printf '%02d' $i).png" 2>/dev/null
  sleep 0.35
done
e2e_wait_text "More" 30 || { echo "e2e: FAIL — second notification tap did not reach the player" >&2; exit 1; }
[ -n "$(e2e_dump | grep 'class="android.widget.SeekBar"')" ] || { echo "e2e: FAIL — second tap: no seek bar" >&2; exit 1; }
notif_diag "second notification tap reached the player (re-anchored restored stack)"
e2e_screenshot 03-player-after-second-tap

adb_e shell "while pgrep -f 'screenrecord.*e2e_noti[f]' >/dev/null; do sleep 1; done" >/dev/null 2>&1
adb_e pull /data/local/tmp/e2e_notif.mp4 "$E2E_OUT/notification-tap-second.mp4" >/dev/null || true

# --- 6. COLD tap: the actual bug path -------------------------------------------
# Back out of the app entirely: the activity finishes and the task is removed
# while the playback FGS keeps playing and the notification stays. The next
# notification tap is a cold activity start with no saved instance state —
# pre-fix this drew the book list first and slid the sheet up over it.
adb_e shell input keyevent 4   # BACK: player -> list
sleep 2
e2e_wait_text "TestBook" 15 || { echo "e2e: FAIL — BACK from player did not show the book list" >&2; exit 1; }
adb_e shell input keyevent 4   # BACK: list -> activity finishes
sleep 3
if [ "$(adb_e shell dumpsys activity activities 2>/dev/null | grep -c voice.app.MainActivity)" != "0" ]; then
  echo "e2e: FAIL — activity did not finish; cold-tap phase would not be cold" >&2
  e2e_screenshot fail-still-alive
  exit 1
fi
if ! adb_e shell dumpsys media_session 2>/dev/null | grep -q 'state=PLAYING'; then
  echo "e2e: FAIL — playback stopped after backing out; the notification would not be visible" >&2
  e2e_screenshot fail-not-playing-cold
  exit 1
fi
notif_diag "cold state: activity gone, playback running"

adb_e shell input keyevent 3   # HOME (already home, idempotent)
sleep 2
open_notification_and_tap_title
for i in $(seq 1 14); do
  adb_e exec-out screencap -p > "$E2E_OUT/cold-burst-$(printf '%02d' $i).png" 2>/dev/null
  sleep 0.25
done
assert_no_detour "$E2E_OUT"/cold-burst-*.png || {
  e2e_screenshot fail-detour
  exit 1
}
e2e_wait_text "More" 30 || { echo "e2e: FAIL — cold notification tap did not reach the player" >&2; exit 1; }
[ -n "$(e2e_dump | grep 'class="android.widget.SeekBar"')" ] || { echo "e2e: FAIL — cold tap: no seek bar" >&2; exit 1; }
notif_diag "cold notification tap landed directly on the player"
e2e_screenshot 04-player-after-cold-tap

# Swipe-down must still dismiss the player from the direct-entry state (it is
# a sheet again — born expanded over the empty window background), and the
# dismissal must reopen the library.
adb_e shell input swipe 540 900 540 2200 350
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — swipe-down on the direct-entry player did not dismiss to the library" >&2; e2e_screenshot fail-swipe-dismiss; exit 1; }
notif_diag "swipe-down dismissed the player to the library"
e2e_screenshot 05-library-after-swipe

adb_e shell "while pgrep -f 'screenrecord.*e2e_noti[f]' >/dev/null; do sleep 1; done" >/dev/null 2>&1
adb_e pull /data/local/tmp/e2e_notif.mp4 "$E2E_OUT/notification-tap-cold.mp4" >/dev/null || true

# --- 7. icon relaunch while playing ----------------------------------------------
# The other "open the app" entry point: with the activity finished and the
# book still playing, launching from the launcher must land on the player
# directly (same as the notification), not on the book list.
# (The library is showing after the swipe dismissal in phase 6.)
adb_e shell input keyevent 4   # BACK: library -> activity finishes
sleep 3
if ! adb_e shell dumpsys media_session 2>/dev/null | grep -q 'state=PLAYING'; then
  echo "e2e: FAIL — playback stopped before the icon-relaunch phase" >&2
  e2e_screenshot fail-not-playing-icon
  exit 1
fi
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
for i in $(seq 1 10); do
  adb_e exec-out screencap -p > "$E2E_OUT/icon-burst-$(printf '%02d' $i).png" 2>/dev/null
  sleep 0.3
done
e2e_wait_text "More" 30 || { echo "e2e: FAIL — icon launch while playing did not reach the player" >&2; exit 1; }
[ -n "$(e2e_dump | grep 'class="android.widget.SeekBar"')" ] || { echo "e2e: FAIL — icon launch: no seek bar" >&2; exit 1; }
notif_diag "icon relaunch while playing landed on the player"
e2e_screenshot 05-player-after-icon-launch

notif_diag "PASS — warm, restored, cold and icon notification launches land on the player; BACK still returns to the list"
