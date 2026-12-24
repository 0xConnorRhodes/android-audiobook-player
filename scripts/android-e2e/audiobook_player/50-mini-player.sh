#!/usr/bin/env bash
# audiobook_player: the docked mini player (Podcasts-style bar above the tab bar).
#
# While a book plays, the library gains a mini player docked between the
# content and the On phone / On deck tab bar: 56dp cover, book title over the
# current chapter, bare play/pause, 3dp progress hairline. While it is docked
# the library play FAB is hidden (one play/pause control per screen).
#
#   1. import the fixture book, start playback (player sheet opens)
#   2. swipe the player down — library returns WITH the mini player docked:
#      exactly ONE "Pause" content-desc (mini bar; the FAB must be gone),
#      the book title present in the mini bar (a second title node, below
#      the library row), and NO subtitle/chapter line ("tone") anywhere
#   3. tapping the mini bar row (bottom-most title match) reopens the player
#   4. dismiss again, switch to the On deck tab: mini player still docked
#   5. unfolded form factor (2076x2152 @ 480dpi): cold icon launch while
#      playing lands on the player (v53 must not regress), swipe down, mini
#      player docked on both tabs; wm overrides reset at start and end
#
# Artifacts: screenshots land in $E2E_OUT for visual review.
#
# Standalone run (multi-flavor app; build :app:assembleFreeDebug first):
#   ANDROID_SERIAL=emulator-5554 E2E_OUT=/tmp/ab-mini \
#     AB_APK=/path/to/app-free-debug.apk \
#     bash scripts/android-e2e/audiobook_player/50-mini-player.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

mini_diag() { echo "[ab-mini] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

# Center of the node matching $1, as "x y". With $2="last", prefers the
# BOTTOM-MOST match (the mini bar sits under the identical library card
# text); default prefers the first (top-most) exact match.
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

tap_text() { # TEXT [last] — poll for a node containing TEXT (up to 20s), tap it
  local C="" i
  for i in $(seq 1 10); do
    C=$(dump_and_find "$1" "${2:-first}")
    [ -n "$C" ] && break
    sleep 2
  done
  [ -n "$C" ] || { echo "e2e: FAIL — step not found: $1" >&2; exit 1; }
  mini_diag "tap $1 -> $C"
  adb_e shell input tap $C
  sleep 3
}

pause_count() { # number of content-desc="Pause" nodes (mini bar + FAB, if shown)
  e2e_dump | grep -c 'content-desc="Pause"' || true
}

# --- install + fresh app state + book fixture ----------------------------------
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
e2e_screenshot 00-launch
# The SAF confirm dialog can lag several seconds behind USE THIS FOLDER on a
# fresh AVD — poll for it instead of one-shot checks.
allow_tap() { # — poll up to ~12s for the ALLOW dialog, tap it when it shows
  local C="" i
  for i in $(seq 1 6); do
    C=$(dump_and_find "ALLOW")
    [ -n "$C" ] && break
    sleep 2
  done
  if [ -n "$C" ]; then
    mini_diag "ALLOW -> $C"
    adb_e shell input tap $C
    sleep 2
  else
    mini_diag "no ALLOW dialog found (maybe already granted)"
  fi
}
C=$(dump_and_find "Allow"); [ -n "$C" ] && { adb_e shell input tap $C; sleep 2; }
step() { tap_text "$1"; sleep 1; }
step "Choose audiobook folder"
e2e_screenshot 00-onboarding-folder-picker
step "Add"
step "Folder"    # Voice asks: single file or folder as book?
step "Audiobooks"
step "USE THIS FOLDER"
allow_tap
allow_tap
step "Add"   # confirm book-root mode
e2e_screenshot 01-onboarding-added
sleep 8
# First scan on a fresh AVD can be slow — poll for the book row.
FOUND=""
for i in $(seq 1 30); do
  e2e_dump | grep -q "TestBook" && { FOUND=1; break; }
  sleep 2
done
[ -n "$FOUND" ] || { echo "e2e: FAIL — book not in library after import" >&2; e2e_dump >&2; e2e_screenshot fail-no-book; exit 1; }

# --- 1. open the book, start playback -------------------------------------------
tap_text "TestBook"   # opens the playback sheet over the list
sleep 2
tap_text "Play"   # FAB desc: Play (stopped) / Pause (playing)
sleep 2
for i in $(seq 1 15); do
  [ -n "$(dump_and_find 'Pause')" ] && break
  sleep 2
done
[ -n "$(dump_and_find 'Pause')" ] || { echo "e2e: FAIL — playback never started (no Pause control)" >&2; e2e_screenshot fail-not-playing; exit 1; }
if ! e2e_dump | grep -q 'class="android.widget.SeekBar"'; then
  echo "e2e: FAIL — player screen lacks its seek bar" >&2
  e2e_screenshot fail-no-seekbar
  exit 1
fi
mini_diag "playback started, player sheet open"

# --- 2. swipe down: library returns with the mini player docked ------------------
adb_e shell input swipe 540 900 540 2200 350
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — swipe-down did not dismiss to the library" >&2; e2e_screenshot fail-swipe-dismiss; exit 1; }
NC=$(pause_count)
if [ "$NC" != "1" ]; then
  echo "e2e: FAIL — expected exactly 1 Pause control (mini player) with the FAB hidden, found $NC" >&2
  e2e_screenshot fail-pause-count
  exit 1
fi
if [ -n "$(e2e_dump | grep 'content-desc="Play"')" ]; then
  echo "e2e: FAIL — a Play-desc node is visible while the mini player should be the only control" >&2
  e2e_screenshot fail-play-visible
  exit 1
fi
C=$(dump_and_find "$BOOK" last)
[ -n "$C" ] || { echo "e2e: FAIL — mini player title not on screen" >&2; e2e_screenshot fail-no-mini; exit 1; }
if e2e_dump | grep -q 'text="tone"'; then
  echo "e2e: FAIL — mini player still shows the chapter/subtitle line (tone)" >&2
  e2e_screenshot fail-mini-subtitle
  exit 1
fi
TITLES=$(e2e_dump | grep -o "text=\"$BOOK\"" | wc -l)
[ "$TITLES" -ge 2 ] || { echo "e2e: FAIL — expected the book title in both the library row and the mini player, found $TITLES" >&2; e2e_screenshot fail-mini-title-count; exit 1; }
mini_diag "mini player docked on On phone (1 pause control, title only, no subtitle line)"
e2e_screenshot 01-mini-player-on-phone

# --- 3. tapping the mini bar reopens the player ----------------------------------
tap_text "$BOOK" last   # bottom-most match = the mini bar row, not the card
sleep 1
e2e_wait_text "More" 15 || { echo "e2e: FAIL — mini player tap did not reopen the player" >&2; e2e_screenshot fail-reopen; exit 1; }
if ! e2e_dump | grep -q 'class="android.widget.SeekBar"'; then
  echo "e2e: FAIL — reopened screen lacks its seek bar" >&2
  e2e_screenshot fail-reopen-no-seekbar
  exit 1
fi
mini_diag "mini player tap reopened the full player"
e2e_screenshot 02-player-reopened-from-mini

# --- 3b. swipe UP on the bar is a second way to expand ---------------------------
adb_e shell input swipe 540 900 540 2200 350
sleep 2
e2e_wait_text "On phone" 15 || { echo "e2e: FAIL — second dismiss did not show the library" >&2; e2e_screenshot fail-dismiss-3b; exit 1; }
C=$(dump_and_find "$BOOK" last)
[ -n "$C" ] || { echo "e2e: FAIL — mini player not docked before the swipe-up phase" >&2; e2e_screenshot fail-no-mini-3b; exit 1; }
read -r MX MY <<< "$C"
# Slow drag up: the playback sheet must track the finger (no pause-then-
# animate). Screenrecord covers the whole gesture; mid-drag screenshots
# capture the partially-expanded sheet over the live library (frame evidence
# is decoded from the recording below). The drag is deliberately slow —
# the first drag composes the whole player screen, which takes a few frames
# under the software renderer; a fast fling would out-run the birth.
adb_e shell rm -f /data/local/tmp/e2e_swipeup.mp4 >/dev/null 2>&1
adb_e shell "screenrecord --time-limit 10 /data/local/tmp/e2e_swipeup.mp4" </dev/null >/dev/null 2>&1 &
sleep 1
adb_e shell input swipe $MX $MY $MX $((MY - 700)) 1200 &
SWPID=$!
sleep 0.5
adb_e exec-out screencap -p > "$E2E_OUT/02b1-mid-drag-early.png" 2>/dev/null || true
sleep 0.45
adb_e exec-out screencap -p > "$E2E_OUT/02b2-mid-drag-late.png" 2>/dev/null || true
wait $SWPID
e2e_wait_text "More" 20 || { echo "e2e: FAIL — swipe up on the mini player did not reopen the player" >&2; e2e_screenshot fail-swipe-up; exit 1; }
# Poll: the settle animation + the still-running screenrecord keep the a11y
# tree busy, so a single dump right after release is often stale.
SEEKBAR=""
for i in $(seq 1 10); do
  e2e_dump | grep -q 'class="android.widget.SeekBar"' && { SEEKBAR=1; break; }
  sleep 1
done
[ -n "$SEEKBAR" ] || { echo "e2e: FAIL — swipe-up reopened screen lacks its seek bar" >&2; e2e_screenshot fail-swipe-up-no-seekbar; exit 1; }
mini_diag "mini player swipe up reopened the full player (drag-linked)"
e2e_screenshot 02b-player-reopened-from-swipe-up
adb_e shell "while pgrep -f 'screenrecord.*e2e_swipeu[f]' >/dev/null; do sleep 1; done" >/dev/null 2>&1
adb_e pull /data/local/tmp/e2e_swipeup.mp4 "$E2E_OUT/mini-player-swipe-up.mp4" >/dev/null 2>&1 || true
mini_diag "drag screenrecord saved: $E2E_OUT/mini-player-swipe-up.mp4"

# --- 3c. the bar's play/pause button stays a tap, and pausing keeps the bar ------
adb_e shell input swipe 540 900 540 2200 350
sleep 2
e2e_wait_text "On phone" 15 || { echo "e2e: FAIL — third dismiss did not show the library" >&2; e2e_screenshot fail-dismiss-3c; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — expected 1 Pause control before the tap phase, found $NC" >&2; e2e_screenshot fail-pause-3c; exit 1; }
tap_text "Pause"   # the bar's button only — the FAB is hidden, so this is unique
sleep 1
NC=$(pause_count)
[ "$NC" = "0" ] || { echo "e2e: FAIL — Pause control still visible after tapping it ($NC)" >&2; e2e_screenshot fail-pause-tap; exit 1; }
PLAY=$(e2e_dump | grep -c 'content-desc="Play"' || true)
[ "$PLAY" = "1" ] || { echo "e2e: FAIL — expected the bar's button to flip to Play, found $PLAY" >&2; e2e_screenshot fail-play-state; exit 1; }
mini_diag "bar pause button pauses playback in place (bar stays docked, FAB hidden)"
e2e_screenshot 02c-mini-paused
tap_text "Play"   # resume
sleep 1
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — playback did not resume from the bar button (Pause controls: $NC)" >&2; e2e_screenshot fail-resume; exit 1; }
mini_diag "bar play button resumes playback"

# --- 3d. collapse sensitivity: the Podcasts 150dp positional rule ----------------
# A slow downward drag SHORT of 150dp (315px = ~114dp at this AVD's 2.75
# density) springs back open; a slow drag PAST 150dp (500px = ~181dp
# travel, ~178dp after the touch slop the detector consumes) collapses.
# Both slow (600ms), so neither is a fling — the raw displacement at
# release alone decides (Podcasts' dragY rule).
tap_text "$BOOK" last   # open the player for the collapse phases
sleep 1
e2e_wait_text "More" 15 || { echo "e2e: FAIL — player did not open for the collapse phases" >&2; e2e_screenshot fail-3d-open; exit 1; }
adb_e shell input swipe 540 900 540 1215 600
sleep 2
e2e_wait_text "More" 15 || { echo "e2e: FAIL — 120dp slow drag collapsed the player (must spring back)" >&2; e2e_screenshot fail-3d-short; exit 1; }
mini_diag "120dp slow drag springs back open"
e2e_screenshot 02d-short-drag-springs-back
adb_e shell input swipe 540 900 540 1400 600
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — slow drag past 150dp did not collapse the player" >&2; e2e_screenshot fail-3d-collapse; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — mini bar not docked after the 157dp collapse (Pause controls: $NC)" >&2; e2e_screenshot fail-3d-docked; exit 1; }
mini_diag "slow drag past 150dp collapses to the docked mini player"
e2e_screenshot 02e-slow-drag-past-150dp-collapses

# --- 3e. configurable dismiss distance: Settings -> 50dp -> short drag collapses --
# Default 150dp behaviour was just proven in 3d (120dp springs back, a slow
# drag past 150dp collapses). Now set the most sensitive option (50dp) in
# Settings and show a short ~75dp slow drag (200px on this AVD) — which
# springs back at the 150dp default — collapses to the mini player.
TAP=$(dump_and_find "Preferences")
[ -n "$TAP" ] || { echo "e2e: FAIL — Settings gear not found" >&2; e2e_screenshot fail-3e-gear; exit 1; }
adb_e shell input tap $TAP
sleep 2
# The settings screen opens on the audiobook-folders section; the gesture
# row sits below the fold, and Compose only exposes near-viewport items to
# uiautomator — scroll until the row enters the dump.
ROW=""
for i in $(seq 1 8); do
  ROW=$(dump_and_find "Swipe down to dismiss player")
  [ -n "$ROW" ] && break
  adb_e shell input swipe 540 1800 540 700 300
  sleep 1
done
[ -n "$ROW" ] || { echo "e2e: FAIL — dismiss-distance settings row not found" >&2; e2e_screenshot fail-3e-settings; exit 1; }
mini_diag "dismiss-distance row found after $((i - 1)) scrolls"
TAP=$ROW
adb_e shell input tap $TAP
sleep 2
e2e_wait_text "most sensitive" 15 || { echo "e2e: FAIL — dismiss-distance dialog not found" >&2; e2e_screenshot fail-3e-dialog; exit 1; }
e2e_screenshot 02f-settings-dismiss-distance
TAP=$(dump_and_find "50 dp")
adb_e shell input tap $TAP
sleep 1
TAP=$(dump_and_find "Set")
[ -n "$TAP" ] || { echo "e2e: FAIL — dialog confirm button not found" >&2; e2e_screenshot fail-3e-confirm; exit 1; }
adb_e shell input tap $TAP
sleep 2
adb_e shell input keyevent 4          # settings screen -> library
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — did not return to the library" >&2; e2e_screenshot fail-3e-library; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — mini bar not docked after the settings change" >&2; e2e_screenshot fail-3e-bar; exit 1; }
tap_text "$BOOK" last
sleep 1
e2e_wait_text "More" 15 || { echo "e2e: FAIL — player did not open at the 50dp setting" >&2; e2e_screenshot fail-3e-open; exit 1; }
adb_e shell input swipe 540 900 540 1100 600    # 200px ≈ 73dp, slow
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — ~75dp drag did not collapse at the 50dp setting" >&2; e2e_screenshot fail-3e-collapse; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — mini bar not docked after the ~75dp collapse" >&2; e2e_screenshot fail-3e-docked; exit 1; }
mini_diag "50dp setting: ~75dp slow drag collapses to the mini player"
e2e_screenshot 02g-short-drag-50dp-collapses
tap_text "$BOOK" last   # re-open so phase 4 starts from an open sheet
sleep 1
e2e_wait_text "More" 15 || { echo "e2e: FAIL — player did not re-open before the On deck phase" >&2; e2e_screenshot fail-3d-reopen; exit 1; }

# --- 4. On deck tab: mini player still docked ------------------------------------
adb_e shell input swipe 540 900 540 2200 350
sleep 2
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — second swipe-down did not dismiss to the library" >&2; e2e_screenshot fail-swipe-dismiss-2; exit 1; }
tap_text "On deck"
e2e_wait_text "Next" 15 || { echo "e2e: FAIL — On deck tab did not show its filter chip" >&2; e2e_screenshot fail-on-deck; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — mini player not docked on On deck (Pause controls: $NC)" >&2; e2e_screenshot fail-on-deck-mini; exit 1; }
mini_diag "mini player docked on On deck"
e2e_screenshot 03-mini-player-on-deck

# --- 5. unfolded form factor ------------------------------------------------------
# Near-square window (the foldable's inner display). Re-enter through the
# v53 direct-entry path: BACK out of the app (force-stop would kill the
# playback FGS and lose the precondition) — the activity finishes while the
# book keeps playing — then icon-launch while playing must land on the
# player. Swipe down to the docked mini player from there.
adb_e shell wm size 2076x2152 >/dev/null
adb_e shell wm density 480 >/dev/null
sleep 4
adb_e shell input keyevent 4; sleep 2   # player -> library (or library -> finish)
adb_e shell input keyevent 4; sleep 3   # library -> finish
if [ "$(adb_e shell dumpsys activity activities 2>/dev/null | grep -c voice.app.MainActivity)" != "0" ]; then
  adb_e shell input keyevent 4; sleep 2
fi
if [ "$(adb_e shell dumpsys activity activities 2>/dev/null | grep -c voice.app.MainActivity)" != "0" ]; then
  echo "e2e: FAIL — activity did not finish; unfolded icon launch would not be cold" >&2
  e2e_screenshot fail-unfolded-still-alive
  exit 1
fi
if ! adb_e shell dumpsys media_session 2>/dev/null | grep -q 'state=PLAYING'; then
  echo "e2e: FAIL — playback stopped before the unfolded icon-relaunch phase" >&2
  e2e_screenshot fail-unfolded-not-playing
  exit 1
fi
adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
sleep 6
e2e_wait_text "More" 30 || { echo "e2e: FAIL — unfolded icon launch while playing did not reach the player (v53 regression?)" >&2; e2e_screenshot fail-unfolded-entry; exit 1; }
mini_diag "unfolded: icon launch while playing landed on the player (v53 ok)"
# Dismiss the sheet: fast fling anchored on the cover (a slow drag or a swipe
# started on the seek slider can get claimed instead). Retry until the sheet
# is gone — the sheet's own close node is a 1px strip, useless to tap.
for attempt in 1 2 3; do
  adb_e shell input swipe 1038 1000 1038 2100 200
  sleep 2
  if ! e2e_dump | grep -q 'content-desc="Close sheet"'; then
    break
  fi
  mini_diag "dismiss attempt $attempt failed — sheet still open"
done
if e2e_dump | grep -q 'content-desc="Close sheet"'; then
  echo "e2e: FAIL — could not dismiss the player on the unfolded screen" >&2
  e2e_screenshot fail-unfolded-dismiss
  exit 1
fi
e2e_wait_text "On phone" 15 || { echo "e2e: FAIL — unfolded dismiss did not show the library tab bar" >&2; e2e_screenshot fail-unfolded-dismiss; exit 1; }
# The recreated activity may restore either pager page — normalize to On phone.
tap_text "On phone"
e2e_wait_text "Current" 15 || { echo "e2e: FAIL — On phone tab did not show Current" >&2; e2e_screenshot fail-unfolded-current; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — unfolded On phone: Pause controls: $NC" >&2; e2e_screenshot fail-unfolded-mini; exit 1; }
mini_diag "unfolded: mini player docked on On phone, FAB hidden"
e2e_screenshot 04-unfolded-mini-player-on-phone
tap_text "On deck"
e2e_wait_text "Next" 15 || { echo "e2e: FAIL — unfolded On deck tab did not show" >&2; e2e_screenshot fail-unfolded-on-deck; exit 1; }
NC=$(pause_count)
[ "$NC" = "1" ] || { echo "e2e: FAIL — unfolded On deck: Pause controls: $NC" >&2; e2e_screenshot fail-unfolded-on-deck-mini; exit 1; }
e2e_screenshot 05-unfolded-mini-player-on-deck

adb_e shell wm size reset >/dev/null
adb_e shell wm density reset >/dev/null

mini_diag "PASS — mini player docked on both tabs with the FAB hidden; tap reopens the player; v53 icon launch intact"
