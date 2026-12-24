#!/usr/bin/env bash
# audiobook_player: swipe-to-star on library list rows (v60 feature,
# v61 direction flip).
#
# A RIGHT swipe on a book row stars it (star icon with content-desc
# "Starred" appears on the row); a second right swipe unstares it. The
# leftward drag belongs to the library pager (local → server tab), so
# the scenario also proves coexistence: a left swipe ON the row must
# switch to the On deck tab WITHOUT starring, and a right swipe must
# never change tabs. Full star → restart → unstar cycle runs FOLDED,
# then again UNFOLDED on the pooled fold AVD.
#
# MUST run on the fold AVD (posture switching via adb emu fold/unfold):
#   the e2e runner audiobook_player 60-swipe-star --device-class fold
#
# Standalone run (build :app:assembleFreeDebug first, boot the fold AVD):
#   ANDROID_SERIAL=emulator-55XX E2E_OUT=/tmp/ab-star \
#     bash scripts/android-e2e/audiobook_player/60-swipe-star.sh
. "${BASH_SOURCE[0]%/*}/../lib.sh"
PKG="${E2E_PKG:-com.connor.audiobook_player}"
ANDROID_SERIAL="${ANDROID_SERIAL:?set to the audiobook_player fold AVD}"
E2E_OUT="${E2E_OUT:?set to an artifact dir}"
APK=${AB_APK:-${E2E_APK:-app/build/outputs/apk/free/debug/app-free-debug.apk}}

BOOK="SwipeStarBook"
star_diag() { echo "[ab-star] $*"; }

[ -f "$APK" ] || { echo "e2e: FAIL — $APK missing (build :app:assembleFreeDebug first)" >&2; exit 1; }

posture() { # 0 = folded (CLOSED), 2 = unfolded (OPENED)
    adb_e shell cmd device_state print-state 2>/dev/null | head -1 | tr -dc '0-9'
}
set_posture() { # fold|unfold
    local want="$1" cur waited=0 target=0
    [ "$want" = unfold ] && target=2
    cur="$(posture)"
    if [ "$want" = fold ] && [ "$cur" != "0" ]; then adb_e emu fold >/dev/null; fi
    if [ "$want" = unfold ] && [ "$cur" != "2" ]; then adb_e emu unfold >/dev/null; fi
    while [ "$(posture)" != "$target" ]; do
        if [ "$waited" -ge 25 ]; then
            echo "e2e: FAIL — posture never became $want (still $(posture))" >&2
            exit 1
        fi
        sleep 1; waited=$((waited + 1))
    done
    sleep 3 # activity recreate + insets settle
}

swipe_row_right() { # left→right drag across the book row (drag-follow gesture)
    # Stay well inside the screen: an end x within ~24dp of the edge is
    # claimed by the system back gesture (the app went home mid-scenario
    # once the swipe ended at x=40).
    local w h x1 y1 x2 y2 cy
    read -r x1 y1 x2 y2 <<< "$(e2e_node_bounds "$BOOK")"
    read -r w h <<< "$(e2e_disp_size)"
    cy=$((y1 + (y2 - y1) / 2))
    adb_e shell input swipe $((w * 25 / 100)) $cy $((w * 75 / 100)) $cy 600
}

swipe_page_left() { # fast left fling starting ON the row — pager switches to On deck
    # input-swipe velocity is diluted by event interpolation: the pager's
    # fling gate needs ~700px+ of travel in ≤100ms on the fold AVD —
    # slower/shorter flings never advance the page (measured 2026-11).
    local w h x1 y1 x2 y2 cy
    read -r x1 y1 x2 y2 <<< "$(e2e_node_bounds "$BOOK")"
    read -r w h <<< "$(e2e_disp_size)"
    cy=$((y1 + (y2 - y1) / 2))
    adb_e shell input swipe $((w * 78 / 100)) $cy $((w * 22 / 100)) $cy 100
}

swipe_page_right() { # fast right fling mid-screen — On deck back to On phone
    local w h cy
    read -r w h <<< "$(e2e_disp_size)"
    cy=$((h * 45 / 100))
    adb_e shell input swipe $((w * 22 / 100)) $cy $((w * 78 / 100)) $cy 100
}

node_on_screen() { # TEXT — exit 0 when the node's bounds intersect the viewport
    local b w h
    b=$(e2e_node_bounds "$1" 2>/dev/null) || return 1
    read -r w h <<< "$(e2e_disp_size)"
    set -- $b
    [ "$1" -lt "$w" ] && [ "$3" -gt 0 ] && [ "$2" -lt "$h" ] && [ "$4" -gt 0 ]
}

# Page markers must be bounds-aware: the pager keeps the offscreen page
# composed (beyondViewportPageCount = 1), so both pages' texts are always
# in the dump — only the bounds tell which page is on screen.
wait_page_state() { # on-phone|on-deck — poll until the book row is on/off screen
    local want="$1" waited=0
    while true; do
        if node_on_screen "$BOOK"; then
            [ "$want" = on-phone ] && return 0
        else
            [ "$want" = on-deck ] && return 0
        fi
        if [ "$waited" -ge 15 ]; then
            echo "e2e: FAIL — page never became $want" >&2
            e2e_dump | head -c 2000 >&2
            return 1
        fi
        sleep 1; waited=$((waited + 1))
    done
}

relaunch() { # force-stop + cold launch, wait for the library
    adb_e shell am force-stop "$PKG" >/dev/null
    sleep 2
    adb_e shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null
    e2e_wait_text "$BOOK" 30 || { echo "e2e: FAIL — library did not show $BOOK after relaunch" >&2; e2e_screenshot_matching_display "fail-no-book-after-relaunch"; exit 1; }
    sleep 2 # let the row composition settle before gestures
}

wait_and_tap() { # TEXT [TIMEOUT_S] — poll until visible, then tap
    local text="$1" timeout="${2:-20}" waited=0
    while true; do
        if e2e_text_on_screen "$text"; then
            e2e_tap_text "$text"
            return 0
        fi
        if [ "$waited" -ge "$timeout" ]; then
            echo "e2e: FAIL — never saw '$text' to tap" >&2
            e2e_dump | head -c 2000 >&2
            return 1
        fi
        sleep 1; waited=$((waited + 1))
    done
}

# --- install + fresh app state + book fixture -----------------------------------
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
set_posture fold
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
e2e_screenshot_matching_display 00-launch-folded
# SAF confirm dialog can lag behind USE THIS FOLDER — poll for it.
allow_tap() { # — poll up to ~12s for the ALLOW dialog, tap it when it shows
  local i
  for i in $(seq 1 6); do
    if e2e_text_on_screen "Allow" || e2e_text_on_screen "ALLOW"; then
      e2e_tap_text "Allow" || e2e_tap_text "ALLOW"
      sleep 2
      return 0
    fi
    sleep 2
  done
  star_diag "no ALLOW dialog found (maybe already granted)"
}
e2e_tap_text "Choose audiobook folder" || wait_and_tap "Choose audiobook folder" 20
wait_and_tap "Add" 15      # bottom sheet appears
wait_and_tap "Folder" 15   # single file or folder as book?
wait_and_tap "Audiobooks" 40 # DocumentsUI — cold start on a fresh AVD is slow
wait_and_tap "USE THIS FOLDER" 20
allow_tap
allow_tap
wait_and_tap "Add" 15      # confirm book-root mode
sleep 8
# First scan on a fresh AVD can be slow — poll for the book row.
FOUND=""
for i in $(seq 1 30); do
  e2e_dump | grep -q "$BOOK" && { FOUND=1; break; }
  sleep 2
done
[ -n "$FOUND" ] || { echo "e2e: FAIL — $BOOK not in library after import" >&2; e2e_dump >&2; e2e_screenshot_matching_display fail-no-book; exit 1; }

run_star_cycle() { # POSTURE_TAG — full star → restart-persist → unstar cycle
  local tag="$1"
  # 1. unstarred book shows no star
  e2e_wait_gone "Starred" 10 || { echo "e2e: FAIL [$tag] — fresh book shows a star" >&2; e2e_screenshot_matching_display "fail-$tag-fresh-has-star"; exit 1; }
  star_diag "$tag: fresh book has no star"

  # 2. right swipe → star appears, still on the local page
  swipe_row_right
  e2e_wait_text "Starred" 10 || { echo "e2e: FAIL [$tag] — right swipe did not star the book" >&2; e2e_screenshot_matching_display "fail-$tag-no-star-after-swipe"; exit 1; }
  node_on_screen "$BOOK" || { echo "e2e: FAIL [$tag] — right swipe changed tabs" >&2; e2e_screenshot_matching_display "fail-$tag-tab-changed"; exit 1; }
  e2e_screenshot_matching_display "$tag-starred"
  star_diag "$tag: right swipe starred the book"

  # 3. star persists across force-stop + relaunch
  relaunch
  e2e_assert_text "Starred" || { echo "e2e: FAIL [$tag] — star did not persist across restart" >&2; e2e_screenshot_matching_display "fail-$tag-star-lost-after-restart"; exit 1; }
  e2e_screenshot_matching_display "$tag-starred-after-restart"
  star_diag "$tag: star persisted across restart"

  # 4. right swipe again → star cleared
  swipe_row_right
  e2e_wait_gone "Starred" 10 || { echo "e2e: FAIL [$tag] — second swipe did not unstar" >&2; e2e_screenshot_matching_display "fail-$tag-star-still-there"; exit 1; }
  star_diag "$tag: second swipe unstarred the book"

  # 5. coexistence: a fast LEFT fling ON the row switches to On deck
  #    (pager) and must NOT star the book
  swipe_page_left
  wait_page_state on-deck || { echo "e2e: FAIL [$tag] — left fling did not switch to On deck" >&2; e2e_screenshot_matching_display "fail-$tag-no-tab-switch"; exit 1; }
  e2e_text_on_screen "Starred" && { echo "e2e: FAIL [$tag] — left page swipe starred the book" >&2; e2e_screenshot_matching_display "fail-$tag-left-swipe-starred"; exit 1; }
  e2e_screenshot_matching_display "$tag-on-deck-tab"
  star_diag "$tag: left fling switched tabs without starring"

  # 6. back to the local page; row still unstarred
  swipe_page_right
  wait_page_state on-phone || { echo "e2e: FAIL [$tag] — right fling did not return to On phone" >&2; e2e_screenshot_matching_display "fail-$tag-no-return"; exit 1; }
  e2e_text_on_screen "Starred" && { echo "e2e: FAIL [$tag] — pager round trip starred the book" >&2; e2e_screenshot_matching_display "fail-$tag-return-starred"; exit 1; }
  star_diag "$tag: returned to On phone, still unstarred"
}

# --- folded cycle ----------------------------------------------------------------
run_star_cycle folded
e2e_screenshot_matching_display folded-unstarred-final

# --- unfolded cycle ----------------------------------------------------------------
set_posture unfold
e2e_wait_text "$BOOK" 30 || { echo "e2e: FAIL — library missing after unfold" >&2; e2e_screenshot_matching_display fail-unfolded-no-book; exit 1; }
e2e_screenshot_matching_display unfolded-library
run_star_cycle unfolded
e2e_screenshot_matching_display unfolded-unstarred-final

star_diag "PASS"
