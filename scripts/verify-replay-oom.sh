#!/usr/bin/env bash
# Verifies that the Replay Buffer running out of memory doesn't crash the app (#154), on the debug build:
#   scripts/verify-replay-oom.sh [--no-build]
#
# A real out-of-memory error is hard to reach on the Thor (512 MB heap), so the debug build's DEBUG_REPLAY_OOM
# broadcast simulates one (ReplayDebugFaults; release builds never throw). The script arms Replay Buffer with the
# REPLAY_SET_ENABLED broadcast and lets it record a few seconds, then:
#   1. Save: `--es where save` makes the next save run out of memory while it cuts its clip. A REPLAY_SAVE must log
#      "replay save: error:out_of_memory", and the buffer must keep running: same pid, no "replay capture stopped",
#      replay_enabled still true.
#   2. Capture: `--es where capture` makes the ring's next new chunk run out. Within 20 s ReplayCapture must log
#      "replay capture out of memory (video" (or audio), then "replay capture stopped after running out of memory";
#      ReplayBuffer "replay buffer turned off: out of memory"; AssistantService "replay out of memory toast" (the
#      "Replay Buffer stopped: not enough memory" toast). The app must still be the same process (same pid, no crash in
#      the crash log), and replay_enabled must now be false (the companion switch and panel tile follow it).
# Then it puts the debug app back as it was: the prefs file goes back and is read back (the replay_* prefs must match
# the backup), and if Replay Buffer was on before, a fresh "replay capture armed" line must show up.
#
# No key events are sent. Everything goes to the debug package (jr.brian.commandpannel.debug); the release app's
# settings are never touched. No clip is saved (the save in step 1 fails by design).
set -uo pipefail
cd "$(dirname "$0")/.."
export ANDROID_SERIAL="${ANDROID_SERIAL:-114202}"

build=true
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME=verify-replay-oom
# Constants (debug package, prefs path), pass/fail counters and broadcast/pref helpers.
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"
PREFS_BACKUP="$OUT_DIR/command_panel.xml"
DEV_PREFS_TMP="/data/local/tmp/cp-replay-oom-prefs.xml"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"; }
app_pid() { sh_dev pidof "$PKG"; }
# Only the debug app's lines: the release build logs the same tags.
log_tail() { local pid; pid="$(app_pid)"; [ -n "$pid" ] || return 0; adb logcat -d --pid="$pid" -s ReplayCapture:* ReplayBuffer:* AssistantService:* 2>/dev/null | tr -d '\r'; }
# A crash of the debug app since the last clear.
crash_lines() { adb logcat -d -b crash 2>/dev/null | tr -d '\r' | grep -A3 "Process: $PKG" || true; }
set_replay() { sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SET_ENABLED" --ez enable "$1" -p "$PKG" >/dev/null; }
oom() { sh_dev am broadcast -a "$ACTION_PREFIX.DEBUG_REPLAY_OOM" --es where "$1" -p "$PKG" >/dev/null; }
# Sets (or replaces) one pref in the stopped app's prefs file. $1 type (int|boolean), $2 name, $3 value.
put_pref() {
  sh_dev "run-as $PKG sed -i '/name=\"$2\"/d' $PREFS"
  sh_dev "run-as $PKG sed -i 's|</map>|<$1 name=\"$2\" value=\"$3\" />\\n</map>|' $PREFS"
}
enabled_pref() { local v; v="$(pref replay_enabled)"; echo "${v:-false}"; }
# The Replay Buffer prefs (replay_*), one per line and sorted, from a prefs file on stdin.
replay_prefs() { grep -oE '<[a-z]+ name="replay_[^"]*"[^>]*>([^<]*</[a-z]+>)?' | sort; }
device_replay_prefs() { sh_dev run-as "$PKG" cat "$PREFS" | replay_prefs; }
prefs_match_backup() { [ "$(device_replay_prefs)" = "$(replay_prefs < "$PREFS_BACKUP")" ]; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected ($ANDROID_SERIAL)"; summary; exit 1; fi
echo "  device: $ANDROID_SERIAL, output: $OUT_DIR"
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
  if prefs_match_backup; then
    pass "prefs file restored (replay settings match the backup)"
  else
    fail "prefs restore didn't take: replay settings differ from $PREFS_BACKUP"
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

step "Arm"
set_replay false
sh_dev am force-stop "$PKG"
# Off until the script arms it, so the service doesn't arm on start (before the log is cleared) when it was on.
put_pref boolean replay_enabled false
check "service back up" start_service
adb logcat -c
adb logcat -c -b crash
set_replay true
if wait_for 15 'log_tail | grep -q "replay capture armed"'; then
  pass "$(log_tail | grep -o 'replay capture armed.*' | tail -1)"
else
  fail "no \"replay capture armed\" line (is root/Shizuku access granted to the debug app?)"; exit 1
fi
pid="$(app_pid)"
echo "  pid: $pid"
sleep 6

step "1. A save that runs out of memory"
adb logcat -c
oom save
wait_for 5 'log_tail | grep -q "debug replay oom armed: save"' && pass "save fault armed" || fail "no \"debug replay oom armed: save\" line"
sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SAVE" -p "$PKG" >/dev/null
if wait_for 20 'log_tail | grep -q "replay save: "'; then
  result="$(log_tail | grep -o 'replay save: .*' | tail -1)"
  check "save failed with out_of_memory ($result)" [ "$result" = "replay save: error:out_of_memory" ]
else
  fail "no \"replay save:\" line"
fi
check "same process (pid $pid)" [ "$(app_pid)" = "$pid" ]
check "the buffer kept running (no \"replay capture stopped\")" [ -z "$(log_tail | grep 'replay capture stopped')" ]
check "replay_enabled still true" [ "$(enabled_pref)" = true ]

step "2. Recording runs out of memory"
adb logcat -c
oom capture
wait_for 5 'log_tail | grep -q "debug replay oom armed: capture"' && pass "capture fault armed" || fail "no \"debug replay oom armed: capture\" line"
if wait_for 20 'log_tail | grep -q "replay capture out of memory"'; then
  pass "$(log_tail | grep -o 'replay capture out of memory.*' | head -1)"
else
  fail "no \"replay capture out of memory\" line within 20 s"
fi
wait_for 10 'log_tail | grep -q "replay out of memory toast"'
check "capture stopped (\"replay capture stopped after running out of memory\")" [ -n "$(log_tail | grep 'stopped after running out of memory')" ]
check "Replay Buffer turned off (\"replay buffer turned off: out of memory\")" [ -n "$(log_tail | grep 'replay buffer turned off: out of memory')" ]
check "the toast was shown (\"replay out of memory toast\")" [ -n "$(log_tail | grep 'replay out of memory toast')" ]
check "same process (pid $pid, now $(app_pid))" [ "$(app_pid)" = "$pid" ]
crashed="$(crash_lines)"
if [ -z "$crashed" ]; then pass "no crash in the crash log"; else echo "$crashed" > "$OUT_DIR/crash.txt"; fail "the app crashed (see $OUT_DIR/crash.txt)"; fi
check "replay_enabled is now false" [ "$(enabled_pref)" = false ]
log_tail > "$OUT_DIR/log.txt"
