#!/usr/bin/env bash
# audiobook_player: BOTH Wear skip arrows enabled + working, asserted ON
# the physical Pixel Watch 2 (not on a phone-side proxy).
#
# Regression guarded: the Wear skip-forward defect fixed in v78. The
# phone's session carried fabricated sentinel windows from a hand-built
# media3 Timeline subclass; the Wear companion's recompute over the
# bridged session credits only REAL playlist windows, so the watch
# greyed out skip forward while every phone-side surface (85-wear-seek
# included) looked correct. Four phone-side fixes passed their proxies
# and still failed on the wrist. This scenario therefore asserts where
# the defect was visible: on the watch itself.
#   learnings/
#   wear-sentinel-windows-must-be-real-playlist-items.md
# The companion's verdict is also readable as the bridged PlaybackState
# actions on the watch: 5114 = both arrows live, 5082 = forward greyed.
# The dump is saved as evidence and hard-fails the run if it shows 5082.
#
# A REAL-DEVICE scenario (no emulator): the phone under test must be
# the phone the watch is paired with (the bridged session only exists
# for the paired phone), and the watch must be reachable over Wi-Fi ADB
# from the server (serial 43111RTJWWQH64; the wireless-debugging port is
# mDNS-advertised, discovered below when not already connected):
#
#   the e2e runner audiobook_player 86-watch-skip-arrows \
#       --serial <paired phone adb serial>
#
# Fixture: the 50/85 flow — a single-file 2400 s tone WAV book imported
# through SAF (a single file is the hard case: its timeline has no
# neighbouring window, which is exactly where fabrication crept in).
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-de.ph1b.audiobook}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the paired phone}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}
WATCH_SERIAL_NO="${WATCH_SERIAL_NO:-43111RTJWWQH64}"

note() { echo "[ab-watch] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# --- resolve the watch ---------------------------------------------------------
find_watch() {
  local d s line addr port
  for d in $(adb devices 2>/dev/null | awk '$2=="device"{print $1}'); do
    s=$(adb -s "$d" shell getprop ro.serialno 2>/dev/null | tr -d '\r')
    if [ "$s" = "$WATCH_SERIAL_NO" ]; then echo "$d"; return 0; fi
  done
  # Not connected: the watch's wireless-debugging port is random and
  # mDNS-advertised (_adb-tls-connect._tcp); the server's adb is already
  # paired with it, so connect authenticates with the stored key.
  line=$(timeout 25 avahi-browse -rpt _adb-tls-connect._tcp 2>/dev/null \
    | grep -i "pixel watch" | head -1)
  if [ -n "$line" ]; then
    addr=$(echo "$line" | cut -d';' -f8)
    port=$(echo "$line" | cut -d';' -f9)
    if [ -n "$addr" ] && [ -n "$port" ]; then
      adb connect "$addr:$port" >/dev/null 2>&1 || sleep 2
      adb connect "$addr:$port" >/dev/null 2>&1 || true
      s=$(adb -s "$addr:$port" shell getprop ro.serialno 2>/dev/null | tr -d '\r')
      if [ "$s" = "$WATCH_SERIAL_NO" ]; then echo "$addr:$port"; return 0; fi
    fi
  fi
  return 1
}

WATCH=$(find_watch) || {
  echo "e2e: FAIL — Pixel Watch 2 (serial $WATCH_SERIAL_NO) not reachable over ADB from this host. It must be on the LAN with wireless debugging on (see learnings/pixel-watch-wifi-adb-install.md)." >&2
  exit 1
}
note "watch: $WATCH ($(adb -s "$WATCH" shell getprop ro.product.model | tr -d '\r'))"
wat() { adb -s "$WATCH" "$@"; }

watch_dump() {
  local out i
  for i in 1 2 3; do
    wat shell "rm -f /data/local/tmp/e2e_watch_dump.xml" >/dev/null 2>&1
    if out=$(wat shell "uiautomator dump /data/local/tmp/e2e_watch_dump.xml >/dev/null 2>&1; [ -f /data/local/tmp/e2e_watch_dump.xml ] && cat /data/local/tmp/e2e_watch_dump.xml"); then
      if [ -n "$out" ]; then printf '%s' "$out"; return 0; fi
    fi
    sleep 0.5
  done
  echo "e2e: uiautomator dump failed on the watch" >&2
  return 1
}

# --- phone fixture helpers (mirror 85-wear-seek) --------------------------------
dump_and_find() {
  e2e_dump | E2E_T="$1" E2E_PICK="${2:-first}" python3 -c '
import os, re, sys
target = os.environ["E2E_T"].lower()
pick = os.environ.get("E2E_PICK", "first")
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
    center = (int((int(bm.group(1)) + int(bm.group(3))) // 2), int((int(bm.group(2)) + int(bm.group(4))) // 2))
    if any(t.lower() == target for t in texts):
        exact.append(center)
    if any(target in t.lower() for t in texts):
        contains.append(center)
pool = exact or contains
if not pool:
    print("")
elif pick == "last":
    print(*max(pool, key=lambda c: c[1]))
else:
    print(*pool[0])'
}

tap_text() { # TEXT [last]
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1" "${2:-first}")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  adb_e shell input tap $C
  sleep 3
}

player_pos_sec() {
    e2e_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
for m in re.finditer(r"text=\"(\d+):(\d{2})\"", xml):
    print(int(m.group(1)) * 60 + int(m.group(2)))
    sys.exit(0)
sys.exit(1)
' 2>/dev/null
}

require_pos() { # ARITH-EXPR(on $p) LABEL [POLLS]
    local label="$2" polls="${3:-8}" p="" i
    for i in $(seq 1 "$polls"); do
        p=$(player_pos_sec || true)
        if [ -n "$p" ] && eval "(( $1 ))"; then
            note "$label: position ${p}s"
            return 0
        fi
        sleep 1
    done
    echo "e2e: FAIL - $label: position never satisfied ($1), last=${p:-none}" >&2
    return 1
}

read_pos_in_range() { # MIN MAX LABEL
    P0=""
    local min="$1" max="$2" label="$3" i
    for i in $(seq 1 8); do
        P0=$(player_pos_sec || true)
        if [ -n "$P0" ] && [ "$P0" -ge "$min" ] && [ "$P0" -le "$max" ]; then
            note "$label: position ${P0}s"
            return 0
        fi
        sleep 1
    done
    echo "e2e: FAIL - $label: position never in [$min,$max] (last=${P0:-none})" >&2
    return 1
}

# --- install + fresh app state + book fixture (mirrors 85/50) -------------------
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
for i in $(seq 1 30); do
  e2e_dump | grep -q "TestBook" && { FOUND=1; break; }
  sleep 2
done
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not in library after import" >&2; exit 1; }

tap_text "TestBook"
sleep 2
tap_text "Play"
sleep 2
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started on the phone (no Pause control)" >&2; exit 1; }
require_pos 'p >= 2 && p <= 30' "phone playback started" || exit 1

# --- 1. bridged PlaybackState actions on the watch (evidence) -------------------
# 5114 = both arrows live; 5082 = forward greyed (the v78 defect shape).
ACTIONS=""
for i in $(seq 1 15); do
  wat shell dumpsys media_session > "$E2E_OUT/watch-media-session.txt" 2>/dev/null || true
  ACTIONS=$(python3 -c '
import re, sys
txt = open(sys.argv[1]).read()
vals = [int(v) for v in re.findall(r"actions=(\d+)", txt)]
print(" ".join(str(v) for v in vals))
' "$E2E_OUT/watch-media-session.txt" 2>/dev/null || true)
  case " $ACTIONS " in *" 5114 "*|*" 5082 "*) break ;; esac
  sleep 2
done
note "watch bridged PlaybackState actions seen: ${ACTIONS:-none} (dump: watch-media-session.txt)"
case " $ACTIONS " in
  *" 5082 "*) echo "e2e: FAIL — watch bridged actions=5082: skip forward greyed on the watch (fabricated-timeline shape)" >&2; exit 1 ;;
esac

# --- 2. media card on the watch: both skip arrows present and enabled -----------
wat shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
wat shell am start -a android.intent.action.MUSIC_PLAYER >/dev/null 2>&1 || true
skip_buttons() { # prints: next <enabled> <cx> <cy> / prev <enabled> <cx> <cy>
  watch_dump | python3 -c '
import re, sys
xml = sys.stdin.read()
fams = {
    "next": ("next", "skip forward", "skip to next"),
    "prev": ("previous", "prev", "skip back", "skip to previous"),
}
found = {}
for node in re.finditer(r"<node [^>]*>", xml):
    tag = node.group(0)
    dm = re.search(r" content-desc=\"([^\"]*)\"", tag)
    tm = re.search(r" text=\"([^\"]*)\"", tag)
    em = re.search(r" enabled=\"(true|false)\"", tag)
    bm = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", tag)
    if not bm:
        continue
    label = ((dm.group(1) if dm else "") + " " + (tm.group(1) if tm else "")).lower()
    for fam, words in fams.items():
        if fam in found:
            continue
        if any(w in label for w in words):
            cx = (int(bm.group(1)) + int(bm.group(3))) // 2
            cy = (int(bm.group(2)) + int(bm.group(4))) // 2
            found[fam] = (em.group(1) if em else "?", cx, cy, label.strip())
for fam in ("next", "prev"):
    if fam in found:
        e, cx, cy, label = found[fam]
        print(fam, e, cx, cy, label)
'
}
BTN=""
for i in $(seq 1 15); do
  BTN=$(skip_buttons || true)
  [ "$(echo "$BTN" | grep -c .)" -ge 2 ] && break
  sleep 2
done
echo "$BTN" > "$E2E_OUT/watch-skip-buttons.txt"
NEXT_LINE=$(echo "$BTN" | awk '$1=="next"')
PREV_LINE=$(echo "$BTN" | awk '$1=="prev"')
[ -n "$NEXT_LINE" ] && [ -n "$PREV_LINE" ] || {
  echo "e2e: FAIL — media card on the watch did not show both skip buttons (found: ${BTN:-none}; see watch-skip-buttons.txt)" >&2
  wat shell screencap -p /data/local/tmp/e2e_watch.png >/dev/null 2>&1 || true
  wat pull /data/local/tmp/e2e_watch.png "$E2E_OUT/fail-media-card.png" >/dev/null 2>&1 || true
  exit 1
}
note "watch media card buttons: $NEXT_LINE / $PREV_LINE"
echo "$NEXT_LINE" | grep -q " next true " || { echo "e2e: FAIL — skip FORWARD is not enabled on the watch media card: $NEXT_LINE" >&2; exit 1; }
echo "$PREV_LINE" | grep -q " prev true " || { echo "e2e: FAIL — skip BACK is not enabled on the watch media card: $PREV_LINE" >&2; exit 1; }
note "both skip arrows enabled on the watch media card"
wat shell screencap -p /data/local/tmp/e2e_watch.png >/dev/null 2>&1 || true
wat pull /data/local/tmp/e2e_watch.png "$E2E_OUT/01-watch-media-card.png" >/dev/null 2>&1 || true

# --- 3. tap skip forward ON THE WATCH: the phone position must jump ~+30 s ------
read_pos_in_range 5 120 "position before watch next-tap" || exit 1
NX=$(echo "$NEXT_LINE" | awk '{print $3}'); NY=$(echo "$NEXT_LINE" | awk '{print $4}')
wat shell input tap "$NX" "$NY"
require_pos "p >= $((P0 + 20))" "watch skip-forward moved the phone playback ~+30s" 6 || exit 1

# --- 4. tap skip back ON THE WATCH: the phone position must drop ----------------
read_pos_in_range 35 300 "position before watch prev-tap" || exit 1
PX=$(echo "$PREV_LINE" | awk '{print $3}'); PY=$(echo "$PREV_LINE" | awk '{print $4}')
wat shell input tap "$PX" "$PY"
require_pos "p <= $((P0 - 15))" "watch skip-back moved the phone playback ~-30s" 6 || exit 1

echo "e2e: PASS - on the physical watch: both skip arrows enabled on the media card, bridged actions=${ACTIONS:-n/a} (5082 absent), watch taps skipped the phone playback ±30 s in the single-file book" >&2
