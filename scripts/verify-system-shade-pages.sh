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
# A build without #116 never logs them, and then every check SKIPs. The shade page's content isn't checked here: until
# it lands the page is an empty placeholder.
# Checks:
#   - the panel opens on main with the nav bar shown;
#   - swipe right: System Shade, nav bar hidden; swipe right again: still System Shade (nothing further left);
#   - swipe left: main, nav bar shown;
#   - with the ClusterTune tile on: swipe left from main is ClusterTune, nav bar hidden, and swipe right is main again
#     (SKIP without the tile: its page needs it);
#   - left on System Shade, hide and show: the panel opens on System Shade.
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

saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
[ -s "$saved_prefs" ] || { echo "Couldn't read the debug prefs." >&2; exit 1; }
restore_prefs() {
  step "Restore"
  [ -n "$BOTTOM_ID" ] && broadcast HIDE_OVERLAY
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-shade-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-shade-prefs.xml "$PREFS"
  sh_dev rm /data/local/tmp/verify-shade-prefs.xml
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
