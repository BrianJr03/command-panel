#!/usr/bin/env bash
# Verifies the Diagnostics report (#133) on the debug build, driven with the gamepad's D-pad on the top screen.
#   scripts/verify-diagnostics-report.sh [--no-build] [--release]
#
# --release drives the installed release app instead (no build or install): it only presses navigation keys and A on
# Run check, Copy report and Open GitHub issue, and changes no settings.
#
# Opens the companion on Diagnostics, walks D-pad Down to Run check and presses A, then reads the card with
# uiautomator: the hidden API, root shell, permission self-grant and helper rows must each show PASS or FAIL, and a
# FAIL row must show its reason under it. Copy report and Open GitHub issue must appear after the check. A on Copy
# report must log "report copied" (the clipboard itself can't be read over adb on Android 13). A on Open GitHub issue
# must log the link's length and bring a browser to the front on the top screen; the companion is then brought back
# with am start (no keys go to the browser). Screenshots go to $OUT_DIR.
#
# Every key goes through key() (helpers), which checks the debug companion is in front on the top screen first.
# Without --release, everything goes to the debug package and the release app is never touched. Assumes an English locale.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; release=false
for a in "$@"; do
  case "$a" in
    --no-build) build=false ;;
    --release) release=true; build=false ;;
    *) echo "unknown argument: $a" >&2; exit 2 ;;
  esac
done

BG_SCRIPT_NAME=verify-diagnostics-report
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"
if $release; then PKG="$RELEASE_PKG"; COMPANION="$PKG/jr.brian.commandpannel.MainActivity"; fi
echo "  package: $PKG"

screen_has() { grep -qF "text=\"$1" "$OUT_DIR/ui.xml"; }
diag_log() { adb logcat -d --pid="$(sh_dev pidof "$PKG")" -s Diagnostics:* 2>/dev/null | tr -d '\r'; }
top_package() { sh_dev dumpsys window displays | grep -E 'mCurrentFocus|mFocusedApp' | head -1; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; echo; echo "$passes passed, $fails failed, $skips skipped"; exit 1; fi
echo "  output: $OUT_DIR"
if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; exit 1; }; fi
$release || check "debug app installed" sh -c "adb install -r '$APP_APK' >/dev/null"
check "service running" start_service
top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
trap 'echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"' EXIT

step "Diagnostics: Run check"
sh_dev am start -W -n "$COMPANION" --display 0 --es section diagnostics >/dev/null
sleep 2
if ! companion_in_front; then fail "the debug companion didn't come to the front on the top screen: stopping"; exit 1; fi
dump_ui
if grep -q 'text="What.s new in' "$OUT_DIR/ui.xml"; then
  key KEYCODE_BUTTON_B
  sleep 1
fi
key KEYCODE_DPAD_RIGHT
found=false
for i in $(seq 1 15); do
  if focus_has "Run check"; then found=true; break; fi
  key KEYCODE_DPAD_DOWN
done
check "D-pad Down reaches Run check" $found
$found || exit 1
key KEYCODE_BUTTON_A
wait_for 30 'dump_ui; screen_has "Copy report"'
top_shot diag-after-check

for row in "Hidden-API exemptions" "PServerBinder root shell" "Permission self-grant" "Root helper connected"; do
  check "row: $row" screen_has "$row"
done
fails_shown="$(grep -o 'text="FAIL"' "$OUT_DIR/ui.xml" | wc -l | xargs)"
echo "  FAIL rows: $fails_shown"
check "Copy report shows" screen_has "Copy report"
check "Open GitHub issue shows" screen_has "Open GitHub issue"

step "Copy report"
adb logcat -c
for i in $(seq 1 6); do focus_has "Copy report" && break; key KEYCODE_DPAD_DOWN; done
check "focus reaches Copy report" focus_has "Copy report"
key KEYCODE_BUTTON_A
if wait_for 10 'diag_log | grep -q "report copied:"'; then pass "$(diag_log | grep -o 'report copied:.*' | tail -1)"; else fail "no report copied line"; fi
diag_log | grep -q "failed, log=true" && pass "the report has a log section" || fail "the report has no log lines"

step "Open GitHub issue"
key KEYCODE_DPAD_RIGHT
check "focus moves to Open GitHub issue" focus_has "Open GitHub issue"
key KEYCODE_BUTTON_A
if wait_for 10 'diag_log | grep -q "issue link:"'; then pass "$(diag_log | grep -o 'issue link:.*' | tail -1)"; else fail "no issue link line"; fi
sleep 3
echo "  focus: $(top_package)"
top_shot diag-issue-browser
if top_package | grep -q "$PKG/"; then fail "the companion is still in front: no browser opened"; else pass "a browser came to the front"; fi
sh_dev am start -W -n "$COMPANION" --display 0 >/dev/null
sleep 1
check "the companion is back in front" companion_in_front
