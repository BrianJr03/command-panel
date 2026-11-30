#!/usr/bin/env bash
# Verifies #114 on the debug build: the panel's first-time swipe hints. The first time each pager is on, the panel
# peeks it once (a short slide toward page 1 and back), one per open, ClusterTune first; each saves its seen flag.
#   scripts/verify-114.sh [--no-build] [--no-install]
#
# Debug build only (jr.brian.commandpannel.debug), and only while it owns the panel (global command_panel_stock_owner):
# the panel is shown and hidden with broadcasts to the debug app. No keys and no touches are sent; the only top-screen
# action is starting the debug companion at the end to bring its service back, and that happens only after checking
# that the release Command Panel doesn't have focus there. It changes the debug build's prefs (the two seen flags,
# Swipe to ClusterTune, the app dock and, if the dock is empty, one dock app) and puts the whole prefs file back at the
# end.
# Checks:
#   - with both seen flags cleared, open 1 peeks the ClusterTune pager (debug log "hint peek hint_ct_swipe_seen start"
#     then "done"), not the dock, and saves hint_ct_swipe_seen only;
#   - open 2 peeks the dock and saves hint_dock_swipe_seen;
#   - open 3 peeks nothing;
#   - without the ClusterTune tile on (the page needs it), open 1 peeks the dock instead and the ClusterTune steps SKIP;
#   - with the system's animator duration scale at 0, nothing peeks and neither flag is saved.
# A burst of bottom-screen screenshots is taken during each peek ($OUT_DIR/open<N>-<i>.png); the peek's feel and
# timing need a person.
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

PKG="jr.brian.commandpannel.debug"
RELEASE_PKG="jr.brian.commandpannel"
COMPANION="$PKG/jr.brian.commandpannel.MainActivity"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
PREFS="/data/user_de/0/$PKG/shared_prefs/command_panel.xml"
OWNER_KEY="command_panel_stock_owner"
CT_KEY="hint_ct_swipe_seen"
DOCK_KEY="hint_dock_swipe_seen"
OUT_DIR="${OUT_DIR:-$(mktemp -d -t verify-114)}"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
info() { echo "  info  $*"; }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
wait_for() { local n="$1" i; shift; for i in $(seq 1 "$n"); do if eval "$*"; then return 0; fi; sleep 0.5; done; return 1; }
broadcast() { sh_dev am broadcast -a "$ACTION_PREFIX.$1" -p "$PKG" "${@:2}" >/dev/null; }
pref() { sh_dev run-as "$PKG" cat "$PREFS" | grep "name=\"$1\"" | grep -oE '(value="[^"]*"|>[^<]*<)' | sed -E 's/^value="//; s/"$//; s/^>//; s/<$//'; }
service_up() { sh_dev dumpsys activity services "$PKG" | grep -q AssistantService; }

# The app focused on the top screen (display 0). Nothing is started there while it's the release Command Panel.
focused_top() {
  sh_dev dumpsys window displays | awk '/Display: mDisplayId=/ { cur = $2 } cur == "mDisplayId=0" && /mCurrentFocus=/ { print; exit }'
}
release_has_focus() { local f; f="$(focused_top)"; echo "$f" | grep -q "$RELEASE_PKG/" && ! echo "$f" | grep -q "$PKG"; }
start_service() {
  if release_has_focus; then
    fail "the release Command Panel has focus on the top screen: not starting the debug companion; open it by hand"
    return 1
  fi
  sh_dev am start -W -n "$COMPANION" --display 0 >/dev/null
  wait_for 30 service_up
}

# Surfaced windows of package $1 (default the debug one) on the bottom display.
panel_windows() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$BOTTOM_ID" -v p="package=${1:-$PKG}" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d " ") { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
# Before every show: debug still owns the panel and the release panel isn't up. Stops the run otherwise.
panel_guard() {
  local owner theirs
  owner="$(sh_dev settings get global "$OWNER_KEY")"; theirs="$(panel_windows "$RELEASE_PKG")"
  if [ "$owner" != "$PKG" ] || [ "$theirs" -ne 0 ]; then
    fail "guard: owner $owner, release panel windows $theirs on display $BOTTOM_ID; stopping"
    exit 1
  fi
}
hide_panel() { broadcast HIDE_OVERLAY; wait_for 16 '[ "$(panel_windows)" -eq 0 ]'; sleep 0.5; }

# The debug panel's "hint peek ..." lines since the last logcat clear.
peeks() { adb logcat -d -v brief -s OverlayDebug:D 2>/dev/null | tr -d '\r' | grep -o 'hint peek .*' ; }
peeked() { peeks | grep -q "hint peek $1 $2"; }
no_peek() { ! peeks | grep -q "hint peek ${1:-}"; }

# Opens the panel and takes a burst of bottom-screen screenshots through the peek window (show, settle, delay, peek).
# $1 names the burst.
open_with_burst() {
  panel_guard
  adb logcat -c 2>/dev/null
  broadcast SHOW_OVERLAY
  wait_for 16 '[ "$(panel_windows)" -ge 1 ]' || { fail "$1: the debug panel didn't show"; return 1; }
  local i
  for i in $(seq 1 "${BURST:-10}"); do
    adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/$1-$i.png" 2>/dev/null
  done
  info "screenshots: $OUT_DIR/$1-1.png to -${BURST:-10}.png"
  sleep 2   # any peek has finished by now
  peeks | sed 's/^/        /'
}

# --- setup ----------------------------------------------------------------------------------------------------------

step "Device"
adb get-state >/dev/null 2>&1 || { echo "No device connected." >&2; exit 1; }
mkdir -p "$OUT_DIR"; info "output: $OUT_DIR"
ids="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
BOTTOM_ID="$(echo "$ids" | sed -E 's/.*displayId=([0-9]+).*/\1/')"
BOTTOM_PHYSICAL="$(echo "$ids" | sed -E "s/.*local:([0-9]+)'/\1/")"
[ -n "$BOTTOM_ID" ] || { echo "Bottom display not found." >&2; exit 1; }
info "bottom display $BOTTOM_ID (physical $BOTTOM_PHYSICAL)"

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
scale="$(sh_dev settings get global animator_duration_scale)"; scale="${scale:-1.0}"; [ "$scale" = null ] && scale=1.0
info "animator_duration_scale: $scale"

saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
[ -s "$saved_prefs" ] || { echo "Couldn't read the debug prefs." >&2; exit 1; }
restore_prefs() {
  step "Restore"
  [ -n "$BOTTOM_ID" ] && broadcast HIDE_OVERLAY
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-114-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-114-prefs.xml "$PREFS"
  sh_dev rm /data/local/tmp/verify-114-prefs.xml
  start_service && echo "  prefs restored, service running"
  echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"
}
trap restore_prefs EXIT

# Prefs, with the app stopped so the edit sticks: no seen flags, onboarding seen, both swipes on, a dock app if none.
ct_tile_on=false
if echo ",$(pref qs_enabled_tiles)," | grep -q ',cluster_tune,'; then ct_tile_on=true; fi
dock_apps="$(pref app_dock_apps)"
sh_dev am force-stop "$PKG"; sleep 1
edit="-e '/name=\"$CT_KEY\"/d' -e '/name=\"$DOCK_KEY\"/d'"
edit="$edit -e '/name=\"overlay_onboarding_seen\"/d' -e '/name=\"clustertune_swipe_page\"/d' -e '/name=\"app_dock_enabled\"/d'"
add='    <boolean name="overlay_onboarding_seen" value="true" />\n    <boolean name="clustertune_swipe_page" value="true" />\n    <boolean name="app_dock_enabled" value="true" />'
if [ -z "$dock_apps" ]; then
  edit="$edit -e '/name=\"app_dock_apps\"/d'"
  add="$add\n    <string name=\"app_dock_apps\">$COMPANION</string>"
fi
sh_dev "run-as $PKG sed -i $edit -e 's|</map>|$add\n</map>|' $PREFS"
check "seen flags cleared" test -z "$(pref $CT_KEY)$(pref $DOCK_KEY)"
check "app dock on with an app ($(pref app_dock_apps))" test "$(pref app_dock_enabled)" = true -a -n "$(pref app_dock_apps)"
check "Swipe to ClusterTune on" test "$(pref clustertune_swipe_page)" = true
$ct_tile_on || info "the ClusterTune tile isn't on: the ClusterTune pager stays off, so the dock peeks first"
check "service started" start_service
hide_panel

# --- the peeks ------------------------------------------------------------------------------------------------------

if [ "$scale" = 0 ] || [ "$scale" = 0.0 ]; then
  step "Animations off: no peeks"
  open_with_burst open1
  check "nothing peeked" no_peek
  check "no seen flag saved" test -z "$(pref $CT_KEY)$(pref $DOCK_KEY)"
  hide_panel
  exit
fi

if $ct_tile_on; then
  step "Open 1: ClusterTune peeks"
  open_with_burst open1
  check "the ClusterTune pager peeked" peeked "$CT_KEY" start
  check "the ClusterTune peek finished" peeked "$CT_KEY" done
  check "the dock didn't peek on the same open" no_peek "$DOCK_KEY"
  check "$CT_KEY saved" wait_for 6 '[ "$(pref $CT_KEY)" = true ]'
  check "$DOCK_KEY not saved yet" test -z "$(pref $DOCK_KEY)"
  hide_panel
  next=open2
else
  skip "ClusterTune peek (turn on the ClusterTune tile in TCP Debug's Extras > ClusterTune to check it)"
  next=open1
fi

step "${next}: the dock peeks"
open_with_burst "$next"
check "the dock peeked" peeked "$DOCK_KEY" start
check "the dock peek finished" peeked "$DOCK_KEY" done
check "ClusterTune didn't peek again" no_peek "$CT_KEY"
check "$DOCK_KEY saved" wait_for 6 '[ "$(pref $DOCK_KEY)" = true ]'
hide_panel

step "Next open: no peek"
open_with_burst again
check "nothing peeked" no_peek
hide_panel
