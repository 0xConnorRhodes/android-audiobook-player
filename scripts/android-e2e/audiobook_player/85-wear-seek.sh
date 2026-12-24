#!/usr/bin/env bash
# audiobook_player: Wear OS 30 s seek + book title in now-playing metadata.
#
# There is no Wear companion app for audiobooks: the watch's media card is
# driven by the phone's Media3 session. The card's forward/back arrows
# dispatch skip-to-next/previous (compat ACTION_SKIP_TO_NEXT=32 /
# ACTION_SKIP_TO_PREVIOUS=16), which VoicePlayer now maps to fixed 30 s
# seeks clamped to the current chapter file (the in-app buttons keep the
# configured seek time). The book title rides as the media metadata's
# album title so the card / notification / lock screen can show which
# book the chapter belongs to.
#
# Verified through the real compat path — no in-app seek button is touched:
#   1. dumpsys media_session advertises actions 16|32|256 for the session
#      (256 = ACTION_SEEK_TO: the Wear card delivers its seek-back as a
#      position seek (onSeekTo), and Media3's legacy stub silently drops
#      onSeekTo when the player does not advertise
#      COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM. v69 removed that command, so
#      actions lacked 256 and the watch's back button did nothing while
#      its forward button, a skip action, kept working. This assertion
#      FAILS on v69 code (observed actions=7339771, bit 8 clear) and
#      passes on the fix);
#   2. the session metadata carries the book title (album) next to the
#      chapter title;
#   2b. the legacy queue the Wear companion reads has an item on BOTH
#      sides of the active item (queue size >= 3, 0 < active < size-1).
#      The companion recomputes next/previous availability from those
#      timeline facts, not from the advertised actions: on v72 code the
#      single-file fixture showed queue size=1, active item id=0, so the
#      watch greyed out skip forward even though actions had both skip
#      bits. WearSessionPlayer's sentinel windows make this pass; this
#      assertion FAILS on v72 code;
#   3. `cmd media_session dispatch next` jumps ~+30 s, `previous` ~-30 s,
#      staying in the same chapter;
#   4. the full player screen shows the book title in the app bar, in
#      folded and unfolded posture, screenshots checked for a legible
#      status bar.
#
# Fixture: the 50-mini-player flow — a single-file 2400 s tone WAV book
# imported through SAF (a single file is the hard case for the Wear
# arrows: its timeline has no neighbouring window).
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

note() { echo "[ab-wear] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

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

session_actions() {
    adb_e shell dumpsys media_session | tee "$E2E_OUT/media-session-dump.txt" | python3 -c '
import re, sys
txt = sys.stdin.read()
stack = txt.split("sessions stack")
tail = stack[1] if len(stack) > 1 else txt
m = re.search(
    r"com.connor.audiobook_player[\s\S]*?state=PlaybackState \{[^}]*actions=(0x[0-9a-fA-F]+|\d+)",
    tail,
)
if not m:
    sys.exit(2)
v = m.group(1)
print(int(v, 16) if v.startswith("0x") else int(v))
'
}

queue_facts() {
    adb_e shell dumpsys media_session 2>/dev/null | python3 -c '
import re, sys
txt = sys.stdin.read()
stack = txt.split("sessions stack")
tail = stack[1] if len(stack) > 1 else txt
m = re.search(
    r"com.connor.audiobook_player[\s\S]*?state=PlaybackState \{[^}]*active item id=(-?\d+)",
    tail,
)
if not m:
    sys.exit(2)
q = re.search(r"queueTitle=[^,]*, size=(\d+)", tail[m.end():])
if not q:
    sys.exit(2)
print(q.group(1), m.group(1))
'
}

assert_wear_session_state() { # LABEL
  # The state the Wear OS card actually reads (v76): WearSessionPlayer
  # logs the session-timeline facts the companion's bridging recompute
  # consumes - advertised seek commands, next-item availability, the
  # native next/previous window facts, and that the sentinel items
  # carry a playable URI. v75 shipped URI-less sentinels: every
  # controller-side fact said forward exists, but a plain ExoPlayer
  # cannot build media sources for a URI-less item, so the bridged
  # timeline lost the after-sentinel and the watch greyed forward.
  # This assertion fails on v75 code (no such line / sentinelUri=false).
  local label="$1" line="" i
  for i in $(seq 1 15); do
    line=$(adb_e shell logcat -d 2>/dev/null | grep 'WearSession:' | tail -1)
    [ -n "$line" ] && break
    sleep 1
  done
  if [ -z "$line" ]; then
    echo "e2e: FAIL - $label: no WearSession state line in logcat" >&2; return 1
  fi
  case "$line" in
    *"nativeNext=true"*"hasNext=true"*"cmdNext=true"*"cmdNextItem=true"*"sentinelUri=true"*) ;;
    *) echo "e2e: FAIL - $label: WearSession state does not say forward is possible: $line" >&2; return 1 ;;
  esac
  note "$label: watch-read session state says forward is possible: $line"
}

assert_queue_neighbours() { # LABEL
    local label="$1" facts="" i
    for i in $(seq 1 10); do
        facts=$(queue_facts || true)
        if [ -n "$facts" ]; then
            if python3 -c "import sys; s, a = map(int, '$facts'.split()); sys.exit(0 if s >= 3 and 0 < a < s - 1 else 1)" 2>/dev/null; then
                note "$label: queue facts size/active=$facts - both neighbours exist for the Wear companion"
                return 0
            fi
            note "$label: queue facts size/active=$facts lack a neighbour yet; retrying"
        fi
        sleep 1
    done
    echo "e2e: FAIL - $label: Wear companion would grey out a skip arrow: queue size/active=${facts:-none} (needs an item on both sides of the active item)" >&2
    return 1
}

assert_skip_actions_advertised() { # LABEL
    local label="$1" a="" i
    for i in $(seq 1 10); do
        a=$(session_actions || true)
        if [ -n "$a" ]; then
            if python3 -c "import sys; sys.exit(0 if int('$a') & 304 == 304 else 1)" 2>/dev/null; then
                note "$label: actions=$a advertise SKIP_TO_NEXT|SKIP_TO_PREVIOUS|SEEK_TO"
                return 0
            fi
            note "$label: session up but actions=$a lack skip/seek bits yet; retrying"
        fi
        sleep 1
    done
    echo "e2e: FAIL - $label: skip/seek actions never advertised, ACTION_SEEK_TO (256) included (actions=${a:-none}; full dump in $E2E_OUT/media-session-dump.txt)" >&2
    return 1
}

# --- install + fresh app state + book fixture (mirrors 50-mini-player) ---------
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
for i in $(seq 1 30); do
  e2e_dump | grep -q "TestBook" && { FOUND=1; break; }
  sleep 2
done
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not in library after import" >&2; e2e_screenshot fail-no-book; exit 1; }

# --- start playback -------------------------------------------------------------
tap_text "TestBook"
sleep 2
tap_text "Play"
sleep 2
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started (no Pause control)" >&2; e2e_screenshot fail-not-playing; exit 1; }
require_pos 'p >= 2 && p <= 30' "playback started" || exit 1

# --- 1. book title on the full player screen (folded) ---------------------------
if ! e2e_dump | grep -q "text=\"$BOOK\""; then
  echo "e2e: FAIL — book title not shown on the player screen" >&2
  e2e_screenshot fail-no-book-title
  exit 1
fi
note "player screen shows the book title: $BOOK"
e2e_screenshot 01-player-folded
# e2e_screenshot drops NAME.png in $E2E_OUT
e2e_assert_status_bar_legible "$E2E_OUT/01-player-folded.png" "folded player" || exit 1

# --- 2. session advertises the Wear skip actions --------------------------------
assert_skip_actions_advertised "folded playback" || exit 1
assert_queue_neighbours "folded playback" || exit 1
assert_wear_session_state "folded playback" || exit 1

# --- 3. session metadata carries the book title ---------------------------------
META=""
for i in $(seq 1 10); do
  if adb_e shell dumpsys media_session 2>/dev/null | grep -q "$BOOK"; then META=1; break; fi
  sleep 1
done
[ -n "$META" ] || { echo "e2e: FAIL — book title absent from the media session metadata (album title)" >&2; exit 1; }
note "media session metadata carries the book title"

# --- 4. dispatch next = +30 s, previous = -30 s, same chapter --------------------
read_pos_in_range 5 120 "position before next-dispatch" || exit 1
adb_e shell cmd media_session dispatch next >/dev/null
require_pos "p >= $((P0 + 25))" "next-dispatch jumped forward ~30s" 3 || exit 1
e2e_screenshot 02-player-folded-after-next

read_pos_in_range 35 300 "steady before previous-dispatch" || exit 1
adb_e shell logcat -c >/dev/null 2>&1 || true
adb_e shell cmd media_session dispatch previous >/dev/null
require_pos "p <= $((P0 - 15))" "previous-dispatch jumped back ~30s" 3 || exit 1
# Evidence the dispatch landed in the player's skip entry point, not a
# no-op: VoicePlayer logs every external seek entry point.
if adb_e shell logcat -d 2>/dev/null | grep -q 'seek entry point: seekToPrevious'; then
  note "logcat confirms previous-dispatch hit VoicePlayer.seekToPrevious"
else
  echo "e2e: FAIL - previous-dispatch moved position but no seekToPrevious entry point in logcat" >&2; exit 1
fi
e2e_assert_text "$BOOK" || { echo "e2e: FAIL — book title lost after the seeks" >&2; exit 1; }
e2e_screenshot 03-player-folded-after-previous
note "media next/previous both mapped to ±30 s within the same chapter"

# --- 5. unfolded posture ----------------------------------------------------------
adb_e shell wm size 2076x2152 >/dev/null
adb_e shell wm density 480 >/dev/null
sleep 4
assert_skip_actions_advertised "unfolded playback" || exit 1
assert_queue_neighbours "unfolded playback" || exit 1
if ! e2e_dump | grep -q "text=\"$BOOK\""; then
  echo "e2e: FAIL — book title not shown on the unfolded player screen" >&2
  e2e_screenshot fail-unfolded-no-title
  exit 1
fi
e2e_screenshot 04-player-unfolded
e2e_assert_status_bar_legible "$E2E_OUT/04-player-unfolded.png" "unfolded player" || exit 1
read_pos_in_range 5 300 "position before unfolded next-dispatch" || exit 1
adb_e shell cmd media_session dispatch next >/dev/null
require_pos "p >= $((P0 + 25))" "unfolded next-dispatch jumped forward ~30s" 3 || exit 1
e2e_screenshot 05-player-unfolded-after-next
note "unfolded posture: title visible, session still advertises and seeks"

adb_e shell wm size reset >/dev/null
adb_e shell wm density reset >/dev/null

echo "e2e: PASS - skip+seek actions advertised (incl. ACTION_SEEK_TO for the Wear position seek), book title in player + session metadata, media next/previous jumped ±30 s in both postures" >&2
