#!/usr/bin/env bash
# audiobook_player: the automation's remote "play" command (the Music Player
# pattern) — the automation launcher fires the gadget `intent` at
# voice.app.RemoteCommandActivity with --es cmd '{"action":"play"}'
# --es command_id <id>; the app opens on the current book and resumes it
# at its saved position, cold process included. Regression scenario: the
# component does not exist before the remote front door lands, so the
# command never runs.
#
#   1. seed one book via the SAF onboarding (same fixture as
#      40-notification-launch), play it ~8 s, pause (position saved)
#   2. force-stop the app (process death), adb root (the activity is
#      guarded by the automation signature permission — same as the music
#      player), fire the EXACT intent spec the gadget builds
#   3. assert: RemoteCommand logcat line status=started, the media session
#      reaches PLAYING, the app opened directly on the player, and the
#      session position advances past the saved one
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?}"
E2E_OUT="${E2E_OUT:?}"
APK=${AB_APK:-${E2E_APK:-}}
COMMAND_ID="e2e-remote-$(date +%s)"

note() { echo "scenario: $*" >&2; }

[ -f "$APK" ] || { echo "e2e: FAIL — no APK (set E2E_APK/AB_APK or let the runner install)" >&2; exit 1; }
adb_e install -r "$APK" >/dev/null

# Center of the first node matching $1, as "x y" (text or content-desc,
# exact match preferred over substring — same as 40-notification-launch).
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

tap_text() { # TEXT — poll for a node containing TEXT (up to 20s), tap it
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  note "tap $1"
  adb_e shell input tap $C
  sleep 3
}

# PlaybackState (state number + positionMs) of the audiobook session:
# "state position" (STATE_PLAYING=3, STATE_PAUSED=2).
session_state_pos() {
    adb_e shell dumpsys media_session 2>/dev/null | python3 -c '
import re, sys
txt = sys.stdin.read()
tail = ""
for m in re.finditer(r"com.connor.audiobook_player[\s\S]*?(?=androidx\.media3\.session\.id\. |$)", txt):
    tail = m.group(0)
st = re.search(r"state=PlaybackState \{state=(?:[A-Z_]+\()?(\d+)", tail)
pos = re.search(r"position=(-?\d+)", tail)
print(st.group(1) if st else "", pos.group(1) if pos else "")
'
}

# --- fresh app state + book fixture (same as 40-notification-launch) ---------
adb_e shell am force-stop "$PKG" >/dev/null
# uiautomator dumps come back with an empty a11y tree while any animation is
# running; kill window/transition scales, keep animator_duration_scale at 1
# (Compose honors it).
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
e2e_wait_text "TestBook" 30 || { echo "e2e: FAIL — book not in library after import" >&2; exit 1; }

# --- open the book, play ~8 s, pause ------------------------------------------
tap_text "TestBook"   # opens the playback sheet over the list
sleep 2
tap_text "Play"       # FAB desc: Play (stopped) / Pause (playing)
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started" >&2; exit 1; }
sleep 8
tap_text "Pause"      # clean pause → position saved
# session position while paused = the saved resume point
SAVED_MS=""
for i in $(seq 1 10); do
    OUT=$(session_state_pos)
    if [ "${OUT%% *}" = "2" ]; then
        SAVED_MS=$(echo "$OUT" | cut -d" " -f2)
        [ -n "$SAVED_MS" ] && [ "$SAVED_MS" -gt 5000 ] && break
    fi
    sleep 1
done
[ -n "$SAVED_MS" ] || { echo "e2e: FAIL — no session position > 5 s after pause (last=$OUT)" >&2; exit 1; }
note "paused at positionMs=$SAVED_MS; force-stopping and firing the remote play"

# --- the remote command, exactly what the gadget delivers --------------------
adb_e shell am force-stop "$PKG"
sleep 1.5
adb_e root >/dev/null 2>&1; sleep 2; adb_e wait-for-device
adb_e logcat -c

# One device-side command string, payload single-quoted (adb shell JSON
# learning); full class path voice.app.RemoteCommandActivity.
adb_e shell "am start -n $PKG/voice.app.RemoteCommandActivity \
    -a com.connor.audiobook_player.remote.COMMAND \
    --es cmd '{\"action\":\"play\"}' \
    --es command_id $COMMAND_ID"

i=0
until adb_e logcat -d -s RemoteCommand:* 2>/dev/null | grep -q "status=started"; do
    [ "$i" -lt 40 ] || { echo "scenario: remote command never reported started" >&2
                         adb_e logcat -d -s RemoteCommand:* | tail -5 >&2; exit 1; }
    sleep 1; i=$((i + 1))
done
note "cold intent -> command started ($((i))s)"

# session reaches PLAYING and the position advances past the saved one
STATE=""; POS_MS=""
for i in $(seq 1 30); do
    OUT=$(session_state_pos)
    STATE=${OUT%% *}
    POS_MS=$(echo "$OUT" | cut -d" " -f2)
    if [ "$STATE" = "3" ] && [ -n "$POS_MS" ] && [ "$POS_MS" -gt "$SAVED_MS" ]; then break; fi
    sleep 1
done
[ "$STATE" = "3" ] || { echo "e2e: FAIL — session never PLAYING after remote play (last state=$STATE)" >&2; exit 1; }
[ -n "$POS_MS" ] && [ "$POS_MS" -gt "$SAVED_MS" ] || { echo "e2e: FAIL — position never advanced past $SAVED_MS (last=$POS_MS)" >&2; exit 1; }
note "resumed playing at positionMs=$POS_MS"

# the app opened directly on the player (the playCurrent start destination)
e2e_wait_text "More" 30 || { echo "e2e: FAIL — app did not open on the player" >&2; e2e_screenshot fail-not-player; exit 1; }
e2e_screenshot 01-remote-play-resumed

adb_e logcat -d -b crash > "$E2E_OUT/crash.log" 2>&1 || true
note "PASS — remote play resumed the current book at its saved position"
