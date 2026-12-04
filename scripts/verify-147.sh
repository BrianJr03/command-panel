#!/usr/bin/env bash
# Verifies "Open ThorKBM when a text field is selected" (#147, contract v2 from #146) on the connected Thor, against the
# debug build, using its debug-only DEBUG_KEYBOARD_AUTO_OPEN broadcast.
#   scripts/verify-147.sh [--install]
#
# --install   Builds and installs the debug app first.
#
# Needs: the debug build in control (not on standby), and a ThorKBM that speaks contract v2 with AUTO_SHOW (2.4 or
# later, release or debug; PLUGIN_PKG to pick one). The debug CP lists a debuggable ThorKBM too.
#
# Checks:
#   1. The setting on: CP binds ThorKBM's service and sends MSG_WATCH 1.
#   2. Focus a text field on the top screen (Settings search, which focuses its search box itself): ThorKBM asks,
#      CP starts a session, ThorKBM has a window on the bottom display and the panel's overlay is gone, top keeps focus.
#   3. Leave the field (the search app is closed, no key presses): ThorKBM sends CLOSED_INPUT_DONE, the panel is back
#      (exactly one CP overlay on the bottom display), shown before MSG_HIDE, ThorKBM's window gone.
#   4. Panel hidden: a focused field is ignored (no session; "ignored: PANEL_HIDDEN" if ThorKBM asked).
#   5. The setting off: MSG_WATCH 0 and the standby bind dropped; a focused field starts nothing.
# No key presses at all: text fields are focused by starting an activity that focuses its own, and left by closing it.
# Before each step the script checks that display 0's focus is where it expects and stops otherwise, so nothing lands
# in the release Command Panel.
# What it can't check: how it feels in a real game's text box, the AYN button mid-session, lid close/open, flicker.
set -uo pipefail
cd "$(dirname "$0")/.."

install=false
while [ $# -gt 0 ]; do
  case "$1" in
    --install) install=true ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

PKG="jr.brian.commandpannel.debug"
PLUGIN_PKG="${PLUGIN_PKG:-jr.brian.thorkbm}"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
SEARCH_PKG="com.android.settings.intelligence"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }
finish() { echo; echo "$passes passed, $fails failed, $skips skipped"; [ "$fails" -eq 0 ]; exit $?; }

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
plugin_log_since() { adb logcat -d -v brief -T "$1" -s PanelPlugin:I AssistantService:I 2>/dev/null | tr -d '\r'; }
service_running() { sh_dev dumpsys activity services "$PKG" | grep -q "ServiceRecord.*$PKG.*AssistantService"; }
wait_for() { local n="$1" i; shift; for i in $(seq 1 "$n"); do if eval "$*"; then return 0; fi; sleep 0.5; done; return 1; }
broadcast() { sh_dev am broadcast -a "$ACTION_PREFIX.$1" -p "$PKG" "${@:2}" >/dev/null; }

# Windows with a surface on display $1 whose "package=" is $2; with $3 = overlay, only SYSTEM_ALERT_WINDOW ones.
windows_on() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$1" -v p="package=$2" -v overlay="${3:-}" '
    function flush() { if (inblk && disp && pkg && surf && (overlay == "" || saw)) n++ }
    /^  Window #/ { flush(); inblk = 1; disp = pkg = surf = saw = 0; next }
    inblk && index($0, d " ") { disp = 1 }
    inblk && index($0, p " ") { pkg = 1 }
    inblk && /appop=SYSTEM_ALERT_WINDOW/ { saw = 1 }
    inblk && /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
panel_windows() { windows_on "$BOTTOM" "$PKG" overlay; }
plugin_windows() { windows_on "$BOTTOM" "$PLUGIN_PKG"; }
top_focus_is_0() {
  local dump; dump="$(sh_dev dumpsys window)"
  [ "$(echo "$dump" | grep -o 'mTopFocusedDisplayId=[0-9-]*' | head -1)" = "mTopFocusedDisplayId=0" ]
}
# The focused window on display 0 (per display: the global mCurrentFocus can be the bottom screen's).
display0_focus() {
  sh_dev dumpsys window displays | awk '/^  Display: mDisplayId=/ { d = $2 } d == "mDisplayId=0" && /mCurrentFocus=/ { print; exit }'
}
# Stops the run unless display 0's focus is not one of our Command Panel builds' windows (release or debug), so no
# step can act on the user's release app.
guard_focus() {
  local f; f="$(display0_focus)"
  if echo "$f" | grep -q "jr.brian.commandpannel"; then
    fail "display 0's focus is Command Panel ($f); stopping before anything acts on it"
    finish
  fi
}
log_has() { echo "$LOG" | grep -q "$1"; }
log_order() {
  local a b
  a="$(echo "$LOG" | grep -n "$1" | head -1 | cut -d: -f1)"; b="$(echo "$LOG" | grep -n "$2" | head -1 | cut -d: -f1)"
  [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]
}

# Opens Settings search on the top screen; its search box takes focus on its own (the IME comes up for it).
focus_text_field() {
  guard_focus
  sh_dev am start --display 0 -a com.android.settings.action.SETTINGS_SEARCH >/dev/null \
    || sh_dev am start --display 0 -n "$SEARCH_PKG/.search.SearchActivity" >/dev/null
  wait_for 10 'display0_focus | grep -q "$SEARCH_PKG"' || { fail "Settings search didn't come up on display 0"; return 1; }
  return 0
}
# Leaves the field without a key press: the search app goes away, and its focused field with it.
leave_text_field() {
  sh_dev am force-stop "$SEARCH_PKG"
  wait_for 10 '! display0_focus | grep -q "$SEARCH_PKG"'
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; finish; fi
BOTTOM="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+" | head -1 | sed -E 's/.*displayId=//')"
[ -n "$BOTTOM" ] || { fail "couldn't find the bottom display"; finish; }
echo "  bottom display $BOTTOM, plugin package $PLUGIN_PKG"

if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
  check "debug app installed and its service running" wait_for 30 service_running
fi
check "debug service running" service_running
if ! adb shell pm path "$PLUGIN_PKG" 2>/dev/null | grep -q package:; then fail "$PLUGIN_PKG isn't installed"; finish; fi
if [ "$(sh_dev settings get global command_panel_stock_owner)" != "$PKG" ]; then
  echo "  NOTE  the debug build isn't the stock owner, so it may be on standby and ignore requests; turn on"
  echo "        \"Replace stock assistant\" in the debug companion if the session never starts"
fi
guard_focus
T0="$(device_now)"

step "1. Setting on: standby bind and MSG_WATCH 1"
broadcast DEBUG_KEYBOARD_AUTO_OPEN --ez enable false
sleep 1
t="$(device_now)"
broadcast DEBUG_KEYBOARD_AUTO_OPEN --ez enable true
if wait_for 12 'plugin_log_since "$t" | grep -q "MSG_WATCH 1 sent to $PLUGIN_PKG.* ok=true"'; then
  pass "MSG_WATCH 1 sent to $PLUGIN_PKG"
else
  LOG="$(plugin_log_since "$t")"; echo "$LOG" | grep PanelPlugin | sed 's/^/      /'
  fail "no MSG_WATCH 1 (is $PLUGIN_PKG listed with v2 and auto-show? see the 'plugins:' line)"
  finish
fi

step "2. A focused text field brings ThorKBM onto the bottom screen"
broadcast SHOW_OVERLAY
check "panel up on display $BOTTOM" wait_for 8 '[ "$(panel_windows)" = 1 ]'
t="$(device_now)"
if focus_text_field; then
  if wait_for 16 'plugin_log_since "$t" | grep -q "shown: panel hidden"'; then
    sleep 1  # the panel fades out over 200 ms before its window goes
    LOG="$(plugin_log_since "$t")"
    check "ThorKBM asked (MSG_REQUEST_SHOW)" log_has "MSG_REQUEST_SHOW from $PLUGIN_PKG"
    check "the request started a session" log_has "request from $PLUGIN_PKG.*: start v"
    check "MSG_SHOW marked as requested (EXTRA_REQUESTED)" log_has "MSG_SHOW sent .*requested=true"
    check "no Command Panel overlay on display $BOTTOM" test "$(panel_windows)" = 0
    check "ThorKBM has a window on display $BOTTOM" test "$(plugin_windows)" -ge 1
    check "top screen kept focus" top_focus_is_0
    check "the search box still has display 0's focus" sh -c "echo \"\$(adb shell dumpsys window displays)\" | grep -q $SEARCH_PKG"
  else
    LOG="$(plugin_log_since "$t")"; echo "$LOG" | grep PanelPlugin | sed 's/^/      /'
    fail "ThorKBM didn't take the bottom screen within 8 s of the field getting focus"
  fi

  step "3. Leaving the field brings the panel back"
  t="$(device_now)"
  leave_text_field
  wait_for 12 '[ "$(panel_windows)" = 1 ]'
  LOG="$(plugin_log_since "$t")"
  check "ThorKBM closed with CLOSED_INPUT_DONE (reason=3)" log_has "MSG_CLOSED from $PLUGIN_PKG.*reason=3"
  # A plugin's MSG_CLOSED ends the session straight from the reply (no "end <reason>" line, which is for CP's own ends).
  check "CLOSED_INPUT_DONE brought the panel back" log_order "reason=3" "panel shown"
  check "exactly one Command Panel overlay on display $BOTTOM" test "$(panel_windows)" = 1
  check "panel shown before MSG_HIDE" log_order "panel shown" "MSG_HIDE sent"
  check "ThorKBM's window gone from display $BOTTOM" wait_for 6 '[ "$(plugin_windows)" = 0 ]'
  check "the standby bind stays (no 'watch ... stopped')" sh -c "! echo \"\$0\" | grep -q 'watch .* stopped'" "$LOG"
fi

step "4. Panel hidden: a focused field is ignored"
broadcast HIDE_OVERLAY
wait_for 6 '[ "$(panel_windows)" = 0 ]'
t="$(device_now)"
if focus_text_field; then
  sleep 4
  LOG="$(plugin_log_since "$t")"
  check "no session started" sh -c "! echo \"\$0\" | grep -q 'request from .*: start\|shown: panel hidden'" "$LOG"
  if log_has "MSG_REQUEST_SHOW"; then
    check "the request was ignored as PANEL_HIDDEN" log_has "ignored: PANEL_HIDDEN"
  else
    skip "ThorKBM didn't ask this time, so the ignore path wasn't exercised"
  fi
  check "ThorKBM has no window on display $BOTTOM" test "$(plugin_windows)" = 0
  leave_text_field
fi

step "5. Setting off: MSG_WATCH 0, unbound, a field starts nothing"
t="$(device_now)"
broadcast DEBUG_KEYBOARD_AUTO_OPEN --ez enable false
wait_for 8 'plugin_log_since "$t" | grep -q "watch .* stopped"'
LOG="$(plugin_log_since "$t")"
check "MSG_WATCH 0 sent" log_has "MSG_WATCH 0 sent to $PLUGIN_PKG"
check "standby bind dropped" log_has "watch .* stopped"
broadcast SHOW_OVERLAY
wait_for 8 '[ "$(panel_windows)" = 1 ]'
t="$(device_now)"
if focus_text_field; then
  sleep 4
  LOG="$(plugin_log_since "$t")"
  check "no request handled with the setting off" sh -c "! echo \"\$0\" | grep -q 'MSG_REQUEST_SHOW\|shown: panel hidden'" "$LOG"
  check "panel still on display $BOTTOM" test "$(panel_windows)" = 1
  leave_text_field
fi

step "Log"
plugin_log_since "$T0" | grep PanelPlugin | sed 's/^/      /'

broadcast HIDE_OVERLAY
finish
