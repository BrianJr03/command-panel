#!/usr/bin/env bash
# Verifies the privileged screen swap (#141) on the connected Thor, against the debug build, using its debug-only
# DEBUG_SWAP_SCREENS broadcast.
#   scripts/verify-screen-swap.sh [--install] [--out <dir>]
#
# --install   Builds and installs the debug app first.
# --out       Where screenshots and the log go (default: build/verify-screen-swap/<time>).
#
# Needs the debug build installed, the Thor in dual-screen mode, and privileged access (the helper or a root shell).
# Two stock apps stand in for real ones: APP_TOP (default Settings) starts on the top screen, APP_BOTTOM (default the
# first of Files, Calculator, Clock, Gallery that's installed) on the bottom one. Both are force-stopped first.
# Checks:
#   - the bottom display id comes from `dumpsys display` (the active EXTERNAL one), the top is display 0;
#   - both apps: swap logs result=Swapped, each task is now on the other display, with the same task id (moved, not
#     relaunched) and the same PID (the process survived), and both tasks are still visible;
#   - the log's top=/bottom= task ids match the tasks the script started;
#   - swapping again puts both tasks back where they started, same ids and PIDs;
#   - one app (APP_BOTTOM force-stopped): result=MovedOne and APP_TOP lands on the bottom screen, same task and PID;
#     a second trigger moves it back to the top;
#   - no FATAL / crash-buffer lines since the start for the debug app or either test app;
#   - `screencap -d` of both screens before and after each swap, for a person to look at.
# It sends no key events, so the release Command Panel can't catch a stray press.
# SKIPs (not FAILs) when the debug build isn't installed, the device isn't a Thor with both screens on in dual mode,
# or the swap reports result=Unavailable (no helper and no root shell).
# Task placement is read from `am stack list` (RootTask lines carry displayId=, their child lines carry taskId=N:
# <component>); PIDs from `pidof`.
# What it can't check: whether a real game survives the move (render surface, controller input, audio), flicker or
# black frames during the move, how it feels, lid close/open, and audio routing after the swap.
set -uo pipefail
cd "$(dirname "$0")/.."

install=false; OUT_DIR=""
while [ $# -gt 0 ]; do
  case "$1" in
    --install) install=true ;;
    --out) shift; OUT_DIR="${1:-}" ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

PKG="jr.brian.commandpannel.debug"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
APP_TOP="${APP_TOP:-com.android.settings}"
APP_BOTTOM="${APP_BOTTOM:-}"
BOTTOM_CANDIDATES="com.android.documentsui com.google.android.documentsui com.android.calculator2 \
com.google.android.calculator com.android.deskclock com.google.android.deskclock com.android.gallery3d"
OUT_DIR="${OUT_DIR:-build/verify-screen-swap/$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$OUT_DIR"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }
summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
wait_for() { local n="$1" i; shift; for i in $(seq 1 "$n"); do if eval "$*"; then return 0; fi; sleep 0.5; done; return 1; }
broadcast() { sh_dev am broadcast -a "$ACTION_PREFIX.$1" -p "$PKG" "${@:2}" >/dev/null; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }
service_running() { sh_dev dumpsys activity services "$PKG" | grep -q "ServiceRecord.*$PKG"; }
swap_log_since() { adb logcat -d -v brief -T "$1" -s ScreenSwap:I 2>/dev/null | tr -d '\r'; }

# "<displayId> <rootTaskId> <taskId> <visible>" of the first task whose component is in package $1, from
# `am stack list`. Empty when the app has no task.
task_of() {
  sh_dev am stack list | awk -v p="$1/" '
    /^RootTask id=/ {
      root = $2; sub(/^id=/, "", root); disp = ""
      for (i = 1; i <= NF; i++) if ($i ~ /^displayId=/) { disp = $i; sub(/^displayId=/, "", disp) }
      next
    }
    /^ +taskId=[0-9]+: / {
      tid = $1; sub(/^taskId=/, "", tid); sub(/:$/, "", tid)
      if (index($2, p) == 1) {
        vis = "?"; for (i = 1; i <= NF; i++) if ($i ~ /^visible=/) { vis = $i; sub(/^visible=/, "", vis) }
        print disp, root, tid, vis; exit
      }
    }'
}
display_of() { task_of "$1" | awk '{print $1}'; }
task_id_of() { task_of "$1" | awk '{print $3}'; }
root_id_of() { task_of "$1" | awk '{print $2}'; }
visible_of() { task_of "$1" | awk '{print $4}'; }
pid_of() { sh_dev pidof "$1" | awk '{print $1}'; }
launcher_of() { sh_dev cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$1" | tail -1 | grep '/'; }

# Starts app $1 fresh, in a new task on display $2.
launch_on() {
  # wait_for evals its condition, where $1 and $2 would be wait_for's own arguments: use named locals.
  local app="$1" disp="$2" comp; comp="$(launcher_of "$app")"
  [ -n "$comp" ] || { fail "$app has no launcher activity"; return 1; }
  sh_dev am force-stop "$app"
  wait_for 6 '[ -z "$(task_id_of "$app")" ]'
  # FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_CLEAR_TASK
  sh_dev am start -W --display "$disp" -f 0x10008000 -n "$comp" >/dev/null
  wait_for 10 '[ "$(display_of "$app")" = "$disp" ] && [ -n "$(pid_of "$app")" ]'
}

# screencap -d takes SurfaceFlinger's physical display id on the Thor, not the logical one; "-d 0" writes an empty
# file and still exits 0.
shot() {
  adb exec-out screencap -d "$TOP_PHYSICAL" -p > "$OUT_DIR/$1-top.png" 2>/dev/null
  adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/$1-bottom.png" 2>/dev/null
  if [ -s "$OUT_DIR/$1-top.png" ] && [ -s "$OUT_DIR/$1-bottom.png" ]; then echo "  shots: $OUT_DIR/$1-{top,bottom}.png"
  else echo "  NOTE  a screenshot for $1 came out empty"; fi
}

# Sends the debug swap and waits for its ScreenSwap result line. Sets RESULT, LOG_TOP, LOG_BOTTOM, VIA and LINE.
RESULT=""; LOG_TOP=""; LOG_BOTTOM=""; VIA=""; LINE=""
field() { echo "$LINE" | grep -oE "$1=[^ ]+" | head -1 | cut -d= -f2; }
trigger_swap() {
  local t; t="$(device_now)"
  RESULT=""; LOG_TOP=""; LOG_BOTTOM=""; VIA=""; LINE=""
  broadcast DEBUG_SWAP_SCREENS
  if ! wait_for 20 'swap_log_since "$t" | grep -q "result="'; then
    fail "no ScreenSwap result line within 10 s of the broadcast"
    service_running || echo "  NOTE  the debug app's service isn't running; open the debug companion once"
    return 1
  fi
  LINE="$(swap_log_since "$t" | grep "result=" | tail -1)"
  echo "      $LINE"
  RESULT="$(field result)"; LOG_TOP="$(field top)"; LOG_BOTTOM="$(field bottom)"; VIA="$(field via)"
  sleep 1  # let the moved tasks settle (resume, relayout) before reading them
}

# Puts the test apps back where they started, and stops the ones that weren't running before the script.
cleanup() {
  step "Cleanup"
  if [ -n "${APP_BOTTOM:-}" ] && [ -n "${BOTTOM:-}" ]; then
    [ "$(display_of "$APP_TOP")" = 0 ] || launch_on "$APP_TOP" 0 || true
    [ "$(display_of "$APP_BOTTOM")" = "$BOTTOM" ] || launch_on "$APP_BOTTOM" "$BOTTOM" || true
    $top_was_running || sh_dev am force-stop "$APP_TOP"
    $bottom_was_running || sh_dev am force-stop "$APP_BOTTOM"
    echo "  $APP_TOP: display $(display_of "$APP_TOP"), $APP_BOTTOM: display $(display_of "$APP_BOTTOM")"
  fi
}

# Stops the run with a SKIP: not a failure, the device just can't run this check.
bail_skip() { skip "$*"; summary; exit 0; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; summary; exit 1; fi

if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"

top_line="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
bottom_line="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
[ -n "$top_line" ] && [ -n "$bottom_line" ] || bail_skip "not a Thor with both screens active (no INTERNAL 0 + EXTERNAL pair in dumpsys display)"
BOTTOM="$(echo "$bottom_line" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
BOTTOM_PHYSICAL="$(echo "$bottom_line" | grep -oE 'local:[0-9]+' | cut -d: -f2)"
TOP_PHYSICAL="$(echo "$top_line" | grep -oE 'local:[0-9]+' | cut -d: -f2)"
mode="$(sh_dev settings get system dual_screen_display_mode)"
[ "$mode" = 0 ] || [ "$mode" = null ] || [ -z "$mode" ] || bail_skip "not in dual-screen mode (dual_screen_display_mode=$mode)"
echo "  top: display 0 (physical $TOP_PHYSICAL), bottom: display $BOTTOM (physical $BOTTOM_PHYSICAL)"

installed "$APP_TOP" || bail_skip "APP_TOP=$APP_TOP isn't installed"
if [ -z "$APP_BOTTOM" ]; then
  for c in $BOTTOM_CANDIDATES; do
    if [ "$c" != "$APP_TOP" ] && installed "$c" && [ -n "$(launcher_of "$c")" ]; then APP_BOTTOM="$c"; break; fi
  done
fi
[ -n "$APP_BOTTOM" ] || bail_skip "no second stock app found; set APP_BOTTOM to an installed app with a launcher icon"
installed "$APP_BOTTOM" || bail_skip "APP_BOTTOM=$APP_BOTTOM isn't installed"
echo "  apps: $APP_TOP (top), $APP_BOTTOM (bottom)"
service_running || echo "  NOTE  the debug app's service isn't running; the broadcast may go nowhere"

top_was_running=false; bottom_was_running=false
[ -n "$(pid_of "$APP_TOP")" ] && top_was_running=true
[ -n "$(pid_of "$APP_BOTTOM")" ] && bottom_was_running=true
T0="$(device_now)"
trap cleanup EXIT

step "Start the test apps"
check "$APP_TOP started on display 0" launch_on "$APP_TOP" 0
check "$APP_BOTTOM started on display $BOTTOM" launch_on "$APP_BOTTOM" "$BOTTOM"
TOP_TASK="$(task_id_of "$APP_TOP")"; TOP_ROOT="$(root_id_of "$APP_TOP")"; TOP_PID="$(pid_of "$APP_TOP")"
BOT_TASK="$(task_id_of "$APP_BOTTOM")"; BOT_ROOT="$(root_id_of "$APP_BOTTOM")"; BOT_PID="$(pid_of "$APP_BOTTOM")"
echo "  $APP_TOP: task $TOP_TASK (root $TOP_ROOT), pid $TOP_PID"
echo "  $APP_BOTTOM: task $BOT_TASK (root $BOT_ROOT), pid $BOT_PID"
if [ -z "$TOP_TASK" ] || [ -z "$BOT_TASK" ]; then fail "couldn't read both tasks from am stack list"; exit 1; fi
shot "0-start"

# The task ids in the log may be the leaf task or its root task; either one counts.
log_id_is() { [ "$1" = "$2" ] || [ "$1" = "$3" ]; }
# Both apps on the displays given (0 or bottom), same task ids and PIDs as at the start.
both_placed() {
  local what="$1" top_disp="$2" bot_disp="$3"
  check "$what: $APP_TOP on display $top_disp" test "$(display_of "$APP_TOP")" = "$top_disp"
  check "$what: $APP_BOTTOM on display $bot_disp" test "$(display_of "$APP_BOTTOM")" = "$bot_disp"
  check "$what: $APP_TOP kept task $TOP_TASK (moved, not relaunched)" test "$(task_id_of "$APP_TOP")" = "$TOP_TASK"
  check "$what: $APP_BOTTOM kept task $BOT_TASK (moved, not relaunched)" test "$(task_id_of "$APP_BOTTOM")" = "$BOT_TASK"
  check "$what: $APP_TOP kept pid $TOP_PID" test "$(pid_of "$APP_TOP")" = "$TOP_PID"
  check "$what: $APP_BOTTOM kept pid $BOT_PID" test "$(pid_of "$APP_BOTTOM")" = "$BOT_PID"
  check "$what: $APP_TOP still visible" test "$(visible_of "$APP_TOP")" = true
  check "$what: $APP_BOTTOM still visible" test "$(visible_of "$APP_BOTTOM")" = true
}

step "Swap both apps"
trigger_swap || exit 1
[ "$RESULT" = Unavailable ] && bail_skip "result=Unavailable: no privileged helper and no root shell on this device"
check "result=Swapped (got $RESULT)" test "$RESULT" = Swapped
check "via is helper or shell (got $VIA)" sh -c "[ '$VIA' = helper ] || [ '$VIA' = shell ]"
check "log top=$LOG_TOP is $APP_TOP's task" log_id_is "$LOG_TOP" "$TOP_TASK" "$TOP_ROOT"
check "log bottom=$LOG_BOTTOM is $APP_BOTTOM's task" log_id_is "$LOG_BOTTOM" "$BOT_TASK" "$BOT_ROOT"
wait_for 10 '[ "$(display_of "$APP_TOP")" = "$BOTTOM" ]'
both_placed "swapped" "$BOTTOM" 0
shot "1-swapped"

step "Swap back"
trigger_swap && check "result=Swapped (got $RESULT)" test "$RESULT" = Swapped
wait_for 10 '[ "$(display_of "$APP_TOP")" = 0 ]'
both_placed "back" 0 "$BOTTOM"
shot "2-back"

step "One app: $APP_BOTTOM stopped, $APP_TOP moves across"
sh_dev am force-stop "$APP_BOTTOM"
if wait_for 10 '[ -z "$(task_id_of "$APP_BOTTOM")" ]'; then
  shot "3-one-before"
  trigger_swap && check "result=MovedOne (got $RESULT)" test "$RESULT" = MovedOne
  wait_for 10 '[ "$(display_of "$APP_TOP")" = "$BOTTOM" ]'
  check "one app: $APP_TOP on display $BOTTOM" test "$(display_of "$APP_TOP")" = "$BOTTOM"
  check "one app: $APP_TOP kept task $TOP_TASK" test "$(task_id_of "$APP_TOP")" = "$TOP_TASK"
  check "one app: $APP_TOP kept pid $TOP_PID" test "$(pid_of "$APP_TOP")" = "$TOP_PID"
  shot "4-one-moved"
  trigger_swap && check "one app back: result=MovedOne (got $RESULT)" test "$RESULT" = MovedOne
  wait_for 10 '[ "$(display_of "$APP_TOP")" = 0 ]'
  check "one app back: $APP_TOP on display 0" test "$(display_of "$APP_TOP")" = 0
  check "one app back: $APP_TOP kept task $TOP_TASK" test "$(task_id_of "$APP_TOP")" = "$TOP_TASK"
  shot "5-one-back"
else
  fail "$APP_BOTTOM's task didn't go after force-stop; skipped the one-app case"
fi

step "Crashes"
crash_log="$(adb logcat -d -v brief -T "$T0" -b crash 2>/dev/null | tr -d '\r')"
fatal_log="$(adb logcat -d -v brief -T "$T0" '*:E' 2>/dev/null | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in" -A3)"
mine() { grep -E "$PKG|$APP_TOP|$APP_BOTTOM|system_server"; }
hits="$(printf '%s\n%s\n' "$crash_log" "$fatal_log" | mine)"
if [ -z "$hits" ]; then pass "no crashes or ANRs for the debug app, the test apps or system_server"
else fail "crash lines since the start:"; echo "$hits" | head -20 | sed 's/^/      /'; fi

step "Log"
swap_log_since "$T0" | tee "$OUT_DIR/screen-swap.log" | sed 's/^/      /'

trap - EXIT
cleanup
summary
[ "$fails" -eq 0 ]
