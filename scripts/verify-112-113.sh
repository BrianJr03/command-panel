#!/usr/bin/env bash
# Verifies #112 (the ClusterTune page's lock hint) and #113 (ClusterTune setup when it isn't installed or ready).
#   scripts/verify-112-113.sh [static|device|all] [--install] [--no-build]
#
# static  No device. The new strings exist and have no em dash; "Swipe to ClusterTune"'s description mentions the
#         padlock and swiping back; then the build and unit tests (skipped with --no-build).
# device  Debug build only (jr.brian.commandpannel.debug). Nothing goes to the release app, and no setting is changed.
#   #112, only while the debug build owns the panel (global command_panel_stock_owner) and ClusterTune is ready for it:
#     - opens the ClusterTune page (SHOW_CLUSTERTUNE); it opens locked
#     - taps Advanced (ct_advanced) while locked: the hint shows (ct_lock_hint logged), Advanced stays closed
#       (no ct_allow_lower), screenshot
#     - taps a max slider (ct_cpu<N>_max) while locked: the saved tuning and live profile don't change
#     - waits out the hint (2.5 s), taps again: the hint shows again (a new ct_lock_hint line, so it had cleared)
#     - unlocks (ct_lock): the hint clears at once (screenshot); taps Advanced: it opens and no hint shows; closes it
#     - locks again, swipes sideways across the slider: no hint (a swipe isn't a tap), and the pager turns the page
#   #113:
#     - opens the debug companion on Extras > ClusterTune (am start --es section clustertune) and dumps its UI
#     - tile off and ClusterTune not installed: "ClusterTune isn't installed" and "Get ClusterTune" show
#     - tile off and installed: no status line, and the debug app logs no ClusterTune read (no access prompt)
#     - tile on: the status line shows as before
#     - panel page not ready (ClusterTune not installed, or access not allowed): the page shows the companion line
#       and Open companion (ct_open_companion); tapping it brings the debug companion to the top screen on the
#       ClusterTune section. Skipped when the page is ready (nothing to force without changing ClusterTune).
#         Taps go to the bottom display at the bounds the debug build logs (tag OverlayDebug), each after checking that
#         debug owns the panel, its panel is up and the release panel isn't. Before each `am start` on the top screen
#         it checks that the release Command Panel doesn't have focus there. No key events are sent. On exit (trap) it
#         hides the debug panel and, if a tap still changed something, puts the starting profile back.
#         --install builds (unless --no-build) and installs the debug APK first. Screenshots go to OUT_DIR.
set -uo pipefail
cd "$(dirname "$0")/.."

stage="all"; build=true; install=false
for arg in "$@"; do
  case "$arg" in
    static|device|all) stage="$arg" ;;
    --install) install=true ;;
    --no-build) build=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

PKG="jr.brian.commandpannel.debug"
RELEASE_PKG="jr.brian.commandpannel"
COMPANION="$PKG/jr.brian.commandpannel.MainActivity"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
PREFS="/data/user_de/0/$PKG/shared_prefs/command_panel.xml"
CT_PKG="com.aure.clustertune"
CT_URI="content://com.aure.clustertune.api"
OWNER_KEY="command_panel_stock_owner"
STRINGS="app/src/main/res/values/strings.xml"
SLIDER_POLICY="${SLIDER_POLICY:-7}"
OUT_DIR="${OUT_DIR:-$(mktemp -d -t verify-112-113)}"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
info() { echo "  info  $*"; }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }

# --- static ---------------------------------------------------------------------------------------------------------

string_of() { grep -o "<string name=\"$1\"[^>]*>[^<]*</string>" "$STRINGS" | sed -E 's/<[^>]+>//g'; }
has_string() { [ -n "$(string_of "$1")" ]; }
no_em_dash() { ! string_of "$1" | grep -q '—'; }
swipe_desc_explains() { local s; s="$(string_of settings_clustertune_swipe_desc)"; [[ "$s" == *padlock* && "$s" == *"swipe back"* ]]; }

static_checks() {
  step "Static"
  local k
  for k in overlay_clustertune_lock_hint overlay_clustertune_setup_hint overlay_clustertune_open_companion; do
    check "$k exists" has_string "$k"
    check "$k has no em dash" no_em_dash "$k"
  done
  check "settings_clustertune_swipe_desc mentions the padlock and swiping back" swipe_desc_explains
  check "settings_clustertune_swipe_desc has no em dash" no_em_dash settings_clustertune_swipe_desc
  if $build; then
    step "Build and unit tests"
    check ":app:compileDebugKotlin :app:testDebugUnitTest" ./gradlew -q :app:compileDebugKotlin :app:testDebugUnitTest
  else
    skip "build and unit tests (--no-build)"
  fi
}

# --- device helpers ---------------------------------------------------------------------------------------------------

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
broadcast() { sh_dev am broadcast -a "$ACTION_PREFIX.$1" -p "$PKG" "${@:2}" >/dev/null; }
wait_for() { local n="$1" i; shift; for i in $(seq 1 "$n"); do if eval "$*"; then return 0; fi; sleep 0.5; done; return 1; }
pref() { sh_dev run-as "$PKG" cat "$PREFS" | grep "name=\"$1\"" | grep -oE '(value="[^"]*"|>[^<]*<)' | sed -E 's/^value="//; s/"$//; s/^>//; s/<$//'; }

# ClusterTune's API as the shell user (read only here, plus profile.apply in the restore).
ct() {
  if [ $# -gt 1 ]; then adb shell "content call --uri $CT_URI --method $1 --arg '$2'" 2>/dev/null | tr -d '\r'
  else adb shell content call --uri "$CT_URI" --method "$1" 2>/dev/null | tr -d '\r'; fi
}
live_profile() { ct state.get | python3 -I -c '
import sys, json
raw = sys.stdin.read(); i = raw.find("data=")
try: d = json.JSONDecoder().raw_decode(raw[i + 5:])[0] if i >= 0 else {}
except ValueError: d = {}
print((d.get("profile") or {}).get("id") or "")'; }
tuning_raw() { ct tuning.get | grep -oE 'data=\{.*' ; }

# The app focused on the top screen (display 0). Stops the run when it's the release Command Panel.
focused_top() {
  sh_dev dumpsys window displays | awk '/Display: mDisplayId=/ { cur = $2 } cur == "mDisplayId=0" && /mCurrentFocus=/ { print; exit }'
}
guard_focus() {
  local f; f="$(focused_top)"
  if echo "$f" | grep -q "$RELEASE_PKG/" && ! echo "$f" | grep -q "$PKG"; then
    fail "the release Command Panel has focus on the top screen ($f): nothing sent, stopping"
    exit 1
  fi
}

debug_windows_on() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$1" -v p="package=${2:-$PKG}" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d " ") { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
snap() { [ -n "${BOTTOM_PHYSICAL:-}" ] && adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/$1.png" 2>/dev/null && info "screenshot: $OUT_DIR/$1.png"; }
snap_top() { adb exec-out screencap -d "$TOP_PHYSICAL" -p > "$OUT_DIR/$1.png" 2>/dev/null && info "screenshot: $OUT_DIR/$1.png"; }

bounds_log() { adb logcat -d -v brief -T "$1" -s OverlayDebug:D 2>/dev/null | tr -d '\r'; }
bounds_of() { bounds_log "$2" | grep -o "bounds $1=[0-9-]*,[0-9-]*,[0-9-]*,[0-9-]*" | tail -1 | sed -E 's/.*=//; s/,/ /g'; }
# How many times node $1 was logged since $2 (a node logs once each time it's added, then on each move).
bounds_count() { bounds_log "$2" | grep -c "bounds $1="; }
settled() {
  local prev="" cur i same=0
  for i in $(seq 1 30); do
    cur="$(bounds_of "$1" "$2")"
    if [ -n "$cur" ] && [ "$cur" = "$prev" ]; then same=$((same + 1)); else same=0; fi
    [ "$same" -ge 2 ] && return 0
    prev="$cur"; sleep 0.5
  done
  return 1
}
display_size() {
  local cur
  cur="$(sh_dev dumpsys window displays | grep -A3 "mDisplayId=$BOTTOM" | grep -oE 'cur=[0-9]+x[0-9]+' | head -1)"
  if [ -n "$cur" ]; then echo "${cur#cur=}" | tr 'x' ' '; return; fi
  sh_dev wm size -d "$BOTTOM" | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr 'x' ' '
}
on_screen() {
  local l t r b w h
  read -r l t r b <<< "$1"; read -r w h <<< "$(display_size)"
  [ -n "$b" ] && [ -n "$h" ] || return 1
  [ "$r" -gt "$l" ] && [ "$b" -gt "$t" ] && [ "$t" -ge 0 ] && [ "$l" -ge 0 ] && [ "$b" -le "$h" ] && [ "$r" -le "$w" ]
}

# Before every tap or swipe: debug owns the panel, its panel is up on the bottom display, and the release panel isn't.
# The panel window never takes focus, so this stands in for the focus check on the bottom screen.
panel_guard() {
  local owner ours theirs
  owner="$(sh_dev settings get global "$OWNER_KEY")"
  ours="$(debug_windows_on "$BOTTOM")"; theirs="$(debug_windows_on "$BOTTOM" "$RELEASE_PKG")"
  if [ "$owner" != "$PKG" ] || [ "$ours" -lt 1 ] || [ "$theirs" -ne 0 ]; then
    fail "tap guard: owner $owner, debug panel windows $ours, release panel windows $theirs on display $BOTTOM; stopping"
    exit 1
  fi
}
node_x() { awk -v l="$(echo "$1" | cut -d' ' -f1)" -v r="$(echo "$1" | cut -d' ' -f3)" -v f="$2" 'BEGIN { printf "%d", l + (r - l) * f }'; }
node_y() { awk -v t="$(echo "$1" | cut -d' ' -f2)" -v b="$(echo "$1" | cut -d' ' -f4)" 'BEGIN { printf "%d", (t + b) / 2 }'; }
# Scrolls the page (vertical swipes mid-width, which the lock leaves alone) until node $1's bounds since $2 are on
# screen.
SCROLL_TRIES="${SCROLL_TRIES:-6}"
scroll_into_view() {
  local i b w h
  read -r w h <<< "$(display_size)"
  [ -n "$h" ] || { fail "couldn't read the bottom display's size"; return 1; }
  for i in $(seq 0 "$SCROLL_TRIES"); do
    settled "$1" "$2"
    b="$(bounds_of "$1" "$2")"
    if on_screen "$b"; then return 0; fi
    [ "$i" -lt "$SCROLL_TRIES" ] || break
    panel_guard
    if [ -n "$b" ] && [ "$(echo "$b" | cut -d' ' -f2)" -lt 0 ]; then
      sh_dev input -d "$BOTTOM" swipe $(( w / 2 )) $(( h * 30 / 100 )) $(( w / 2 )) $(( h * 60 / 100 )) 400
    else
      sh_dev input -d "$BOTTOM" swipe $(( w / 2 )) $(( h * 60 / 100 )) $(( w / 2 )) $(( h * 30 / 100 )) 400
    fi
    sleep 1.5
  done
  fail "$1 never came into view (last bounds: ${b:-none})"
  return 1
}
# tap_node <name> <since> [x fraction]
tap_node() {
  scroll_into_view "$1" "$2" || return 1
  local b; b="$(bounds_of "$1" "$2")"
  panel_guard
  sh_dev input -d "$BOTTOM" tap "$(node_x "$b" "${3:-0.5}")" "$(node_y "$b")"
}

dump_top() { sh_dev uiautomator dump /sdcard/verify-112-113.xml >/dev/null; adb pull /sdcard/verify-112-113.xml "$OUT_DIR/ui.xml" >/dev/null 2>&1; sh_dev rm -f /sdcard/verify-112-113.xml; }
# A node whose text starts with $1 (a prefix, so an apostrophe escaped either way doesn't matter).
ui_has() { grep -qF "text=\"$1" "$OUT_DIR/ui.xml" 2>/dev/null; }
reads_since() {
  local pid; pid="$(sh_dev pidof "$PKG")"
  [ -n "$pid" ] || { echo 0; return; }
  adb logcat -d -v brief -T "$1" --pid="$pid" -s ClusterTune:D 2>/dev/null | tr -d '\r' | grep -c ' read '
}
# Matched on a captured string: piping dumpsys into `grep -q` fails under pipefail once grep exits early (SIGPIPE).
companion_top() { local f; f="$(focused_top)"; [[ "$f" == *"$COMPANION"* ]]; }
open_companion_section() {
  guard_focus
  sh_dev am start -W -n "$COMPANION" --display 0 --es section clustertune >/dev/null
}

# --- restore on exit --------------------------------------------------------------------------------------------------

START_PROFILE=""; PANEL_SHOWN=false
restore() {
  if $PANEL_SHOWN; then broadcast HIDE_OVERLAY; PANEL_SHOWN=false; fi
  if [ -n "$START_PROFILE" ] && [ "$(live_profile)" != "$START_PROFILE" ]; then
    step "Restoring"
    ct profile.apply "$START_PROFILE" >/dev/null
    if [ "$(live_profile)" = "$START_PROFILE" ]; then pass "starting profile $START_PROFILE put back"
    else fail "the profile changed and couldn't be put back to $START_PROFILE; do it in ClusterTune"; fi
  fi
  START_PROFILE=""
}
trap restore EXIT

# --- #112 -------------------------------------------------------------------------------------------------------------

lock_hint_checks() {
  step "#112 lock hint (panel)"
  local t; t="$(device_now)"
  broadcast HIDE_OVERLAY; sleep 0.5
  broadcast SHOW_CLUSTERTUNE; PANEL_SHOWN=true
  wait_for 16 '[ "$(debug_windows_on "$BOTTOM")" -ge 1 ]' || { fail "debug panel didn't show"; return; }
  if ! wait_for 20 '[ -n "$(bounds_of ct_lock "$t")" ]'; then
    if [ -n "$(bounds_of ct_open_companion "$t")" ]; then skip "the page isn't ready for TCP Debug; lock hint not checked"
    else fail "no bounds logged for ct_lock or ct_open_companion"; fi
    return
  fi
  # The page locks again as it opens: let it finish first.
  sleep 1.5; settled ct_lock "$t"
  local tuning0; tuning0="$(tuning_raw)"; START_PROFILE="$(live_profile)"
  info "starting profile: ${START_PROFILE:-custom}"

  local t1; t1="$(device_now)"
  tap_node ct_advanced "$t" 0.2 || return
  check "tap on locked Advanced shows the hint" wait_for 6 '[ "$(bounds_count ct_lock_hint "$t1")" -ge 1 ]'
  sleep 0.5
  check "Advanced stays closed while locked (no ct_allow_lower)" test -z "$(bounds_of ct_allow_lower "$t1")"
  snap lock-hint-shown

  if [ -n "$(bounds_of "ct_cpu${SLIDER_POLICY}_max" "$t")" ]; then
    tap_node "ct_cpu${SLIDER_POLICY}_max" "$t" 0.15 || return
    sleep 2
    check "tap on a locked slider leaves the saved tuning alone" test "$(tuning_raw)" = "$tuning0"
    check "tap on a locked slider leaves the live profile alone" test "$(live_profile)" = "$START_PROFILE"
  else
    skip "no ct_cpu${SLIDER_POLICY}_max on the page (SLIDER_POLICY=<id> picks another cluster)"
  fi

  info "waiting out the hint"
  sleep 3.5
  snap lock-hint-gone
  local t2; t2="$(device_now)"
  tap_node ct_advanced "$t" 0.2 || return
  check "the hint cleared and shows again on the next tap" wait_for 6 '[ "$(bounds_count ct_lock_hint "$t2")" -ge 1 ]'

  tap_node ct_lock "$t" || return
  sleep 0.8
  snap unlocked-hint-cleared
  local t3; t3="$(device_now)"
  tap_node ct_advanced "$t" 0.2 || return
  check "unlocked, Advanced opens (ct_allow_lower logged)" wait_for 10 '[ -n "$(bounds_of ct_allow_lower "$t3")" ]'
  check "unlocked, a tap shows no hint" test "$(bounds_count ct_lock_hint "$t3")" -eq 0
  tap_node ct_advanced "$t" 0.2
  sleep 0.5
  tap_node ct_lock "$t" || return
  sleep 0.8

  local b; b="$(bounds_of "ct_cpu${SLIDER_POLICY}_max" "$t")"
  if on_screen "$b"; then
    local t4 y; t4="$(device_now)"; y="$(node_y "$b")"
    panel_guard
    sh_dev input -d "$BOTTOM" swipe "$(node_x "$b" 0.2)" "$y" "$(node_x "$b" 0.9)" "$y" 300
    sleep 1.5
    check "a swipe across a locked slider shows no hint" test "$(bounds_count ct_lock_hint "$t4")" -eq 0
    check "a swipe across a locked slider leaves the saved tuning alone" test "$(tuning_raw)" = "$tuning0"
    snap after-swipe
  else
    skip "slider not on screen; swipe check skipped"
  fi
  broadcast HIDE_OVERLAY; PANEL_SHOWN=false
}

# --- #113 -------------------------------------------------------------------------------------------------------------

companion_checks() {
  step "#113 Extras > ClusterTune (companion)"
  local tiles tile_on installed=false
  tiles="$(pref qs_enabled_tiles)"
  if echo ",$tiles," | grep -q ',cluster_tune,'; then tile_on=true; else tile_on=false; fi
  [ -n "$(sh_dev pm path "$CT_PKG")" ] && installed=true
  info "ClusterTune tile on: $tile_on, ClusterTune installed: $installed"

  local t; t="$(device_now)"
  open_companion_section
  sleep 2.5
  if ! companion_top; then fail "the debug companion isn't in front on the top screen ($(focused_top))"; return; fi
  dump_top
  snap_top companion-clustertune
  if ! $tile_on && ! $installed; then
    check "tile off, not installed: \"ClusterTune isn't installed\" shows" ui_has "ClusterTune isn"
    check "tile off, not installed: Get ClusterTune shows" ui_has "Get ClusterTune"
  elif ! $tile_on; then
    check "tile off, installed: no Get ClusterTune" eval '! ui_has "Get ClusterTune"'
    check "tile off, installed: no status line" eval '! ui_has "Checking ClusterTune…"'
    check "tile off: the debug app made no ClusterTune read (no access prompt)" test "$(reads_since "$t")" -eq 0
    info "to see the not-installed line, run again on a device without ClusterTune (or with it uninstalled by hand)"
  else
    check "tile on: a status line shows" eval 'grep -q "ClusterTune" "$OUT_DIR/ui.xml"'
    info "with the tile on, the line is as before; turn the tile off by hand to check the tile-off case"
  fi
}

not_ready_page_checks() {
  step "#113 not-ready ClusterTune page (panel)"
  local t; t="$(device_now)"
  broadcast HIDE_OVERLAY; sleep 0.5
  broadcast SHOW_CLUSTERTUNE; PANEL_SHOWN=true
  wait_for 16 '[ "$(debug_windows_on "$BOTTOM")" -ge 1 ]' || { fail "debug panel didn't show"; return; }
  wait_for 20 '[ -n "$(bounds_of ct_lock "$t")" ] || [ -n "$(bounds_of ct_open_companion "$t")" ]'
  if [ -z "$(bounds_of ct_open_companion "$t")" ]; then
    skip "the page is ready for TCP Debug, so the not-ready page can't be shown without changing ClusterTune"
    broadcast HIDE_OVERLAY; PANEL_SHOWN=false
    return
  fi
  pass "the not-ready page shows Open companion"
  snap not-ready-page
  guard_focus
  tap_node ct_open_companion "$t" || return
  check "Open companion brings the debug companion to the top screen" wait_for 10 companion_top
  sleep 1.5
  dump_top
  snap_top companion-from-panel
  check "it opens on Extras > ClusterTune (the ClusterTune tile switch shows)" ui_has "ClusterTune tile"
  broadcast HIDE_OVERLAY; PANEL_SHOWN=false
}

device_checks() {
  step "Device"
  if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; return; fi
  mkdir -p "$OUT_DIR"
  local ids
  ids="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
  BOTTOM="$(echo "$ids" | sed -E 's/.*displayId=([0-9]+).*/\1/')"
  BOTTOM_PHYSICAL="$(echo "$ids" | sed -E "s/.*local:([0-9]+)'/\1/")"
  TOP_PHYSICAL="$(sh_dev dumpsys display | grep -oE "type=INTERNAL[^}]*uniqueId='local:[0-9]+'" | head -1 | sed -E "s/.*local:([0-9]+)'/\1/")"
  [ -n "$BOTTOM" ] || BOTTOM=4
  info "bottom display $BOTTOM (physical ${BOTTOM_PHYSICAL:-?}), top physical ${TOP_PHYSICAL:-?}, output: $OUT_DIR"

  if $install; then
    step "Install the debug build"
    if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; return; }; fi
    check "debug APK installed" adb install -r "$APP_APK"
  fi

  companion_checks

  local owner; owner="$(sh_dev settings get global "$OWNER_KEY")"
  if [ "$owner" != "$PKG" ]; then
    skip "TCP Debug doesn't have control ($OWNER_KEY=$owner): panel checks skipped. Hand control to TCP Debug in its General section and run again"
    return
  fi
  if ! echo ",$(pref qs_enabled_tiles)," | grep -q ',cluster_tune,'; then
    skip "the ClusterTune tile is off in TCP Debug, so the panel has no ClusterTune page: panel checks skipped"
    return
  fi
  not_ready_page_checks
  lock_hint_checks
  restore
}

case "$stage" in
  static) static_checks ;;
  device) device_checks ;;
  all)    static_checks; device_checks ;;
esac

echo
echo "$passes passed, $fails failed, $skips skipped"
[ "$fails" -eq 0 ]
