#!/usr/bin/env bash
# Verifies per-app keyboards (#157) on the connected Thor, against the debug build, using its debug-only
# DEBUG_PER_APP_KEYBOARD broadcast to set a rule and turn the feature on or off.
#   ANDROID_SERIAL=<serial> scripts/verify-per-app-keyboard.sh [--install] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --out        Where the log goes (default: a temp folder).
# APP (default com.android.settings) is the app that gets the rule. TARGET_IME (default: the FUTO keyboard if it's
# on, else the first enabled keyboard that isn't the current one) is the keyboard the rule picks.
#
# Needs the debug build installed (it doesn't need to own the panel: per-app keyboards run on standby too) and at
# least two keyboards on. With more than one adb device (the Thor shows up twice), set ANDROID_SERIAL.
# Checks, each through `default_input_method` and the `ImeRules` log:
#   - the debug app holds WRITE_SECURE_SETTINGS;
#   - opening APP switches to TARGET_IME (`fg: APP`, `switch:`), and going home puts the original back (`restore:`);
#   - a keyboard changed by hand while in APP stays when leaving (`manual:`, no `restore:`);
#   - force-stopping the debug app while APP's rule is in effect, going home and starting it again puts the original
#     keyboard back at startup (`restore: ... (startup)`);
#   - turning the feature off while APP's rule is in effect puts the original back (`restore: ... (off)`);
#   - no FATAL / crash-buffer lines since the start for the debug app or system_server.
# On exit, pass or fail (trap): the rule is removed, the feature turned off, the original keyboard put back, and APP
# stopped if it wasn't running. It sends no key events or touches (apps and home are opened with `am start`); the
# focus on the top screen is still checked before each step, and it stops if the release Command Panel has focus.
# What it can't check: the companion card itself (looks, D-pad flow), typing, and focus moving between two apps
# already open on both screens (needs a hand on the screens).
set -uo pipefail
cd "$(dirname "$0")/.."

install=false
while [ $# -gt 0 ]; do
  case "$1" in
    --install) install=true ;;
    --out) shift; OUT_DIR="${1:-}" ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME="verify-per-app-keyboard"
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

APP="${APP:-com.android.settings}"
TARGET_IME="${TARGET_IME:-}"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
rules_log_since() { adb logcat -d -v brief -T "$1" -s ImeRules:I 2>/dev/null | tr -d '\r'; }
current_ime() { sh_dev settings get secure default_input_method; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }
pid_of() { sh_dev pidof "$1" | awk '{print $1}'; }
rules_debug() { broadcast DEBUG_PER_APP_KEYBOARD "$@"; }
go_home() { sh_dev am start -W -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 >/dev/null; }
open_app() {
  local comp; comp="$(sh_dev cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$APP" | tail -1 | grep '/')"
  [ -n "$comp" ] || { fail "$APP has no launcher activity"; return 1; }
  sh_dev am start -W --display 0 -n "$comp" >/dev/null
}
# Waits for the keyboard to become $1 (up to $2 s, default 6).
ime_becomes() { local want="$1"; wait_for "${2:-6}" '[ "$(current_ime)" = "$want" ]'; }
log_has_since() { rules_log_since "$1" | grep -qF "$2"; }

ORIGINAL=""
app_was_running=false
cleanup() {
  step "Cleanup"
  rules_debug --es pkg "$APP" --ez enable false >/dev/null 2>&1
  sleep 1
  if [ -n "$ORIGINAL" ] && [ "$(current_ime)" != "$ORIGINAL" ]; then
    sh_dev settings put secure default_input_method "$ORIGINAL"
    sleep 1
  fi
  if [ -n "$ORIGINAL" ]; then
    if [ "$(current_ime)" = "$ORIGINAL" ]; then echo "  keyboard put back: $ORIGINAL"
    else echo "  WARN  couldn't put the keyboard back to $ORIGINAL (now $(current_ime)); run: adb shell ime set $ORIGINAL"; fi
  fi
  $app_was_running || sh_dev am force-stop "$APP"
  echo "  rule for $APP removed, per-app keyboards off"
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then
  fail "no device, or more than one (set ANDROID_SERIAL; the Thor shows up twice)"; summary; exit 1
fi
if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"
installed "$APP" || bail_skip "APP=$APP isn't installed"
service_up || start_service || bail_skip "the debug app's service didn't start"
keyguard_up && bail_skip "the lock screen is up; unlock the Thor first"

ORIGINAL="$(current_ime)"
[ -n "$ORIGINAL" ] && [ "$ORIGINAL" != null ] || { ORIGINAL=""; bail_skip "no default_input_method set"; }
IMES=()
while IFS= read -r line; do [ -n "$line" ] && IMES+=("$line"); done < <(sh_dev ime list -s)
echo "  keyboard now: $ORIGINAL"
echo "  enabled keyboards (${#IMES[@]}):"; printf '      %s\n' "${IMES[@]}"
[ "${#IMES[@]}" -ge 2 ] || bail_skip "only one keyboard is on; turn on a second one"
if [ -z "$TARGET_IME" ]; then
  TARGET_IME="$(printf '%s\n' "${IMES[@]}" | grep -i futo | grep -vxF "$ORIGINAL" | head -1)"
  [ -n "$TARGET_IME" ] || TARGET_IME="$(printf '%s\n' "${IMES[@]}" | grep -vxF "$ORIGINAL" | head -1)"
fi
[ "$TARGET_IME" != "$ORIGINAL" ] || bail_skip "TARGET_IME is the keyboard already in use"
echo "  rule: $APP -> $TARGET_IME"
[ -n "$(pid_of "$APP")" ] && app_was_running=true
T0="$(device_now)"
trap cleanup EXIT

step "Permission"
if sh_dev dumpsys package "$PKG" | grep -q "android.permission.WRITE_SECURE_SETTINGS: granted=true"; then
  pass "the debug app holds WRITE_SECURE_SETTINGS"
else
  bail_skip "the debug app doesn't hold WRITE_SECURE_SETTINGS (open the debug companion so it grants itself)"
fi

step "Set up the rule"
go_home; sleep 1
guard_focus
t="$(device_now)"
rules_debug --es pkg "$APP" --es ime "$TARGET_IME" --ez enable true
check "the rule is saved and the feature is on" wait_for 5 'log_has_since "$t" "debug: enabled=true" && log_has_since "$t" "$APP=$TARGET_IME"'
rules_log_since "$t" | grep "debug:" | tail -1 | sed 's/^/      /'
sleep 1
check "home has no rule: the keyboard is still $ORIGINAL" test "$(current_ime)" = "$ORIGINAL"

step "Open $APP: switches"
guard_focus
t="$(device_now)"
open_app
check "fg: $APP" wait_for 6 'log_has_since "$t" "fg: $APP"'
check "the keyboard is now $TARGET_IME" ime_becomes "$TARGET_IME"
check "switch: $TARGET_IME logged" log_has_since "$t" "switch: $TARGET_IME"

step "Go home: restores"
guard_focus
t="$(device_now)"
go_home
check "the keyboard is back to $ORIGINAL" ime_becomes "$ORIGINAL"
check "restore: $ORIGINAL logged" log_has_since "$t" "restore: $ORIGINAL"

step "Change the keyboard by hand in $APP: no restore"
guard_focus
open_app
if ime_becomes "$TARGET_IME"; then
  # A third keyboard shows the difference best; with two, the hand-picked one is the original itself.
  MANUAL="$(printf '%s\n' "${IMES[@]}" | grep -vxF "$ORIGINAL" | grep -vxF "$TARGET_IME" | head -1)"
  [ -n "$MANUAL" ] || MANUAL="$ORIGINAL"
  t="$(device_now)"
  sh_dev settings put secure default_input_method "$MANUAL"
  check "manual: $MANUAL logged" wait_for 5 'log_has_since "$t" "manual: $MANUAL"'
  guard_focus
  go_home
  sleep 3
  check "the hand-picked keyboard stays ($MANUAL)" test "$(current_ime)" = "$MANUAL"
  if rules_log_since "$t" | grep -q "restore:"; then fail "a restore ran after the manual change"
  else pass "no restore after the manual change"; fi
  sh_dev settings put secure default_input_method "$ORIGINAL"; sleep 1
else
  fail "$APP didn't switch the keyboard; skipped the manual check"
fi

step "Force-stop the debug app mid-rule, then start it: restores at startup"
guard_focus
open_app
if ime_becomes "$TARGET_IME"; then
  sh_dev am force-stop "$PKG"
  go_home
  sleep 2
  check "with the app stopped, the keyboard stays $TARGET_IME" test "$(current_ime)" = "$TARGET_IME"
  t="$(device_now)"
  guard_focus
  check "the debug service started again" start_service
  check "the keyboard is back to $ORIGINAL" ime_becomes "$ORIGINAL" 15
  check "restore: $ORIGINAL (startup) logged" wait_for 5 'log_has_since "$t" "restore: $ORIGINAL (startup)"'
  go_home; sleep 1
else
  fail "$APP didn't switch the keyboard; skipped the startup check"
fi

step "Turn the feature off mid-rule: restores"
guard_focus
open_app
if ime_becomes "$TARGET_IME"; then
  t="$(device_now)"
  rules_debug --ez enable false
  check "the keyboard is back to $ORIGINAL" ime_becomes "$ORIGINAL"
  check "restore: $ORIGINAL (off) logged" wait_for 5 'log_has_since "$t" "restore: $ORIGINAL (off)"'
else
  fail "$APP didn't switch the keyboard; skipped the off check"
fi
go_home

step "Crashes"
crash_log="$(adb logcat -d -v brief -T "$T0" -b crash 2>/dev/null | tr -d '\r')"
fatal_log="$(adb logcat -d -v brief -T "$T0" '*:E' 2>/dev/null | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in" -A3)"
hits="$(printf '%s\n%s\n' "$crash_log" "$fatal_log" | grep -E "$PKG|system_server")"
if [ -z "$hits" ]; then pass "no crashes or ANRs for the debug app or system_server"
else fail "crash lines since the start:"; echo "$hits" | head -20 | sed 's/^/      /'; fi

step "Log"
rules_log_since "$T0" | tee "$OUT_DIR/per-app-keyboard.log" | sed 's/^/      /'

trap - EXIT
cleanup
summary
[ "$fails" -eq 0 ]
