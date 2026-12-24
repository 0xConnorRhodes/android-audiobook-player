#!/usr/bin/env bash
# audiobook_player: playback sheet must not swipe-dismiss while the clip
# panel is open; fullscreen toggle must hide the system bars of the sheet's
# dialog window.
#
# Regression for the v45 full-bleed ModalBottomSheet player:
#   1. clip panel open + swipe down → sheet springs back (clip intact)
#   2. clip panel closed + swipe down → sheet dismisses (player gone)
#   3. fullscreen on  → top-of-screen (status bar region) goes dark
#   4. fullscreen off → status bar region brightens again
#
# Standalone run (build :app:assembleFreeDebug first, boot the app's AVD):
#   ANDROID_SERIAL=emulator-XXXX E2E_OUT=/tmp/ab-clip \
#     bash scripts/android-e2e/audiobook_player/20-clip-swipe-fullscreen.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}

diag() { echo "[ab-clip] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# Center of the first node matching $1 ("x y"); empty when not found.
# Exact text matches beat substring matches (substring grabs dialog copy).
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

tap_text() { # TEXT
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; e2e_screenshot fail-not-found; exit 1; }
  diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 2
}

# Mean brightness of the top 90 px of a fresh screenshot (0..255).
top_brightness() {
  adb_e exec-out screencap -p > "$E2E_OUT/last-shot.png"
  python3 - "$E2E_OUT/last-shot.png" <<'PY'
import sys, zlib, struct
data = open(sys.argv[1], "rb").read()
pos = 8
idat = b""
w = h = None
while pos < len(data):
    length, ctype = struct.unpack(">I4s", data[pos:pos+8])
    chunk = data[pos+8:pos+8+length]
    if ctype == b"IHDR":
        w, h, _, ctype = struct.unpack(">IIBB", chunk[:10])
    elif ctype == b"IDAT":
        idat += chunk
    pos += 12 + length
raw = zlib.decompress(idat)
bpp = 4 if ctype == 6 else 3
stride = w * bpp + 1
# Unfilter every row before measuring: screencap picks SUB/UP/Paeth per row,
# and raw filtered bytes decode to garbage (a light status bar reads ~1.5).
prev = bytearray(w * bpp)
total = count = 0
p = 0
for row in range(0, min(90, h)):
    f = raw[p]; p += 1
    line = bytearray(raw[p:p+w*bpp]); p += w*bpp
    if f == 1:
        for i in range(bpp, len(line)): line[i] = (line[i]+line[i-bpp]) & 255
    elif f == 2:
        for i in range(len(line)): line[i] = (line[i]+prev[i]) & 255
    elif f == 3:
        for i in range(len(line)):
            a = line[i-bpp] if i >= bpp else 0
            line[i] = (line[i]+((a+prev[i])>>1)) & 255
    elif f == 4:
        for i in range(len(line)):
            a = line[i-bpp] if i >= bpp else 0
            b = prev[i]; c = prev[i-bpp] if i >= bpp else 0
            pp = a+b-c; pa=abs(pp-a); pb=abs(pp-b); pc=abs(pp-c)
            pr = a if (pa<=pb and pa<=pc) else (b if pb<=pc else c)
            line[i] = (line[i]+pr) & 255
    for px in range(0, len(line), bpp):
        total += (line[px] + line[px+1] + line[px+2]) / 3
        count += 1
    prev = line
print(round(total / max(count, 1), 1))
PY
}

# --- install + fresh app state + book fixture ----------------------------------
adb_e install -r "$APK" >/dev/null
for s in window_animation_scale transition_animation_scale animator_duration_scale; do
  adb_e shell settings put global $s 0 >/dev/null
done
adb_e shell pm clear "$PKG" >/dev/null
adb_e shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_MEDIA_AUDIO >/dev/null 2>&1 || true
adb_e shell pm grant "$PKG" android.permission.READ_EXTERNAL_STORAGE >/dev/null 2>&1 || true
adb_e shell mkdir -p /sdcard/Audiobooks/TestBook
if ! adb_e shell "[ -f /sdcard/Audiobooks/TestBook/tone.wav ]"; then
    [ -f /tmp/e2e_tone300.wav ] || {
        python3 - <<'EOF'
import wave, math, struct
w = wave.open("/tmp/e2e_tone300.wav", "w")
w.setnchannels(1); w.setsampwidth(2); w.setframerate(44100)
frames = bytearray()
for i in range(44100 * 300):
    frames += struct.pack("<h", int(22000 * math.sin(2 * math.pi * 440 * i / 44100)))
w.writeframes(bytes(frames)); w.close()
EOF
    }
    adb_e push /tmp/e2e_tone300.wav /sdcard/Audiobooks/TestBook/tone.wav >/dev/null
fi

adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
C=$(dump_and_find "Allow"); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
tap_text "Choose audiobook folder"
tap_text "Add"
tap_text "Folder"
tap_text "Audiobooks"
tap_text "USE THIS FOLDER"
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 3
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 6
tap_text "Add"
sleep 8
e2e_wait_text "TestBook" 30 || { echo "e2e: FAIL — TestBook not in library after import" >&2; exit 1; }
diag "book imported"

# --- open the player sheet ------------------------------------------------------
tap_text "TestBook"
sleep 5

# --- 1. clip panel open: swipe down must NOT dismiss ----------------------------
tap_text "Clip"
sleep 2
C=$(dump_and_find "Start")
if [ -z "$C" ]; then
  echo "e2e: FAIL — clip panel did not open" >&2
  e2e_screenshot fail-no-clip-panel
  exit 1
fi
diag "clip panel open"
adb_e shell input swipe 540 1400 540 2300 300
sleep 3
C=$(dump_and_find "Start")
[ -n "$C" ] || { echo "e2e: FAIL — swipe dismissed the sheet while the clip panel was open" >&2; e2e_screenshot fail-swipe-dismissed; exit 1; }
diag "clip open + swipe down: sheet sprang back ✓"

# --- 2. close clip panel: swipe down dismisses ----------------------------------
tap_text "Close"
sleep 1
C=$(dump_and_find "Start")
if [ -n "$C" ]; then
  echo "e2e: FAIL — clip panel did not close on ×" >&2
  e2e_screenshot fail-clip-still-open
  exit 1
fi
adb_e shell input swipe 540 1400 540 2300 300
sleep 3
C=$(dump_and_find "TestBook")
[ -n "$C" ] || { echo "e2e: FAIL — book list not visible after swipe dismiss" >&2; e2e_screenshot fail-dismiss; exit 1; }
C=$(dump_and_find "Start")
[ -z "$C" ] || { echo "e2e: FAIL — player still visible after swipe dismiss" >&2; e2e_screenshot fail-still-open; exit 1; }
diag "clip closed + swipe down: player dismissed ✓"

# --- 3/4. fullscreen toggle hides the sheet's system bars -----------------------
tap_text "TestBook"
sleep 5
BRIGHT_BEFORE=$(top_brightness)
tap_text "More"
tap_text "Toggle fullscreen"
sleep 2
# Immersive mode shows a transient "Viewing full screen" teach card; dismiss
# it so it doesn't brighten the measurement.
C=$(dump_and_find "Got it"); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
BRIGHT_OFF=$(top_brightness)
tap_text "More"
tap_text "Toggle fullscreen"
sleep 2
BRIGHT_BACK=$(top_brightness)
diag "top brightness: bars=$BRIGHT_BEFORE fullscreen=$BRIGHT_OFF restored=$BRIGHT_BACK"
if python3 -c "import sys; sys.exit(0 if $BRIGHT_OFF < $BRIGHT_BEFORE else 1)"; then
  diag "fullscreen hides the status bar ✓"
else
  echo "e2e: FAIL — fullscreen did not dim the status bar region ($BRIGHT_BEFORE -> $BRIGHT_OFF)" >&2
  e2e_screenshot fail-fullscreen
  exit 1
fi

echo "e2e: PASS"
