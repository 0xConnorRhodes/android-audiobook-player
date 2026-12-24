#!/usr/bin/env bash
# audiobook_player: tapping void space or the album artwork dismisses an
# open in-place toolbar panel (speed, clip); control taps do not.
#
#   1. no panel open: single artwork tap keeps prior behavior (paused
#      stays paused, position and speed unchanged, no panel opens)
#   2. speed panel: in-panel stepper works and panel stays open;
#      play/pause and fast-forward act and panel stays open
#   3. speed panel dismissed by, in turn: artwork center, void above the
#      panel (letterbox margin at the top of the cover box), void below
#      the panel (empty area under the playback row). Each dismiss tap
#      leaves playback state, position and speed unchanged.
#   4. clip panel: in-panel +10s chip works and panel stays open;
#      play/pause acts and panel stays open; artwork tap dismisses it
#      with no side effects.
#   5. unfolded (2076x2152 @ 480dpi): speed panel opens and an artwork
#      tap dismisses it; status bar legible in both postures.
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

diag() { echo "[ab-void-dismiss] $*"; }
[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# First node whose text/content-desc exactly (preferred) or partially
# matches $1: prints "cx cy x1 y1 x2 y2".
find_node() {
  { e2e_dump || true; } | E2E_T="$1" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
exact = contains = None
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tag = node.group(0)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    dm = re.search(r" content-desc=\"([^\"]*)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm: continue
    b = tuple(int(bm.group(i)) for i in range(1, 5))
    texts = [tm.group(1) if tm else "", dm.group(1) if dm else ""]
    rec = ((b[0]+b[2])//2, (b[1]+b[3])//2) + b
    if any(t.lower() == target for t in texts) and exact is None: exact = rec
    if any(target in t.lower() for t in texts) and contains is None: contains = rec
print(*(exact or contains or ()))'
}

tap_text() { # TEXT
  local N="" i
  for i in $(seq 1 10); do N=$(find_node "$1"); [ -n "$N" ] && break; sleep 2; done
  [ -n "$N" ] || { echo "e2e: FAIL — not found: $1" >&2; e2e_screenshot fail-not-found; exit 1; }
  local T="$1"; set -- $N; diag "tap $T -> $1 $2"; adb_e shell input tap "$1" "$2"; sleep 2
}

present() { [ -n "$(find_node "$1")" ]; }
wait_present() { local i; for i in $(seq 1 10); do present "$1" && return 0; sleep 2; done; return 1; }
wait_absent() { local i; for i in $(seq 1 10); do present "$1" || return 0; sleep 1; done; return 1; }

# "H:MM pl" book position label, e.g. 0:42
pl_label() {
  { e2e_dump || true; } | python3 -c '
import re, sys
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tm = re.search(r" text=\"(\d+:\d{2} pl)\"", node.group(0))
    if tm: print(tm.group(1)); break'
}
speed_label() {
  { e2e_dump || true; } | python3 -c '
import re, sys
for node in re.finditer(r"<node [^>]*>", sys.stdin.read()):
    tm = re.search(r" text=\"(\d+\.\d{2}x)\"", node.group(0))
    if tm: print(tm.group(1)); break'
}
cover_node() { find_node "Cover"; }
cover_retry() { local N="" i; for i in 1 2 3 4 5; do N=$(cover_node); [ -n "$N" ] && break; sleep 1; done; [ -n "$N" ] || { echo "e2e: FAIL — no Cover node" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-no-cover-dump.xml"; e2e_screenshot fail-no-cover; exit 1; }; printf '%s' "$N"; }
rm_label() { { e2e_dump || true; } | E2E_X=1 python3 -c "
import re, sys
m = re.search(r'([0-9]+:[0-9]{2}) rm', sys.stdin.read())
print(m.group(1) if m else '')"
}
screen_h() {
  { e2e_dump || true; } | python3 -c '
import re, sys
m = re.search(r"bounds=\"\[0,0\]\[(\d+),(\d+)\]", sys.stdin.read())
print(m.group(2) if m else 2400)'
}

screen_w() { adb_e shell wm size | grep -oE '[0-9]+x[0-9]+' | head -1 | cut -dx -f1; }
# The Cover semantics node is not reliably present in uiautomator dumps
# (it vanishes from the tree while panels are open), so artwork and void
# taps use screen fractions taken from the folded/unfolded screenshots:
# the artwork sits centered in the cover box, void-above is the letterbox
# margin under the app bar, void-below is the empty strip under the
# playback row.
tap_frac() { local W H; W=$(screen_w); H=$(screen_h); adb_e shell input tap "$(( W * $1 / 1000 ))" "$(( H * $2 / 1000 ))"; sleep 2; }
assert_paused_at() { # POS SPEED CONTEXT
  present "Play" || { echo "e2e: FAIL — $3: not paused after dismiss tap" >&2; e2e_screenshot "fail-$3-playing"; exit 1; }
  local P S; P=$(pl_label); S=$(speed_label)
  [ "$P" = "$1" ] || { echo "e2e: FAIL — $3: position changed by dismiss tap: $1 -> $P" >&2; exit 1; }
  [ "$S" = "$2" ] || { echo "e2e: FAIL — $3: speed changed by dismiss tap: $2 -> $S" >&2; exit 1; }
  diag "$3: paused at $P, speed $S, unchanged ✓"
}

# --- install + fixture (same flow as 70-player-played-remaining) -------------
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true
adb_e install -r "$APK" >/dev/null
adb_e shell am force-stop "$PKG" >/dev/null
for s in window_animation_scale transition_animation_scale; do adb_e shell settings put global $s 0 >/dev/null; done
adb_e shell settings put global animator_duration_scale 1 >/dev/null
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
BOOK="TestBook-$$"
adb_e shell mkdir -p "/sdcard/Audiobooks/$BOOK"
if ! adb_e shell "[ -f /sdcard/Audiobooks/$BOOK/tone.wav ]"; then
  [ -f /tmp/e2e_tone300.wav ] || python3 -c '
import wave, math, struct
w = wave.open("/tmp/e2e_tone300.wav", "w"); w.setnchannels(1); w.setsampwidth(2); w.setframerate(44100)
w.writeframes(b"".join(struct.pack("<h", int(22000*math.sin(2*math.pi*440*i/44100))) for i in range(44100*300))); w.close()'
  adb_e push /tmp/e2e_tone300.wav "/sdcard/Audiobooks/$BOOK/tone.wav" >/dev/null
fi
adb_e shell cmd statusbar collapse >/dev/null 2>&1 || true
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
allow_tap() { local C="" i; for i in $(seq 1 6); do C=$(find_node "ALLOW"); [ -n "$C" ] && break; sleep 2; done; if [ -n "$C" ]; then set -- $C; adb_e shell input tap "$1" "$2"; sleep 2; fi; }
C=$(find_node "Allow"); [ -n "$C" ] && { set -- $C; adb_e shell input tap "$1" "$2"; sleep 2; }
import_flow() {
  for step in "Choose audiobook folder" "Add" "Folder" "Audiobooks" "USE THIS FOLDER"; do tap_text "$step"; done
  allow_tap
  allow_tap
  tap_text "Add"; sleep 8
}
import_flow
FOUND=""; for i in $(seq 1 30); do { e2e_dump || true; } | grep -q "$BOOK" && { FOUND=1; break; }; sleep 2; done
if [ -z "$FOUND" ]; then
  # The SAF flow occasionally drops back to the setup screen without
  # scanning (fail dumps showed "No audiobooks yet" with the folder
  # unchosen). Run the whole flow once more.
  diag "import not visible after first flow; retrying the folder flow"
  import_flow
  for i in $(seq 1 90); do { e2e_dump || true; } | grep -q "$BOOK" && { FOUND=1; break; }; sleep 2; done
fi
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not imported" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-no-book-dump.xml"; e2e_screenshot fail-no-book; exit 1; }

# --- open player, play, then pause so position is stable ----------------------
# (the library row title is the file metadata title, "tone")
C=$(find_node "$BOOK"); if [ -n "$C" ]; then set -- $C; adb_e shell input tap "$1" "$2"; sleep 2; else tap_text "tone"; sleep 2; fi
tap_text "Play"
wait_present "Pause" || { echo "e2e: FAIL — playback never started" >&2; e2e_screenshot fail-not-playing; exit 1; }
sleep 3
tap_text "Pause"
wait_present "Play" || { echo "e2e: FAIL — pause did not register" >&2; exit 1; }
POS=$(pl_label); SPD=$(speed_label)
diag "baseline paused at $POS speed $SPD"

# --- 1. no panel open: artwork tap keeps prior behavior ------------------------
tap_frac 500 453
present "Decrease speed" && { echo "e2e: FAIL — artwork tap opened a panel" >&2; exit 1; }
assert_paused_at "$POS" "$SPD" no-panel-artwork

# --- 2. speed panel: in-panel and control taps do not dismiss ------------------
tap_text "$SPD"
wait_present "Decrease speed" || { echo "e2e: FAIL — speed panel did not open" >&2; e2e_screenshot fail-no-speed-panel; exit 1; }
e2e_screenshot 01-speed-panel-open
e2e_assert_status_bar_legible "$E2E_OUT/01-speed-panel-open.png" folded || exit 1
tap_text "Increase speed"; sleep 1
[ "$(speed_label)" = "1.05x" ] || { echo "e2e: FAIL — in-panel stepper did not change speed (got $(speed_label))" >&2; exit 1; }
present "Decrease speed" || { echo "e2e: FAIL — in-panel tap dismissed the panel" >&2; exit 1; }
diag "in-panel stepper: speed 1.05x, panel open ✓"
tap_text "Play"; wait_present "Pause" || { echo "e2e: FAIL — play control did not act with panel open" >&2; exit 1; }
present "Decrease speed" || { echo "e2e: FAIL — play/pause tap dismissed the panel" >&2; exit 1; }
tap_text "Pause"; wait_present "Play" || exit 1
POS=$(pl_label)
# pl/rm are H:MM, so a single +20s skip may not move either label:
# skip three times (+60s) to cross a minute boundary.
tap_text "Fast forward"; sleep 1; tap_text "Fast forward"; sleep 1; tap_text "Fast forward"; sleep 1
CHANGED=""; for i in 1 2 3 4 5; do [ "$(pl_label)" != "$POS" ] && { CHANGED=1; break; }; sleep 1; done
[ -n "$CHANGED" ] || { echo "e2e: FAIL — fast-forward did not act with panel open (pl still $POS)" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-ff-dump.xml"; e2e_screenshot fail-ff; exit 1; }
present "Decrease speed" || { echo "e2e: FAIL — skip tap dismissed the panel" >&2; exit 1; }
diag "control taps act, panel stays open ✓"

# --- 3. dismissals: artwork, void above, void below ----------------------------
POS=$(pl_label); SPD=$(speed_label)
tap_frac 500 453
wait_absent "Decrease speed" || { echo "e2e: FAIL — artwork tap did not dismiss speed panel" >&2; e2e_screenshot fail-artwork-dismiss; exit 1; }
assert_paused_at "$POS" "$SPD" artwork-dismiss

tap_text "$SPD"; wait_present "Decrease speed" || { echo "e2e: FAIL — speed panel did not reopen" >&2; exit 1; }
# void above the panel: top letterbox margin inside the cover box
tap_frac 500 214
wait_absent "Decrease speed" || { echo "e2e: FAIL — void-above tap did not dismiss speed panel" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-void-above-dump.xml"; e2e_screenshot fail-void-above; exit 1; }
assert_paused_at "$POS" "$SPD" void-above-dismiss

tap_text "$SPD"; wait_present "Decrease speed" || { echo "e2e: FAIL — speed panel did not reopen (2)" >&2; exit 1; }
tap_frac 500 957
wait_absent "Decrease speed" || { echo "e2e: FAIL — void-below tap did not dismiss speed panel" >&2; e2e_screenshot fail-void-below; exit 1; }
assert_paused_at "$POS" "$SPD" void-below-dismiss
e2e_screenshot 02-speed-panel-dismissed

# --- 4. clip panel --------------------------------------------------------------
tap_text "Clip"; sleep 2
wait_present "Start" || { echo "e2e: FAIL — clip panel did not open" >&2; e2e_screenshot fail-no-clip; exit 1; }
tap_text "+10s"; sleep 1
present "Start" || { echo "e2e: FAIL — in-clip-panel tap dismissed the clip panel" >&2; exit 1; }
diag "in-clip-panel chip tap: panel open ✓"
tap_text "Play"; wait_present "Pause" || { echo "e2e: FAIL — play did not act with clip panel open" >&2; exit 1; }
present "Start" || { echo "e2e: FAIL — play tap dismissed the clip panel" >&2; exit 1; }
tap_text "Pause"; wait_present "Play" || exit 1
POS=$(pl_label); SPD=$(speed_label)
tap_frac 500 453
wait_absent "Start" || { echo "e2e: FAIL — artwork tap did not dismiss clip panel" >&2; e2e_screenshot fail-clip-dismiss; exit 1; }
assert_paused_at "$POS" "$SPD" clip-artwork-dismiss
e2e_screenshot 03-clip-panel-dismissed

# --- 5. unfolded ------------------------------------------------------------------
adb_e shell wm size 2076x2152 >/dev/null; adb_e shell wm density 480 >/dev/null; sleep 4
tap_text "$SPD"; wait_present "Decrease speed" || { echo "e2e: FAIL — unfolded: speed panel did not open" >&2; e2e_screenshot fail-unfolded-panel; exit 1; }
e2e_screenshot 04-unfolded-panel-open
e2e_assert_status_bar_legible "$E2E_OUT/04-unfolded-panel-open.png" unfolded || exit 1
POS=$(pl_label)
tap_frac 500 350
wait_absent "Decrease speed" || { echo "e2e: FAIL — unfolded: artwork tap did not dismiss" >&2; e2e_screenshot fail-unfolded-dismiss; exit 1; }
present "Play" || { echo "e2e: FAIL — unfolded: dismiss tap toggled playback" >&2; exit 1; }
[ "$(pl_label)" = "$POS" ] || { echo "e2e: FAIL — unfolded: dismiss tap moved position" >&2; exit 1; }
e2e_screenshot 05-unfolded-dismissed
e2e_assert_status_bar_legible "$E2E_OUT/05-unfolded-dismissed.png" unfolded || exit 1
adb_e shell wm size reset >/dev/null; adb_e shell wm density reset >/dev/null

diag "PASS — void/artwork taps dismiss speed and clip panels with no side effects; controls and in-panel taps do not dismiss; folded and unfolded"
