#!/usr/bin/env bash
# audiobook_player: perceived-volume equivalence for the book gain slider,
# measured from the AVD's REAL audio output (QEMU wav backend).
#
# The user's standard: the same number must produce the same loudness
# regardless of which app's slider it is dialed on, when used
# independently. audio_preamp is the benchmark (1.00 dB per unit, pinned
# by the android-audio-preamp repo's scripts/android-e2e/audio_preamp/05-volume.sh); this scenario dials
# the book gain to ≈-5 through the real UI and asserts the captured RMS
# drops by the dialed amount.
#
# This app is multi-flavor and the shared runner builds :app:assembleDebug,
# so run it STANDALONE:
#   1. build:  ssh tp 'cd ~/builds/apk/audiobook_player &&
#              . /etc/set-environment &&
#              JAVA_HOME=$(ls -d /nix/store/*-temurin-bin-21*/ | head -1)
#              ./gradlew :app:assembleFreeDebug'   (branch checked out first)
#   2. boot:   QEMU_AUDIO_DRV=wav QEMU_WAV_PATH=/tmp/emuaudio-audiobook.wav \
#              emulator -avd e2e-test-audiobook_player-vol -no-window \
#                -no-boot-anim -gpu swiftshader_indirect \
#                -no-snapshot-save -port 5680 &
#   3. run:    ANDROID_SERIAL=emulator-5680 E2E_OUT=/tmp/ab-out \
#                bash scripts/android-e2e/audiobook_player/05-volume.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the wav-backend emulator}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
WAV=/tmp/emuaudio-audiobook.wav
APK=${AB_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}

vol_diag() { echo "[ab-volume] $*"; }

[ -f "$WAV" ] || { echo "e2e: FAIL — $WAV missing (boot with QEMU_AUDIO_DRV=wav)" >&2; exit 1; }
[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

dump_and_find() {
  adb_e shell rm -f /data/local/tmp/u.xml
  sleep 1
  adb_e shell uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1
  adb_e shell cat /data/local/tmp/u.xml > /tmp/uab.xml 2>/dev/null
  python3 - "$1" <<'PY'
import re, sys
txt = open("/tmp/uab.xml", errors="replace").read()
m = re.search(r'(?:text|content-desc)="' + re.escape(sys.argv[1]) + r'"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt)
if m:
    print((int(m.group(1))+int(m.group(3)))//2, (int(m.group(2))+int(m.group(4)))//2)
PY
}
wsize() { stat -c %s "$WAV"; }
started() { adb_e shell dumpsys audio 2>/dev/null | grep -q "state:started"; }
wait_captured() {
  local need=$(( $(stat -c %s "$WAV") + $2 * 176400 ))
  for i in $(seq 40); do
    [ "$(stat -c %s "$WAV")" -ge "$need" ] && return 0
    sleep 3
  done
  return 1
}
regime_rms() {
  python3 - "$WAV" "$1" <<'EOF'
import struct, math, sys, statistics
path, pos = sys.argv[1], int(sys.argv[2])
sec = 176400
with open(path, "rb") as f:
    f.seek(44 + max(0, pos - 44 - 60 * sec))
    d = f.read(60 * sec)
smp = struct.unpack(f"<{len(d)//2}h", d[: len(d)//2*2])
buckets = []
for i in range(0, len(smp) - sec, sec):
    c = smp[i:i+sec]
    buckets.append(math.sqrt(sum(x*x for x in c) / len(c)))
if not buckets:
    print(0.000001); sys.exit()
run = [buckets[-1]]
for v in reversed(buckets[:-1]):
    med = statistics.median(run)
    if med > 0 and abs(20 * math.log10(v / med)) <= 0.6:
        run.append(v)
    else:
        break
print(f"{statistics.median(run):.6f}")
EOF
}
vol_diag() { echo "[ab-volume] $*"; }

# --- fresh app state + book fixture -------------------------------------------
adb_e shell settings put global podcasts_disable_sync 1 >/dev/null 2>&1 || true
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
step() { # DESC — tap or fail loudly
  C=$(dump_and_find "$1")
  [ -n "$C" ] || { echo "e2e: FAIL — import step not found: $1" >&2; exit 1; }
  vol_diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 4
}
step "Choose audiobook folder"
step "Add"
step "Folder"    # Voice asks: single file or folder as book?
step "Audiobooks"
C=$(dump_and_find "USE THIS FOLDER"); [ -z "$C" ] && C=$(dump_and_find "Use This Folder")
[ -n "$C" ] || { echo "e2e: FAIL — USE THIS FOLDER not found" >&2; exit 1; }
adb_e shell input tap $C; sleep 3
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 3
C=$(dump_and_find "ALLOW"); [ -n "$C" ] && adb_e shell input tap $C
sleep 6
step "Add"   # confirm book-root mode
sleep 8
e2e_wait_text "TestBook" 30 || { echo "e2e: FAIL — TestBook not in library after import" >&2; exit 1; }

# --- play (book row tap opens the playback screen; FAB starts audio) ----------
C=$(dump_and_find "TestBook"); adb_e shell input tap $C
sleep 4
C=$(dump_and_find "Play"); [ -n "$C" ] && adb_e shell input tap $C
for i in $(seq 15); do started && break; sleep 2; done
started || { echo "e2e: FAIL — playback never started" >&2; exit 1; }
L1=$(wsize)
wait_captured "$L1" 30 || { echo "e2e: FAIL — capture stalled" >&2; exit 1; }
R1=$(regime_rms "$(wsize)")
[ "$(python3 -c "print(1 if $R1 > 1 else 0)")" = "1" ] || {
    echo "e2e: FAIL — captured audio silent while book should play" >&2; exit 1
}
vol_diag "book gain 0: rms $R1"
e2e_screenshot 01-baseline

# --- Volume adjust: overflow menu -> dialog slider -> ≈-5 ----------------------
C=$(dump_and_find "More"); adb_e shell input tap $C
sleep 3
C=$(dump_and_find "Volume adjust")
[ -n "$C" ] || { echo "e2e: FAIL — no Volume adjust menu item" >&2; exit 1; }
adb_e shell input tap $C
sleep 3
adb_e shell rm -f /data/local/tmp/u.xml
sleep 1
adb_e shell uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1
adb_e shell cat /data/local/tmp/u.xml > /tmp/uab.xml 2>/dev/null
read SX SY <<< "$(python3 - <<'PY'
import re
txt = open("/tmp/uab.xml", errors="replace").read()
bars = list(re.finditer(r'class="android.widget.SeekBar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt))
m = bars[0]
left, top, right, bot = map(int, m.groups())
print(left + int((right-left)*0.4), (top+bot)//2)
PY
)"
adb_e shell input tap $SX $SY
sleep 3
adb_e shell rm -f /data/local/tmp/u.xml
sleep 1
adb_e shell uiautomator dump /data/local/tmp/u.xml >/dev/null 2>&1
DIALED=$(adb_e shell cat /data/local/tmp/u.xml | python3 -c "
import re, sys
m = re.search(r'Volume adjust: ([+-]?[0-9.]+) dB', sys.stdin.read())
print(m.group(1) if m else 'none')")
[ "$DIALED" != "none" ] || { echo "e2e: FAIL — gain label not found" >&2; exit 1; }
vol_diag "book slider dialed: $DIALED dB"
okd=$(python3 -c "print(1 if abs($DIALED + 5) <= 1.5 else 0)")
[ "$okd" = "1" ] || { echo "e2e: FAIL — wanted ≈-5, slider landed at $DIALED" >&2; exit 1; }
L2=$(wsize)
wait_captured "$L2" 30 || { echo "e2e: FAIL — capture stalled" >&2; exit 1; }
R2=$(regime_rms "$(wsize)")
D_AB=$(python3 -c "import math; print(f'{20*math.log10($R1/$R2):.2f}')")
vol_diag "audiobook at ${DIALED} dB: rms $R2 (delta ${D_AB} dB)"
e2e_screenshot 02-gain-applied

# --- assert against the audio_preamp benchmark (≈1 dB per unit) ----------------
EXP=$(python3 -c "print(-float('$DIALED'))")
ok=$(python3 -c "print(1 if abs($D_AB - $EXP) <= 2.0 else 0)")
[ "$ok" = "1" ] || {
    echo "e2e: FAIL — ${DIALED} dB dial changed captured output ${D_AB} dB (expected ${EXP} ±2)" >&2
    exit 1
}

# --- restore 0, pause -----------------------------------------------------------
read SX SY <<< "$(python3 - <<'PY'
import re
txt = open("/tmp/uab.xml", errors="replace").read()
m = re.search(r'class="android.widget.SeekBar"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', txt)
left, top, right, bot = map(int, m.groups())
print(left + (right-left)//2, (top+bot)//2)
PY
)"
adb_e shell input tap $SX $SY
sleep 2
adb_e shell input keyevent 4   # close dialog
sleep 1
adb_e shell input tap 540 2169 # pause FAB
e2e_screenshot 03-restored
vol_diag "PASS — ${DIALED} dB dial attenuated captured output ${D_AB} dB (benchmark ≈1 dB/unit)"
