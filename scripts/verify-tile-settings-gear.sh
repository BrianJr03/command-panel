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
#   - no gear shows while focus is on the first control of Tiles, and only the focused row's gear shows on a row with one;
#   - Swap Screens (gamepad): D-pad Right from its row reaches the gear, Left goes back to the row, Right again and A
#     on the gear opens General with focus on the Swap Screens card's first link;
#   - Keyboard Switcher (gamepad): the same, opening Per-app with focus on "Switch keyboards by app";
#   - Replay Buffer (touch): a long press on the row opens Replay Buffer, and the tile isn't turned on or off;
#   - the saved tile list (qs_enabled_tiles) is the same at the end as at the start.
# Each step starts from a known focus: the debug app is force-stopped (the companion remembers its last focus while
# its process lives) and opened fresh on Tiles, and the service is checked to come back. Every wait and device call
# has a time limit, a step that fails moves on, and the whole run stops starting steps after BUDGET_S (170) seconds.
# Only D-pad keys and one long-press swipe are sent, each command after a focus check (the release Command Panel must
# not have focus, and the debug companion must be in front on display 0). A is only sent once a fresh dump shows the
# focused node is a gear, never a tile row (A on a row would turn the tile on or off). Nothing is changed, so there's
# nothing to restore.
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

BUDGET_S="${BUDGET_S:-170}"
# Seconds a single find_row may take.
FIND_S=50

summary() { echo; echo "$passes passed, $fails failed, $skips skipped (${SECONDS}s)"; echo "  output: $OUT_DIR"; }
bail_skip() { skip "$*"; summary; exit 0; }
installed() { sh_dev pm path "$1" | grep -q '^package:'; }
tiles_pref() { pref qs_enabled_tiles; }
jump_log() { sh_dev timeout 5 logcat -d -s PaneJump:D; }
jumped_to() { jump_log | grep -q "jump: $1 $2 "; }
out_of_time() { [ "$SECONDS" -ge "$BUDGET_S" ]; }

# One input command of D-pad keys on display 0, only after the focus checks. Returns 1 (sending nothing) if they fail.
keys() {
  guard_focus
  if ! companion_in_front; then fail "the debug companion isn't in front on the top screen: no key sent"; return 1; fi
  sh_dev timeout 10 input -d 0 keyevent "$@" >/dev/null
  sleep 0.5
}

# A fresh UI dump of display 0 into $OUT_DIR/ui.xml, with a time limit (uiautomator can wait a long time for idle).
dump() {
  rm -f "$OUT_DIR/ui.xml"
  sh_dev timeout 12 uiautomator dump /sdcard/verify-gear-ui.xml >/dev/null
  adb pull /sdcard/verify-gear-ui.xml "$OUT_DIR/ui.xml" >/dev/null 2>&1
  [ -s "$OUT_DIR/ui.xml" ]
}

# Reads the dump against tile label $1 (optional). Sets:
#   KIND    "gear:<label>" (a gear has focus), "row:<label>" (a tile row with its gear showing), "other:<texts>", "none:"
#   GEARS   how many gears are on screen
#   FY, TY  center y of the focused node and of tile row $1 in the picker (-1 when not on screen)
#   FB      the focused node's bounds "l t r b"
read_focus() {
  KIND="none:"; GEARS=0; FY=-1; TY=-1; FB=""
  dump || { KIND="nodump:"; return 1; }
  local out
  out="$(python3 -I - "$OUT_DIR/ui.xml" "${1:-}" <<'PY'
import re, sys, xml.etree.ElementTree as ET
label = sys.argv[2]
gear = re.compile(r"^Open (.+) settings$")
nodes = list(ET.parse(sys.argv[1]).getroot().iter("node"))
def texts(n):
    return [v for d in n.iter("node") for v in (d.get("text"), d.get("content-desc")) if v]
def box(n):
    return [int(x) for x in re.findall(r"\d+", n.get("bounds") or "")] or [0, 0, 0, 0]
gears = sum(1 for n in nodes if gear.match(n.get("content-desc") or ""))
kind, fy, fb, ty = "none:", -1, "", -1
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
    b = box(n); fy = (b[1] + b[3]) // 2; fb = " ".join(map(str, b))
    break
# A tile picker row: clickable, holding the label and a switch (checkable). Tile order rows have no switch.
if label:
    for n in nodes:
        if n.get("clickable") != "true":
            continue
        sub = list(n.iter("node"))
        if any((d.get("text") or "") == label for d in sub) and any(d.get("checkable") == "true" for d in sub):
            b = box(n); ty = (b[1] + b[3]) // 2
            break
print(kind); print(gears); print(fy); print(ty); print(fb)
PY
)"
  KIND="$(echo "$out" | sed -n 1p)"; GEARS="$(echo "$out" | sed -n 2p)"
  FY="$(echo "$out" | sed -n 3p)"; TY="$(echo "$out" | sed -n 4p)"; FB="$(echo "$out" | sed -n 5p)"
}

# Force-stops the debug app and opens the companion fresh on Tiles, with focus moved from the rail into the pane (its
# first control). Checks the service comes back.
open_tiles_fresh() {
  guard_focus
  sh_dev am force-stop "$PKG"
  sleep 1
  sh_dev timeout 20 am start -W -n "$COMPANION" --display 0 --es section tiles >/dev/null
  sleep 2
  companion_in_front || { fail "the debug companion didn't come to the front on the top screen"; return 1; }
  check "the service is back after the force-stop" wait_for 15 service_up
  keys KEYCODE_DPAD_RIGHT || return 1
}

# Moves focus onto the row of tile $1. Starting on a gear, Left goes back to its row. Far from the row, Down in
# fives; once the row is on screen, one step at a time toward it. Up to FIND_S seconds.
find_row() {
  local label="$1" until=$((SECONDS + FIND_S))
  while [ "$SECONDS" -lt "$until" ]; do
    read_focus "$label" || continue
    case "$KIND" in
      "row:$label") return 0 ;;
      gear:*) keys KEYCODE_DPAD_LEFT || return 1; continue ;;
    esac
    if [ "$TY" -lt 0 ]; then
      keys KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN KEYCODE_DPAD_DOWN || return 1
    elif [ "$FY" -ge 0 ] && [ "$TY" -lt "$FY" ]; then
      keys KEYCODE_DPAD_UP || return 1
    else
      keys KEYCODE_DPAD_DOWN || return 1
    fi
  done
  return 1
}

# Gamepad check: row $1's gear opens section $2 (key $3 in the log) on spot $4, with focus on text $5.
gamepad_jump() {
  local label="$1" section="$2" section_key="$3" spot="$4" focus_text="$5" slug="$6"
  step "$label (gamepad)"
  if out_of_time; then skip "out of time (${SECONDS}s)"; return; fi
  open_tiles_fresh || return
  if ! find_row "$label"; then fail "never reached the $label row (last focus: $KIND)"; return; fi
  pass "the $label row has focus and its gear shows"
  check "only that row's gear is on screen ($GEARS)" test "$GEARS" = 1
  top_shot "$slug-row"
  keys KEYCODE_DPAD_RIGHT || return
  read_focus
  check "D-pad Right reaches the gear ($KIND)" test "$KIND" = "gear:$label"
  top_shot "$slug-gear"
  keys KEYCODE_DPAD_LEFT || return
  read_focus
  check "D-pad Left goes back to the row ($KIND)" test "$KIND" = "row:$label"
  keys KEYCODE_DPAD_RIGHT || return
  read_focus
  if [ "$KIND" != "gear:$label" ]; then fail "the gear doesn't have focus ($KIND): A not sent"; return; fi
  sh_dev timeout 5 logcat -c
  keys KEYCODE_BUTTON_A || return
  top_shot "$slug-spotlight"
  check "the jump ran: $section_key $spot" wait_for 4 'jumped_to "$section_key" "$spot"'
  jump_log | grep "jump:" | tail -1 | sed 's/^/      /'
  sleep 1.5
  read_focus
  if echo "$KIND" | grep -qF "$focus_text"; then pass "$section opened with focus on \"$focus_text\""
  else fail "$section opened with focus on \"$focus_text\" (focus: $KIND)"; fi
  top_shot "$slug-landed"
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then
  fail "no device, or more than one (set ANDROID_SERIAL; the Thor shows up twice)"; summary; exit 1
fi
if $install; then
  step "Install"
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null
  SECONDS=0
fi
installed "$PKG" || bail_skip "$PKG isn't installed (run with --install)"
keyguard_up && bail_skip "the lock screen is up; unlock the Thor first"
top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
[ -n "$TOP_PHYSICAL" ] || echo "  WARN  top screen's physical id not found; screenshots may be of the wrong screen"
TILES_START="$(tiles_pref)"
echo "  saved tiles: ${TILES_START:-<default>}"

step "No gear away from tile rows"
if open_tiles_fresh; then
  read_focus
  echo "  focus: $KIND"
  check "focus starts on a control without a gear" test "${KIND%%:*}" = other
  check "no gear is on screen ($GEARS)" test "$GEARS" = 0
  top_shot no-gear
fi

gamepad_jump "Swap Screens" "General" general SWAP_SCREENS_EXCLUDED "Add the Swap Screens tile" swap
gamepad_jump "Keyboard Switcher" "Per-app" per_app PER_APP_KEYBOARD "Switch keyboards by app" kbswitch
check "the saved tiles didn't change" test "$(tiles_pref)" = "$TILES_START"

long_press() {
  step "Replay Buffer (touch long press)"
  if out_of_time; then skip "out of time (${SECONDS}s)"; return; fi
  open_tiles_fresh || return
  if ! find_row "Replay Buffer"; then fail "never reached the Replay Buffer row (last focus: $KIND)"; return; fi
  # The focused row's bounds; the press goes on its label, clear of the gear and the switch.
  local l t r b x y before
  read -r l t r b <<< "$FB"
  if [ -z "${b:-}" ] || [ "$r" -le "$l" ]; then fail "couldn't read the row's bounds ($FB)"; return; fi
  x=$(( l + (r - l) / 4 )); y=$(( (t + b) / 2 ))
  echo "  row bounds [$l,$t][$r,$b], long press at $x,$y"
  before="$(tiles_pref)"
  guard_focus
  if ! companion_in_front; then fail "the debug companion isn't in front: no touch sent"; return; fi
  sh_dev timeout 5 logcat -c
  sh_dev timeout 10 input -d 0 swipe "$x" "$y" "$x" "$y" 800 >/dev/null
  top_shot replay-spotlight
  check "the jump ran: replay REPLAY_BUFFER_SWITCH" wait_for 4 'jumped_to replay REPLAY_BUFFER_SWITCH'
  jump_log | grep "jump:" | tail -1 | sed 's/^/      /'
  sleep 1.5
  # Like the gamepad steps: focus lands on the Replay Buffer card. The section's subtitle sits at the top of the
  # pane, scrolled away by the jump, so it isn't in the dump. "other:" rules out focus still on the Tiles row.
  read_focus
  case "$KIND" in
    other:*"Replay Buffer"*) pass "Replay Buffer opened with focus on \"Replay Buffer\"" ;;
    nodump:) fail "no UI dump after the long press" ;;
    *) fail "Replay Buffer opened with focus on \"Replay Buffer\" (focus: $KIND)" ;;
  esac
  check "the long press didn't turn the tile on or off" test "$(tiles_pref)" = "$before"
  top_shot replay-landed
}
long_press

step "End"
check "the saved tiles are as they were at the start" test "$(tiles_pref)" = "$TILES_START"
summary
[ "$fails" -eq 0 ]
