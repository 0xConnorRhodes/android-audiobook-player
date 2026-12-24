#!/usr/bin/env bash
# audiobook_player: full player played / remaining labels (2026-11-26 fix).
#
# The two book-level labels at the bottom left of the full player, left of
# the skip-back button, used to be one Text with an embedded newline:
# fontSize was doubled but the style lineHeight was not, so the lines
# overlapped, and both amounts were decimal hours ("8.7h"). They are now
# two separate Texts in a spaced Column, formatted H:MM
# ("8:42 pl" / "0:45 rm"; the labels stay the original "pl" / "rm"
# abbreviations, only the amounts changed format).
#
#   1. import the fixture book, open the player, start playback
#   2. folded: both labels present, matching ^H:MM (pl|rm)$,
#      no decimal-hour text anywhere, and the remaining node's top is at
#      or below the played node's bottom (bounds prove no overlap)
#   3. unfolded (2076x2152 @ 480dpi, cold icon launch while playing):
#      same assertions on the full player
#
# Artifacts: screenshots land in $E2E_OUT for visual review.
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

diag() { echo "[ab-played-remaining] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

dump_and_find() {
  e2e_dump | E2E_T="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
exact = []
contains = []
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    dm = re.search(r" content-desc=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    texts = [tm.group(1) if tm else "", dm.group(1) if dm else ""]
    center = ((int(bm.group(1)) + int(bm.group(3))) // 2, (int(bm.group(2)) + int(bm.group(4))) // 2)
    if any(t.lower() == target for t in texts):
        exact.append(center)
    if any(target in t.lower() for t in texts):
        contains.append(center)
pool = exact or contains
if pool:
    print(*pool[0])'
}

tap_text() {
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 3
}

# Both labels in H:MM format, no decimal hours, no vertical overlap.
assert_labels() { # LABEL
  e2e_dump | E2E_LABEL="$1" python3 -c '
import os, re, sys
label = os.environ["E2E_LABEL"]
xml = sys.stdin.read()
played = remaining = None
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not tm or not bm:
        continue
    text = tm.group(1)
    if re.fullmatch(r"\d+\.\d+h.*", text):
        print(f"FAIL {label}: decimal-hour label still shown: {text!r}")
        sys.exit(1)
    bounds = tuple(int(bm.group(i)) for i in range(1, 5))
    if re.fullmatch(r"\d+:\d{2} pl", text):
        played = (text, bounds)
    if re.fullmatch(r"\d+:\d{2} rm", text):
        remaining = (text, bounds)
if not played:
    print(f"FAIL {label}: no H:MM pl label")
    sys.exit(1)
if not remaining:
    print(f"FAIL {label}: no H:MM rm label")
    sys.exit(1)
if remaining[1][1] < played[1][3]:
    print(f"FAIL {label}: labels overlap: played bounds {played[1]}, remaining bounds {remaining[1]}")
    sys.exit(1)
print(f"OK {label}: {played[0]!r} bounds={played[1]} / {remaining[0]!r} bounds={remaining[1]} gap={remaining[1][1] - played[1][3]}px")'
}

# --- install + fresh app state + book fixture ----------------------------------
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e install -r "$APK" >/dev/null
adb_e shell am force-stop "$PKG" >/dev/null
for s in window_animation_scale transition_animation_scale; do
  adb_e shell settings put global $s 0 >/dev/null
done
adb_e shell settings put global animator_duration_scale 1 >/dev/null
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
BOOK="TestBook-$$"
adb_e shell rm -rf /sdcard/Audiobooks/* >/dev/null
adb_e shell mkdir -p "/sdcard/Audiobooks/$BOOK"
[ -f /tmp/e2e_tone2400.wav ] || {
    python3 - <<'EOF'
import wave, math, struct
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
allow_tap() {
  local C="" i
  for i in $(seq 1 6); do
    C=$(dump_and_find "ALLOW")
    [ -n "$C" ] && break
    sleep 2
  done
  if [ -n "$C" ]; then
    adb_e shell input tap $C
    sleep 2
  fi
}
C=$(dump_and_find "Allow"); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
step() { tap_text "$1"; sleep 1; }
step "Choose audiobook folder"
step "Add"
step "Folder"
step "Audiobooks"
step "USE THIS FOLDER"
allow_tap
allow_tap
step "Add"
sleep 8
FOUND=""
for i in $(seq 1 90); do
  e2e_dump | grep -q "TestBook" && { FOUND=1; break; }
  sleep 2
done
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not in library after import" >&2; e2e_screenshot fail-no-book; exit 1; }

# --- 1+2. open the player, start playback, check labels (folded) ----------------
tap_text "TestBook"
sleep 2
tap_text "Play"
sleep 2
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started" >&2; e2e_screenshot fail-not-playing; exit 1; }
assert_labels folded || { e2e_screenshot fail-labels-folded; exit 1; }
e2e_screenshot 01-player-folded
e2e_assert_status_bar_legible "$E2E_OUT/01-player-folded.png" folded || exit 1
diag "folded: labels separated, H:MM format"

# --- 3. unfolded: cold icon launch while playing lands on the player ------------
adb_e shell wm size 2076x2152 >/dev/null
adb_e shell wm density 480 >/dev/null
sleep 4
adb_e shell input keyevent 4; sleep 2
adb_e shell input keyevent 4; sleep 3
if [ "$(adb_e shell dumpsys activity activities 2>/dev/null | grep -c voice.app.MainActivity)" != "0" ]; then
  adb_e shell input keyevent 4; sleep 2
fi
if [ "$(adb_e shell dumpsys activity activities 2>/dev/null | grep -c voice.app.MainActivity)" != "0" ]; then
  echo "e2e: FAIL — activity did not finish; unfolded icon launch would not be cold" >&2
  e2e_screenshot fail-unfolded-still-alive
  exit 1
fi
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
e2e_wait_text "More" 30 || { echo "e2e: FAIL — unfolded icon launch while playing did not reach the player" >&2; e2e_screenshot fail-unfolded-entry; exit 1; }
assert_labels unfolded || { e2e_screenshot fail-labels-unfolded; exit 1; }
e2e_screenshot 02-player-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/02-player-unfolded.png" unfolded || exit 1
diag "unfolded: labels separated, H:MM format"

adb_e shell wm size reset >/dev/null
adb_e shell wm density reset >/dev/null

diag "PASS — pl/rm labels separated and in H:MM format, folded and unfolded"
