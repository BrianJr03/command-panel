#!/usr/bin/env bash
# Verifies the Keyboard Switcher tile (#156) on the connected Thor, against the debug build, using its debug-only
# DEBUG_KEYBOARD_SWITCHER_TILE broadcast, which presses the tile the way the panel does (repository.onTileClick).
#   scripts/verify-keyboard-switcher.sh [--install] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --out        Where screenshots and the log go (default: a temp folder).
#
# Needs the debug build installed with its service running (open the debug companion once). The panel screenshot
# also needs the debug build to own the panel and the tile turned on in its Tiles settings; without those it's skipped.
# Checks:
#   - the debug app holds WRITE_SECURE_SETTINGS (else a press must log `press: refused=no_permission`);
#   - with fewer than two keyboards on (`ime list -s`), a press logs `press: refused=one_keyboard` and changes nothing;
#   - otherwise a press logs `press: switched=<id>` and `default_input_method` becomes the keyboard after the current
#     one in `ime list -s` (wrapping around; the first one when the current isn't in the list);
#   - pressing once per enabled keyboard more comes back around to where the cycle started;
#   - no FATAL / crash-buffer lines since the start for the debug app or system_server.
# The original keyboard is put back on exit, pass or fail (trap). It sends no key events and no touches; the focus on
# the top screen is still checked before every press, and it stops if the release Command Panel has focus there.
# What it can't check: the tile's look (grayed out or not), the label fitting on the tile, and typing in the new
# keyboard. A screenshot of the panel is saved for that when the tile is on.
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

BG_SCRIPT_NAME="verify-keyboard-switcher"
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
ime_log_since() { adb logcat -d -v brief -T "$1" -s ImeSwitcher:I 2>/dev/null | tr -d '\r'; }
current_ime() { sh_dev settings get secure default_input_method; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }

# The keyboard after $1 in the enabled list (IMES), wrapping; the first one when $1 isn't there.
expected_after() {
  local cur="$1" i n=${#IMES[@]}
  for i in "${!IMES[@]}"; do
    if [ "${IMES[$i]}" = "$cur" ]; then echo "${IMES[$(( (i + 1) % n ))]}"; return; fi
  done
  echo "${IMES[0]}"
}

# Presses the tile and waits for its outcome line. Sets PRESS (the press and set lines).
PRESS=""
press_tile() {
  local t; t="$(device_now)"; PRESS=""
  guard_focus
  broadcast DEBUG_KEYBOARD_SWITCHER_TILE
  if ! wait_for 10 'ime_log_since "$t" | grep -qE "press: (refused=|switched=)"'; then
    fail "no ImeSwitcher press line within 10 s of the broadcast"
    service_up || echo "  NOTE  the debug app's service isn't running; open the debug companion once"
    return 1
  fi
  PRESS="$(ime_log_since "$t" | grep -E "press:|set:")"
  echo "$PRESS" | sed 's/^/      /'
}
pressed() { echo "$PRESS" | grep -q "$1"; }

ORIGINAL=""
restore() {
  step "Restore"
  [ -n "$ORIGINAL" ] || return 0
  if [ "$(current_ime)" != "$ORIGINAL" ]; then
    sh_dev settings put secure default_input_method "$ORIGINAL"
    sleep 1
  fi
  if [ "$(current_ime)" = "$ORIGINAL" ]; then echo "  keyboard put back: $ORIGINAL"
  else echo "  WARN  couldn't put the keyboard back to $ORIGINAL (now $(current_ime)); run: adb shell ime set $ORIGINAL"; fi
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; summary; exit 1; fi
if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"
service_up || bail_skip "the debug app's service isn't running; open the debug companion once"

ORIGINAL="$(current_ime)"
[ -n "$ORIGINAL" ] && [ "$ORIGINAL" != null ] || { ORIGINAL=""; bail_skip "no default_input_method set"; }
echo "  keyboard now: $ORIGINAL"
IMES=()
while IFS= read -r line; do [ -n "$line" ] && IMES+=("$line"); done < <(sh_dev ime list -s)
echo "  enabled keyboards (${#IMES[@]}):"; printf '      %s\n' "${IMES[@]}"
T0="$(device_now)"
trap restore EXIT

step "Permission"
granted=false
sh_dev dumpsys package "$PKG" | grep -q "android.permission.WRITE_SECURE_SETTINGS: granted=true" && granted=true
if ! $granted; then
  info_line="the debug app doesn't hold WRITE_SECURE_SETTINGS"
  if press_tile; then
    check "$info_line: press: refused=no_permission" pressed "press: refused=no_permission"
    check "the keyboard didn't change" test "$(current_ime)" = "$ORIGINAL"
  fi
  bail_skip "$info_line; the switch itself can't be checked (open the debug companion so it grants itself)"
fi
pass "the debug app holds WRITE_SECURE_SETTINGS"

if [ "${#IMES[@]}" -lt 2 ]; then
  step "One keyboard"
  if press_tile; then
    check "press: refused=one_keyboard" pressed "press: refused=one_keyboard"
    check "the keyboard didn't change" test "$(current_ime)" = "$ORIGINAL"
  fi
  bail_skip "only one keyboard is on; turn on a second one in Android's keyboard settings to check the switch"
fi

step "Press once"
want="$(expected_after "$ORIGINAL")"
if press_tile; then
  check "press: switched=$want" pressed "press: switched=$want"
  check "default_input_method is now $want" wait_for 5 '[ "$(current_ime)" = "$want" ]'
fi

step "Press around the whole cycle"
# The cycle starts at the original keyboard, or at the first one when the original isn't in the list (the first press
# went there); one press per keyboard from there comes back to it.
if printf '%s\n' "${IMES[@]}" | grep -qxF "$ORIGINAL"; then home="$ORIGINAL"; more=$(( ${#IMES[@]} - 1 ))
else home="${IMES[0]}"; more=${#IMES[@]}; fi
for _ in $(seq 1 "$more"); do
  want="$(expected_after "$(current_ime)")"
  press_tile || break
  check "switched to $want" wait_for 5 '[ "$(current_ime)" = "$want" ]'
done
check "a full cycle comes back to $home" test "$(current_ime)" = "$home"

step "Panel (optional)"
enabled_tiles="$(pref qs_enabled_tiles)"
owner="$(sh_dev settings get global command_panel_stock_owner)"
bottom_line="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
if [ "$owner" = "$PKG" ] && echo ",$enabled_tiles," | grep -q ",keyboard_switcher," && [ -n "$bottom_line" ]; then
  BOTTOM_ID="$(echo "$bottom_line" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
  BOTTOM_PHYSICAL="$(echo "$bottom_line" | grep -oE 'local:[0-9]+' | cut -d: -f2)"
  if show_panel; then
    shot "panel-tile"
    hide_panel
  else
    fail "the debug panel didn't show"
  fi
else
  skip "panel screenshot (needs the debug build owning the panel, the tile on, and the bottom screen)"
fi

step "Crashes"
crash_log="$(adb logcat -d -v brief -T "$T0" -b crash 2>/dev/null | tr -d '\r')"
fatal_log="$(adb logcat -d -v brief -T "$T0" '*:E' 2>/dev/null | tr -d '\r' | grep -E "FATAL EXCEPTION|ANR in" -A3)"
hits="$(printf '%s\n%s\n' "$crash_log" "$fatal_log" | grep -E "$PKG|system_server")"
if [ -z "$hits" ]; then pass "no crashes or ANRs for the debug app or system_server"
else fail "crash lines since the start:"; echo "$hits" | head -20 | sed 's/^/      /'; fi

step "Log"
ime_log_since "$T0" | tee "$OUT_DIR/keyboard-switcher.log" | sed 's/^/      /'

trap - EXIT
restore
summary
[ "$fails" -eq 0 ]
