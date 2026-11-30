#!/usr/bin/env bash
# Verifies #116 on the debug build: the panel body's pages, System Shade | main | ClusterTune. Swiping right from main
# opens the System Shade page, swiping left opens ClusterTune (when its page is on), the nav bar hides on both side
# pages, and a reopen lands on the page the panel was left on.
#   scripts/verify-system-shade-pages.sh [--no-build] [--no-install]
#
# Debug build only (jr.brian.commandpannel.debug), and only while it owns the panel (global command_panel_stock_owner):
# the panel is shown and hidden with broadcasts, and the pages are turned with touch swipes on the bottom display. No
# gamepad keys are sent. Before every swipe it checks that the release Command Panel has neither focus on the top
# screen nor a panel window on the bottom one, and stops if it does. It changes the debug build's prefs (System Shade
# on, Swipe to ClusterTune on, onboarding and the swipe hints marked seen, so nothing peeks mid-swipe) with the app
# stopped, and puts the whole prefs file back at the end.
#
# The page and the nav bar are read from the debug log (OverlayDebug "panel page <PAGE>" and "panel nav shown|hidden").
# A build without #116 never logs them, and then every check SKIPs.
# Checks:
#   - the panel opens on main with the nav bar shown;
#   - swipe right: System Shade, nav bar hidden; swipe right again: still System Shade (nothing further left);
#   - swipe left: main, nav bar shown;
#   - with the ClusterTune tile on: swipe left from main is ClusterTune, nav bar hidden, and swipe right is main again
#     (SKIP without the tile: its page needs it);
#   - left on System Shade, hide and show: the panel opens on System Shade;
#   - the System Shade swipe hint (#121): one peek on the next open, back on main, pref saved, no second peek; and a
#     swipe by hand saves the pref (SKIP without the ClusterTune tile);
#   - the notification list (#119, SKIP without notification access): 3 posted test notifications list, X on the
#     newest (a test one) drops one. Clear all is NOT tapped: it clears every clearable notification on the device,
#     the user's real ones too. The test notifications are cleaned up by force-stopping com.android.shell, which
#     cancels only the shell's own notifications, and only when the shell had none before the run.
# Needs a person: turning System Shade off in the companion while its page shows (back to main; the unit tests cover the
# page logic), and how the swipe and the nav bar's slide feel.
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

BG_SCRIPT_NAME=verify-system-shade-pages
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
OWNER_KEY="command_panel_stock_owner"
SHADE_KEY="system_shade_enabled"

# Surfaced windows of package $1 on the bottom display (the helpers' panel_windows counts the debug app only).
pkg_windows() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$BOTTOM_ID" -v p="package=$1" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d " ") { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
# Before every show and swipe: the release app has no focus on top, debug owns the panel, no release panel is up.
panel_guard() {
  guard_focus
  local owner theirs
  owner="$(sh_dev settings get global "$OWNER_KEY")"; theirs="$(pkg_windows "$RELEASE_PKG")"
  if [ "$owner" != "$PKG" ] || [ "$theirs" -ne 0 ]; then
    fail "guard: owner $owner, release panel windows $theirs on display $BOTTOM_ID; stopping"
    exit 1
  fi
}

# The debug panel's page and nav lines since the last logcat clear; the last of each is the current state.
page_log() { adb logcat -d -v brief -s OverlayDebug:D 2>/dev/null | tr -d '\r' | grep -oE 'panel (page|nav) [A-Za-z]+'; }
last_page() { page_log | grep 'panel page' | tail -1 | awk '{print $3}'; }
last_nav() { page_log | grep 'panel nav' | tail -1 | awk '{print $3}'; }
page_is() { [ "$(last_page)" = "$1" ]; }
nav_is() { [ "$(last_nav)" = "$1" ]; }

W=0; H=0
# Swipes the bottom screen's body horizontally: "right" moves the finger left to right (toward the page on the left).
swipe() {
  panel_guard
  local y=$((H * 55 / 100)) a=$((W * 20 / 100)) b=$((W * 80 / 100))
  if [ "$1" = right ]; then sh_dev input -d "$BOTTOM_ID" swipe "$a" "$y" "$b" "$y" 250 >/dev/null
  else sh_dev input -d "$BOTTOM_ID" swipe "$b" "$y" "$a" "$y" 250 >/dev/null; fi
  sleep 1.5
}
open_panel() { panel_guard; adb logcat -c 2>/dev/null; show_panel; }
expect() {
  local what="$1" page="$2" nav="$3"
  check "$what: page $page" wait_for 4 "page_is $page"
  check "$what: nav bar $nav" wait_for 4 "nav_is $nav"
  shot "$(echo "$what" | tr ' ,:' '___')"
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
restore_prefs() {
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
  if guard_focus_quiet; then start_service && echo "  prefs restored, service running"
  else echo "  prefs restored; the release Command Panel has focus on top, so open TCP Debug by hand to restart its service"; fi
  echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"
}
guard_focus_quiet() { local f; f="$(focused_top)"; ! { echo "$f" | grep -q "$RELEASE_PKG/" && ! echo "$f" | grep -q "$PKG"; }; }
trap restore_prefs EXIT

# Prefs, with the app stopped so the edit sticks (a stop also resets the remembered page to main).
ct_tile_on=false
if echo ",$(pref qs_enabled_tiles)," | grep -q ',cluster_tune,'; then ct_tile_on=true; fi
sh_dev am force-stop "$PKG"; sleep 1
edit=""
for k in "$SHADE_KEY" clustertune_swipe_page overlay_onboarding_seen hint_ct_swipe_seen hint_dock_swipe_seen hint_shade_swipe_seen; do
  edit="$edit -e '/name=\"$k\"/d'"
done
add=""
for k in "$SHADE_KEY" clustertune_swipe_page overlay_onboarding_seen hint_ct_swipe_seen hint_dock_swipe_seen hint_shade_swipe_seen; do
  add="$add    <boolean name=\"$k\" value=\"true\" />\n"
done
sh_dev "run-as $PKG sed -i $edit -e 's|</map>|$add</map>|' $PREFS"
# Allowed, the notification listener is bound again within a second of a force-stop, so the process may be back
# with the old prefs in memory: stop it again so the next start reads the edited file.
sh_dev am force-stop "$PKG"
check "System Shade on" test "$(pref $SHADE_KEY)" = true
check "Swipe to ClusterTune on" test "$(pref clustertune_swipe_page)" = true
$ct_tile_on || echo "  info  the ClusterTune tile isn't on: its page stays off, so the ClusterTune steps SKIP"
guard_focus
check "service started" start_service
hide_panel

# --- the pages ------------------------------------------------------------------------------------------------------

step "Open: main"
open_panel
read -r W H < <(sh_dev wm size -d "$BOTTOM_ID" 2>/dev/null | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr x ' ')
if [ "${W:-0}" -le 0 ]; then
  shot size-probe
  read -r W H < <(python3 -I -c 'import struct,sys; d=open(sys.argv[1],"rb").read(24); print(*struct.unpack(">II", d[16:24]))' "$OUT_DIR/size-probe.png")
fi
echo "  info  bottom screen ${W}x${H}"
if ! wait_for 4 '[ -n "$(last_page)" ]'; then
  skip "this build doesn't log the panel's pages (no #116 yet): nothing to check"
  hide_panel
  exit 0
fi
expect "open" MAIN shown

step "Swipe right: System Shade"
swipe right
expect "swipe right" SHADE hidden
swipe right
expect "swipe right again" SHADE hidden

step "Swipe left: back to main"
swipe left
expect "swipe left" MAIN shown

if $ct_tile_on; then
  step "Swipe left: ClusterTune"
  swipe left
  expect "swipe left to ClusterTune" CLUSTERTUNE hidden
  swipe right
  expect "swipe right from ClusterTune" MAIN shown
else
  skip "ClusterTune page (turn on the ClusterTune tile in TCP Debug's Extras > ClusterTune to check it)"
fi

step "Reopen on the page it was left on"
swipe right
expect "before hide" SHADE hidden
hide_panel
open_panel
expect "reopen" SHADE hidden
swipe left
expect "after reopen, swipe left" MAIN shown
hide_panel

# --- the System Shade swipe hint (#121) ------------------------------------------------------------------------------
# With hint_shade_swipe_seen cleared (ClusterTune's and the dock's still seen, so nothing peeks first), the panel peeks
# once toward System Shade on the next open (OverlayDebug "hint peek hint_shade_swipe_seen start|done"), lands back on
# main, and saves the pref; the open after that doesn't peek. Then, with the pref cleared again and ClusterTune's hint
# unseen (it goes first, so the shade's waits), a swipe to System Shade by hand saves the pref without a peek (SKIP
# without the ClusterTune tile). The peek's direction (left, showing the shade's edge) is unit-tested; a mid-peek
# screenshot is kept for a look.

SHADE_HINT=hint_shade_swipe_seen
# Sets boolean prefs ("key=value" ...) with the app stopped, then restarts its service. A stop resets the page to main.
set_bools() {
  local e="" a="" kv
  sh_dev am force-stop "$PKG"; sleep 1
  for kv in "$@"; do
    e="$e -e '/name=\"${kv%%=*}\"/d'"
    a="$a    <boolean name=\"${kv%%=*}\" value=\"${kv#*=}\" />\n"
  done
  sh_dev "run-as $PKG sed -i $e -e 's|</map>|$a</map>|' $PREFS"
  # Allowed, the notification listener is bound again within a second of a force-stop, so the process may be back
  # with the old prefs in memory: stop it again so the next start reads the edited file.
  sh_dev am force-stop "$PKG"
  guard_focus
  start_service
  hide_panel
}
peek_log() { adb logcat -d -v brief -s OverlayDebug:D 2>/dev/null | tr -d '\r' | grep -c "hint peek $SHADE_HINT $1"; }

step "System Shade swipe hint"
set_bools "$SHADE_HINT=false" hint_ct_swipe_seen=true hint_dock_swipe_seen=true
check "hint pref cleared" test "$(pref $SHADE_HINT)" = false
# The peek is over in well under a second, often before the log line is read, so screenshots run in a burst from
# before the panel opens; the frame least like the settled one (lowest PSNR against the last frame) is the mid-peek.
peek_burst() { local i; for i in $(seq -w 1 16); do adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/hint_peek_$i.png" 2>/dev/null; done; }
pick_mid_peek() {
  local last f best="" low=999 v
  last="$(ls "$OUT_DIR"/hint_peek_*.png | tail -1)"
  for f in "$OUT_DIR"/hint_peek_*.png; do
    [ "$f" = "$last" ] && continue
    v="$("$FFMPEG" -v info -i "$f" -i "$last" -lavfi psnr -f null - 2>&1 | grep -oE 'average:[0-9.inf]+' | tail -1 | cut -d: -f2)"
    [ -n "$v" ] && [ "$v" != inf ] || continue
    if awk -v a="$v" -v b="$low" 'BEGIN { exit !(a < b) }'; then low="$v"; best="$f"; fi
  done
  [ -n "$best" ] || return 1
  cp "$best" "$OUT_DIR/hint_mid_peek.png"
  echo "  screenshot: $OUT_DIR/hint_mid_peek.png (from $(basename "$best"), PSNR $low dB against the settled frame)"
}
# Opened by hand so the burst starts as soon as the panel's window is up (open_panel waits 1.5 s more, when the peek
# may already be over); frames from before the window would look least like the settled one for the wrong reason.
panel_guard; adb logcat -c 2>/dev/null
broadcast SHOW_OVERLAY
wait_for 8 '[ "$(panel_windows)" -ge 1 ]'
peek_burst &
burst_pid=$!
if wait_for 8 '[ "$(peek_log start)" -ge 1 ]'; then
  pass "the panel peeks toward System Shade"
  wait "$burst_pid"
  pick_mid_peek || shot hint_mid_peek
  check "the peek finishes" wait_for 4 '[ "$(peek_log done)" -ge 1 ]'
  check "back on main after the peek" wait_for 4 "page_is MAIN"
  check "hint pref saved" wait_for 4 '[ "$(pref $SHADE_HINT)" = true ]'
  hide_panel
  open_panel
  sleep 3
  check "no second peek" test "$(peek_log start)" -eq 0
else
  wait "$burst_pid"
  fail "no System Shade peek"
fi
hide_panel

if $ct_tile_on; then
  set_bools "$SHADE_HINT=false" hint_ct_swipe_seen=false hint_dock_swipe_seen=true
  open_panel
  # ClusterTune's hint goes first and takes this open's one peek; then a swipe to the shade by hand.
  wait_for 8 '[ "$(adb logcat -d -s OverlayDebug:D 2>/dev/null | grep -c "hint peek hint_ct_swipe_seen done")" -ge 1 ]'
  check "the shade doesn't peek in the same open" test "$(peek_log start)" -eq 0
  swipe right
  expect "swipe to System Shade by hand" SHADE hidden
  check "hint pref saved by the swipe" wait_for 4 '[ "$(pref $SHADE_HINT)" = true ]'
  swipe left
  hide_panel
else
  skip "hint saved by a swipe by hand (needs the ClusterTune tile, whose hint goes first)"
fi

# --- the notification list (#119) -----------------------------------------------------------------------------------
# Posts 3 test notifications (from the shell, so clearable and with nothing to open), opens the System Shade page, taps X
# on the first row (the newest, a test one) and checks the list and the test count both drop by one (the list count
# comes from #117's DEBUG_SHADE dump). Clear all is only checked to be there, never tapped (it would clear the user's
# real notifications). Rows and buttons are found by their OverlayDebug bounds (shade_row_<i>, shade_dismiss_<i>,
# shade_clear_all). Needs a person: how the rows look in each look, an app's real icon and color, opening
# a notification onto the top screen, and private notifications while locked (the unit tests cover the redaction).

step "Notification list"
TAG_PREFIX="cpshadepage$$"
shade_op() { broadcast DEBUG_SHADE --es op "$1"; sleep 0.8; }
# A value from a fresh SystemShade dump line: n (listed notifications) or access.
shade_dump() {
  shade_op dump
  adb logcat -d -s SystemShade:I 2>/dev/null | tr -d '\r' | grep 'dump ' | tail -1 | grep -oE "$1=[A-Za-z0-9_]+" | cut -d= -f2
}
test_posted() { sh_dev dumpsys notification --noredact | grep -cE "NotificationRecord\(.*pkg=com.android.shell.*\|$TAG_PREFIX-"; }
shell_notifications() { sh_dev dumpsys notification --noredact | grep -c "NotificationRecord(.*pkg=com.android.shell"; }
# Cancels the test notifications: force-stopping the shell package cancels its own notifications and nobody else's.
# Only when the shell had none before the run, so nothing but the tests goes.
cleanup_tests() {
  [ "$(test_posted)" -eq 0 ] && return 0
  if [ "${shell_before:-1}" -eq 0 ]; then sh_dev am force-stop com.android.shell; sleep 1.5; fi
  [ "$(test_posted)" -eq 0 ]
}
# Bounds "l t r b" of debug node $1 since the last logcat clear (the page logs them each time it's composed).
node_bounds() {
  adb logcat -d -v brief -s OverlayDebug:D 2>/dev/null | tr -d '\r' | grep -oE "bounds $1=[0-9-]+,[0-9-]+,[0-9-]+,[0-9-]+" |
    tail -1 | sed -E 's/.*=//; s/,/ /g'
}
# Taps the center of bounds "l t r b" on the bottom display.
tap_at() {
  local l t r b
  read -r l t r b <<< "$1"
  [ -n "${b:-}" ] || return 1
  panel_guard
  sh_dev input -d "$BOTTOM_ID" tap $(( (l + r) / 2 )) $(( (t + b) / 2 )) >/dev/null
  sleep 1.5
}

access="$(shade_dump access)"
if [ "$access" != GRANTED ]; then
  skip "notification access is ${access:-unknown} for TCP Debug: list not checked (allow it in its System Shade section)"
else
  shell_before="$(shell_notifications)"
  # One quoted string for the device shell, or the title's words split into the tag (and every post replaces the last).
  for i in 1 2 3; do
    sh_dev "cmd notification post -t 'Shade page test $i' '$TAG_PREFIX-$i' 'Posted by verify-system-shade-pages'" >/dev/null
  done
  check "3 test notifications posted" wait_for 5 '[ "$(test_posted)" -ge 3 ]'
  open_panel
  swipe right
  expect "shade with notifications" SHADE hidden
  check "first row shown" wait_for 5 '[ -n "$(node_bounds shade_row_0)" ]'
  check "Clear all shown" wait_for 3 '[ -n "$(node_bounds shade_clear_all)" ]'
  shot shade_list
  # The first row with an X: the newest rows are the tests, but an ongoing one (the "displaying over other apps"
  # notice, reposted when the panel shows) can sit above them without an X.
  x0=""; for i in 0 1 2 3; do x0="$(node_bounds "shade_dismiss_$i")"; [ -n "$x0" ] && { echo "  info  first X on row $i"; break; }; done
  before="$(shade_dump n)"; tests_before="$(test_posted)"
  echo "  info  listed before dismiss: ${before:-?}, test notifications: $tests_before"
  if tap_at "$x0"; then
    after="$(shade_dump n)"
    check "X on the first row: ${before:-?} -> ${after:-?}" test "${after:-x}" = "$(( ${before:-0} - 1 ))"
    check "the dismissed row was a test one (tests $tests_before -> $(test_posted))" test "$(test_posted)" -eq "$((tests_before - 1))"
    shot shade_after_dismiss
  else
    fail "no X on the first row"
  fi
  skip "Clear all not tapped (it clears the user's real notifications)"
  hide_panel
  check "test notifications cleaned up (the shell's own only)" cleanup_tests
fi
