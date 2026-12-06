#!/usr/bin/env bash
# Verifies per-app refresh rate (#162) on the connected Thor, against the debug build, using its debug-only
# DEBUG_PER_APP_REFRESH broadcast to set a rule and turn the feature on or off.
#   ANDROID_SERIAL=<serial> scripts/verify-per-app-refresh.sh [--install] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --out        Where the log goes (default: a temp folder).
# APP (default com.android.settings) is the app that gets the rule, at 60 Hz.
#
# Needs the debug build installed (it doesn't need to own the panel: per-app features run on standby too) and root
# (the rate is written through the root shell). With more than one adb device (the Thor shows up twice), set
# ANDROID_SERIAL. The rate starts at 120/120 (min/peak): if it isn't, the script sets it first and puts the original
# back at the end. Checks, each through `min_refresh_rate` / `peak_refresh_rate` and the `RefreshRules` log:
#   - opening APP sets min and peak to 60 (`fg: APP`, `switch: 60:60`), and going home puts 120/120 back (`restore:`);
#   - a rate changed by hand (to 60/120) while in APP stays when leaving (`manual:`, no `restore:`);
#   - force-stopping the debug app while APP's rule is in effect, going home and starting it again puts 120/120 back
#     at startup (`restore: 120:120 (startup)`);
#   - turning the feature off while APP's rule is in effect puts 120/120 back (`restore: 120:120 (off)`);
#   - no FATAL / crash-buffer lines since the start for the debug app or system_server.
# On exit, pass or fail (trap): the rule is removed, the feature turned off, the original min and peak put back, and
# APP stopped if it wasn't running. It sends no key events or touches (apps and home are opened with `am start`); the
# focus on the top screen is still checked before each step, and it stops if the release Command Panel has focus.
# What it can't check: the companion card itself (looks, D-pad flow), how the switch looks in a game, and focus moving
# between two apps already open on both screens (needs a hand on the screens).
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

BG_SCRIPT_NAME="verify-per-app-refresh"
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

APP="${APP:-com.android.settings}"
HIGH="120:120"
LOW="60:60"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
rules_log_since() { adb logcat -d -v brief -T "$1" -s RefreshRules:I 2>/dev/null | tr -d '\r'; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }
pid_of() { sh_dev pidof "$1" | awk '{print $1}'; }
rules_debug() { broadcast DEBUG_PER_APP_REFRESH "$@"; }
go_home() { sh_dev am start -W -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 >/dev/null; }
open_app() {
  local comp; comp="$(sh_dev cmd package resolve-activity --brief -c android.intent.category.LAUNCHER "$APP" | tail -1 | grep '/')"
  [ -n "$comp" ] || { fail "$APP has no launcher activity"; return 1; }
  sh_dev am start -W --display 0 -n "$comp" >/dev/null
}
raw() { sh_dev settings get system "$1"; }
# A setting as the app encodes it: a whole number without ".0"; unset is the app's default ($2).
num() { local v; v="$(raw "$1")"; [ -z "$v" ] || [ "$v" = null ] && v="$2"; awk -v x="$v" 'BEGIN { if (x == int(x)) printf "%d", x; else printf "%s", x }'; }
rate() { echo "$(num min_refresh_rate 0):$(num peak_refresh_rate 60)"; }
put_rate() { sh_dev settings put system min_refresh_rate "$1.0"; sh_dev settings put system peak_refresh_rate "$2.0"; }
# Waits for the rate to become $1 (up to $2 s, default 8).
rate_becomes() { local want="$1"; wait_for "${2:-8}" '[ "$(rate)" = "$want" ]'; }
log_has_since() { rules_log_since "$1" | grep -qF "$2"; }

ORIG_MIN=""; ORIG_PEAK=""; saved=false
app_was_running=false
put_back() {
  local key="$1" value="$2"
  if [ -z "$value" ] || [ "$value" = null ]; then sh_dev settings delete system "$key" >/dev/null
  else sh_dev settings put system "$key" "$value"; fi
}
cleanup() {
  step "Cleanup"
  rules_debug --es pkg "$APP" --ez enable false >/dev/null 2>&1
  sleep 2
  if $saved; then
    put_back min_refresh_rate "$ORIG_MIN"
    put_back peak_refresh_rate "$ORIG_PEAK"
    echo "  min/peak put back: ${ORIG_MIN:-unset} / ${ORIG_PEAK:-unset} (now $(raw min_refresh_rate) / $(raw peak_refresh_rate))"
  fi
  $app_was_running || sh_dev am force-stop "$APP"
  echo "  rule for $APP removed, per-app refresh rate off"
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

ORIG_MIN="$(raw min_refresh_rate)"; ORIG_PEAK="$(raw peak_refresh_rate)"; saved=true
echo "  rate now: min ${ORIG_MIN:-unset}, peak ${ORIG_PEAK:-unset} ($(rate))"
[ -n "$(pid_of "$APP")" ] && app_was_running=true
T0="$(device_now)"
trap cleanup EXIT

step "Start at 120 Hz"
go_home; sleep 1
guard_focus
if [ "$(rate)" != "$HIGH" ]; then
  put_rate 120 120
  check "the rate starts at $HIGH (set for the test)" rate_becomes "$HIGH"
else
  pass "the rate is already $HIGH"
fi

step "Set up the rule"
guard_focus
t="$(device_now)"
rules_debug --es pkg "$APP" --es hz 60 --ez enable true
check "the rule is saved and the feature is on" wait_for 5 'log_has_since "$t" "debug: enabled=true" && log_has_since "$t" "$APP=60"'
rules_log_since "$t" | grep "debug:" | tail -1 | sed 's/^/      /'
sleep 1
check "home has no rule: the rate is still $HIGH" test "$(rate)" = "$HIGH"

step "Open $APP: 60 Hz"
guard_focus
t="$(device_now)"
open_app
check "fg: $APP" wait_for 6 'log_has_since "$t" "fg: $APP"'
check "min and peak are now 60 ($LOW)" rate_becomes "$LOW"
check "switch: $LOW logged" log_has_since "$t" "switch: $LOW"
rules_log_since "$t" | grep -q "skip: no root" && fail "the app has no root to write the rate with"

step "Go home: restores"
guard_focus
t="$(device_now)"
go_home
check "the rate is back to $HIGH" rate_becomes "$HIGH"
check "restore: $HIGH logged" log_has_since "$t" "restore: $HIGH"

step "Change the rate by hand in $APP: no restore"
guard_focus
open_app
if rate_becomes "$LOW"; then
  t="$(device_now)"
  # Min, then peak, as the panel's Frame Rate card writes them; 60-120 so it can't be mistaken for a restore.
  put_rate 60 120
  check "manual: logged" wait_for 5 'log_has_since "$t" "manual:"'
  guard_focus
  go_home
  sleep 3
  check "the hand-picked rate stays (60:120)" test "$(rate)" = "60:120"
  if rules_log_since "$t" | grep -q "restore:"; then fail "a restore ran after the manual change"
  else pass "no restore after the manual change"; fi
  put_rate 120 120; rate_becomes "$HIGH"
else
  fail "$APP didn't switch the rate; skipped the manual check"
fi

step "Force-stop the debug app mid-rule, then start it: restores at startup"
guard_focus
open_app
if rate_becomes "$LOW"; then
  sh_dev am force-stop "$PKG"
  go_home
  sleep 2
  check "with the app stopped, the rate stays $LOW" test "$(rate)" = "$LOW"
  t="$(device_now)"
  guard_focus
  check "the debug service started again" start_service
  check "the rate is back to $HIGH" rate_becomes "$HIGH" 15
  check "restore: $HIGH (startup) logged" wait_for 5 'log_has_since "$t" "restore: $HIGH (startup)"'
  go_home; sleep 1
else
  fail "$APP didn't switch the rate; skipped the startup check"
fi

step "Turn the feature off mid-rule: restores"
guard_focus
open_app
if rate_becomes "$LOW"; then
  t="$(device_now)"
  rules_debug --ez enable false
  check "the rate is back to $HIGH" rate_becomes "$HIGH"
  check "restore: $HIGH (off) logged" wait_for 5 'log_has_since "$t" "restore: $HIGH (off)"'
else
  fail "$APP didn't switch the rate; skipped the off check"
fi
go_home

step "Crashes"
crash_log="$(adb logcat -d -v brief -T "$T0" -b crash 2>/dev/null | tr -d '\r')"
fatal_log="$(adb logcat -d -v brief -T "$T0" '*:E' 2>/dev/null | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in" -A3)"
hits="$(printf '%s\n%s\n' "$crash_log" "$fatal_log" | grep -E "$PKG|system_server")"
if [ -z "$hits" ]; then pass "no crashes or ANRs for the debug app or system_server"
else fail "crash lines since the start:"; echo "$hits" | head -20 | sed 's/^/      /'; fi

step "Log"
rules_log_since "$T0" | tee "$OUT_DIR/per-app-refresh.log" | sed 's/^/      /'

trap - EXIT
cleanup
summary
[ "$fails" -eq 0 ]
