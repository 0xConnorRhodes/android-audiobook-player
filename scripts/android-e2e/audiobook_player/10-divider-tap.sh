#!/usr/bin/env bash
# audiobook_player: the volume adjust divider must snap to EXACTLY +0.0 dB.
#
# Reliability scenario for the center-tick tap-to-zero feature on the
# volume adjust slider (−25…+25 dB). The bug this guards against: the tap
# landed at the finger position (−0.1, +0.3, −1.1 were reported) instead
# of zero because the detector's coroutine was restarted mid-gesture.
#
#   1. ten jittered taps on the divider → label exactly +0.0 every time
#   2. taps near the strip edge (±40px ≈ ±15dp @420dpi) → exactly +0.0
#   3. negative control: tap outside the strip → NOT zero, near tapped value
#   4. drag from the divider to 40% → slider lands ≈−5 (strip must not eat drags)
#   5. tap divider again after the drag → exactly +0.0
#
# Standalone run (multi-flavor app; build :app:assembleFreeDebug first):
#   1. build:  ssh tp 'cd ~/builds/apk/audiobook_player &&
#              . /etc/set-environment &&
#              JAVA_HOME=$(ls -d /nix/store/*-temurin-bin-21*/ | head -1)
#              ./gradlew :app:assembleFreeDebug'
#   2. boot:   emulator -avd e2e-test-audiobook_player-vol -no-window \
#                -no-boot-anim -gpu swiftshader_indirect -no-snapshot -port 5590 &
#   3. run:    ANDROID_SERIAL=emulator-5590 E2E_OUT=/tmp/ab-div \
#                bash scripts/android-e2e/audiobook_player/10-divider-tap.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}

tap_diag() { echo "[ab-div] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# Center of the first node matching $1, as "x y". Empty when not found.
# Checks text AND content-desc (a FAB often has desc only), and prefers an
# exact match over a substring hit: tapping substring matches grabs dialog
# copy like "...a book or a folder?" instead of the Folder option.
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

# Gain number from the dialog title, e.g. "+0.0"; "none" when missing.
gain_label() {
  e2e_dump | python3 -c '
import re, sys
m = re.search(r"Volume adjust: ([+-]?[0-9.]+) dB", sys.stdin.read())
print(m.group(1) if m else "none")'
}

assert_exact_zero() { # DESC
  local v
  v=$(gain_label)
  if [ "$v" = "none" ]; then
    echo "e2e: FAIL — gain label missing ($1)" >&2
    e2e_screenshot fail-label-missing
    exit 1
  fi
  if ! python3 -c "import sys; sys.exit(0 if $v == 0.0 else 1)"; then
    echo "e2e: FAIL — $1: divider tap landed at $v dB, wanted exactly 0.0" >&2
    e2e_screenshot fail-not-zero
    exit 1
  fi
  tap_diag "$1 -> $v dB (exact zero)"
}

tap_text() { # TEXT — poll for a node containing TEXT (up to 20s), tap it
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  tap_diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 3
}

# --- install + fresh app state + book fixture ----------------------------------
adb_e install -r "$APK" >/dev/null
# uiautomator dumps come back with an empty a11y tree while any animation is
# running (Compose screens never reach uiautomator's idle state); kill scales.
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
e2e_wait_text "TestBook" 30 || { echo "e2e: FAIL — TestBook not in library after import" >&2; exit 1; }

# --- open playback screen -> overflow -> Volume adjust --------------------------
C=$(dump_and_find "TestBook"); adb_e shell input tap $C
sleep 4
step "More"
step "Volume adjust"
sleep 1

# --- slider bounds; divider = exact middle ---------------------------------------
read SL ST SR SB <<< "$(e2e_dump | python3 -c '
import re, sys
bars = re.findall(r"class=\"android.widget.SeekBar\"[^>]*bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", sys.stdin.read())
left, top, right, bot = map(int, bars[0])
print(left, top, right, bot)')"
W=$((SR - SL))
CX=$((SL + W / 2))
CY=$(((ST + SB) / 2))
tap_diag "slider [$SL,$ST][$SR,$SB] width=$W divider=($CX,$CY)"

# --- 1. ten jittered taps on the divider -----------------------------------------
for i in $(seq 1 10); do
  JX=$((CX + (RANDOM % 9) - 4))
  JY=$((CY + (RANDOM % 5) - 2))
  adb_e shell input tap $JX $JY
  sleep 1.5
  assert_exact_zero "jittered tap $i/10"
done
e2e_screenshot 01-ten-taps-zero

# --- 2. taps near the strip edge (±40px; strip half ≈58px @420dpi) ----------------
adb_e shell input tap $((CX - 40)) $CY; sleep 1.5
assert_exact_zero "strip edge left (−40px)"
adb_e shell input tap $((CX + 40)) $CY; sleep 1.5
assert_exact_zero "strip edge right (+40px)"
e2e_screenshot 02-strip-edges-zero

# --- 3. negative control: outside the strip a tap must NOT zero -------------------
adb_e shell input tap $((CX + 120)) $CY; sleep 1.5
V=$(gain_label)
[ "$V" != "none" ] || { echo "e2e: FAIL — label missing for outside-strip tap" >&2; exit 1; }
if ! python3 -c "import sys; sys.exit(0 if abs($V) > 0.5 else 1)"; then
  echo "e2e: FAIL — tap 120px right of divider zeroed anyway ($V dB); strip is too wide" >&2
  exit 1
fi
WANT=$(python3 -c "print(120 / $W * 50)")
OK=$(python3 -c "print(1 if abs($V - $WANT) <= 2.5 else 0)")
[ "$OK" = "1" ] || { echo "e2e: FAIL — outside-strip tap landed at $V dB, wanted ≈$WANT" >&2; exit 1; }
tap_diag "outside strip (+120px) -> $V dB (no snap, as designed)"

# --- 4. drag from the divider to 40% — strip must not eat drags -------------------
DX=$((SL + W * 4 / 10))
adb_e shell input swipe $CX $CY $DX $CY 400
sleep 1.5
V=$(gain_label)
[ "$V" != "none" ] || { echo "e2e: FAIL — label missing after drag" >&2; exit 1; }
OK=$(python3 -c "print(1 if abs($V + 5) <= 2.5 else 0)")
[ "$OK" = "1" ] || { echo "e2e: FAIL — drag from divider landed at $V dB, wanted ≈−5" >&2; exit 1; }
tap_diag "drag divider→40% -> $V dB (drag survived the strip)"
e2e_screenshot 03-drag-worked

# --- 5. tap divider again → exact zero --------------------------------------------
adb_e shell input tap $CX $CY; sleep 1.5
assert_exact_zero "tap after drag"
e2e_screenshot 04-final-zero

tap_diag "PASS — divider taps snap to exactly 0.0 dB; drags unaffected"
