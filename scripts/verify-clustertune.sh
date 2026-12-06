#!/usr/bin/env bash
# Verifies the ClusterTune feature (#94 to #97, checks from #100).
#   scripts/verify-clustertune.sh [static|device|all] [--install] [--no-build]
#
# static  No device. The manifest's <queries> lists ClusterTune's API provider; no ClusterTune UI string has an em
#         dash; SHOW_CLUSTERTUNE and DEBUG_CLUSTERTUNE_CYCLE are registered only inside AssistantService's debug block
#         and not in the manifest; then the build and unit tests (skipped with --no-build).
# device  Reads ClusterTune itself (`content call` as the shell user) and sysfs, never AYN's overlay.
#           - ClusterTune installed, version 1.5.0 or later
#           - records the starting profile, tuning and policy*/scaling_max_freq
#           - shell access_pending / access_denied / unavailable: SKIP the rest (allow "Shell" in ClusterTune)
#           - state.get's cpu max_khz matches scaling_max_freq for every policy
#           - only while the debug build owns the panel (global command_panel_stock_owner): cycles the tile through
#             the debug-only DEBUG_CLUSTERTUNE_CYCLE broadcast, checks each step lands on the next checked profile,
#             the tuning revision changes and sysfs follows; opens the ClusterTune page (SHOW_CLUSTERTUNE) and takes a
#             screenshot of the bottom display. It never takes control: hand it over in TCP Debug's General section.
#           - screen off for 20 s (KEYCODE_SLEEP), with a profile change made meanwhile: the debug app logs no
#             ClusterTune reads; after KEYCODE_WAKEUP it reads again
#           - slider and keep-or-revert (#98), debug owner only: starting from Stock, unlocks the card (ct_lock, #107), drags the policy 7 max slider
#             left by a third and taps Apply (tuning changes, scaling_max_freq drops, the keep snapshot pref is saved);
#             without Keep it's back to the start after 12 s and the snapshot is gone; with Keep it stays; dragged fully
#             left, the applied max is still at least half of stock (skipped while "Allow lower limits" is on). The
#             page is touch only, so these are taps and swipes on the bottom display at the bounds the debug build
#             logs (tag OverlayDebug), each after checking that the debug panel is up, the release panel isn't, and
#             debug still owns the panel.
#         On exit (trap) it hides the debug panel, wakes the screen if it slept it, and puts back the starting profile
#         (or the starting custom tuning). Only broadcasts go to the debug app (-p jr.brian.commandpannel.debug): no
#         taps, no D-pad, no KEYCODE_BACK, nothing to the release app. The two power keys are sent only after checking
#         that the release Command Panel doesn't have focus on the top screen.
#         --install builds (unless --no-build) and installs the debug APK first; the tile-cycle step needs a debug
#         build with DEBUG_CLUSTERTUNE_CYCLE (#100). Screenshots go to OUT_DIR.
set -uo pipefail
cd "$(dirname "$0")/.."

stage="all"; build=true; install=false
for arg in "$@"; do
  case "$arg" in
    static|device|all) stage="$arg" ;;
    --install) install=true ;;
    --no-build) build=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

PKG="jr.brian.commandpannel.debug"
RELEASE_PKG="jr.brian.commandpannel"
ACTION_PREFIX="jr.brian.commandpannel.action"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
PREFS="/data/user_de/0/$PKG/shared_prefs/command_panel.xml"
CT_PKG="com.aure.clustertune"
CT_URI="content://com.aure.clustertune.api"
CT_MIN_VERSION="1.5.0"
OWNER_KEY="command_panel_stock_owner"
SERVICE_SRC="app/src/main/java/jr/brian/commandpannel/service/AssistantService.kt"
MANIFEST="app/src/main/AndroidManifest.xml"
OUT_DIR="${OUT_DIR:-$(mktemp -d -t verify-clustertune)}"

passes=0; fails=0; skips=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
skip() { echo "  SKIP  $*"; skips=$((skips + 1)); }
info() { echo "  info  $*"; }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }

# --- static ---------------------------------------------------------------------------------------------------------

queries_has_provider() {
  awk '/<queries>/ { q = 1 } q && /android:authorities="com\.aure\.clustertune\.api"/ { found = 1 } /<\/queries>/ { q = 0 }
       END { exit !found }' "$MANIFEST"
}

# ClusterTune strings (by name, or by text mentioning it) that contain an em dash. stock_strings.xml is AYN's own.
clustertune_em_dashes() {
  local f
  for f in app/src/main/res/values*/strings.xml; do
    grep -nE '<(string|item|plurals)[^>]*name="[^"]*clustertune[^"]*"|ClusterTune' "$f" | grep '—' | sed "s|^|$f:|"
  done
}
no_em_dashes() {
  local hits; hits="$(clustertune_em_dashes)"
  [ -z "$hits" ] && return 0
  echo "$hits" | sed 's/^/        /'; return 1
}

# The addAction lines inside controlFilter(): "debug" for those in its `if (BuildConfig.DEBUG)` block, else "always".
filter_actions() {
  awk '
    /private fun controlFilter\(\)/ { inf = 1; next }
    inf && /^    }$/ { inf = 0 }
    inf && /if \(BuildConfig\.DEBUG\) \{/ { dbg = 1; next }
    inf && dbg && /^        }$/ { dbg = 0; next }
    inf && /addAction\(/ { match($0, /addAction\([A-Z_]+\)/); print (dbg ? "debug " : "always ") substr($0, RSTART + 10, RLENGTH - 11) }
  ' "$SERVICE_SRC"
}
debug_only() {
  local a="$1" actions; actions="$(filter_actions)"
  echo "$actions" | grep -qx "debug $a" || return 1
  ! echo "$actions" | grep -qx "always $a" || return 1
  # Registered once in the whole service, and handled behind BuildConfig.DEBUG where it's a debug action.
  [ "$(grep -c "addAction($a)" "$SERVICE_SRC")" -eq 1 ] || return 1
  case "$a" in ACTION_DEBUG_*) grep -qE "^ *$a -> if \(BuildConfig\.DEBUG\)" "$SERVICE_SRC" || return 1 ;; esac
  return 0
}
not_in_manifest() { ! grep -q "$1" "$MANIFEST"; }

static_checks() {
  step "Static"
  check "manifest <queries> has ClusterTune's provider (com.aure.clustertune.api)" queries_has_provider
  check "no ClusterTune UI string contains an em dash" no_em_dashes
  check "SHOW_CLUSTERTUNE is registered only in the debug block" debug_only ACTION_SHOW_CLUSTERTUNE
  check "DEBUG_CLUSTERTUNE_CYCLE is registered only in the debug block" debug_only ACTION_DEBUG_CLUSTERTUNE_CYCLE
  check "the manifest exports neither action" not_in_manifest "CLUSTERTUNE"
  if $build; then
    step "Build and unit tests"
    check ":app:compileDebugKotlin :app:testDebugUnitTest" ./gradlew -q :app:compileDebugKotlin :app:testDebugUnitTest
  else
    skip "build and unit tests (--no-build)"
  fi
}

# --- device ---------------------------------------------------------------------------------------------------------

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }
device_now() { sh_dev date "'+%m-%d %H:%M:%S.000'"; }
broadcast() { sh_dev am broadcast -a "$ACTION_PREFIX.$1" -p "$PKG" "${@:2}" >/dev/null; }
# wait_for <tries> <command string>: polls every 0.5 s until the command succeeds.
wait_for() { local n="$1" i; shift; for i in $(seq 1 "$n"); do if eval "$*"; then return 0; fi; sleep 0.5; done; return 1; }
pref() { sh_dev run-as "$PKG" cat "$PREFS" | grep "name=\"$1\"" | grep -oE '(value="[^"]*"|>[^<]*<)' | sed -E 's/^value="//; s/"$//; s/^>//; s/<$//'; }

# ct <method> [arg]: ClusterTune's API as the shell user. The reply prints as `Result: Bundle[{... data={json}}]`.
# The arg is single-quoted for the device shell (profile ids and JSON never contain a single quote).
ct() {
  if [ $# -gt 1 ]; then adb shell "content call --uri $CT_URI --method $1 --arg '$2'" 2>/dev/null | tr -d '\r'
  else adb shell content call --uri "$CT_URI" --method "$1" 2>/dev/null | tr -d '\r'; fi
}

# ctq <python expr>: reads a reply on stdin and prints the expression; `code` is the reply code, `d` the data object.
CTQ_LIB='
import sys, re, json
raw = sys.stdin.read()
m = re.search(r"\bcode=([A-Za-z_]+)", raw)
code = m.group(1) if m else ("not_installed" if "Unknown authority" in raw or "Could not find provider" in raw else "")
d = {}
i = raw.find("data=")
if i >= 0:
    try:
        d = json.JSONDecoder().raw_decode(raw[i + 5:])[0]
    except ValueError:
        d = {}
def out(v):
    if v is None: return
    if isinstance(v, (list, tuple)):
        for x in v: out(x)
    else: print(v)
'
ctq() { python3 -I -c "$CTQ_LIB
out($1)"; }

ct_code() { echo "$1" | ctq 'code'; }
ct_profile() { echo "$1" | ctq '(d.get("profile") or {}).get("id")'; }
# "policy max_khz" per CPU policy in a state.get reply.
ct_maxes() { echo "$1" | ctq '["%s %s" % (c.get("id"), c.get("max_khz")) for c in d.get("cpu", [])]'; }
ct_revision() { echo "$1" | ctq 'd.get("revision")'; }

state_now() { ct state.get; }
live_profile() { ct_profile "$(state_now)"; }
sysfs_max() { sh_dev cat "/sys/devices/system/cpu/cpufreq/policy$1/scaling_max_freq"; }
sysfs_all() { local p; for p in $(sh_dev ls /sys/devices/system/cpu/cpufreq | grep -oE '^policy[0-9]+$' | sed 's/policy//'); do echo "$p $(sysfs_max "$p")"; done; }

# True when every policy in state.get has scaling_max_freq equal to its max_khz. Prints mismatches on stderr.
state_matches_sysfs() {
  local line id want got ok=0
  while read -r id want; do
    [ -n "$id" ] || continue
    got="$(sysfs_max "$id")"
    if [ "$want" = "None" ] || [ "$got" != "$want" ]; then echo "        policy$id: state $want, sysfs $got" >&2; ok=1; fi
  done <<< "$(ct_maxes "$(state_now)")"
  return $ok
}

# The tile's cycle as the debug app reads it (ClusterTuneCycle.read): the saved csv's ids in profile.list order, or
# Stock plus the bundled profiles when nothing saved is still there.
expected_cycle() {
  local csv="$1"
  CYCLE_CSV="$csv" ct profile.list | python3 -I -c "$CTQ_LIB
import os
saved = [s.strip() for s in os.environ.get('CYCLE_CSV', '').split(',') if s.strip()]
profiles = d.get('profiles', [])
ids = [p.get('id') for p in profiles]
kept = [i for i in ids if i in saved]
if not profiles: kept = saved
if not kept: kept = [p.get('id') for p in profiles if p.get('id') == 'virtual_stock' or p.get('source') == 'bundled']
print(' '.join(kept))"
}
next_in() {  # next_in <live id> <cycle ids...>
  local live="$1"; shift
  local first="$1" prev="" i
  for i in "$@"; do [ "$prev" = "$live" ] && { echo "$i"; return; }; prev="$i"; done
  echo "$first"
}

version_at_least() { python3 -I -c 'import sys
v = lambda s: [int(x) for x in (s.split("-")[0].split(".") + ["0", "0", "0"])[:3] if x.isdigit()] or [0]
sys.exit(0 if v(sys.argv[1]) >= v(sys.argv[2]) else 1)' "$1" "$2"; }

# The app focused on the top screen (display 0); power keys are only sent when it isn't the release Command Panel.
focused_top() {
  sh_dev dumpsys window displays | awk '/Display: mDisplayId=/ { cur = $2 } cur == "mDisplayId=0" && /mCurrentFocus=/ { print; exit }'
}
guard_focus() {
  local f; f="$(focused_top)"
  if echo "$f" | grep -q "$RELEASE_PKG/" && ! echo "$f" | grep -q "$PKG"; then
    fail "the release Command Panel has focus on the top screen ($f): no keys sent, stopping"
    exit 1
  fi
}
power_key() { guard_focus; sh_dev input keyevent "$1"; }
# Whole-device wakefulness (Awake/Asleep/Dozing), not the bottom display's own state, which can be off while the top
# screen is on. Captured before grep: with pipefail, `grep -q` quitting early makes the adb pipe fail on SIGPIPE.
screen_awake() { local p; p="$(sh_dev dumpsys power)"; [[ "$p" == *"mWakefulness=Awake"* ]]; }

# Surfaced windows of package $2 (default the debug one) on display $1.
debug_windows_on() {
  sh_dev dumpsys window windows | awk -v d="mDisplayId=$1" -v p="package=${2:-$PKG}" '
    function flush() { if (disp && surf && mine) n++ }
    /^  Window #/ { flush(); disp = surf = mine = 0; next }
    index($0, d " ") { disp = 1 }
    { for (i = 1; i <= NF; i++) if ($i == p) mine = 1 }
    /mHasSurface=true/ { surf = 1 }
    END { flush(); print n + 0 }'
}
snap() { adb exec-out screencap -d "$BOTTOM_PHYSICAL" -p > "$OUT_DIR/$1.png" 2>/dev/null && info "screenshot: $OUT_DIR/$1.png"; }

# ClusterTune reads the debug app logged (ClusterTuneRepository.flush, "read ...") since device time $1.
reads_since() {
  local pid; pid="$(sh_dev pidof "$PKG")"
  [ -n "$pid" ] || { echo 0; return; }
  adb logcat -d -v brief -T "$1" --pid="$pid" -s ClusterTune:D 2>/dev/null | tr -d '\r' | grep -c ' read '
}

# --- restore on exit --------------------------------------------------------------------------------------------------

START_PROFILE=""; START_TUNING_SET=""; SAVED=false; SLEPT=false; PANEL_SHOWN=false
restore() {
  $SAVED || $SLEPT || $PANEL_SHOWN || return
  step "Restoring"
  if $SLEPT && ! screen_awake; then power_key KEYCODE_WAKEUP; sleep 1; fi
  SLEPT=false
  if $PANEL_SHOWN; then broadcast HIDE_OVERLAY; PANEL_SHOWN=false; fi
  $SAVED || return
  SAVED=false
  # A keep-or-revert countdown still running would put its snapshot back after ours, so let it finish first.
  if has_keep_snapshot; then
    info "waiting for the debug app's keep-or-revert countdown to finish"
    wait_for 40 '! has_keep_snapshot' || info "the keep snapshot is still saved"
  fi
  local code now
  if [ -n "$START_PROFILE" ]; then
    code="$(ct_code "$(ct profile.apply "$START_PROFILE")")"
    now="$(live_profile)"
    if [ "$now" = "$START_PROFILE" ]; then pass "starting profile $START_PROFILE put back"
    else fail "profile is $now, not $START_PROFILE (profile.apply: $code); put it back in ClusterTune"; fi
  elif [ -n "$START_TUNING_SET" ]; then
    code="$(ct_code "$(ct tuning.set "$START_TUNING_SET")")"
    if [ "$code" = ok ]; then pass "starting custom tuning put back"
    else fail "couldn't put back the starting custom tuning (tuning.set: $code): $START_TUNING_SET"; fi
  else
    skip "nothing recorded to put back"
  fi
}
trap restore EXIT

# --- device steps -----------------------------------------------------------------------------------------------------

cycle_checks() {
  step "Tile cycling (debug build, DEBUG_CLUSTERTUNE_CYCLE)"
  skip_if_locked "tile cycling" && return
  local enabled; enabled="$(pref qs_enabled_tiles)"
  if ! echo ",$enabled," | grep -q ',cluster_tune,'; then
    skip "the ClusterTune tile isn't on in TCP Debug (Extras > ClusterTune); tile cycling not checked"; return
  fi
  local cycle; cycle="$(expected_cycle "$(pref clustertune_cycle_profiles)")"
  # shellcheck disable=SC2206
  local ids=($cycle)
  info "cycle: ${ids[*]}"
  if [ "${#ids[@]}" -lt 2 ]; then skip "fewer than two profiles checked in the cycle; nothing to step through"; return; fi

  # One more step than the cycle has, so the last one wraps back around.
  local n=$(( ${#ids[@]} + 1 )) i live want rev before
  for i in $(seq 1 "$n"); do
    live="$(live_profile)"; want="$(next_in "$live" "${ids[@]}")"
    before="$(ct_revision "$(ct tuning.get)")"
    broadcast DEBUG_CLUSTERTUNE_CYCLE
    if ! wait_for 20 '[ "$(live_profile)" = "$want" ]'; then
      fail "step $i: $live -> $want, but the profile is $(live_profile). Is the debug build from #100 or later (--install), and has ClusterTune allowed TCP Debug?"
      return
    fi
    pass "step $i: $live -> $want"
    rev="$(ct_revision "$(ct tuning.get)")"
    check "step $i: tuning revision changed ($before -> $rev)" test -n "$rev" -a "$rev" != "$before"
    if wait_for 10 'state_matches_sysfs 2>/dev/null'; then pass "step $i: scaling_max_freq follows state.get"
    else state_matches_sysfs; fail "step $i: scaling_max_freq doesn't match state.get"; fi
    sleep 1   # the tile ignores a tap while the last one is in flight
  done
}

page_checks() {
  step "ClusterTune page (SHOW_CLUSTERTUNE)"
  skip_if_locked "page screenshot" && return
  [ -n "$BOTTOM_PHYSICAL" ] || { skip "bottom display not found; no screenshot"; return; }
  broadcast HIDE_OVERLAY; sleep 0.5
  broadcast SHOW_CLUSTERTUNE; PANEL_SHOWN=true
  if wait_for 16 '[ "$(debug_windows_on "$BOTTOM")" -ge 1 ]'; then pass "debug panel shows on display $BOTTOM"
  else fail "debug panel didn't show on display $BOTTOM"; return; fi
  sleep 1.5   # the pager settles on the page
  snap clustertune-page
  broadcast HIDE_OVERLAY; PANEL_SHOWN=false
}

# The first "Waking up from Asleep" log line since device time $1, as "MM-DD HH:MM:SS.mmm <rest>", or empty.
# Called before our own KEYCODE_WAKEUP, so any line here is a wake we didn't send.
early_wake_since() {
  adb logcat -d -v time -T "$1" 2>/dev/null | tr -d '\r' | grep 'Waking up from Asleep' | head -1
}
# ClusterTune reads the debug app logged from device time $1 up to (not including) $2, both "MM-DD HH:MM:SS.mmm".
reads_between() {
  local pid; pid="$(sh_dev pidof "$PKG")"
  [ -n "$pid" ] || { echo 0; return; }
  adb logcat -d -v time -T "$1" --pid="$pid" -s ClusterTune:D 2>/dev/null | tr -d '\r' | grep ' read ' |
    awk -v end="$2" '($1 " " $2) < end { n++ } END { print n + 0 }'
}

screen_off_checks() {
  step "No ClusterTune reads while the screen is off"
  local enabled; enabled="$(pref qs_enabled_tiles)"
  if ! echo ",$enabled," | grep -q ',cluster_tune,'; then
    skip "the ClusterTune tile isn't on in TCP Debug, so it never reads ClusterTune; nothing to check"; return
  fi
  [ -n "$(sh_dev pidof "$PKG")" ] || { skip "TCP Debug isn't running"; return; }
  screen_awake || { skip "the screen is already off; turn it on and run again"; return; }

  local t_sleep other i sampled_awake=false
  # A profile change while asleep sends ClusterTune's change notification, which must not turn into a read.
  other="$(next_in "$(live_profile)" $(expected_cycle "$(pref clustertune_cycle_profiles)"))"
  t_sleep="$(device_now)"
  power_key KEYCODE_SLEEP; SLEPT=true
  if ! wait_for 10 '! screen_awake'; then fail "the screen didn't turn off"; return; fi
  sleep 3
  if [ -n "$other" ] && [ "$other" != "$(live_profile)" ]; then
    info "applying $other while the screen is off: $(ct_code "$(ct profile.apply "$other")")"
  fi
  # The rest of the 20 s window, sampling wakefulness every ~2 s as well as checking the log afterwards.
  for i in $(seq 1 8); do
    sleep 2
    screen_awake && sampled_awake=true
  done

  # Anything that woke the Thor before our own KEYCODE_WAKEUP (a button, the lid) spoils the window.
  local woke wake_at wake_reason
  woke="$(early_wake_since "$t_sleep")"
  if [ -n "$woke" ] || $sampled_awake; then
    wake_at="$(echo "$woke" | cut -d' ' -f1,2)"
    wake_reason="$(echo "$woke" | grep -oE 'reason=[A-Z_]+[^)]*' | head -1)"
    [ -n "$wake_reason" ] || wake_reason="awake when sampled"
    if [ -n "$wake_at" ]; then
      info "ClusterTune reads between sleep and that wake (at $wake_at): $(reads_between "$t_sleep" "$wake_at")"
    fi
    skip "the Thor woke during the 20 s window ($wake_reason); keep hands off and run again"
    skip "reads again after screen on: the screen-off window was spoiled"
    if ! screen_awake; then power_key KEYCODE_WAKEUP; wait_for 10 'screen_awake'; fi
    SLEPT=false
  else
    local asleep; asleep="$(reads_since "$t_sleep")"
    check "no ClusterTune reads in 20 s with the screen off (got $asleep)" test "$asleep" -eq 0

    local t_wake; t_wake="$(device_now)"
    power_key KEYCODE_WAKEUP
    wait_for 10 'screen_awake' || fail "the screen didn't wake"
    SLEPT=false
    check "reads again after screen on (since our KEYCODE_WAKEUP)" wait_for 20 '[ "$(reads_since "$t_wake")" -ge 1 ]'
  fi
  if keyguard_up; then
    echo "  >>>>  The Thor is on the lock screen after the screen-off check. Unlock it by hand."
    LOCKED=true
  fi
}

# The lock screen is showing (captured first: see screen_awake). Sections that need the panel skip while it is.
LOCKED=false
# mKeyguardShowing from `dumpsys activity activities`, not `dumpsys window` (a stale per-display copy there can say
# isKeyguardShowing=true while unlocked on the Thor, #161).
keyguard_up() { local d; d="$(sh_dev dumpsys activity activities)"; grep -qE '^ *mKeyguardShowing=true' <<< "$d"; }
skip_if_locked() {
  if $LOCKED || keyguard_up; then
    LOCKED=true
    skip "$1: the Thor is on the lock screen; unlock it by hand and run again"
    return 0
  fi
  return 1
}

# --- slider and keep-or-revert (#98) ---------------------------------------------------------------------------------

SLIDER_POLICY="${SLIDER_POLICY:-7}"
has_keep_snapshot() { local x; x="$(sh_dev run-as "$PKG" cat "$PREFS")"; [[ "$x" == *'name="clustertune_keep_snapshot"'* ]]; }
# The saved tuning's cpu/gpu values without nulls or the revision, to compare before and after.
tuning_values() {
  ct tuning.get | ctq 'json.dumps({k: [{kk: vv for kk, vv in c.items() if vv is not None} for c in v] if k == "cpu" else {kk: vv for kk, vv in v.items() if vv is not None} for k, v in d.items() if k in ("cpu", "gpu") and v}, separators=(",", ":"), sort_keys=True)'
}
tuning_cpu_max() { ct tuning.get | ctq "[c.get('max_khz') for c in d.get('cpu', []) if c.get('id') == $1]"; }

# "<count> <index> <stock> <floor> <allowed csv>" for policy $1's max slider (ClusterTuneFloor.allowedSteps and
# ClusterTuneTuningModel.shownMax/nearestIndex), with the saved max $2 (empty for Stock) and Allow lower $3.
slider_info() {
  SAVED_MAX="$2" LIFTED="$3" PID_="$1" python3 -I -c "$CTQ_LIB
import os, math
pid = int(os.environ['PID_']); saved = int(os.environ['SAVED_MAX']) if os.environ.get('SAVED_MAX', '').isdigit() else None
lifted = os.environ.get('LIFTED') == 'true'
p = next((c for c in d.get('cpu', []) if c.get('id') == pid), {})
steps = sorted(s for s in p.get('max_khz', []) if isinstance(s, int))
stock = p.get('stock_max_khz')
if not steps: print('0 0 0 0 -'); sys.exit()
if lifted: floor = steps[0]
else:
    target = math.ceil((stock or steps[-1]) * 0.5)
    floor = next((s for s in steps if s >= target), steps[-1])
allowed = [s for s in steps if s >= floor or s == saved]
shown = saved or stock or steps[-1]
idx = 0
for i, s in enumerate(allowed):
    if abs(s - shown) <= abs(allowed[idx] - shown): idx = i
print(len(allowed), idx, stock or 0, floor, ','.join(map(str, allowed)))" < <(ct device.get)
}

# The latest logged bounds of node $1 since device time $2, as "l t r b", or empty.
bounds_of() {
  adb logcat -d -v brief -T "$2" -s OverlayDebug:D 2>/dev/null | tr -d '\r' |
    grep -o "bounds $1=[0-9-]*,[0-9-]*,[0-9-]*,[0-9-]*" | tail -1 | sed -E 's/.*=//; s/,/ /g'
}
# Waits until node $1 has bounds since $2 that read the same three times in a row, 0.5 s apart (the page lays out
# more than once, and a scroll's fling keeps moving it after the swipe ends; bounds are only logged on a change).
settled() {
  local prev="" cur i same=0
  for i in $(seq 1 30); do
    cur="$(bounds_of "$1" "$2")"
    if [ -n "$cur" ] && [ "$cur" = "$prev" ]; then same=$((same + 1)); else same=0; fi
    [ "$same" -ge 2 ] && return 0
    prev="$cur"; sleep 0.5
  done
  return 1
}

# Before every tap or swipe: debug owns the panel, its panel is up on the bottom display, and the release panel isn't.
# Stops the run otherwise. The panel window never takes focus, so the top-screen focus guard doesn't apply here.
panel_guard() {
  local owner ours theirs
  owner="$(sh_dev settings get global "$OWNER_KEY")"
  ours="$(debug_windows_on "$BOTTOM")"; theirs="$(debug_windows_on "$BOTTOM" "$RELEASE_PKG")"
  if [ "$owner" != "$PKG" ] || [ "$ours" -lt 1 ] || [ "$theirs" -ne 0 ]; then
    fail "tap guard: owner $owner, debug panel windows $ours, release panel windows $theirs on display $BOTTOM; stopping"
    exit 1
  fi
}
# x at fraction $2 of node bounds "$1" (l t r b), and the middle y.
node_x() { awk -v l="$(echo "$1" | cut -d' ' -f1)" -v r="$(echo "$1" | cut -d' ' -f3)" -v f="$2" 'BEGIN { printf "%d", l + (r - l) * f }'; }
# y at fraction $2 (default 0.5) of the bounds' height. A slider's bounds are its 36 dp touch box (StepSlider's
# debugBounds), with the track at its middle; SLIDER_Y_FRACTION moves the drag if that layout changes.
node_y() { awk -v t="$(echo "$1" | cut -d' ' -f2)" -v b="$(echo "$1" | cut -d' ' -f4)" -v f="${2:-0.5}" 'BEGIN { printf "%d", t + (b - t) * f }'; }
# Keeps a touch fraction off the node's edges, where a touch on `r` or `b` itself lands outside it.
inset() { awk -v f="$1" 'BEGIN { if (f < 0.02) f = 0.02; if (f > 0.97) f = 0.97; printf "%.3f", f }'; }
# tap_node <name> <since> [x fraction]
tap_node() {
  scroll_into_view "$1" "$2" || return 1
  local b; b="$(bounds_of "$1" "$2")"
  panel_guard
  sh_dev input -d "$BOTTOM" tap "$(node_x "$b" "${3:-0.5}")" "$(node_y "$b")"
}
# The bottom display's "width height" as drawn (rotation applied): `dumpsys window displays` cur=WxH. `wm size` gives
# the unrotated size (1080x1240 on the Thor, drawn as 1240x1080), so it's only the fallback.
display_size() {
  local cur
  cur="$(sh_dev dumpsys window displays | grep -A3 "mDisplayId=$BOTTOM" | grep -oE 'cur=[0-9]+x[0-9]+' | head -1)"
  if [ -n "$cur" ]; then echo "${cur#cur=}" | tr 'x' ' '; return; fi
  sh_dev wm size -d "$BOTTOM" | grep -oE '[0-9]+x[0-9]+' | tail -1 | tr 'x' ' '
}
# Bounds "l t r b" are on screen: not all zero, a real size, and inside the display.
on_screen() {
  local l t r b w h
  read -r l t r b <<< "$1"; read -r w h <<< "$(display_size)"
  [ -n "$b" ] && [ -n "$h" ] || return 1
  [ "$r" -gt "$l" ] && [ "$b" -gt "$t" ] && [ "$t" -ge 0 ] && [ "$l" -ge 0 ] && [ "$b" -le "$h" ] && [ "$r" -le "$w" ]
}
# Scrolls the page (swipes up on the bottom display, mid-width) until node $1's latest bounds since $2 are on screen.
SCROLL_TRIES="${SCROLL_TRIES:-6}"
scroll_into_view() {
  local i b w h
  read -r w h <<< "$(display_size)"
  [ -n "$h" ] || { fail "couldn't read the bottom display's size"; return 1; }
  for i in $(seq 0 "$SCROLL_TRIES"); do
    settled "$1" "$2"
    b="$(bounds_of "$1" "$2")"
    if on_screen "$b"; then return 0; fi
    [ "$i" -lt "$SCROLL_TRIES" ] || break
    panel_guard
    # Above the top (scrolled past, after scrolling down to Apply): swipe down. Otherwise below the fold: swipe up.
    if [ -n "$b" ] && [ "$(echo "$b" | cut -d' ' -f2)" -lt 0 ]; then
      info "$1 above the view ($b); scrolling the page up"
      sh_dev input -d "$BOTTOM" swipe $(( w / 2 )) $(( h * 30 / 100 )) $(( w / 2 )) $(( h * 60 / 100 )) 400
    else
      info "$1 not visible yet (${b:-no bounds}); scrolling the page down"
      sh_dev input -d "$BOTTOM" swipe $(( w / 2 )) $(( h * 60 / 100 )) $(( w / 2 )) $(( h * 30 / 100 )) 400
    fi
    sleep 1.5   # let the fling stop before reading bounds again
  done
  fail "$1 never came into view after $SCROLL_TRIES scrolls (last bounds: ${b:-none}, display ${w}x${h})"
  return 1
}

# drag_node <name> <since> <from fraction> <to fraction>
drag_node() {
  scroll_into_view "$1" "$2" || return 1
  local b y x1 x2; b="$(bounds_of "$1" "$2")"; y="$(node_y "$b" "${SLIDER_Y_FRACTION:-0.5}")"
  x1="$(node_x "$b" "$(inset "$3")")"; x2="$(node_x "$b" "$(inset "$4")")"
  info "drag $1 ($b) from $x1 to $x2 at y $y"
  panel_guard
  sh_dev input -d "$BOTTOM" swipe "$x1" "$y" "$x2" "$y" 600
}

to_stock() {
  ct profile.apply virtual_stock >/dev/null
  wait_for 20 '[ "$(live_profile)" = virtual_stock ]' && sleep 2   # the page reads the change and rebases its draft
}

# Drags the slider from fraction $2 to $3 and taps Apply; waits for the saved max to change from $4.
drag_and_apply() {
  local since="$1" from="$2" to="$3" before="$4"
  drag_node "ct_cpu${SLIDER_POLICY}_max" "$since" "$from" "$to" || return 1
  sleep 1
  # Apply can be below the fold once the slider is in view; tap_node scrolls it into view first.
  tap_node ct_apply "$since" || return 1
  wait_for 20 '[ "$(tuning_cpu_max "$SLIDER_POLICY")" != "$before" ]'
}

slider_and_revert_checks() {
  step "Slider and keep-or-revert (#98)"
  skip_if_locked "slider and keep-or-revert" && return
  [ -n "$BOTTOM" ] || BOTTOM=4
  if has_keep_snapshot; then skip "a keep-or-revert countdown is already running in TCP Debug; run again in a moment"; return; fi
  local lifted; lifted="$(pref clustertune_allow_lower)"; lifted="${lifted:-false}"

  # From Stock, so the slider has room to go down. The trap puts the starting profile back.
  to_stock || { fail "couldn't apply Stock to start from"; return; }
  local base_vals base_sys base_max
  base_vals="$(tuning_values)"; base_sys="$(sysfs_max "$SLIDER_POLICY")"; base_max="$(tuning_cpu_max "$SLIDER_POLICY")"
  info "start (Stock): policy$SLIDER_POLICY scaling_max_freq $base_sys, tuning $base_vals"

  local count idx stock floor allowed
  read -r count idx stock floor allowed <<< "$(slider_info "$SLIDER_POLICY" "$base_max" "$lifted")"
  info "slider: $count steps, at $idx, stock $stock, floor $floor"
  if [ "${count:-0}" -lt 3 ]; then skip "policy $SLIDER_POLICY's max slider has fewer than 3 steps"; return; fi
  local f0 f1 want
  f0="$(awk -v i="$idx" -v n="$count" 'BEGIN { printf "%.3f", i / (n - 1) }')"
  f1="$(awk -v f="$f0" 'BEGIN { g = f - 0.34; if (g < 0.02) g = 0.02; printf "%.3f", g }')"
  want="$(echo "$allowed" | cut -d, -f"$(awk -v f="$f1" -v n="$count" 'BEGIN { printf "%d", int(f * (n - 1) + 0.5) + 1 }')")"

  local t; t="$(device_now)"
  broadcast HIDE_OVERLAY; sleep 0.5
  broadcast SHOW_CLUSTERTUNE; PANEL_SHOWN=true
  wait_for 16 '[ "$(debug_windows_on "$BOTTOM")" -ge 1 ]' || { fail "debug panel didn't show"; return; }
  if ! wait_for 20 '[ -n "$(bounds_of "ct_cpu${SLIDER_POLICY}_max" "$t")" ]'; then
    fail "no bounds logged for ct_cpu${SLIDER_POLICY}_max (is the debug build from #98 or later?)"; return
  fi
  # The card opens locked (#107): unlock it so the sliders and Apply take touches. It stays unlocked for the rest of
  # this step, since the panel stays on the page.
  if ! wait_for 10 '[ -n "$(bounds_of ct_lock "$t")" ]'; then
    fail "no bounds logged for ct_lock (is the debug build from #107 or later?)"; return
  fi
  # Let the page finish opening first: it locks again as it opens, so an early tap is undone.
  sleep 1.5; settled ct_lock "$t"
  tap_node ct_lock "$t" || { fail "couldn't tap ct_lock to unlock the card"; return; }
  sleep 1

  # 1. Apply without Keep: changes, then goes back by itself.
  if drag_and_apply "$t" "$f0" "$f1" "$base_max"; then
    local got; got="$(tuning_cpu_max "$SLIDER_POLICY")"
    pass "Apply changed policy$SLIDER_POLICY max to $got (expected about $want)"
  else fail "Apply didn't change the tuning (policy$SLIDER_POLICY max still ${base_max:-Stock})"; return; fi
  check "scaling_max_freq dropped below $base_sys" wait_for 20 '[ "$(sysfs_max "$SLIDER_POLICY")" -lt "$base_sys" ]'
  check "keep snapshot pref saved" has_keep_snapshot
  snap clustertune-keep-banner
  info "not pressing Keep; waiting 12 s"
  sleep 12
  check "tuning back to the start without Keep" wait_for 10 '[ "$(tuning_values)" = "$base_vals" ]'
  check "scaling_max_freq back to $base_sys" wait_for 10 '[ "$(sysfs_max "$SLIDER_POLICY")" = "$base_sys" ]'
  check "keep snapshot pref gone" wait_for 10 '! has_keep_snapshot'

  # 2. Apply and Keep: stays.
  local t2; t2="$(device_now)"
  if drag_and_apply "$t" "$f0" "$f1" "$base_max"; then pass "Apply again changed policy$SLIDER_POLICY max"
  else fail "second Apply didn't change the tuning"; return; fi
  local kept; kept="$(tuning_cpu_max "$SLIDER_POLICY")"
  tap_node ct_keep "$t2" || return
  sleep 12
  check "kept max still $kept after 12 s" test "$(tuning_cpu_max "$SLIDER_POLICY")" = "$kept"
  check "scaling_max_freq still below $base_sys" test "$(sysfs_max "$SLIDER_POLICY")" -lt "$base_sys"
  check "keep snapshot pref cleared by Keep" wait_for 4 '! has_keep_snapshot'
  to_stock

  # 3. The floor: fully left still lands at half of stock or above.
  if [ "$lifted" = true ]; then
    skip "\"Allow lower limits\" is on in TCP Debug; floor not checked"
  else
    local t3; t3="$(device_now)"
    if drag_and_apply "$t" "$f0" 0.0 "$base_max"; then
      local low half; low="$(tuning_cpu_max "$SLIDER_POLICY")"; half=$(( (stock + 1) / 2 ))
      check "fully left applies $low, at least half of stock $stock ($half; floor step $floor)" test "$low" -ge "$half"
      tap_node ct_revert "$t3"
      check "Revert now clears the keep snapshot" wait_for 20 '! has_keep_snapshot'
    else
      fail "Apply at the far left didn't change the tuning"
    fi
  fi
  broadcast HIDE_OVERLAY; PANEL_SHOWN=false
}

device_checks() {
  step "Device"
  if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; return; fi
  mkdir -p "$OUT_DIR"
  local ids
  ids="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
  BOTTOM="$(echo "$ids" | sed -E 's/.*displayId=([0-9]+).*/\1/')"
  BOTTOM_PHYSICAL="$(echo "$ids" | sed -E "s/.*local:([0-9]+)'/\1/")"
  info "bottom display ${BOTTOM:-?} (physical ${BOTTOM_PHYSICAL:-?}), output: $OUT_DIR"

  if $install; then
    step "Install the debug build"
    if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; return; }; fi
    check "debug APK installed" adb install -r "$APP_APK"
  fi

  step "ClusterTune"
  local ver; ver="$(sh_dev dumpsys package "$CT_PKG" | grep -m1 -oE 'versionName=[^ ]+' | cut -d= -f2)"
  if [ -z "$ver" ]; then fail "ClusterTune ($CT_PKG) isn't installed"; return; fi
  check "ClusterTune $ver is $CT_MIN_VERSION or later" version_at_least "$ver" "$CT_MIN_VERSION"

  local state code; state="$(state_now)"; code="$(ct_code "$state")"
  case "$code" in
    ok) pass "shell can read ClusterTune (state.get ok)" ;;
    access_pending|access_denied) skip "shell has $code; allow Shell in ClusterTune and run again. Nothing else checked"; return ;;
    unavailable) skip "ClusterTune is unavailable ($(echo "$state" | ctq 'd.get("reason")')); set up PServer or root in it"; return ;;
    *) fail "state.get returned '${code:-nothing}': $state"; return ;;
  esac

  START_PROFILE="$(ct_profile "$state")"
  START_TUNING_SET="$(ct tuning.get | ctq 'json.dumps({k: [{kk: vv for kk, vv in c.items() if vv is not None} for c in v] if k == "cpu" else {kk: vv for kk, vv in v.items() if vv is not None} for k, v in d.items() if k in ("cpu", "gpu") and v}, separators=(",", ":"))')"
  SAVED=true
  info "starting profile: ${START_PROFILE:-custom}"
  info "starting max_khz (state): $(ct_maxes "$state" | tr '\n' ';')"
  info "starting scaling_max_freq: $(sysfs_all | tr '\n' ';')"
  echo "$state" > "$OUT_DIR/state-start.txt"

  if wait_for 6 'state_matches_sysfs 2>/dev/null'; then pass "state.get max_khz matches scaling_max_freq on every policy"
  else state_matches_sysfs; fail "state.get max_khz doesn't match scaling_max_freq"; fi

  step "Panel control"
  local owner; owner="$(sh_dev settings get global "$OWNER_KEY")"
  if [ "$owner" = "$PKG" ]; then
    pass "TCP Debug has control ($OWNER_KEY=$owner)"
    cycle_checks
    page_checks
    slider_and_revert_checks
  else
    skip "TCP Debug doesn't have control ($OWNER_KEY=$owner): tile, page and slider checks skipped. Hand control to TCP Debug in its General section and run again"
  fi

  screen_off_checks
  restore
}

case "$stage" in
  static) static_checks ;;
  device) device_checks ;;
  all)    static_checks; device_checks ;;
esac

echo
echo "$passes passed, $fails failed, $skips skipped"
[ "$fails" -eq 0 ]
