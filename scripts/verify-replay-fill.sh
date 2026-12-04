#!/usr/bin/env bash
# Verifies the Replay Buffer fill status (#153) on the debug build:
#   scripts/verify-replay-fill.sh [--no-build] [--window 15]
#
# Stops the debug app, sets a short window (replay_window_seconds, 15 s by default: the shortest option), brings the
# service back up and arms Replay Buffer with the REPLAY_SET_ENABLED broadcast. ReplayCapture then logs
# "replay fill: N of W s ready" every 5 s of ready time and "replay fill: full, W of W s ready" once the window is full.
# The script checks:
#   - right after arming the fill is partial (N < W), and the window it reports is the one set,
#   - the ready seconds never go down while filling, and at least one mid-way reading (0 < N < W) shows up,
#   - arming from the switch (the REPLAY_SET_ENABLED broadcast, as the companion toggle sends it) logs
#     "replay ready toast: W s" from AssistantService, once (the "Replay Buffer will be ready in W seconds" toast),
#   - a save about 6 s in (REPLAY_SAVE, as Save clip now sends it) logs "replay early save: clip=N s window=W s
#     fullIn=M s" with N + M = W (the "Saved a N s clip ... Full W s clips in M seconds" message); that clip is deleted,
#   - the "full" line arrives about one window after arming (no sooner than W - 2 s, no later than W + 10 s),
#   - if the companion's Replay Buffer section happens to be on screen with "Save clip now" in view, a uiautomator dump
#     right after arming shows "N of W s ready to save" (the line under that button), and one after the window fills
#     doesn't (skipped otherwise: getting there would take keys).
# Then it puts the debug app back as it was before the run: the prefs file goes back (Replay Buffer on or off, with
# its own window, quality, screens and frame rate), and the restore is checked: the replay_* prefs read back must
# match the backup, before and after the app restarts, and if Replay Buffer was on, a fresh "replay capture armed"
# line must show up (it is armed with the broadcast if the service doesn't re-arm it on start).
#
# No key events are sent. Everything goes to the debug package (jr.brian.commandpannel.debug); the release app's
# settings are never touched.
set -uo pipefail
cd "$(dirname "$0")/.."
export ANDROID_SERIAL="${ANDROID_SERIAL:-114202}"

build=true; window=15
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    --window) window="$2"; shift ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME=verify-replay-fill
# Constants (debug package, prefs path), pass/fail counters and broadcast/pref helpers.
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"
PREFS_BACKUP="$OUT_DIR/command_panel.xml"
DEV_PREFS_TMP="/data/local/tmp/cp-replay-fill-prefs.xml"
DEV_DUMP="/data/local/tmp/cp-replay-fill.xml"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"; }
app_pid() { sh_dev pidof "$PKG"; }
# Only the debug app's lines: the release build logs the same tag.
log_tail() { local pid; pid="$(app_pid)"; [ -n "$pid" ] || return 0; adb logcat -d --pid="$pid" -s ReplayCapture:* ReplayBuffer:* AssistantService:* 2>/dev/null | tr -d '\r'; }
fill_lines() { log_tail | grep -oE 'replay fill: .*'; }
set_replay() { sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SET_ENABLED" --ez enable "$1" -p "$PKG" >/dev/null; }
# Sets (or replaces) one pref in the stopped app's prefs file. $1 type (int|boolean), $2 name, $3 value.
put_pref() {
  sh_dev "run-as $PKG sed -i '/name=\"$2\"/d' $PREFS"
  sh_dev "run-as $PKG sed -i 's|</map>|<$1 name=\"$2\" value=\"$3\" />\\n</map>|' $PREFS"
}
# The Replay Buffer prefs (replay_*), one per line and sorted, from a prefs file on stdin.
replay_prefs() { grep -oE '<[a-z]+ name="replay_[^"]*"[^>]*>([^<]*</[a-z]+>)?' | sort; }
device_replay_prefs() { sh_dev run-as "$PKG" cat "$PREFS" | replay_prefs; }
prefs_match_backup() { [ "$(device_replay_prefs)" = "$(replay_prefs < "$PREFS_BACKUP")" ]; }
# The fill line in the companion, if it's on screen: prints "N W" or nothing.
ui_fill() {
  sh_dev uiautomator dump --display 0 "$DEV_DUMP" >/dev/null
  sh_dev cat "$DEV_DUMP" | grep -oE '[0-9]+ of [0-9]+ s ready to save' | head -1 | sed -E 's/([0-9]+) of ([0-9]+).*/\1 \2/'
}
# Whether "Save clip now" is in the companion's view (the fill line sits right under it).
save_button_up() { sh_dev uiautomator dump --display 0 "$DEV_DUMP" >/dev/null; sh_dev cat "$DEV_DUMP" | grep -q 'text="Save clip now"'; }
# Whether the debug companion is focused on the top screen.
companion_up() { focused_top | grep -q "$PKG/"; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected ($ANDROID_SERIAL)"; summary; exit 1; fi
echo "  device: $ANDROID_SERIAL, output: $OUT_DIR, window: ${window}s"
if $build; then
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null && pass "debug app built and installed" || { fail "build or install"; summary; exit 1; }
fi
check "service running" start_service

step "Back up the debug prefs"
sh_dev run-as "$PKG" cat "$PREFS" > "$PREFS_BACKUP"
if [ -s "$PREFS_BACKUP" ] && grep -q "</map>" "$PREFS_BACKUP"; then pass "prefs saved to $PREFS_BACKUP"; else fail "could not read $PREFS"; summary; exit 1; fi
was_on=false
grep -q '<boolean name="replay_enabled" value="true"' "$PREFS_BACKUP" && was_on=true
echo "  Replay Buffer before the run: $($was_on && echo on || echo off)"
replay_prefs < "$PREFS_BACKUP" | sed 's/^/    /'

# Copies the backup over the stopped app's prefs file: through /data/local/tmp, or by stdin if run-as can't read there.
restore_prefs_file() {
  adb push "$PREFS_BACKUP" "$DEV_PREFS_TMP" >/dev/null && sh_dev chmod 644 "$DEV_PREFS_TMP" &&
    sh_dev run-as "$PKG" cp "$DEV_PREFS_TMP" "$PREFS"
  prefs_match_backup || adb exec-in "run-as $PKG sh -c 'cat > $PREFS'" < "$PREFS_BACKUP"
  sh_dev rm -f "$DEV_PREFS_TMP"
}

cleanup() {
  step "Restore the app as it was"
  set_replay false
  sleep 1
  # Stop the app first so it can't write the prefs back over the restore.
  sh_dev am force-stop "$PKG"
  restore_prefs_file
  sh_dev rm -f "$DEV_DUMP"
  [ -n "${early_clip:-}" ] && sh_dev rm -f "'$early_clip'" && echo "  removed $early_clip" &&
    sh_dev am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$early_clip" >/dev/null
  # Read back before the app starts, so a failed copy shows here, not as a silently wrong setting later.
  if prefs_match_backup; then
    pass "prefs file restored (replay settings match the backup)"
  else
    fail "prefs restore didn't take: replay settings differ from $PREFS_BACKUP (compare with: adb shell run-as $PKG cat $PREFS)"
  fi
  adb logcat -c
  start_service >/dev/null
  if $was_on; then
    if ! wait_for 15 'log_tail | grep -q "replay capture armed"'; then
      echo "  the service didn't re-arm on start; arming with the broadcast"
      set_replay true
      wait_for 15 'log_tail | grep -q "replay capture armed"'
    fi
    armed="$(log_tail | grep -o 'replay capture armed.*' | tail -1)"
    check "Replay Buffer is on again: ${armed:-no \"replay capture armed\" line}" [ -n "$armed" ]
  else
    sleep 3
    check "Replay Buffer stays off, as before" [ -z "$(log_tail | grep 'replay capture armed')" ]
  fi
  sleep 1
  check "replay settings still match the backup with the app running" prefs_match_backup
  summary
}
trap cleanup EXIT

step "Arm with a ${window}s window"
set_replay false
sh_dev am force-stop "$PKG"
put_pref int replay_window_seconds "$window"
# Off until the script arms it, so the service doesn't arm on start (before the log is cleared) when it was on.
put_pref boolean replay_enabled false
check "service back up" start_service
adb logcat -c
set_replay true
armed_at=$(date +%s)
if wait_for 15 'log_tail | grep -q "replay capture armed"'; then
  pass "$(log_tail | grep -o 'replay capture armed.*' | tail -1)"
else
  fail "no \"replay capture armed\" line (is root/Shizuku access granted to the debug app?)"; exit 1
fi

step "Right after arming"
if wait_for 5 'fill_lines | grep -q .'; then
  first="$(fill_lines | head -1)"
  read -r n w <<< "$(echo "$first" | grep -oE '[0-9]+ of [0-9]+' | sed 's/ of / /')"
  check "first reading is partial: \"$first\"" [ "${n:-999}" -lt "${w:-0}" ]
  check "it reports the ${window}s window (${w:-?})" [ "${w:-0}" -eq "$window" ]
else
  fail "no \"replay fill\" line within 5 s of arming"
fi
ready="$(log_tail | grep -oE 'replay ready toast: [0-9]+ s.*')"
check "one \"ready in\" toast for the ${window}s window: ${ready:-none}" \
  [ "$(echo "$ready" | grep -c "toast: $window s")" -eq 1 ]
sleep 2
ui=""
if ! companion_up; then
  skip "the debug companion isn't focused on the top screen; no UI check"
elif ! save_button_up; then
  skip "\"Save clip now\" isn't in the companion's view (the Replay Buffer section isn't on screen); no UI check"
else
  ui="$(ui_fill)"
  if [ -n "$ui" ]; then
    read -r un uw <<< "$ui"
    check "companion shows \"$un of $uw s ready to save\" under Save clip now (partial)" [ "$un" -lt "$uw" ]
  else
    fail "\"Save clip now\" is on screen but the fill line isn't under it while filling"
  fi
fi

step "Save before the window is full"
sleep $((6 - ($(date +%s) - armed_at) > 0 ? 6 - ($(date +%s) - armed_at) : 0))
broadcast REPLAY_SAVE
if wait_for 30 'log_tail | grep -qE "replay save: "'; then
  early_clip="$(log_tail | grep -oE 'saved replay clip -> .*' | tail -1 | sed 's/^saved replay clip -> //')"
  early="$(log_tail | grep -oE 'replay early save: .*' | tail -1)"
  read -r ec ew ef <<< "$(echo "$early" | sed -E 's/.*clip=([0-9]+) s window=([0-9]+) s fullIn=([0-9]+) s.*/\1 \2 \3/')"
  check "saved ${early_clip:-nothing}" [ -n "$early_clip" ]
  check "early save message: ${early:-no \"replay early save\" line}" [ -n "$early" ]
  check "clip + wait = window (${ec:-?} + ${ef:-?} = ${ew:-?}, window $window)" \
    [ "${ew:-0}" -eq "$window" -a $((${ec:-0} + ${ef:-0})) -eq "$window" -a "${ec:-0}" -ge 1 -a "${ec:-99}" -lt "$window" ]
else
  fail "no \"replay save\" line within 30 s"
fi

step "Wait for the window to fill"
if wait_for $((window + 12)) 'fill_lines | grep -q "full"'; then
  full_at=$(date +%s)
  took=$((full_at - armed_at))
  pass "$(fill_lines | grep full | tail -1) (about ${took}s after arming)"
  check "full after about one window (${took}s, expected $((window - 2))..$((window + 10)))" \
    [ "$took" -ge $((window - 2)) -a "$took" -le $((window + 10)) ]
else
  fail "no \"replay fill: full\" line within $((window + 12)) s"
fi
fill_lines > "$OUT_DIR/fill-lines.txt"
echo "  readings: $(tr '\n' ';' < "$OUT_DIR/fill-lines.txt")"
partials="$(grep -v full "$OUT_DIR/fill-lines.txt" | grep -oE '^replay fill: [0-9]+' | grep -oE '[0-9]+$')"
check "ready seconds never go down ($(echo $partials))" \
  awk 'NR > 1 && $1 < p { bad = 1 } { p = $1 } END { exit bad }' <<< "$partials"
check "a mid-way reading (0 < N < $window) showed up" \
  awk -v w="$window" '$1 > 0 && $1 < w { ok = 1 } END { exit !ok }' <<< "$partials"
if [ -n "$ui" ]; then
  sleep 2
  check "companion hides the fill line once full" [ -z "$(ui_fill)" ]
fi
