#!/usr/bin/env bash
# Verifies the app dock and ClusterTune tour steps (#109) and the next release's what's-new tour (#110), on the top
# screen (display 0).
#   scripts/verify-109-110.sh [static|device|all] [--no-build] [--no-install] [--version X.Y.Z]
#
# static  Compiles and runs the unit tests (CompanionTourStepsTest, WhatsNewTourTest).
# device  Debug build only (jr.brian.commandpannel.debug). Starts tours through the debug-only `--es debug_tour` extra
#         (MainActivity.EXTRA_DEBUG_TOUR), so no prefs or settings are changed:
#           - `debug_tour full`: steps through the full tour with A, screenshots every stop, and checks the Nav Bar
#             stops (the rewritten intro, Quick Launch, then App dock with its new text) and the ClusterTune stops;
#           - `debug_tour <version>` (default 0.16.0, the working key): checks the what's-new tour opens on
#             "What's new in <version>", has 9 stops, shows each callout's title, and screenshots every stop.
#         Ends each tour with A on its last stop. Before every key it checks that the debug companion is the resumed
#         activity on display 0 and stops if not. It never presses Back. Screenshots go to OUT_DIR.
set -uo pipefail
cd "$(dirname "$0")/.."

stage="all"; build=true; install=true; TOUR_VERSION="0.16.0"
while [ $# -gt 0 ]; do
  case "$1" in
    static|device|all) stage="$1" ;;
    --no-build) build=false ;;
    --no-install) install=false; build=false ;;   # use the debug build already on the device
    --version) shift; TOUR_VERSION="${1:?--version needs a value}" ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

PKG="jr.brian.commandpannel.debug"
COMPANION="$PKG/jr.brian.commandpannel.MainActivity"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
OUT_DIR="${OUT_DIR:-$(mktemp -d -t verify-109-110)}"

passes=0; fails=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }

# --- static ---------------------------------------------------------------------------------------------------------

static_checks() {
  step "Build and unit tests"
  check ":app:compileDebugKotlin :app:testDebugUnitTest" ./gradlew -q :app:compileDebugKotlin :app:testDebugUnitTest
}

# --- device ---------------------------------------------------------------------------------------------------------

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }

# The debug companion is the resumed activity on the top screen (display 0).
in_front() {
  sh_dev dumpsys activity activities | awk '/^Display #/{d=$2} d == "#0" && /topResumedActivity=/ && !p {print; p=1}' | grep -q "$PKG"
}
# Every key goes through here: it stops the run if anything but the debug companion would get it.
key() {
  if ! in_front; then
    fail "focus guard: the debug companion isn't in front on display 0 before $1; stopping"
    exit 1
  fi
  sh_dev input -d 0 keyevent "$1" >/dev/null
  sleep 0.9
}
# screencap -d takes the physical display id on the Thor; "-d 0" writes an empty file and still exits 0.
top_physical() {
  adb shell dumpsys display | grep -oE "type=INTERNAL[^}]*uniqueId='local:[0-9]+'" | head -1 | sed -E "s/.*local:([0-9]+)'/\1/"
}
shot() { adb exec-out screencap -d "$(top_physical)" -p > "$OUT_DIR/$1.png"; }

dump_ui() { sh_dev uiautomator dump /sdcard/verify-109-110.xml >/dev/null; adb pull /sdcard/verify-109-110.xml "$OUT_DIR/ui.xml" >/dev/null 2>&1; }
# Some node's text or content description contains $1 (uiautomator reads display 0; the guard keeps us on the debug app).
ui_has() { dump_ui; grep -q "\(text\|content-desc\)=\"[^\"]*$1" "$OUT_DIR/ui.xml"; }
ui_lacks() { ! ui_has "$1"; }
wait_ui() { local i; for i in $(seq 1 "$2"); do ui_has "$1" && return 0; sleep 1; done; return 1; }
# "N" from the "1 of N" counter in the last dump.
step_total() { grep -oE 'text="1 of [0-9]+"' "$OUT_DIR/ui.xml" | grep -oE '[0-9]+"$' | tr -d '"'; }

start_tour() {
  # The intent itself is no key press; the guard runs before the first key.
  sh_dev am start -W --display 0 -n "$COMPANION" --es debug_tour "$1" >/dev/null
  wait_ui "1 of " 10
}

# Walks every stop of the running tour with A. For each stop it screenshots `<prefix>-<i>` and records the text seen,
# so callers can check which callouts showed up. Ends on A at the last stop.
walk_tour() {
  local prefix="$1" total="$2" i
  : > "$OUT_DIR/$prefix-texts.txt"
  for i in $(seq 1 "$total"); do
    if ! ui_has "$i of $total"; then fail "$prefix: stop $i doesn't show \"$i of $total\""; return 1; fi
    shot "$prefix-$i"
    { echo "--- stop $i"; grep -oE 'text="[^"]+"' "$OUT_DIR/ui.xml"; } >> "$OUT_DIR/$prefix-texts.txt"
    key KEYCODE_BUTTON_A
    sleep 1.2   # the section switch and scroll for the next stop
  done
  check "$prefix: A on the last stop ends the tour" ui_lacks "of $total"
}
saw() { grep -q -- "$2" "$OUT_DIR/$1-texts.txt"; }
# Text $3 shows on the stop right after the one showing $2.
saw_next() {
  python3 -I - "$OUT_DIR/$1-texts.txt" "$2" "$3" <<'PY'
import sys
stops = open(sys.argv[1]).read().split("--- stop ")[1:]
for a, b in zip(stops, stops[1:]):
    if sys.argv[2] in a and sys.argv[3] in b:
        sys.exit(0)
sys.exit(1)
PY
}

device_checks() {
  step "Device"
  if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; return; fi
  mkdir -p "$OUT_DIR"
  echo "  screenshots: $OUT_DIR"

  step "Debug build"
  if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; return; }; fi
  if $install; then adb install -r "$APP_APK" >/dev/null || { fail "install"; return; }; fi
  sh_dev pm path "$PKG" | grep -q package: || { fail "debug build isn't installed"; return; }

  step "Full tour (#109)"
  sh_dev am start -W --display 0 -n "$COMPANION" >/dev/null
  sleep 2
  if ui_has "Skip tour"; then fail "a tour is already running in the debug companion; finish it and run again"; return; fi
  if ! start_tour full; then fail "the full tour didn't start"; return; fi
  local total; total="$(step_total)"
  [ -n "$total" ] || { fail "couldn't read the full tour's step count"; return; }
  echo "  the full tour has $total stops"
  walk_tour full "$total" || return
  check "Nav Bar intro mentions the app dock" saw full "add an app dock you reach by swiping the bar"
  check "App dock stop shows its callout" saw full "Add up to 5 apps to a second page of the nav bar"
  check "App dock comes right after Quick Launch" saw_next full "Add a Launch button" "Add up to 5 apps"
  check "ClusterTune intro covers the page and per-game settings" saw full "a page to tune limits"
  check "ClusterTune card stop covers Swipe to ClusterTune and Per-app" saw full "Per-app gives a game its own settings"

  step "What's new tour for $TOUR_VERSION (#110)"
  if ! start_tour "$TOUR_VERSION"; then fail "the $TOUR_VERSION what's-new tour didn't start"; return; fi
  check "first stop is What's new in $TOUR_VERSION" ui_has "new in $TOUR_VERSION"
  total="$(step_total)"
  check "the tour has 9 stops" test "$total" = 9
  [ -n "$total" ] || return
  walk_tour whats-new "$total" || return
  check "ClusterTune setup stop" saw whats-new "Use ClusterTune? Turn on its tile here"
  check "ClusterTune page stop" saw whats-new "ClusterTune page"
  check "Safe limits stop" saw whats-new "Safe limits"
  check "Per-app stop" saw whats-new "Per-app ClusterTune"
  check "App dock stop" saw whats-new "Turn on Swipe to app dock and pick up to 5 apps"
  check "System colors stop" saw whats-new "System colors from Ambient LED"
  check "Fixes stop" saw whats-new "A keyboard screen pin now holds"
  check "Done stop" saw whats-new "choose Take the tour"
  echo "  callout text per stop: $OUT_DIR/full-texts.txt, $OUT_DIR/whats-new-texts.txt"
}

case "$stage" in
  static) static_checks ;;
  device) device_checks ;;
  all)    static_checks; device_checks ;;
esac

echo
echo "$passes passed, $fails failed"
[ "$fails" -eq 0 ]
