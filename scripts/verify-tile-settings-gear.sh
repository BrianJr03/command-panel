#!/usr/bin/env bash
# Verifies the Tiles rows' settings gear (#158) in the debug companion on the connected Thor's top screen.
#   ANDROID_SERIAL=<serial> scripts/verify-tile-settings-gear.sh [--install] [--out <dir>]
#
# --install    Builds and installs the debug app first.
# --out        Where the screenshots, UI dumps and log go (default: a temp folder).
#
# Needs the debug build (jr.brian.commandpannel.debug) installed and the top screen unlocked. With more than one adb
# device (the Thor shows up twice), set ANDROID_SERIAL.
# Checks, through uiautomator dumps of display 0, the debug-only `PaneJump` log line and the saved tile list:
#   - no gear shows while focus is on a row without one, and only the focused row's gear shows on a row with one;
#   - Swap Screens (gamepad): D-pad Right from its row reaches the gear, Left goes back to the row, Right again and A
#     on the gear opens General with focus on the Swap Screens card's first link;
#   - Keyboard Switcher (gamepad): the same, opening Keyboard with focus on "Switch keyboards by app";
#   - Replay Buffer (touch): a long press on the row opens Replay Buffer, and the tile isn't turned on or off;
#   - the saved tile list (qs_enabled_tiles) is the same at the end as at the start.
# Gamepad keys go to display 0 only while the debug companion is in front there (key() checks before each one), and A
# is only sent once the focused node is a gear, never a tile row (A on a row would turn the tile on or off). Nothing
# is changed, so there's nothing to restore.
# What it can't check: how the gear and its fade look (see the screenshots), and the haptic on the long press.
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

BG_SCRIPT_NAME="verify-tile-settings-gear"
# shellcheck source=lib/background-helpers.sh
. scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }
tiles_pref() { pref qs_enabled_tiles; }
jump_log() { adb logcat -d -s PaneJump:D 2>/dev/null | tr -d '\r'; }
jumped_to() { jump_log | grep -q "jump: $1 $2 "; }

open_tiles() {
  guard_focus
  sh_dev am start -W -n "$COMPANION" --display 0 --es section tiles >/dev/null
  sleep 2
  companion_in_front
}

# What the focused node on display 0 is, from a fresh dump: "gear:<label>" for a gear, "row:<label>" for a tile row
# with a gear showing, else "other:<texts>". Also prints, on a second line, how many gears are on screen.
focus_kind() {
  dump_ui
  python3 -I - "$OUT_DIR/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
gear = re.compile(r"^Open (.+) settings$")
nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
def texts(n):
    return [v for d in n.iter("node") for v in (d.get("text"), d.get("content-desc")) if v]
gears = sum(1 for n in nodes if gear.match(n.get("content-desc") or ""))
kind = "none:"
for n in nodes:
    if n.get("focused") != "true":
        continue
    t = texts(n)
    labels = [m.group(1) for m in (gear.match(v) for v in t) if m]
    if labels and not any(v == labels[0] for v in t):
        kind = "gear:" + labels[0]
    elif labels:
        kind = "row:" + labels[0]
    else:
        kind = "other:" + " | ".join(t)
    break
print(kind)
print(gears)
PY
}
# Sets KIND and GEARS from focus_kind.
read_focus() { local out; out="$(focus_kind)"; KIND="$(echo "$out" | sed -n 1p)"; GEARS="$(echo "$out" | sed -n 2p)"; }

# Moves focus down the Tiles section until the row for $1 has it (up to 70 steps). Only D-pad keys.
find_row() {
  local i
  for i in $(seq 1 70); do
    read_focus
    [ "$KIND" = "row:$1" ] && return 0
    key KEYCODE_DPAD_DOWN
  done
  return 1
}

# Gamepad check: row $1's gear opens section $2 ($3 is its key in the log) on spot $4, with focus on text $5.
gamepad_jump() {
  local label="$1" section="$2" section_key="$3" spot="$4" focus_text="$5" slug="$6"
  step "$label (gamepad)"
  if ! open_tiles; then fail "the debug companion didn't come to the front on the top screen"; return; fi
  key KEYCODE_DPAD_RIGHT
  if ! find_row "$label"; then fail "never reached the $label row"; return; fi
  pass "the $label row has focus and its gear shows"
  check "only that row's gear is on screen ($GEARS)" test "$GEARS" = 1
  top_shot "$slug-row"
  key KEYCODE_DPAD_RIGHT
  read_focus
  check "D-pad Right reaches the gear ($KIND)" test "$KIND" = "gear:$label"
  top_shot "$slug-gear"
  key KEYCODE_DPAD_LEFT
  read_focus
  check "D-pad Left goes back to the row ($KIND)" test "$KIND" = "row:$label"
  key KEYCODE_DPAD_RIGHT
  read_focus
  if [ "$KIND" != "gear:$label" ]; then fail "the gear doesn't have focus ($KIND): A not sent"; return; fi
  adb logcat -c 2>/dev/null
  key KEYCODE_BUTTON_A
  # Section switch, 520 ms scroll and the spotlight's glide; it holds 1.5 s.
  sleep 0.4
  top_shot "$slug-spotlight"
  check "the jump ran: $section_key $spot" wait_for 4 'jumped_to "$section_key" "$spot"'
  jump_log | grep "jump:" | tail -1 | sed 's/^/      /'
  sleep 1.5
  check "$section opened with focus on \"$focus_text\"" focus_has "$focus_text"
  top_shot "$slug-landed"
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
keyguard_up && bail_skip "the lock screen is up; unlock the Thor first"
top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
[ -n "$TOP_PHYSICAL" ] || echo "  WARN  top screen's physical id not found; screenshots may be of the wrong screen"
TILES_START="$(tiles_pref)"
echo "  saved tiles: ${TILES_START:-<default>}"

step "No gear away from tile rows"
if ! open_tiles; then bail_skip "the debug companion didn't come to the front on the top screen"; fi
key KEYCODE_DPAD_RIGHT
read_focus
echo "  focus: $KIND"
check "focus starts on a control without a gear" test "${KIND%%:*}" = other
check "no gear is on screen ($GEARS)" test "$GEARS" = 0
top_shot no-gear

gamepad_jump "Swap Screens" "General" general SWAP_SCREENS_EXCLUDED "Add the Swap Screens tile" swap
check "the saved tiles didn't change" test "$(tiles_pref)" = "$TILES_START"
gamepad_jump "Keyboard Switcher" "Keyboard" keyboard PER_APP_KEYBOARD "Switch keyboards by app" kbswitch
check "the saved tiles didn't change" test "$(tiles_pref)" = "$TILES_START"

step "Replay Buffer (touch long press)"
if ! open_tiles; then
  fail "the debug companion didn't come to the front on the top screen"
else
  key KEYCODE_DPAD_RIGHT
  if ! find_row "Replay Buffer"; then
    fail "never reached the Replay Buffer row"
  else
    # The focused row's bounds; the press goes on its label, clear of the gear and the switch.
    bounds="$(python3 -I - "$OUT_DIR/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as ET
for n in ET.parse(sys.argv[1]).getroot().iter("node"):
    if n.get("focused") == "true":
        print(" ".join(re.findall(r"\d+", n.get("bounds") or "")))
        break
PY
)"
    read -r l t r b <<< "$bounds"
    if [ -z "${b:-}" ]; then
      fail "couldn't read the row's bounds"
    else
      x=$(( l + (r - l) / 4 )); y=$(( (t + b) / 2 ))
      echo "  row bounds [$l,$t][$r,$b], long press at $x,$y"
      before="$(tiles_pref)"
      guard_focus
      if ! companion_in_front; then
        fail "the debug companion isn't in front: no touch sent"
      else
        adb logcat -c 2>/dev/null
        sh_dev input -d 0 swipe "$x" "$y" "$x" "$y" 800 >/dev/null
        sleep 0.4
        top_shot replay-spotlight
        check "the jump ran: replay REPLAY_BUFFER_SWITCH" wait_for 4 'jumped_to replay REPLAY_BUFFER_SWITCH'
        jump_log | grep "jump:" | tail -1 | sed 's/^/      /'
        sleep 1.5
        dump_ui
        # The section's subtitle; the Tiles section never shows it.
        check "Replay Buffer opened" grep -q "Save clips of what just happened" "$OUT_DIR/ui.xml"
        check "the long press didn't turn the tile on or off" test "$(tiles_pref)" = "$before"
        top_shot replay-landed
      fi
    fi
  fi
fi

step "End"
check "the saved tiles are as they were at the start" test "$(tiles_pref)" = "$TILES_START"
summary
[ "$fails" -eq 0 ]
