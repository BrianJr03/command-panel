#!/usr/bin/env bash
# Verifies the Swap screens tile (#143) on the connected Thor, against the debug build, using its debug-only
# DEBUG_SWAP_SCREENS_TILE broadcast, which presses the tile the way the panel does (repository.onTileClick).
#   scripts/verify-swap-tile.sh [--install] [--no-modes] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --no-modes   Skips the single-screen checks (they blank a screen through DEBUG_SELECT_MODE and put dual back).
# --out        Where screenshots and the log go (default: build/verify-swap-tile/<time>).
#
# Needs the debug build installed and owning the panel (global command_panel_stock_owner), the Thor in dual-screen
# mode, and privileged access (the helper or a root shell). Two stock apps stand in for real ones, as in
# verify-screen-swap.sh: APP_TOP (default Settings) on the top screen, APP_BOTTOM (default the first of Files,
# Calculator, Clock, Gallery that's installed) on the bottom one.
# Checks:
#   - the Screen mode tab's Swap screens button pref (nav_swap_screens_button) reads off: unset, or false;
#   - with the panel up, a tile press logs `press: guard=ok`, the engine's result=Swapped, `press: toast=none`, the
#     panel's windows leave the bottom screen and stay gone, and each app is on the other screen with the same task id;
#   - a second press (panel closed) swaps them back;
#   - unless --no-modes: in "Only top screen" (bottom blanked) a press logs `press: refused=bottom_blanked`, in "Only
#     bottom screen" `press: refused=single_screen`, and neither moves an app; dual is put back after each;
#   - unless --no-modes: the refusal's message (#145) is drawn on the screen that can be seen: its window
#     (CommandPanelToast in `dumpsys window windows`) and the `OverlayToast: shown on display N` log line are on
#     display 0 in "Only top screen" and on the bottom display in "Only bottom screen";
#   - no FATAL / crash-buffer lines since the start for the debug app, the test apps or system_server.
# It sends no key events and no touches, so the release Command Panel can't catch a stray press.
# SKIPs (not FAILs) when the debug build isn't installed or doesn't own the panel, the device isn't a Thor with both
# screens on in dual mode, or the press says there's no root.
# What it can't check: the refusal messages' wording and look, the grayed-out tile and button, the
# Screen mode button itself (it's the same press path), how the swap feels, lid close/open, and games surviving it.
set -uo pipefail
cd "$(dirname "$0")/.."

install=false; modes=true; OUT_DIR=""
while [ $# -gt 0 ]; do
  case "$1" in
    --install) install=true ;;
    --no-modes) modes=false ;;
    --out) shift; OUT_DIR="${1:-}" ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

PKG="jr.brian.commandpannel.debug"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
PREFS="/data/user_de/0/$PKG/shared_prefs/command_panel.xml"
OWNER_KEY="command_panel_stock_owner"
APP_TOP="${APP_TOP:-com.android.settings}"
APP_BOTTOM="${APP_BOTTOM:-}"
BOTTOM_CANDIDATES="com.android.documentsui com.google.android.documentsui com.android.calculator2 \
com.google.android.calculator com.android.deskclock com.google.android.deskclock com.android.gallery3d"
OUT_DIR="${OUT_DIR:-build/verify-swap-tile/$(date +%Y%m%d-%H%M%S)}"
mkdir -p "$OUT_DIR"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
info() { echo "  info  $*"; }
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
pref() { sh_dev run-as "$PKG" cat "$PREFS" | grep "name=\"$1\"" | grep -oE '(value="[^"]*"|>[^<]*<)' | sed -E 's/^value="//; s/"$//; s/^>//; s/<$//'; }
blank_state() { local v; v="$(pref screen_blank)"; echo "${v:-0}"; }
select_mode() { broadcast DEBUG_SELECT_MODE --ei mode "$1"; }

# "<displayId> <taskId>" of the first task whose component is in package $1, from `am stack list`.
task_of() {
  sh_dev am stack list | awk -v p="$1/" '
    /^RootTask id=/ { disp = ""; for (i = 1; i <= NF; i++) if ($i ~ /^displayId=/) { disp = $i; sub(/^displayId=/, "", disp) }; next }
    /^ +taskId=[0-9]+: / { tid = $1; sub(/^taskId=/, "", tid); sub(/:$/, "", tid); if (index($2, p) == 1) { print disp, tid; exit } }'
}
display_of() { task_of "$1" | awk '{print $1}'; }
task_id_of() { task_of "$1" | awk '{print $2}'; }
pid_of() { sh_dev pidof "$1" | awk '{print $1}'; }
launcher_of() { sh_dev cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$1" | tail -1 | grep '/'; }

# Starts app $1 fresh, in a new task on display $2.
launch_on() {
  local app="$1" disp="$2" comp; comp="$(launcher_of "$app")"
  [ -n "$comp" ] || { fail "$app has no launcher activity"; return 1; }
  sh_dev am force-stop "$app"
  wait_for 6 '[ -z "$(task_id_of "$app")" ]'
  sh_dev am start -W --display "$disp" -f 0x10008000 -n "$comp" >/dev/null
  wait_for 10 '[ "$(display_of "$app")" = "$disp" ] && [ -n "$(pid_of "$app")" ]'
}

# Surfaced windows of package $1 (default the debug one) on the bottom display.
panel_windows() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$BOTTOM " -v p="package=${1:-$PKG}" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d) { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}

# Display ids of our message windows (title CommandPanelToast) that have a surface, one per line.
toast_displays() {
  sh_dev dumpsys window windows | awk '
    function flush() { if (toast && surf && disp != "") print disp }
    /^  Window #/ { flush(); toast = surf = 0; disp = ""; if (index($0, "CommandPanelToast")) toast = 1; next }
    /mDisplayId=/ { for (i = 1; i <= NF; i++) if ($i ~ /^mDisplayId=/) { disp = $i; sub(/^mDisplayId=/, "", disp) } }
    /mHasSurface=true/ { surf = 1 }
    END { flush() }'
}
toast_log_since() { adb logcat -d -v brief -T "$1" -s OverlayToast:I 2>/dev/null | tr -d '\r'; }

# Checks the message after the last press went to display $1 ($2 names the mode), by window and by log line.
TOAST_T=""
toast_on() {
  local disp="$1" what="$2"
  check "$what: the message window is on display $disp" wait_for 8 '[ "$(toast_displays | head -1)" = "$disp" ]'
  check "$what: OverlayToast logged display $disp" wait_for 8 'toast_log_since "$TOAST_T" | grep -q "shown on display $disp\$"'
}

shot() {
  adb exec-out screencap -d "$TOP_PHYSICAL" -p > "$OUT_DIR/$1-top.png" 2>/dev/null
  adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/$1-bottom.png" 2>/dev/null
  if [ -s "$OUT_DIR/$1-top.png" ] && [ -s "$OUT_DIR/$1-bottom.png" ]; then echo "  shots: $OUT_DIR/$1-{top,bottom}.png"
  else echo "  NOTE  a screenshot for $1 came out empty"; fi
}

# Presses the tile and waits for the press to finish: a `press: refused=` line, or `press: toast=` after `guard=ok`.
# Sets PRESS (the press lines and the engine's result line).
PRESS=""
press_tile() {
  local t; t="$(device_now)"; PRESS=""; TOAST_T="$t"
  broadcast DEBUG_SWAP_SCREENS_TILE
  if ! wait_for 30 'swap_log_since "$t" | grep -qE "press: (refused=|toast=)"'; then
    fail "no ScreenSwap press line within 15 s of the broadcast"
    service_running || echo "  NOTE  the debug app's service isn't running; open the debug companion once"
    return 1
  fi
  PRESS="$(swap_log_since "$t" | grep -E "press:|result=")"
  echo "$PRESS" | sed 's/^/      /'
}
pressed() { echo "$PRESS" | grep -q "$1"; }

cleanup() {
  step "Cleanup"
  [ "$(blank_state)" = 0 ] || { select_mode 0; wait_for 10 '[ "$(blank_state)" = 0 ]'; echo "  dual-screen display put back"; }
  if [ -n "${APP_BOTTOM:-}" ] && [ -n "${BOTTOM:-}" ]; then
    [ "$(display_of "$APP_TOP")" = 0 ] || launch_on "$APP_TOP" 0 || true
    [ "$(display_of "$APP_BOTTOM")" = "$BOTTOM" ] || launch_on "$APP_BOTTOM" "$BOTTOM" || true
    $top_was_running || sh_dev am force-stop "$APP_TOP"
    $bottom_was_running || sh_dev am force-stop "$APP_BOTTOM"
  fi
}

bail_skip() { skip "$*"; summary; exit 0; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; summary; exit 1; fi
if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"
owner="$(sh_dev settings get global "$OWNER_KEY")"
[ "$owner" = "$PKG" ] || bail_skip "the debug build doesn't own the panel ($OWNER_KEY=$owner); hand control to it in its General section"

top_line="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
bottom_line="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
[ -n "$top_line" ] && [ -n "$bottom_line" ] || bail_skip "not a Thor with both screens active"
BOTTOM="$(echo "$bottom_line" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
BOTTOM_PHYSICAL="$(echo "$bottom_line" | grep -oE 'local:[0-9]+' | cut -d: -f2)"
TOP_PHYSICAL="$(echo "$top_line" | grep -oE 'local:[0-9]+' | cut -d: -f2)"
mode="$(sh_dev settings get system dual_screen_display_mode)"
[ "$mode" = 0 ] || [ "$mode" = null ] || [ -z "$mode" ] || bail_skip "not in dual-screen mode (dual_screen_display_mode=$mode)"
[ "$(blank_state)" = 0 ] || bail_skip "a screen is blanked (screen_blank=$(blank_state)); switch to Dual-screen display first"
echo "  top: display 0, bottom: display $BOTTOM"

installed "$APP_TOP" || bail_skip "APP_TOP=$APP_TOP isn't installed"
if [ -z "$APP_BOTTOM" ]; then
  for c in $BOTTOM_CANDIDATES; do
    if [ "$c" != "$APP_TOP" ] && installed "$c" && [ -n "$(launcher_of "$c")" ]; then APP_BOTTOM="$c"; break; fi
  done
fi
[ -n "$APP_BOTTOM" ] || bail_skip "no second stock app found; set APP_BOTTOM to an installed app with a launcher icon"
echo "  apps: $APP_TOP (top), $APP_BOTTOM (bottom)"
service_running || echo "  NOTE  the debug app's service isn't running; the broadcast may go nowhere"

step "Screen mode button pref"
button_pref="$(pref nav_swap_screens_button)"
case "$button_pref" in
  "") pass "nav_swap_screens_button is unset, so the button is off (default)" ;;
  false) pass "nav_swap_screens_button=false" ;;
  *) info "nav_swap_screens_button=$button_pref: turned on on this device, so the default can't be read here"; skip "button pref default" ;;
esac

top_was_running=false; bottom_was_running=false
[ -n "$(pid_of "$APP_TOP")" ] && top_was_running=true
[ -n "$(pid_of "$APP_BOTTOM")" ] && bottom_was_running=true
T0="$(device_now)"
trap cleanup EXIT

step "Start the test apps"
check "$APP_TOP started on display 0" launch_on "$APP_TOP" 0
check "$APP_BOTTOM started on display $BOTTOM" launch_on "$APP_BOTTOM" "$BOTTOM"
TOP_TASK="$(task_id_of "$APP_TOP")"; BOT_TASK="$(task_id_of "$APP_BOTTOM")"
[ -n "$TOP_TASK" ] && [ -n "$BOT_TASK" ] || { fail "couldn't read both tasks from am stack list"; exit 1; }
echo "  $APP_TOP: task $TOP_TASK, $APP_BOTTOM: task $BOT_TASK"

placed() {
  local what="$1" top_disp="$2" bot_disp="$3"
  check "$what: $APP_TOP on display $top_disp" test "$(display_of "$APP_TOP")" = "$top_disp"
  check "$what: $APP_BOTTOM on display $bot_disp" test "$(display_of "$APP_BOTTOM")" = "$bot_disp"
  check "$what: $APP_TOP kept task $TOP_TASK" test "$(task_id_of "$APP_TOP")" = "$TOP_TASK"
  check "$what: $APP_BOTTOM kept task $BOT_TASK" test "$(task_id_of "$APP_BOTTOM")" = "$BOT_TASK"
}

step "Press the tile with the panel up"
broadcast SHOW_OVERLAY
if wait_for 16 '[ "$(panel_windows)" -ge 1 ]'; then
  pass "the debug panel is up on display $BOTTOM"
  shot "0-panel-up"
  press_tile || exit 1
  pressed "press: refused=no_root" && bail_skip "no root helper and no root shell on this device"
  check "the guards let it through (press: guard=ok)" pressed "press: guard=ok"
  check "the engine swapped (result=Swapped)" pressed "result=Swapped"
  check "no message after a swap (press: toast=none)" pressed "press: toast=none"
  check "the panel closed" wait_for 10 '[ "$(panel_windows)" -eq 0 ]'
  wait_for 10 '[ "$(display_of "$APP_TOP")" = "$BOTTOM" ]'
  placed "swapped" "$BOTTOM" 0
  sleep 2
  check "the panel stayed closed" test "$(panel_windows)" -eq 0
  shot "1-swapped"
else
  fail "the debug panel didn't show; skipped the panel press"
fi

step "Press again (panel closed): swap back"
if press_tile; then
  check "result=Swapped" pressed "result=Swapped"
  wait_for 10 '[ "$(display_of "$APP_TOP")" = 0 ]'
  placed "back" 0 "$BOTTOM"
  shot "2-back"
fi

if $modes; then
  step "Only top screen (bottom blanked): refused"
  select_mode 1
  if wait_for 10 '[ "$(blank_state)" = 1 ]'; then
    if press_tile; then
      check "press: refused=bottom_blanked" pressed "press: refused=bottom_blanked"
      toast_on 0 "only top screen"
      shot "3-only-top-message"
    fi
    sleep 1
    placed "bottom blanked" 0 "$BOTTOM"
  else
    fail "the bottom screen didn't blank (screen_blank=$(blank_state))"
  fi
  select_mode 0
  check "dual-screen display back" wait_for 10 '[ "$(blank_state)" = 0 ]'

  step "Only bottom screen: refused"
  select_mode 2
  if wait_for 10 '[ "$(blank_state)" = 2 ]'; then
    if press_tile; then
      check "press: refused=single_screen" pressed "press: refused=single_screen"
      toast_on "$BOTTOM" "only bottom screen"
      shot "4-only-bottom-message"
    fi
    sleep 1
    placed "single screen" 0 "$BOTTOM"
  else
    fail "the top screen didn't blank (screen_blank=$(blank_state))"
  fi
  select_mode 0
  check "dual-screen display back" wait_for 10 '[ "$(blank_state)" = 0 ]'
else
  skip "single-screen checks (--no-modes)"
fi

step "Crashes"
crash_log="$(adb logcat -d -v brief -T "$T0" -b crash 2>/dev/null | tr -d '\r')"
fatal_log="$(adb logcat -d -v brief -T "$T0" '*:E' 2>/dev/null | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in" -A3)"
hits="$(printf '%s\n%s\n' "$crash_log" "$fatal_log" | grep -E "$PKG|$APP_TOP|$APP_BOTTOM|system_server")"
if [ -z "$hits" ]; then pass "no crashes or ANRs for the debug app, the test apps or system_server"
else fail "crash lines since the start:"; echo "$hits" | head -20 | sed 's/^/      /'; fi

step "Log"
swap_log_since "$T0" | tee "$OUT_DIR/swap-tile.log" | sed 's/^/      /'

trap - EXIT
cleanup
summary
[ "$fails" -eq 0 ]
