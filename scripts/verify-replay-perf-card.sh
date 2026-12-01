#!/usr/bin/env bash
# Verifies the Replay Buffer Performance card (#132) on the debug build, driven with the gamepad's D-pad on the top
# screen.
#   scripts/verify-replay-perf-card.sh [--no-build] [--save]
#
# Reads the debug app's latest ReplayBuffer "replay stats:" logcat line (#131). With --save it first arms Replay
# Buffer with the REPLAY_SET_ENABLED broadcast, saves one clip with REPLAY_SAVE and waits for that line (Replay Buffer
# is turned back off afterwards if it was off). Then it opens the companion on the Replay section, walks D-pad Down to
# the Performance row (the last card), checks it says it's hidden, presses A and checks it's shown, and reads the card
# with uiautomator: with a stats line, the last clip's buffer memory, file size, length, save time and the average
# (with its clip count) must match the line, formatted as the card does; without one, it expects "Record a clip to see
# stats" (or skips if stats were stored by an earlier run). "Buffer memory now" must read a size while armed and
# "Replay Buffer is off" otherwise. Then Down to Reset stats, A opens the confirm dialog, B cancels it, and the stats
# must still be there (nothing is reset). A on the header closes the card. Screenshots go to $OUT_DIR.
#
# Every key goes through key() (helpers), which checks the debug companion is in front on the top screen first.
# Everything goes to the debug package; the release app is never touched. Assumes an English locale.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; save=false
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    --save) save=true ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME=verify-replay-perf-card
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

screen_has() { grep -qF "text=\"$1" "$OUT_DIR/ui.xml"; }
app_pid() { sh_dev pidof "$PKG"; }
stats_line() { adb logcat -d --pid="$(app_pid)" -s ReplayBuffer:* 2>/dev/null | tr -d '\r' | grep "replay stats:" | tail -1; }
set_replay() { broadcast REPLAY_SET_ENABLED --ez enable "$1"; }
replay_on() { [ "$(pref replay_enabled)" = "true" ]; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; echo; echo "$passes passed, $fails failed, $skips skipped"; exit 1; fi
echo "  output: $OUT_DIR"
if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; exit 1; }; fi
check "debug app installed" sh -c "adb install -r '$APP_APK' >/dev/null"
check "service running" start_service
top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
trap 'echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"' EXIT

was_on=false; replay_on && was_on=true
if $save; then
  step "Save a clip"
  $was_on || { set_replay true; sleep 20; }
  before="$(stats_line)"
  broadcast REPLAY_SAVE
  if wait_for 30 '[ -n "$(stats_line)" ] && [ "$(stats_line)" != "$before" ]'; then pass "a new replay stats line"; else fail "no new replay stats line after REPLAY_SAVE"; fi
fi
LINE="$(stats_line)"
echo "  stats line: ${LINE:-none}"
echo "$LINE" > "$OUT_DIR/stats-line.txt"

# The card's strings for the line's numbers, one per line, formatted as ReplayPerfFormat and the strings do.
expected() {
  python3 -I - "$1" <<'PY'
import re, sys
f = dict(re.findall(r"(\w+)=(\S+)", sys.argv[1]))
KIB, MIB = 1024, 1024 * 1024
GIB = 1024 * MIB
def size(b):
    b = max(0, int(b))
    if b >= GIB - MIB // 20: return "%.2f GB" % (b / GIB)
    if b >= MIB - KIB // 2: return "%.1f MB" % (b / MIB)
    return "%d KB" % round(b / KIB)
def dur(us):
    t = (max(0, int(us) // 1000) + 500) // 1000
    h, m, s = t // 3600, (t % 3600) // 60, t % 60
    return "%d:%02d:%02d" % (h, m, s) if h else "%d:%02d" % (m, s)
n = int(f["n"])
print("buffer\t" + size(f["buffer"]))
print("size\t" + size(f["size"]))
print("length\t" + dur(f["lengthUs"]))
print("saved\t%.1f s" % (int(f["saveMs"]) / 1000))
print("avglabel\tAverage buffer memory (last %d clip%s)" % (n, "" if n == 1 else "s"))
print("avg\t" + size(f["avg"]))
PY
}

step "Replay: the Performance row"
sh_dev am start -W -n "$COMPANION" --display 0 --es section replay >/dev/null
sleep 2
if ! companion_in_front; then fail "the debug companion didn't come to the front on the top screen: stopping"; exit 1; fi
dump_ui
if grep -q 'text="What.s new in' "$OUT_DIR/ui.xml"; then
  key KEYCODE_BUTTON_B
  sleep 1
  dump_ui
  grep -q 'text="What.s new in' "$OUT_DIR/ui.xml" && { fail "the What's new dialog is still up: stopping"; exit 1; }
  pass "What's new dismissed"
fi
key KEYCODE_DPAD_RIGHT
found=false
for i in $(seq 1 60); do
  if focus_has "Replay Buffer performance"; then found=true; break; fi
  key KEYCODE_DPAD_DOWN
done
check "D-pad Down reaches the Performance row" $found
$found || exit 1
check "the row says it's hidden" focus_has "Replay Buffer performance, hidden"
top_shot replay-perf-closed

step "A opens it"
key KEYCODE_BUTTON_A
sleep 1.5
check "focus stays on the row, which says it's shown" focus_has "Replay Buffer performance, shown"
# Bring the rest of the card into view: Reset stats is the only control below the header when there are stats.
has_reset=false
key KEYCODE_DPAD_DOWN
sleep 0.8
if focus_has "Reset stats"; then has_reset=true; fi
dump_ui
cp "$OUT_DIR/ui.xml" "$OUT_DIR/ui-open.xml"
top_shot replay-perf-open

if replay_on; then
  if grep -qE 'text="[0-9.]+ (KB|MB|GB)"' "$OUT_DIR/ui.xml" && screen_has "Buffer memory now"; then pass "armed: Buffer memory now shows a size"; else fail "armed: Buffer memory now shows no size"; fi
else
  check "off: Replay Buffer is off" screen_has "Replay Buffer is off"
fi

if [ -n "$LINE" ]; then
  check "Reset stats is the next stop" $has_reset
  check "the Last clip heading" screen_has "Last clip"
  while IFS=$'\t' read -r name want; do
    case "$name" in
      buffer) check "last buffer memory: $want" screen_has "$want" ;;
      size) check "file size: $want" screen_has "$want" ;;
      length) check "length: $want" screen_has "$want" ;;
      saved) check "saved in: $want" screen_has "$want" ;;
      avglabel) check "average label: $want" screen_has "$want" ;;
      avg) check "average: $want" screen_has "$want" ;;
    esac
  done < <(expected "$LINE")
elif screen_has "Record a clip to see stats"; then
  pass "no stats line, and the card shows the empty state"
else
  skip "no stats line in logcat (stats from an earlier run may be stored): run with --save to compare"
fi

if $has_reset; then
  step "Reset stats asks first, and B cancels"
  key KEYCODE_BUTTON_A
  sleep 1
  dump_ui
  check "the confirm dialog" screen_has "Reset stats?"
  check "focus starts on Cancel" focus_has "Cancel"
  top_shot replay-perf-confirm
  key KEYCODE_BUTTON_B
  sleep 1
  dump_ui
  screen_has "Reset stats?" && fail "the dialog is still up after B" || pass "B closed the dialog"
  check "stats kept: Last clip still shows" screen_has "Last clip"
  key KEYCODE_DPAD_UP
  sleep 0.6
fi

step "A closes it"
focus_has "Replay Buffer performance" || key KEYCODE_DPAD_UP
key KEYCODE_BUTTON_A
sleep 1
check "focus stays on the row, which says it's hidden" focus_has "Replay Buffer performance, hidden"
top_shot replay-perf-closed-again

if $save && ! $was_on; then set_replay false; pass "Replay Buffer back off"; fi
