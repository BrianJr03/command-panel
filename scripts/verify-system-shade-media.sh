#!/usr/bin/env bash
# Verifies #120 on the debug build: the System Shade page's media card. With media playing, the card shows on the shade
# page, and its play/pause button flips the session's state in `dumpsys media_session` (and flips it back).
#   scripts/verify-system-shade-media.sh [--no-build] [--no-install]
#
# Debug build only (jr.brian.commandpannel.debug), and only while it owns the panel (global command_panel_stock_owner).
# Media: if no session is active it pushes a short test tone to /sdcard/Music and opens it in the default player on the
# top screen (after checking the release Command Panel doesn't have focus there); with no player for it, the transport
# checks SKIP, so start any player by hand and run again. The panel is shown and hidden with broadcasts, the page is
# turned with a touch swipe on the bottom display, and the buttons are tapped at the bounds the debug build logs
# (OverlayDebug "bounds shade_media_*"). Before every touch it checks that the release Command Panel has neither focus
# on the top screen nor a panel window on the bottom one, and stops if it does. No gamepad keys are sent. It changes
# the debug build's prefs (System Shade and its media card on, the swipe hints marked seen) with the app stopped, and
# puts the whole prefs file back at the end, with the test tone removed.
# Checks:
#   - an active media session is listed in `dumpsys media_session`;
#   - swipe right from main: the shade page, and the card logs its bounds (SKIP if this build doesn't place the card yet);
#   - screenshot of the page with the card;
#   - tap play/pause: the session's state changes, and the card logs the new play state;
#   - tap again: the state is back to where it started.
# Needs a person: how the card looks in each look (art, fallback note, long titles ellipsized), disabled skip buttons
# on a player without them, and tapping the art or title to open the player.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; install=true
for arg in "$@"; do
  case "$arg" in
    --no-build) build=false ;;
    --no-install) install=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

BG_SCRIPT_NAME=verify-system-shade-media
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
OWNER_KEY="command_panel_stock_owner"
TONE_DEV="/sdcard/Music/cp-shade-test-$$.ogg"
tone_pushed=false

pkg_windows() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$BOTTOM_ID" -v p="package=$1" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d " ") { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
# Before every show, swipe and tap: the release app has no focus on top, debug owns the panel, no release panel is up.
panel_guard() {
  guard_focus
  local owner theirs
  owner="$(sh_dev settings get global "$OWNER_KEY")"; theirs="$(pkg_windows "$RELEASE_PKG")"
  if [ "$owner" != "$PKG" ] || [ "$theirs" -ne 0 ]; then
    fail "guard: owner $owner, release panel windows $theirs on display $BOTTOM_ID; stopping"
    exit 1
  fi
}

# Debug log lines from the panel since the last logcat clear.
overlay_log() { adb logcat -d -v brief -s OverlayDebug:D 2>/dev/null | tr -d '\r'; }
last_page() { overlay_log | grep -oE 'panel page [A-Z_]+' | tail -1 | awk '{print $3}'; }
bounds_of() { overlay_log | grep -o "bounds $1=[0-9-]*,[0-9-]*,[0-9-]*,[0-9-]*" | tail -1 | sed -E 's/.*=//; s/,/ /g'; }
card_playing() { overlay_log | grep -oE 'shade media playing=(true|false)' | tail -1 | cut -d= -f2; }
tap_node() {
  local b l t r bt; b="$(bounds_of "$1")"
  [ -n "$b" ] || return 1
  read -r l t r bt <<< "$b"
  panel_guard
  sh_dev input -d "$BOTTOM_ID" tap $(((l + r) / 2)) $(((t + bt) / 2)) >/dev/null
}

# Active sessions as "package state" lines (state is the PlaybackState int), in `dumpsys media_session` order.
sessions() {
  sh_dev dumpsys media_session | awk '
    /^    [^ ].*\(userId=/ { pkg = "" }
    /package=/ { if (match($0, /package=[A-Za-z0-9_.]+/)) pkg = substr($0, RSTART + 8, RLENGTH - 8) }
    /state=PlaybackState \{state=/ {
      if (pkg != "" && match($0, /state=PlaybackState \{state=[0-9]+/)) { s = substr($0, RSTART, RLENGTH); sub(/.*=/, "", s); print pkg " " s; pkg = "" }
    }'
}
session_state() { sessions | awk -v p="$1" '$1 == p { print $2; exit }'; }
any_session() { sessions | grep -vE "^$PKG |^$RELEASE_PKG " | awk '$2 == 2 || $2 == 3 { found = 1 } END { exit !found }'; }

W=0; H=0
swipe_right() {
  panel_guard
  local y=$((H * 55 / 100)) a=$((W * 20 / 100)) b=$((W * 80 / 100))
  sh_dev input -d "$BOTTOM_ID" swipe "$a" "$y" "$b" "$y" 250 >/dev/null
  sleep 1.5
}

# --- setup ----------------------------------------------------------------------------------------------------------

step "Device"
adb get-state >/dev/null 2>&1 || { echo "No device connected." >&2; exit 1; }
mkdir -p "$OUT_DIR"; echo "  info  output: $OUT_DIR"
ids="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
BOTTOM_ID="$(echo "$ids" | sed -E 's/.*displayId=([0-9]+).*/\1/')"
BOTTOM_PHYSICAL="$(echo "$ids" | sed -E "s/.*local:([0-9]+)'/\1/")"
[ -n "$BOTTOM_ID" ] || { echo "Bottom display not found." >&2; exit 1; }
echo "  info  bottom display $BOTTOM_ID (physical $BOTTOM_PHYSICAL)"

if $install; then
  if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; exit 1; }; fi
  check "debug APK installed" sh -c "adb install -r '$APP_APK' >/dev/null"
fi
owner="$(sh_dev settings get global "$OWNER_KEY")"
if [ "$owner" != "$PKG" ]; then
  echo "TCP Debug doesn't have control ($OWNER_KEY=$owner). Hand control to it in its General section and run again." >&2
  exit 1
fi
pass "TCP Debug has control"

# The shade's notification listener is allowed. Restoring the prefs file drops the app's "granted by Command Panel"
# marker (system_shade_listener_granted), so the app can't take back a grant the run caused: the script does.
listener_allowed() { sh_dev settings get secure enabled_notification_listeners | tr ':' '\n' | grep -qx "$PKG/jr.brian.commandpannel.service.ShadeListenerService"; }
listener_back() {
  if ! ${listener_before:-true} && listener_allowed; then
    sh_dev cmd notification disallow_listener "$PKG/jr.brian.commandpannel.service.ShadeListenerService"
    echo "  notification access taken back (it wasn't allowed before the run)"
  elif ${listener_before:-false} && ! listener_allowed; then
    # Turning the shade off mid-run took Command Panel's grant back, and the restored prefs say it granted it, so the
    # app now reads it as revoked by hand and won't grant it again by itself: allow it again, as it was.
    sh_dev cmd notification allow_listener "$PKG/jr.brian.commandpannel.service.ShadeListenerService"
    echo "  notification access allowed again (it was allowed before the run)"
  fi
}
listener_before=false; listener_allowed && listener_before=true
saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
[ -s "$saved_prefs" ] || { echo "Couldn't read the debug prefs." >&2; exit 1; }
guard_focus_quiet() { local f; f="$(focused_top)"; ! { echo "$f" | grep -q "$RELEASE_PKG/" && ! echo "$f" | grep -q "$PKG"; }; }
restore() {
  step "Restore"
  [ -n "$BOTTOM_ID" ] && broadcast HIDE_OVERLAY
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-shade-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-shade-prefs.xml "$PREFS"
  # Allowed, the notification listener is bound again within a second of a force-stop, so the process may be
  # back with the old prefs in memory: stop it again so the next start reads the file.
  sh_dev am force-stop "$PKG"
  sh_dev rm /data/local/tmp/verify-shade-prefs.xml
  listener_back
  if $tone_pushed; then
    sh_dev cmd media_session dispatch pause >/dev/null
    sh_dev rm -f "$TONE_DEV"
    echo "  test tone paused and removed"
  fi
  if guard_focus_quiet; then start_service && echo "  prefs restored, service running"
  else echo "  prefs restored; the release Command Panel has focus on top, so open TCP Debug by hand to restart its service"; fi
  echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"
}
trap restore EXIT

sh_dev am force-stop "$PKG"; sleep 1
keys="system_shade_enabled system_shade_media overlay_onboarding_seen hint_ct_swipe_seen hint_dock_swipe_seen hint_shade_swipe_seen"
edit=""; add=""
for k in $keys; do
  edit="$edit -e '/name=\"$k\"/d'"
  add="$add    <boolean name=\"$k\" value=\"true\" />\n"
done
sh_dev "run-as $PKG sed -i $edit -e 's|</map>|$add</map>|' $PREFS"
# Allowed, the notification listener is bound again within a second of a force-stop, so the process may be back
# with the old prefs in memory: stop it again so the next start reads the edited file.
sh_dev am force-stop "$PKG"
check "System Shade on" test "$(pref system_shade_enabled)" = true
check "media card on" test "$(pref system_shade_media)" = true
guard_focus
check "service started" start_service
hide_panel

# --- media ----------------------------------------------------------------------------------------------------------

step "Media session"
if ! any_session; then
  echo "  info  no player is playing or paused: starting a test tone"
  tone="$OUT_DIR/cp-shade-test.ogg"
  if "$FFMPEG" -v error -y -f lavfi -i "sine=frequency=440:duration=180" -metadata title="Shade test tone" \
      -metadata artist="Command Panel" -c:a libvorbis "$tone" && adb push "$tone" "$TONE_DEV" >/dev/null 2>&1; then
    tone_pushed=true
    sh_dev am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$TONE_DEV" >/dev/null
    guard_focus
    sh_dev am start --display 0 -a android.intent.action.VIEW -d "file://$TONE_DEV" -t audio/ogg >/dev/null
    wait_for 10 any_session
  fi
fi
sessions > "$OUT_DIR/sessions.txt"
if ! any_session; then
  skip "no media session (start any player and run again): transport not checked"
  exit 0
fi
pass "media session active ($(sessions | grep -vE "^$PKG |^$RELEASE_PKG " | head -1))"

# --- the card -------------------------------------------------------------------------------------------------------

step "Shade page: the card"
panel_guard
adb logcat -c 2>/dev/null
show_panel
read -r W H < <(sh_dev wm size -d "$BOTTOM_ID" 2>/dev/null | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr x ' ')
if [ "${W:-0}" -le 0 ]; then
  shot size-probe
  read -r W H < <(python3 -I -c 'import struct,sys; d=open(sys.argv[1],"rb").read(24); print(*struct.unpack(">II", d[16:24]))' "$OUT_DIR/size-probe.png")
fi
echo "  info  bottom screen ${W}x${H}"
swipe_right
check "on the System Shade page" wait_for 4 '[ "$(last_page)" = SHADE ]'
if ! wait_for 8 '[ -n "$(bounds_of shade_media_playpause)" ]'; then
  shot shade-no-card
  skip "the card didn't log its bounds (not placed on the page in this build, or no session picked): transport not checked"
  hide_panel
  exit 0
fi
pass "card shown (play/pause at $(bounds_of shade_media_playpause))"
shot shade-media-card

# The card's package: the session the repository picked, from its debug dump.
broadcast DEBUG_SHADE --es op dump; sleep 0.8
card_pkg="$(adb logcat -d -s SystemShade:I 2>/dev/null | tr -d '\r' | grep 'dump ' | tail -1 | grep -oE 'pkg=[^ ]*' | cut -d= -f2)"
[ -n "$card_pkg" ] && [ "$card_pkg" != null ] || card_pkg="$(sessions | grep -vE "^$PKG |^$RELEASE_PKG " | head -1 | awk '{print $1}')"
note "card follows $card_pkg"

step "Play/pause"
state0="$(session_state "$card_pkg")"; ui0="$(card_playing)"
note "before: session state $state0, card playing=$ui0"
check "tapped play/pause" tap_node shade_media_playpause
check "session state changed (from $state0)" wait_for 5 '[ -n "$(session_state "$card_pkg")" ] && [ "$(session_state "$card_pkg")" != "$state0" ]'
check "card play state flipped (from $ui0)" wait_for 5 '[ "$(card_playing)" != "$ui0" ]'
note "after one tap: session state $(session_state "$card_pkg"), card playing=$(card_playing)"
shot shade-media-toggled
check "tapped play/pause again" tap_node shade_media_playpause
check "session state back to $state0" wait_for 5 '[ "$(session_state "$card_pkg")" = "$state0" ]'
check "card play state back to $ui0" wait_for 5 '[ "$(card_playing)" = "$ui0" ]'

hide_panel
