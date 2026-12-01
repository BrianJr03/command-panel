#!/usr/bin/env bash
# Verifies that the Replay Buffer only uses the memory its clip needs (#128) and that saving doesn't copy it (#129),
# on the debug build.
#   scripts/verify-replay-memory.sh [--no-build] [--high] [--minutes 3] [--no-save]
#
# Backs up the debug app's prefs, hides the panel, and samples `dumpsys meminfo` (TOTAL PSS, Java heap PSS, Dalvik
# heap alloc) with Replay Buffer off. Then turns it on with the REPLAY_SET_ENABLED broadcast, logs ReplayCapture's
# "replay capture armed" line (resolution, target bitrate, cap), and samples every 15 s for --minutes (default 3).
# Unless --no-save, it saves one clip with the REPLAY_SAVE broadcast, pulls it, checks with ffprobe that it plays and
# covers the whole window, and deletes it; its size / duration gives the real bitrate, so the live data is known.
# During that save (#129) it samples meminfo about every 200 ms and PASSes when the peak Dalvik heap alloc rises by
# no more than about 3 chunks over just before the save, and well under the clip's size (the old save copied it all).
# PASS when the Java heap's growth stays near that live data (plus a few 4 MB chunks) and well under the cap. Then it
# turns Replay Buffer off, forces a GC and checks the memory comes back down. After the save (#131) it reads
# ReplayBuffer's "replay stats:" line and checks the logged size matches the pulled file, the logged length matches
# ffprobe, and the logged buffer memory is close to the Java PSS growth. --high sets the quality to High and the
# window to 90 s first (a bigger cap, where the old ring used the most memory). The prefs go back at the end.
#
# No key events are sent. Everything goes to the debug package; the release app is never touched.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; high=false; minutes=3; save=true
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    --high) high=true ;;
    --minutes) minutes="$2"; shift ;;
    --no-save) save=false ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME=verify-replay-memory
# Constants (debug package, prefs path), pass/fail counters and broadcast/pref helpers.
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

CHUNK_KB=4096            # ReplayRingBuffer.DEFAULT_CHUNK_BYTES
DEFAULT_WINDOW=30        # ScreenRecorderEngine.DEFAULT_REPLAY_WINDOW_SECONDS
SLACK=2                  # ReplayRingBuffer.DEFAULT_SLACK_US in seconds
CSV="$OUT_DIR/samples.csv"
PREFS_BACKUP="$OUT_DIR/command_panel.xml"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"; }
# Only the debug app's lines: the release build logs the same tags, and its clip paths must never be pulled or deleted.
log_tail() { adb logcat -d --pid="$(app_pid)" -s ReplayCapture:* ReplayBuffer:* AssistantService:* 2>/dev/null | tr -d '\r'; }
app_pid() { sh_dev pidof "$PKG"; }

# "total_pss java_pss dalvik_alloc" in kB, from one meminfo dump.
mem_row() {
  sh_dev dumpsys meminfo "$PKG" | awk '
    /^ *Dalvik Heap / { alloc = $(NF - 1) }
    /Java Heap:/ { java = $3 }
    /TOTAL PSS:/ { tot = $3 }
    END { printf "%s %s %s", tot + 0, java + 0, alloc + 0 }'
}
sample() {
  local label="$1" i="$2" row
  row="$(mem_row)"
  echo "$label,$i,$(echo "$row" | tr ' ' ',')" >> "$CSV"
  # To stderr: steady() is called inside $(...) and only its averages go to stdout.
  echo "  $label #$i: TOTAL PSS / Java PSS / Dalvik alloc = $(echo "$row" | awk '{ printf "%d / %d / %d MB", $1 / 1024, $2 / 1024, $3 / 1024 }')" >&2
  LAST_ROW="$row"
}
# Mean of three samples 5 s apart; prints "total java alloc".
steady() {
  local label="$1" a b c
  sample "$label" 1; a="$LAST_ROW"; sleep 5
  sample "$label" 2; b="$LAST_ROW"; sleep 5
  sample "$label" 3; c="$LAST_ROW"
  printf '%s\n%s\n%s\n' "$a" "$b" "$c" | awk '{ t += $1; j += $2; h += $3 } END { printf "%d %d %d", t / 3, j / 3, h / 3 }'
}
# ART runs a GC on SIGUSR1; run-as sends it as the app's own user (debug build only).
force_gc() { local pid; pid="$(app_pid)"; [ -n "$pid" ] && sh_dev run-as "$PKG" kill -10 "$pid"; sleep 3; }
set_replay() { sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SET_ENABLED" --ez enable "$1" -p "$PKG" >/dev/null; }

# Sets (or replaces) one pref in the stopped app's prefs file. $1 type (string|int), $2 name, $3 value.
put_pref() {
  local line
  if [ "$1" = string ]; then line="<string name=\"$2\">$3</string>"; else line="<int name=\"$2\" value=\"$3\" />"; fi
  # One string, single-quoted for the device shell, so the double quotes and angle brackets reach sed intact.
  sh_dev "run-as $PKG sed -i '/name=\"$2\"/d' $PREFS"
  # On its own line, so a later put_pref or pref() for another key never matches this one too.
  sh_dev "run-as $PKG sed -i 's|</map>|$line\\n</map>|' $PREFS"
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; summary; exit 1; fi
echo "  output: $OUT_DIR"
if $build; then
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null && pass "debug app built and installed" || { fail "build or install"; summary; exit 1; }
fi
check "service running" start_service

step "Back up the debug prefs"
sh_dev run-as "$PKG" cat "$PREFS" > "$PREFS_BACKUP"
if [ -s "$PREFS_BACKUP" ] && grep -q "</map>" "$PREFS_BACKUP"; then pass "prefs saved to $PREFS_BACKUP"; else fail "could not read $PREFS"; summary; exit 1; fi
made=()
cleanup() {
  step "Cleanup"
  set_replay false
  for f in "${made[@]}"; do sh_dev rm -f "'$f'"; echo "  removed $f"; done
  sleep 1
  # Stop the app first so it can't write the prefs back over the restore.
  sh_dev am force-stop "$PKG"
  adb push "$PREFS_BACKUP" /data/local/tmp/cp-replay-memory-prefs.xml >/dev/null &&
    sh_dev chmod 644 /data/local/tmp/cp-replay-memory-prefs.xml &&
    sh_dev run-as "$PKG" cp /data/local/tmp/cp-replay-memory-prefs.xml "$PREFS" &&
    echo "  prefs restored"
  sh_dev rm -f /data/local/tmp/cp-replay-memory-prefs.xml
  start_service >/dev/null
  summary
}
trap cleanup EXIT

if $high; then
  step "--high: quality High, 90 s window"
  sh_dev am force-stop "$PKG"
  put_pref string replay_bitrate high
  put_pref int replay_window_seconds 90
  check "service back up" start_service
fi
window="$(pref replay_window_seconds)"; window="${window:-$DEFAULT_WINDOW}"
quality="$(pref replay_bitrate)"; screen="$(pref replay_target)"
echo "  window: ${window}s, quality: ${quality:-balanced (default)}, screen: ${screen:-top (default)}"

step "Replay Buffer off"
set_replay false
broadcast HIDE_OVERLAY
sleep 3
echo "label,i,total_pss_kb,java_pss_kb,dalvik_alloc_kb" > "$CSV"
force_gc
off="$(steady off)"
read -r off_total off_java off_alloc <<< "$off"
note "off: TOTAL PSS $((off_total / 1024)) MB, Java PSS $((off_java / 1024)) MB, Dalvik alloc $((off_alloc / 1024)) MB"

step "Replay Buffer on, sampling every 15 s for $minutes min"
adb logcat -c
set_replay true
if wait_for 15 'log_tail | grep -q "replay capture armed"'; then
  armed="$(log_tail | grep -o 'replay capture armed.*' | tail -1)"
  pass "$armed"
else
  fail "no \"replay capture armed\" line (is root/Shizuku access granted to the debug app?)"; exit 1
fi
cap_mb="$(echo "$armed" | grep -oE 'cap=[0-9]+MB' | grep -oE '[0-9]+')"
target_mbps="$(echo "$armed" | grep -oE '@ [0-9]+Mbps' | grep -oE '[0-9]+')"
samples=$((minutes * 4))
for i in $(seq 1 "$samples"); do sleep 15; sample on "$i"; done
on="$(steady on-end)"
read -r on_total on_java on_alloc <<< "$on"
growth_kb=$((on_java - off_java))
note "on after $minutes min: TOTAL PSS $((on_total / 1024)) MB, Java PSS $((on_java / 1024)) MB, Dalvik alloc $((on_alloc / 1024)) MB"
note "Java PSS growth: $((growth_kb / 1024)) MB, arena cap: ${cap_mb:-?} MB, target bitrate: ${target_mbps:-?} Mbps"

live_kb=""
if $save; then
  step "Save one clip and check it covers the window"
  # #129: memory just before the save, then sampled as fast as meminfo allows (~200 ms apart) while it runs.
  SAVE_CSV="$OUT_DIR/save-samples.csv"
  echo "phase,ms,total_pss_kb,java_pss_kb,dalvik_alloc_kb" > "$SAVE_CSV"
  now_ms() { perl -MTime::HiRes=time -e 'printf "%d", time * 1000'; }
  for i in 1 2 3 4 5; do echo "before,$(now_ms),$(mem_row | tr ' ' ',')" >> "$SAVE_CSV"; perl -e 'select(undef,undef,undef,0.2)'; done
  STOP_FILE="$OUT_DIR/save-sampler.stop"; rm -f "$STOP_FILE"
  ( while [ ! -f "$STOP_FILE" ]; do
      echo "save,$(now_ms),$(mem_row | tr ' ' ',')" >> "$SAVE_CSV"
      perl -e 'select(undef,undef,undef,0.2)'
    done ) &
  sampler=$!
  adb logcat -c
  sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SAVE" -p "$PKG" >/dev/null
  wait_for 30 'log_tail | grep -qE "saved replay clip -> |replay save: error"'
  touch "$STOP_FILE"; wait "$sampler" 2>/dev/null
  path="$(log_tail | grep -oE 'saved replay clip -> .*' | tail -1 | sed 's/^saved replay clip -> //')"
  # Peaks in kB: before (Java PSS, Dalvik alloc) and during the save, and how many samples the save got.
  read -r pre_java pre_alloc save_java save_alloc save_n <<< "$(awk -F, '
    $1 == "before" { if ($4 > bj) bj = $4; if ($5 > ba) ba = $5 }
    $1 == "save" { n++; if ($4 > sj) sj = $4; if ($5 > sa) sa = $5 }
    END { printf "%d %d %d %d %d", bj, ba, sj, sa, n }' "$SAVE_CSV")"
  if [ -n "$path" ]; then
    made+=("$path")
    adb pull "$path" "$OUT_DIR/clip.mp4" >/dev/null 2>&1
    dur="$("$FFPROBE" -v error -show_entries format=duration -of csv=p=0 "$OUT_DIR/clip.mp4" 2>/dev/null)"
    bytes="$(wc -c < "$OUT_DIR/clip.mp4" | tr -d ' ')"
    clip_kb=$((bytes / 1024))
    alloc_inc=$((save_alloc - pre_alloc)); java_inc=$((save_java - pre_java))
    note "save: $save_n samples; Dalvik alloc peak +$((alloc_inc / 1024)) MB, Java PSS peak +$((java_inc / 1024)) MB over just before; clip $((clip_kb / 1024)) MB"
    # The old slice() copied the whole clip into the Java heap. Now a save costs a chunk copied on write, a new tail
    # chunk and the chunks evicted while it muxes: about 3 chunks, plus 2 MB of noise.
    save_bound_kb=$((3 * CHUNK_KB + 2048))
    if [ "$save_n" -lt 2 ]; then
      skip "the save finished before the sampler caught it (only $save_n samples): see $SAVE_CSV"
    else
      check "save-time Dalvik alloc increase $((alloc_inc / 1024)) MB <= $((save_bound_kb / 1024)) MB (3 chunks + 2 MB)" [ "$alloc_inc" -le "$save_bound_kb" ]
      if [ "$clip_kb" -gt "$save_bound_kb" ]; then
        check "save-time increase is well under the clip size ($((clip_kb / 1024)) MB)" [ "$alloc_inc" -lt $((clip_kb * 3 / 4)) ]
      else
        skip "the clip ($((clip_kb / 1024)) MB) is too small to tell a copy from a few chunks; try --high"
      fi
    fi
    if [ -n "$dur" ] && "$FFMPEG" -v error -i "$OUT_DIR/clip.mp4" -f null - 2>"$OUT_DIR/decode-errors.txt" && [ ! -s "$OUT_DIR/decode-errors.txt" ]; then
      pass "the clip decodes cleanly (${dur}s, $((bytes / 1024)) kB)"
    else
      fail "the clip doesn't decode cleanly (see $OUT_DIR/decode-errors.txt)"
    fi
    # #131: the stats line the save logged.
    stats="$(log_tail | grep -o 'replay stats:.*' | tail -1)"
    if [ -n "$stats" ]; then
      note "$stats"
      stat_val() { echo "$stats" | grep -oE " $1=[0-9]+" | head -1 | cut -d= -f2; }
      s_size="$(stat_val size)"; s_buffer="$(stat_val buffer)"; s_len="$(stat_val lengthUs)"; s_n="$(stat_val n)"
      check "stats size ${s_size:-?} = the pulled file's $bytes bytes" [ "${s_size:-x}" = "$bytes" ]
      check "stats sample count ${s_n:-?} >= 1" [ "${s_n:-0}" -ge 1 ]
      if [ -n "$dur" ] && [ -n "$s_len" ]; then
        check "stats length $(awk -v u="$s_len" 'BEGIN { printf "%.2f", u / 1e6 }')s ~ ffprobe ${dur}s (within 1 s)" \
          awk -v u="$s_len" -v d="$dur" 'BEGIN { x = u / 1e6 - d; if (x < 0) x = -x; exit !(x <= 1) }'
      fi
      stats_buffer_kb=$(( ${s_buffer:-0} / 1024 ))
    else
      fail "no \"replay stats:\" line after the save"
    fi
    # The clip starts at the keyframe at or before the window start, so it runs from window to window + 1 s.
    check "clip length ~ the ${window}s window (got ${dur:-?}s)" awk -v d="${dur:-0}" -v w="$window" 'BEGIN { exit !(d >= w - 0.5 && d <= w + 1.5) }'
    if [ -n "$dur" ]; then
      live_kb="$(awk -v b="$bytes" -v d="$dur" -v w="$window" -v s="$SLACK" 'BEGIN { printf "%d", b / d * (w + s) / 1024 }')"
      note "real bitrate: $(awk -v b="$bytes" -v d="$dur" 'BEGIN { printf "%.1f", b * 8 / d / 1000000 }') Mbps, so ~$((live_kb / 1024)) MB of live data for ${window}s + ${SLACK}s"
    fi
  else
    fail "no clip saved: $(log_tail | grep -o 'replay save: error.*' | tail -1)"
  fi
fi

step "Memory while armed"
if [ -n "${stats_buffer_kb:-}" ] && [ "$stats_buffer_kb" -gt 0 ]; then
  # The logged buffer memory is the ring's chunks; Java PSS growth adds the encoder's buffers and sampling noise.
  diff_kb=$((growth_kb - stats_buffer_kb)); [ "$diff_kb" -lt 0 ] && diff_kb=$((-diff_kb))
  check "stats buffer $((stats_buffer_kb / 1024)) MB ~ Java PSS growth $((growth_kb / 1024)) MB (within 2 chunks + 4 MB)" \
    [ "$diff_kb" -le $((2 * CHUNK_KB + 4096)) ]
fi
if [ -n "$live_kb" ]; then
  # Live data, the partly filled tail chunk, the partly evicted head chunk and one spare, plus 4 MB for the
  # encoder's own buffers and sampling noise.
  bound_kb=$((live_kb + 4 * CHUNK_KB))
  check "Java PSS growth $((growth_kb / 1024)) MB <= live data + chunks $((bound_kb / 1024)) MB" [ "$growth_kb" -le "$bound_kb" ]
else
  skip "no saved clip, so the live data is unknown (run without --no-save)"
fi
if [ -n "$cap_mb" ]; then
  cap_kb=$((cap_mb * 1024))
  if [ "$growth_kb" -lt $((cap_kb * 3 / 4)) ]; then
    pass "Java PSS growth $((growth_kb / 1024)) MB is well under the $cap_mb MB cap"
  elif [ -n "$live_kb" ] && [ "$live_kb" -ge $((cap_kb / 2)) ]; then
    skip "the encoder runs near its target, so the live data (~$((live_kb / 1024)) MB) is close to the $cap_mb MB cap; try --high"
  else
    fail "Java PSS growth $((growth_kb / 1024)) MB is close to the $cap_mb MB cap"
  fi
fi

step "Replay Buffer off again"
adb logcat -c
set_replay false
sleep 3
stopped="$(log_tail | grep -o 'replay capture stopped.*' | tail -1)"
[ -n "$stopped" ] && note "$stopped"
force_gc
back="$(steady off-after)"
read -r back_total back_java back_alloc <<< "$back"
note "off again: TOTAL PSS $((back_total / 1024)) MB, Java PSS $((back_java / 1024)) MB"
check "Java PSS back within 8 MB of the first off reading ($((off_java / 1024)) MB)" [ "$back_java" -le $((off_java + 8192)) ]

echo
echo "  Samples: $CSV"
echo "  Needs your eyes: play $OUT_DIR/clip.mp4 (if saved) and check it looks and sounds right from start to end."
