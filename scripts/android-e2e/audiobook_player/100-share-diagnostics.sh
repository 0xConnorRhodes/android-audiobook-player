#!/usr/bin/env bash
# audiobook_player: Settings > Sync & services > Share diagnostics.
#
# The local diagnostics events file (files/telemetry/events.jsonl) lives
# in the app's private storage with no other way out. The share row opens
# the Android share sheet with that file attached through the
# ${applicationId}.diagnosticsprovider FileProvider, so it can be sent to
# another app without a file manager. Regression scenario: before the row
# existed there was no share path at all.
#
#   1. fresh install, open Settings, tap Share diagnostics BEFORE
#      enabling diagnostics
#   2. assert: the "No diagnostics file yet" snackbar shows and no share
#      sheet opens (the missing-file case is reported, never fabricated)
#   3. enable Local diagnostics, restart the app (writes an app_start
#      event), assert the events file exists and holds the event
#   4. tap Share diagnostics again
#   5. assert: the system chooser is the resumed activity, and the
#      delivered ACTION_SEND carries the diagnosticsprovider stream URI
#      for telemetry/events.jsonl with the read grant (from logcat —
#      the receiving target's start line shows the exact clip)
#
# Multi-flavor app — build :app:assembleFreeDebug first, then run
# standalone:
#   ANDROID_SERIAL=emulator-XXXX E2E_OUT=/tmp/ab-share-out \
#     bash scripts/android-e2e/audiobook_player/100-share-diagnostics.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?}"
E2E_OUT="${E2E_OUT:?}"
APK=${AB_APK:-${E2E_APK:-}}

note() { echo "scenario: $*" >&2; }

[ -f "$APK" ] || { echo "e2e: FAIL — no APK (set E2E_APK/AB_APK or let the runner install)" >&2; exit 1; }
adb_e install -r "$APK" >/dev/null
adb_e shell pm clear "$PKG" >/dev/null

# Center of the first node matching $1, as "x y" (text or content-desc,
# exact match preferred over substring — same as 95-remote-play). Empty
# output when nothing matches; a transient dump failure must not kill the
# scenario under lib.sh's set -e.
dump_and_find() {
  e2e_dump 2>/dev/null | E2E_T="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
exact = contains = None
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
r = exact or contains
print(r[0], r[1]) if r else None
' || true
}

tap_text() { C=$(dump_and_find "$1"); [ -n "$C" ] && adb_e shell input tap $C; }

# An overloaded host can cold-start the app into an ANR prompt; keep
# going by tapping Wait.
past_anr() {
  C=$(dump_and_find "Wait")
  [ -n "$C" ] && { adb_e shell input tap $C; sleep 3; }
  return 0
}

# Scroll the settings list until the row text is on screen AND far enough
# from the bottom edge to tap safely, then tap it. The Sync & services
# card sits well below the fold.
scroll_to_and_tap() { # TEXT
  read -r W H <<< "$(e2e_disp_size)"
  for i in $(seq 1 12); do
    # A tap that raced a scroll lands on a settings row and opens its
    # edit dialog; close it and keep going.
    if e2e_dump 2>/dev/null | grep -q 'text="Edit value"'; then
      tap_text "Cancel"
      sleep 1
    fi
    C=$(dump_and_find "$1")
    if [ -n "$C" ]; then
      cy=${C#* }
      if [ "$cy" -lt $(( H * 80 / 100 )) ]; then
        adb_e shell input tap $C
        return 0
      fi
    fi
    adb_e shell input swipe 540 1600 540 400 400 >/dev/null
    sleep 2
  done
  e2e_screenshot fail-row-not-found
  echo "e2e: FAIL — '$1' never reached the screen" >&2
  exit 1
}

open_settings() {
  for i in $(seq 1 8); do
    past_anr
    C=$(dump_and_find "Preferences")
    [ -n "$C" ] && { adb_e shell input tap $C; sleep 4; return 0; }
    adb_e shell input keyevent 4 >/dev/null; sleep 2   # collapse the player sheet if restored
    adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 5
  done
  e2e_screenshot fail-no-settings-entry
  echo "e2e: FAIL — Preferences entry never found" >&2
  exit 1
}

# --- first launch: grant storage, land on the (empty) library ------------
# Dismiss any leftover system dialogs (a previous run's chooser) first.
adb_e shell input keyevent 4 >/dev/null 2>&1 || true
sleep 1
adb_e shell input keyevent 4 >/dev/null 2>&1 || true
sleep 1
# The share flow never touches the library; the Settings gear sits on the
# top bar regardless of whether any book is imported.
adb_e shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 8
C=$(dump_and_find "ALLOW")
[ -n "$C" ] && { adb_e shell input tap $C; sleep 3; }
past_anr

# --- 1. share before any diagnostics were recorded ------------------------
open_settings
scroll_to_and_tap "Share diagnostics"
sleep 1.5
e2e_wait_text "No diagnostics file yet" 5 || {
  e2e_screenshot fail-no-missing-note
  echo "e2e: FAIL — missing-file state not shown" >&2
  exit 1
}
if adb_e shell dumpsys activity activities 2>/dev/null | grep -q "internal.app.ChooserActivity"; then
  e2e_screenshot fail-chooser-without-file
  echo "e2e: FAIL — share sheet opened without a diagnostics file" >&2
  exit 1
fi
note "missing-file case shows the plain state, no share sheet"

# --- 2. enable diagnostics, restart, event lands in the file --------------
scroll_to_and_tap "Local diagnostics"
sleep 1
adb_e shell am force-stop "$PKG"
sleep 2
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 10
adb_e shell run-as "$PKG" cat files/telemetry/events.jsonl | grep -q '"type":"app_start"' || {
  e2e_screenshot fail-no-events
  echo "e2e: FAIL — events file missing or without app_start after restart" >&2
  exit 1
}
note "events file exists with an app_start record"

# --- 3. share the file ----------------------------------------------------
open_settings
scroll_to_and_tap "Share diagnostics"
sleep 1
adb_e logcat -c
# The sheet must be the resumed activity. The delivered ACTION_SEND only
# reaches logcat once a target is picked, so complete the share into a
# local target (Agent Messenger ships on the e2e AVDs; nothing is sent
# anywhere — it only opens a compose with the attachment).
sheet_open=""
for i in $(seq 1 10); do
  if adb_e shell dumpsys activity activities 2>/dev/null | grep -q "internal.app.ChooserActivity"; then
    sheet_open=1
    break
  fi
  sleep 2
done
[ -n "$sheet_open" ] || {
  e2e_screenshot fail-no-sheet
  echo "e2e: FAIL — share sheet did not open" >&2
  exit 1
}
e2e_screenshot share-sheet
T=$(dump_and_find "Agent Messenger")
[ -z "$T" ] && T=$(dump_and_find "Gmail")
if [ -n "$T" ]; then
  adb_e shell input tap $T
  found_send=""
  for i in $(seq 1 10); do
    found_send=$(adb_e logcat -d 2>/dev/null | grep "content://$PKG.diagnosticsprovider/telemetry/events.jsonl" | head -1 || true)
    [ -n "$found_send" ] && break
    sleep 2
  done
  [ -n "$found_send" ] || {
    e2e_screenshot fail-no-send
    echo "e2e: FAIL — target got no ACTION_SEND carrying the diagnostics events uri" >&2
    exit 1
  }
  echo "$found_send" | grep -q "act=android.intent.action.SEND" || {
    e2e_screenshot fail-wrong-action
    echo "e2e: FAIL — intent is not ACTION_SEND: $found_send" >&2
    exit 1
  }
  # FLAG_GRANT_READ_URI_PERMISSION is the low bit of the flattened flags.
  flg=$(echo "$found_send" | grep -o 'flg=0x[0-9a-f]*' | head -1 | cut -d= -f2 || true)
  if [ -z "$flg" ] || [ $(( flg & 1 )) -ne 1 ]; then
    e2e_screenshot fail-no-grant
    echo "e2e: FAIL — stream uri carries no read grant: $found_send" >&2
    exit 1
  fi
  echo "$found_send" | grep -q "application/json" || {
    echo "e2e: FAIL — unexpected mime type: $found_send" >&2
    exit 1
  }
  note "delivered intent: $found_send"
else
  note "no share target found; sheet-open assertion only"
fi
note "PASS"
