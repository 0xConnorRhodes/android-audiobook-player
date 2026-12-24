#!/usr/bin/env bash
# audiobook_player: skip silence tuning, mirroring Movie Player.
#
#   1. a fresh book defaults to skip silence ON (Balanced tuning)
#   2. the icon-only toolbar toggle shows "Skip silence on"; tap turns
#      it off ("Skip silence off"), tap again turns it back on
#   3. long press on the toggle opens the tuning sheet: preset chips
#      Gentle / Balanced / Aggressive, silence kept slider (0 to 2s),
#      shortest pause slider (0.1 to 3s); the whole sheet is on screen
#      with no scrolling, folded and unfolded
#   4. tapping a preset chip updates the readout (Aggressive keeps
#      0.05s, skips pauses of 0.10s or longer; Gentle 1.50s / 2.00s)
#   5. the chevron arrows at each slider end step the value by exactly
#      one 0.05s step (and flip the preset to Custom), stepping back
#      restores the preset value, and stepping clamps at the max
#   6. dragging a slider off a preset shows the Custom chip
#   7. playback continues throughout (still playing after the sheet
#      is dismissed)
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

diag() { echo "[ab-skip-silence] $*"; }
[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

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

tap_text() {
  local N="" i
  for i in $(seq 1 10); do N=$(find_node "$1"); [ -n "$N" ] && break; sleep 2; done
  [ -n "$N" ] || { echo "e2e: FAIL — not found: $1" >&2; e2e_screenshot fail-not-found; exit 1; }
  local T="$1"; set -- $N; diag "tap $T -> $1 $2"; adb_e shell input tap "$1" "$2"; sleep 2
}

# Tap the same node N times fast (coords are stable while the sheet
# updates values in place); used for the clamp run to the slider max.
tap_node_times() { # DESC COUNT
  local DESC=$1 COUNT=$2 N; N=$(find_node "$DESC")
  [ -n "$N" ] || { echo "e2e: FAIL — not found for repeated tap: $DESC" >&2; exit 1; }
  set -- $N; local X=$1 Y=$2 i
  for i in $(seq 1 "$COUNT"); do adb_e shell input tap "$X" "$Y"; sleep 1; done; sleep 2
}

long_press_text() {
  local N="" i
  for i in $(seq 1 10); do N=$(find_node "$1"); [ -n "$N" ] && break; sleep 2; done
  [ -n "$N" ] || { echo "e2e: FAIL — not found for long press: $1" >&2; e2e_screenshot fail-no-longpress; exit 1; }
  local T="$1"; set -- $N; diag "long press $T -> $1 $2"; adb_e shell input swipe "$1" "$2" "$1" "$2" 900; sleep 2
}

present() { [ -n "$(find_node "$1")" ]; }
wait_present() { local i; for i in $(seq 1 10); do present "$1" && return 0; sleep 2; done; return 1; }

screen_h() {
  { e2e_dump || true; } | python3 -c '
import re, sys
m = re.search(r"bounds=\"\[0,0\]\[(\d+),(\d+)\]", sys.stdin.read())
print(m.group(2) if m else 2400)'
}

# The node's bottom edge must be above the screen bottom and its top
# below the status bar: the sheet fits with no scrolling.
assert_fully_on_screen() { # TEXT
  local N; N=$(find_node "$1")
  [ -n "$N" ] || { echo "e2e: FAIL — not found for visibility check: $1" >&2; exit 1; }
  set -- $N; local H; H=$(screen_h)
  [ "$6" -le "$H" ] && [ "$4" -ge 0 ] || { echo "e2e: FAIL — $1 not fully on screen (bounds $4..$6 of $H)" >&2; e2e_screenshot fail-not-visible; exit 1; }
  diag "$1 fully on screen (y $4..$6 of $H) ✓"
}

# Filled-background check for the toggle: count, inside the toggle's
# dump bounds, the pixels that differ from the plain app bar colour
# (sampled just left of the toggle). The semantics bounds are looser
# than the 40dp box, so point samples at the bounds edges miss the
# fill; an area fraction does not. On: the primary circle covers a
# large share of the bounds and is one solid colour. Off: only the
# small glyph differs, a few percent.
fill_fraction() { # PNG X1 Y1 X2 Y2 REF_R REF_G REF_B — prints "frac modal_share"
  E2E_BOUNDS="$2 $3 $4 $5" E2E_REF="$6 $7 $8" python3 /dev/stdin "$1" <<'PYEOF'
import os, struct, sys, zlib
from collections import Counter
x1, y1, x2, y2 = (int(v) for v in os.environ["E2E_BOUNDS"].split())
ref = tuple(int(v) for v in os.environ["E2E_REF"].split())
data = open(sys.argv[1], "rb").read()
assert data[:8] == b"\x89PNG\r\n\x1a\n", "not a png"
pos, idat, w, h = 8, b"", None, None
while pos < len(data):
    (ln,) = struct.unpack(">I", data[pos:pos + 4])
    typ, chunk = data[pos + 4:pos + 8], data[pos + 8:pos + 8 + ln]
    pos += 12 + ln
    if typ == b"IHDR":
        w, h, depth, ctype = struct.unpack(">IIBB", chunk[:10])
        assert depth == 8 and ctype == 6, "expect 8-bit rgba"
    elif typ == b"IDAT":
        idat += chunk
    elif typ == b"IEND":
        break
raw = zlib.decompress(idat)
stride = w * 4
x1, x2 = max(0, x1), min(w, x2)
y1, y2 = max(0, y1), min(h, y2)
counter = Counter(); total = 0
prev = bytearray(stride); p = 0
for yy in range(y2):
    f = raw[p]; p += 1
    line = bytearray(raw[p:p + stride]); p += stride
    if f == 1:
        for i in range(4, stride): line[i] = (line[i] + line[i - 4]) & 0xFF
    elif f == 2:
        for i in range(stride): line[i] = (line[i] + prev[i]) & 0xFF
    elif f == 3:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            line[i] = (line[i] + ((a + prev[i]) >> 1)) & 0xFF
    elif f == 4:
        for i in range(stride):
            a = line[i - 4] if i >= 4 else 0
            b = prev[i]; c = prev[i - 4] if i >= 4 else 0
            pa, pb, pc = abs(b - c), abs(a - c), abs(a + b - 2 * c)
            pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
            line[i] = (line[i] + pr) & 0xFF
    prev = line
    if yy < y1: continue
    for xx in range(x1, x2, 2):
        total += 1
        px = (line[xx * 4], line[xx * 4 + 1], line[xx * 4 + 2])
        if max(abs(px[i] - ref[i]) for i in range(3)) >= 50:
            counter[px] += 1
diff = sum(counter.values())
modal = counter.most_common(1)[0][1] / diff if diff else 0
print(f"{diff / total:.3f} {modal:.3f}")
PYEOF
}

assert_toggle_fill() { # POSTURE — leaves skip silence ON
  local POSTURE=$1 N CX CY X1 Y1 X2 Y2 REF ONF OFFF ONFRAC ONMODAL OFFFRAC
  N=$(find_node "Skip silence on")
  [ -n "$N" ] || { echo "e2e: FAIL — $POSTURE: no toggle bounds for fill check" >&2; exit 1; }
  set -- $N; CX=$1; CY=$2; X1=$3; Y1=$4; X2=$5; Y2=$6
  diag "$POSTURE: toggle bounds [$X1,$Y1][$X2,$Y2] center $CX,$CY"
  sleep 1; e2e_screenshot "toggle-on-$POSTURE"
  REF=$(e2e_pixel_rgb "$E2E_OUT/toggle-on-$POSTURE.png" $((X1 - 8)) "$CY")
  ONF=$(fill_fraction "$E2E_OUT/toggle-on-$POSTURE.png" "$X1" "$Y1" "$X2" "$Y2" $REF)
  tap_text "Skip silence on"
  wait_present "Skip silence off" || { echo "e2e: FAIL — $POSTURE: tap did not turn skip silence off (fill check)" >&2; exit 1; }
  sleep 1; e2e_screenshot "toggle-off-$POSTURE"
  OFFF=$(fill_fraction "$E2E_OUT/toggle-off-$POSTURE.png" "$X1" "$Y1" "$X2" "$Y2" $REF)
  ONFRAC=${ONF%% *}; ONMODAL=${ONF##* }; OFFFRAC=${OFFF%% *}
  diag "$POSTURE: fill fraction on=$ONFRAC (modal share $ONMODAL) off=$OFFFRAC ref=$REF"
  python3 -c "import sys; sys.exit(0 if float('$ONFRAC') >= 0.18 and float('$ONMODAL') >= 0.85 and float('$OFFFRAC') <= 0.12 and float('$ONFRAC') >= 2.5 * float('$OFFFRAC') else 1)" \
    || { echo "e2e: FAIL — $POSTURE: toggle filled background wrong (on must be a large solid fill, off must be plain)" >&2; exit 1; }
  diag "$POSTURE: toggle filled background on, plain when off ✓"
  tap_text "Skip silence off"
  wait_present "Skip silence on" || { echo "e2e: FAIL — $POSTURE: tap did not turn skip silence back on (fill check)" >&2; exit 1; }
}

# --- install + fixture (same flow as 80-void-tap-dismiss) ---------------------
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
  diag "import not visible after first flow; retrying the folder flow"
  import_flow
  for i in $(seq 1 90); do { e2e_dump || true; } | grep -q "$BOOK" && { FOUND=1; break; }; sleep 2; done
fi
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not imported" >&2; e2e_screenshot fail-no-book; exit 1; }

C=$(find_node "$BOOK"); if [ -n "$C" ]; then set -- $C; adb_e shell input tap "$1" "$2"; sleep 2; else tap_text "tone"; sleep 2; fi
tap_text "Play"
wait_present "Pause" || { echo "e2e: FAIL — playback never started" >&2; e2e_screenshot fail-not-playing; exit 1; }
diag "playing ✓"

# --- 1+2. toggle visible, defaults on, tap toggles ------------------------------
wait_present "Skip silence on" || { echo "e2e: FAIL — toggle not showing on for a fresh book" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-no-toggle-dump.xml"; e2e_screenshot fail-no-toggle; exit 1; }
diag "toggle visible, on by default ✓"
assert_toggle_fill folded
e2e_screenshot 01-player-toggle-on
e2e_assert_status_bar_legible "$E2E_OUT/01-player-toggle-on.png" folded || exit 1
tap_text "Skip silence on"
wait_present "Skip silence off" || { echo "e2e: FAIL — tap did not turn skip silence off" >&2; exit 1; }
diag "tap -> off ✓"
tap_text "Skip silence off"
wait_present "Skip silence on" || { echo "e2e: FAIL — tap did not turn skip silence back on" >&2; exit 1; }
diag "tap -> on ✓"

# --- 3+4. long press opens the sheet; presets drive the readout -----------------
long_press_text "Skip silence on"
wait_present "Shortest pause" || { echo "e2e: FAIL — tuning sheet did not open" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-no-sheet-dump.xml"; e2e_screenshot fail-no-sheet; exit 1; }
for t in "Gentle" "Balanced" "Aggressive" "Silence kept" "Silence kept slider" "Shortest pause slider" "Skip silence switch"; do
  present "$t" || { echo "e2e: FAIL — sheet missing: $t" >&2; e2e_screenshot fail-sheet-missing; exit 1; }
done
assert_fully_on_screen "Shortest pause slider"
assert_fully_on_screen "Keeping 0.40s around each cut, skipping pauses of 0.60s or longer"
diag "sheet fully visible, Balanced readout ✓"
e2e_screenshot 02-sheet-balanced
tap_text "Aggressive"
wait_present "Keeping 0.05s around each cut, skipping pauses of 0.10s or longer" || { echo "e2e: FAIL — Aggressive preset did not update the readout" >&2; e2e_screenshot fail-aggressive; exit 1; }
diag "Aggressive preset readout ✓"
tap_text "Gentle"
wait_present "Keeping 1.50s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — Gentle preset did not update the readout" >&2; exit 1; }
diag "Gentle preset readout ✓"

# --- 5. step arrows: one 0.05s step each way, Custom flip, clamp at max --------
for t in "Silence kept decrease" "Silence kept increase" "Shortest pause decrease" "Shortest pause increase"; do
  present "$t" || { echo "e2e: FAIL — sheet missing step arrow: $t" >&2; e2e_screenshot fail-no-arrow; exit 1; }
done
tap_text "Silence kept increase"
wait_present "Keeping 1.55s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — Silence kept + arrow did not step 1.50 -> 1.55" >&2; e2e_screenshot fail-arrow-up; exit 1; }
present "Custom" || { echo "e2e: FAIL — arrow step off Gentle did not show Custom" >&2; exit 1; }
diag "Silence kept arrow +0.05 -> 1.55s, Custom ✓"
e2e_screenshot 03-sheet-arrows
tap_text "Silence kept decrease"
wait_present "Keeping 1.50s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — Silence kept - arrow did not step 1.55 -> 1.50" >&2; exit 1; }
diag "Silence kept arrow -0.05 -> 1.50s ✓"
tap_text "Shortest pause increase"
wait_present "Keeping 1.50s around each cut, skipping pauses of 2.05s or longer" || { echo "e2e: FAIL — Shortest pause + arrow did not step 2.00 -> 2.05" >&2; exit 1; }
diag "Shortest pause arrow +0.05 -> 2.05s ✓"
tap_text "Shortest pause decrease"
wait_present "Keeping 1.50s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — Shortest pause - arrow did not step 2.05 -> 2.00" >&2; exit 1; }
diag "Shortest pause arrow -0.05 -> 2.00s ✓"
tap_node_times "Silence kept increase" 12
wait_present "Keeping 2.00s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — repeated + steps did not clamp at the 2.00s max" >&2; e2e_screenshot fail-no-clamp; exit 1; }
tap_text "Silence kept increase"
wait_present "Keeping 2.00s around each cut, skipping pauses of 2.00s or longer" || { echo "e2e: FAIL — + step past the max changed the value" >&2; exit 1; }
diag "step arrows clamp at max (2.00s, no wrap) ✓"

# --- 6. slider drag off a preset shows Custom -----------------------------------
N=$(find_node "Silence kept slider"); set -- $N
# Tap at 25% of the track (sets ~0.5s, off every preset). A swipe from the
# track's left edge does not register on the M3 slider (verified 2026-11-28:
# value stayed at the Gentle 1.50s after an edge-to-edge swipe).
TX=$(( $3 + ($5 - $3) / 4 )); adb_e shell input tap "$TX" "$2"; sleep 2
if ! present "Custom"; then N=$(find_node "Silence kept slider"); set -- $N; TX=$(( $3 + ($5 - $3) / 4 )); adb_e shell input swipe "$1" "$2" "$TX" "$2" 600; sleep 2; fi
wait_present "Custom" || { echo "e2e: FAIL — slider drag did not produce the Custom state" >&2; { e2e_dump || true; } > "$E2E_OUT/fail-no-custom-dump.xml"; e2e_screenshot fail-no-custom; exit 1; }
diag "slider drag -> Custom chip ✓"
e2e_screenshot 04-sheet-custom

# --- 6. playback continues --------------------------------------------------------
adb_e shell input keyevent KEYCODE_BACK; sleep 2
wait_present "Pause" || { echo "e2e: FAIL — playback stopped while tuning" >&2; e2e_screenshot fail-stopped; exit 1; }
diag "still playing after sheet dismissed ✓"

# --- unfolded ----------------------------------------------------------------------
adb_e shell wm size 2076x2152 >/dev/null; adb_e shell wm density 480 >/dev/null; sleep 4
wait_present "Skip silence on" || { echo "e2e: FAIL — unfolded: toggle not on" >&2; e2e_screenshot fail-unfolded-no-toggle; exit 1; }
assert_toggle_fill unfolded
long_press_text "Skip silence on"
wait_present "Shortest pause" || { echo "e2e: FAIL — unfolded: tuning sheet did not open" >&2; e2e_screenshot fail-unfolded-sheet; exit 1; }
assert_fully_on_screen "Shortest pause slider"
tap_text "Shortest pause increase"
wait_present "skipping pauses of 2.05s or longer" || { echo "e2e: FAIL — unfolded: Shortest pause + arrow did not step up" >&2; e2e_screenshot fail-unfolded-arrow; exit 1; }
diag "unfolded: step arrow works ✓"
e2e_screenshot 05-unfolded-sheet
e2e_assert_status_bar_legible "$E2E_OUT/05-unfolded-sheet.png" unfolded || exit 1
adb_e shell input keyevent KEYCODE_BACK; sleep 2
wait_present "Pause" || { echo "e2e: FAIL — unfolded: playback stopped" >&2; exit 1; }
adb_e shell wm size reset >/dev/null 2>&1 || true
adb_e shell wm density reset >/dev/null 2>&1 || true

diag "PASS — toggle defaults on and taps toggle, with a solid filled background when on and no fill when off (folded + unfolded); long press sheet fits without scrolling (folded + unfolded); presets, slider and step arrows drive the tuning (arrows step 0.05s, flip Custom, clamp at max); playback continues"
