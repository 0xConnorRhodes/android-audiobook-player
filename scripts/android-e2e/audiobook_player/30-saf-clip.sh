#!/usr/bin/env bash
# audiobook_player: clip export from a single-file m4b read through SAF.
#
# Reproduction for the "Could not save clip" failure reported on Dusk of the Vale (34.7h single-file m4b, clip taken ~30h in, source read through
# the SAF tree the app was granted at onboarding). Requires the book at
# /sdcard/Audiobooks/Dusk of the Vale/Dusk of the Vale.m4b (pushed by
# this script from $E2E_OUT/fixture-book.m4b — 1.5 GB, not a CI fixture).
#
#   ANDROID_SERIAL=emulator-XXXX E2E_OUT=/tmp/ab-safclip \
#     bash scripts/android-e2e/audiobook_player/30-saf-clip.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}

diag() { echo "[ab-safclip] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing" >&2; exit 1; }
[ -f "$E2E_OUT/fixture-book.m4b" ] || { echo "e2e: FAIL — put fixture-book.m4b in \$E2E_OUT first" >&2; exit 1; }

# All matching nodes as "x y" lines; exact matches before substring matches.
find_all() { # TEXT
  e2e_dump | E2E_T="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
exact, contains = [], []
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    dm = re.search(r" content-desc=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    texts = [tm.group(1) if tm else "", dm.group(1) if dm else ""]
    clickable = "clickable=\"true\"" in tag
    center = (int((int(bm.group(1)) + int(bm.group(3))) // 2), int((int(bm.group(2)) + int(bm.group(4))) // 2))
    if any(t.lower() == target for t in texts):
        exact.append((clickable, center))
    elif any(target in t.lower() for t in texts):
        contains.append((clickable, center))
for c in [x[1] for x in exact if x[0]] + [x[1] for x in exact if not x[0]] + \
         [x[1] for x in contains if x[0]] + [x[1] for x in contains if not x[0]]:
    print(*c)'
}

tap_nth() { # TEXT N
  local C="" i
  for i in $(seq 1 10); do
    C=$(find_all "$1" | sed -n "$2p")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1 (match $2)" >&2; e2e_screenshot fail-not-found; exit 1; }
  diag "tap $1[$2] -> $C"
  adb_e shell input tap $C
  sleep 2
}

# --- install + fresh app state --------------------------------------------------
adb_e install -r "$APK" >/dev/null
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb_e shell settings put global $s 0 >/dev/null
done
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
adb_e shell "mkdir -p '/sdcard/Audiobooks/Dusk of the Vale'"
if ! adb_e shell "[ -f '/sdcard/Audiobooks/Dusk of the Vale/Dusk of the Vale.m4b' ]"; then
  adb_e push "$E2E_OUT/fixture-book.m4b" "/sdcard/Audiobooks/Dusk of the Vale/Dusk of the Vale.m4b" >/dev/null
fi
diag "book fixture ready"

adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
C=$(find_all "Allow" | head -1); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
tap_text() { tap_nth "$1" 1; }
tap_text "Choose audiobook folder"
tap_text "Add"
tap_text "Folder"
tap_text "Audiobooks"
tap_text "USE THIS FOLDER"
C=$(find_all "ALLOW" | head -1); [ -n "$C" ] && adb_e shell input tap $C
sleep 3
C=$(find_all "ALLOW" | head -1); [ -n "$C" ] && adb_e shell input tap $C
sleep 6
tap_text "Add"
sleep 8
e2e_wait_text "Dusk of the Vale" 60 || { echo "e2e: FAIL — book not in library" >&2; e2e_screenshot fail-no-book; exit 1; }
diag "library scanned"

# --- open the book ----------------------------------------------------------------
# The giant moov sample table is parsed on export regardless of clip position,
# so no seek is needed to exercise the failure.
tap_text "Dusk of the Vale"
sleep 6

# --- clip mode: start = current position, end = start + 10s ----------------------
tap_text "Clip"
sleep 2
C=$(find_all "Start" | head -1)
[ -n "$C" ] || { echo "e2e: FAIL — clip panel did not open" >&2; e2e_screenshot fail-no-clip; exit 1; }
tap_nth "+10s" 2   # second +10s row = End
sleep 1
diag "clip window set"

# --- save through the app's SAF tree ----------------------------------------------
tap_text "Save"     # opens the save dialog
sleep 2
# Confirm button: the dialog's last "Save" node (text-only node inside the
# TextButton — tapping its coordinates hits the button).
C=$(find_all "Save" | tail -1)
[ -n "$C" ] || { echo "e2e: FAIL — save dialog has no Save button" >&2; e2e_screenshot fail-no-save-button; exit 1; }
diag "confirm save -> $C"
adb_e shell input tap $C

# --- observe outcome ---------------------------------------------------------------
RESULT=""
for i in $(seq 1 40); do
  sleep 3
  R=$(e2e_dump | python3 -c '
import sys
t = sys.stdin.read()
if "Clip saved" in t: print("SAVED")
elif "Could not save clip" in t: print("FAILED")
')
  if [ -n "$R" ]; then RESULT="$R"; break; fi
done
adb_e logcat -d | grep -iE "ClipExport|ExportException|Transformer|clip_export" | tail -30 > "$E2E_OUT/export-logcat.txt" || true
if [ "$RESULT" = "SAVED" ]; then
  diag "clip SAVED through SAF ✓"
  echo "e2e: PASS (SAF export works on this device)"
elif [ "$RESULT" = "FAILED" ]; then
  diag "clip FAILED through SAF — logcat excerpt in $E2E_OUT/export-logcat.txt"
  e2e_screenshot fail-saf-export
  echo "e2e: REPRODUCED"
  exit 2
else
  echo "e2e: FAIL — no snackbar within timeout" >&2
  e2e_screenshot fail-timeout
  exit 1
fi
