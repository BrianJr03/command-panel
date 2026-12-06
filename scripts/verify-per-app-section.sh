#!/usr/bin/env bash
# Verifies the companion's Per-app section (#160) on the connected Thor's top screen, against the debug build.
#   ANDROID_SERIAL=<serial> scripts/verify-per-app-section.sh [--install] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --out        Where the screenshots and UI dumps go (default: a temp folder).
#
# Needs the debug build (jr.brian.commandpannel.debug) installed and the top screen unlocked. With more than one adb
# device (the Thor shows up twice), set ANDROID_SERIAL.
# Checks, through uiautomator dumps of display 0:
#   - `--es section per_app` opens the Per-app section, with the Per-app keyboard card in it;
#   - the Keyboard section still has ThorKBM but no longer has the Per-app keyboard card;
#   - the rail lists Per-app.
# It opens sections with `am start` only and sends no keys or touches, so nothing changes; the focus on the top screen
# is still checked before each start, and it stops if the release Command Panel has focus.
# What it can't check: how the section and its rail icon look (see the screenshots).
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

BG_SCRIPT_NAME="verify-per-app-section"
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }

# Opens section $1 and dumps the UI to $OUT_DIR/$1.xml.
open_section() {
  guard_focus
  sh_dev am start -W -n "$COMPANION" --display 0 --es section "$1" >/dev/null
  sleep 2
  companion_in_front || return 1
  dump_ui
  cp "$OUT_DIR/ui.xml" "$OUT_DIR/$1.xml"
}
shows() { grep -qF "$2" "$OUT_DIR/$1.xml"; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then
  fail "no device, or more than one (set ANDROID_SERIAL; the Thor shows up twice)"; summary; exit 1
fi
if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"
keyguard_up && bail_skip "the lock screen is up; unlock the Thor first"
top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
[ -n "$TOP_PHYSICAL" ] || echo "  WARN  top screen's physical id not found; screenshots may be of the wrong screen"

step "Per-app section"
if ! open_section per_app; then
  fail "the debug companion didn't come to the front on the top screen"
else
  check "its header and subtitle show" shows per_app "Rules that follow the app you"
  check "the Per-app keyboard card is there" shows per_app "Keyboard by app"
  check "with its switch" shows per_app "Switch keyboards by app"
  check "the rail lists Per-app" shows per_app "Per-app"
  top_shot per-app
fi

step "Keyboard section"
if ! open_section keyboard; then
  fail "the debug companion didn't come to the front on the top screen"
else
  check "ThorKBM is still there" shows keyboard "ThorKBM"
  if shows keyboard "Keyboard by app" || shows keyboard "Switch keyboards by app"; then
    fail "the Per-app keyboard card is still in Keyboard"
  else
    pass "the Per-app keyboard card is gone from Keyboard"
  fi
  top_shot keyboard
fi

summary
[ "$fails" -eq 0 ]
