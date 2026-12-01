#!/usr/bin/env bash
# Verifies that the still background image gives its memory back (#130), on the debug build.
#   scripts/verify-trim-memory.sh [--no-build] [--no-idle] [--no-companion]
#
# A still background is a hardware bitmap (about 5 MB of GPU memory, "EGL mtrack" in `dumpsys meminfo`) that the app
# caches so the panel reopens without decoding again. The cache now drops it when Android asks for memory
# (onTrimMemory, RUNNING_LOW and up) and a minute after the panel hides, then runs a GC and draws one off-screen frame
# (GpuCacheFlush) so the render thread lets go of the buffer. This script:
#   - backs up the prefs, sets a red still image (Animated backgrounds off) and restarts the app for an empty cache;
#     with --no-companion it then closes the debug companion's task (am stack remove), as when only the service runs;
#   - shows and hides the panel: EGL mtrack goes up by about 5 MB and stays up (the cache holds the image); shows it
#     again at once and logs the time to its first frame from the cache;
#   - `am send-trim-memory ... RUNNING_LOW` (shell may send it to a debuggable app): the "still cache dropped (trim)"
#     and "render thread flushed" log lines, and EGL mtrack back near the baseline;
#   - shows the panel again: the image still draws (left edge red), decoded again (no 0x0 decode), and logs the decode
#     and first-frame times;
#   - a trim while the panel is shown (RUNNING_CRITICAL): the image stays on screen (still red), and once the panel
#     hides, the memory goes back within a few seconds;
#   - unless --no-idle: shows and hides once more and waits 70 s: the "(idle)" drop and EGL back near the baseline.
# Each step's TOTAL PSS, Native Heap, Graphics and EGL mtrack go to $OUT_DIR/samples.csv. The prefs file goes back at the end.
#
# No key events are sent. Everything goes to the debug package (jr.brian.commandpannel.debug); the release app is never
# touched. The image is checked by the screenshots' edge color; the screenshots are in $OUT_DIR to look at by eye.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; idle=true; companion=true
for arg in "$@"; do
  case "$arg" in
    --no-build) build=false ;;
    --no-idle) idle=false ;;
    --no-companion) companion=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

BG_SCRIPT_NAME=verify-trim-memory
# Constants, pass/fail counters and the adb, log, panel, screenshot and test-image helpers.
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

CSV="$OUT_DIR/samples.csv"
# The image at panel size is 1240x1080x4 bytes (about 5.2 MB); counts as "up" past 4 MB and "back" within 1.5 MB.
UP_KB=4000
BACK_KB=1500

# One `dumpsys meminfo` of the debug app as "total_pss native graphics egl" (kB), also appended to the CSV under $1.
MEM_TOTAL=0; MEM_NATIVE=0; MEM_GFX=0; MEM_EGL=0
sample() {
  local m row
  m="$(sh_dev dumpsys meminfo "$PKG")"
  row="$(printf '%s\n' "$m" | awk '
    /EGL mtrack/ { egl = $3 }
    /Native Heap:/ { nat = $3 }
    /Graphics:/ { gfx = $2 }
    /TOTAL PSS:/ { tot = $3 }
    END { printf "%s %s %s %s", tot + 0, nat + 0, gfx + 0, egl + 0 }')"
  read -r MEM_TOTAL MEM_NATIVE MEM_GFX MEM_EGL <<< "$row"
  echo "$1,$MEM_TOTAL,$MEM_NATIVE,$MEM_GFX,$MEM_EGL" >> "$CSV"
  note "$1: TOTAL PSS $MEM_TOTAL kB, Native Heap $MEM_NATIVE kB, Graphics $MEM_GFX kB, EGL mtrack $MEM_EGL kB"
}
# Waits a moment for a GC's cleanup to run, then samples.
settle_sample() { sleep 3; sample "$1"; }
egl_up() { [ $((MEM_EGL - BASE_EGL)) -ge "$UP_KB" ]; }
egl_back() { [ $((MEM_EGL - BASE_EGL)) -le "$BACK_KB" ]; }
trim() { sh_dev am send-trim-memory "$PKG" "$1"; }
dropped() { log_has "still cache dropped [0-9]+ \\($1\\)"; }
flushed() { adb logcat -d -s GpuCacheFlush:* 2>/dev/null | grep -q "render thread flushed"; }
# "<first frame ms> <decode ms or ->" from the "still shown ... N ms after load start" and "still decoded ... in N ms"
# lines since the last log_clear.
open_times() {
  log_read
  local shown decoded
  shown="$(echo "$LOG" | grep "still shown" | tail -1 | grep -oE '[0-9]+ ms after' | awk '{print $1}')"
  decoded="$(echo "$LOG" | grep "still decoded" | tail -1 | grep -oE 'in [0-9]+ ms' | awk '{print $2}')"
  echo "${shown:-?} ${decoded:--}"
}
red_shown() { shot "$1"; local rgb; rgb="$(edge_rgb "$1" left)"; echo "  left edge RGB: $rgb"; is_red "$rgb"; }

# --- setup ----------------------------------------------------------------------------------------------------------

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; echo; echo "$passes passed, $fails failed, $skips skipped"; exit 1; fi
echo "  output: $OUT_DIR"
[ -x "$FFMPEG" ] || { fail "ffmpeg not found at $FFMPEG (set FFMPEG)"; exit 1; }
if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; exit 1; }; fi
check "debug app installed" sh -c "adb install -r '$APP_APK' >/dev/null"
check "service running" start_service
bottom="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
BOTTOM_ID="$(echo "$bottom" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
BOTTOM_PHYSICAL="$(echo "$bottom" | grep -oE "local:[0-9]+" | cut -d: -f2)"
[ -n "$BOTTOM_ID" ] || { fail "no bottom display found"; exit 1; }
echo "  bottom: display $BOTTOM_ID ($BOTTOM_PHYSICAL)"
echo "label,total_pss_kb,native_heap_kb,graphics_kb,egl_mtrack_kb" > "$CSV"

# Saved so the end of the run puts the user's look, tile state and prefs back.
saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
saved_look="$(pref overlay_look)"
cleanup() {
  step "Restore"
  broadcast HIDE_OVERLAY
  # Removes the image and deletes its files, then puts the whole prefs file back.
  broadcast DEBUG_BACKGROUND --ez clear true --es look "$saved_look"
  sleep 2
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-trim-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-trim-prefs.xml "$PREFS"
  sh_dev rm -rf /data/local/tmp/verify-trim-prefs.xml "$DEV_DIR"
  start_service && echo "  service restarted, look: $(pref overlay_look)"
  echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"
}
trap cleanup EXIT
hide_panel
check "test images made and pushed" make_images
broadcast DEBUG_BACKGROUND --es look AURORA_GLASS
sleep 1
name="$(seed red.png off)"
check "red.png set as a still background ($name)" test -n "$name"
if [ "$(tile_pref)" = false ]; then press_tile; fi
check "Background image tile is on" test "$(tile_pref)" = true

# A fresh process, so the cache starts empty.
sh_dev am force-stop "$PKG"
check "service restarted (empty cache)" start_service
hide_panel
if ! $companion; then
  for t in $(sh_dev am stack list | grep "$PKG/" | grep -oE 'taskId=[0-9]+' | cut -d= -f2); do sh_dev am stack remove "$t"; done
  sleep 3
  check "debug companion closed, service still up" service_up
fi
sleep 3
sample "baseline (fresh process, panel never shown)"
BASE_EGL="$MEM_EGL"

# --- the cache holds the image after the panel hides ------------------------------------------------------------------

step "Show and hide: the cache keeps the image"
show_panel
check "panel shown, image draws" red_shown shown-1
sample "panel shown"
hide_panel
sample "panel hidden (cached)"
check "EGL mtrack up by about 5 MB while cached (+$((MEM_EGL - BASE_EGL)) kB)" egl_up
log_clear
show_panel
read -r t_shown t_dec <<< "$(open_times)"
note "reopen from the cache: first frame ${t_shown} ms after load start (decode: ${t_dec})"
check "reopened from the cache (no decode)" test "$t_dec" = "-"
hide_panel

# --- RUNNING_LOW drops it ---------------------------------------------------------------------------------------------

step "send-trim-memory RUNNING_LOW"
log_clear
trim RUNNING_LOW
check "the cache dropped the image (trim)" wait_for 5 'dropped trim'
check "the render thread was flushed" wait_for 5 flushed
settle_sample "after RUNNING_LOW"
check "EGL mtrack back near the baseline (+$((MEM_EGL - BASE_EGL)) kB)" egl_back

step "Show again: the image decodes again"
log_clear
show_panel
check "image still draws after the trim" red_shown shown-2
read -r t_shown t_dec <<< "$(open_times)"
note "reopen after a drop: first frame ${t_shown} ms after load start (decode ${t_dec} ms)"
no_zero_decode() { ! echo "$LOG" | grep -q "still decoded 0x0"; }
check "no 0x0 decode on open" no_zero_decode
sample "panel shown again"

# --- a trim while shown never blanks the panel -------------------------------------------------------------------------

step "send-trim-memory RUNNING_CRITICAL while the panel is shown"
log_clear
trim RUNNING_CRITICAL
if wait_for 5 'dropped trim'; then
  pass "the cache let go of the image (trim, while shown)"
  sleep 1
  check "the panel still shows the image" red_shown shown-during-trim
  log_clear
  hide_panel
  # The panel's own reference goes with it: the memory follows about 2 s after the hide.
  check "dropped soon after the hide" wait_for 8 'dropped idle'
  settle_sample "hidden after a trim while shown"
  check "EGL mtrack back near the baseline (+$((MEM_EGL - BASE_EGL)) kB)" egl_back
else
  # Android ignores a level no higher than the last one it sent until memory is normal again.
  skip "RUNNING_CRITICAL not delivered (no trim log line); the trim-while-shown case wasn't checked"
  hide_panel
fi

# --- the idle drop a minute after the panel hides ----------------------------------------------------------------------

if $idle; then
  step "Idle drop: a minute after the panel hides"
  show_panel
  check "image draws" red_shown shown-3
  log_clear
  hide_panel
  sample "panel hidden (cached, idle countdown)"
  check "EGL mtrack up while cached (+$((MEM_EGL - BASE_EGL)) kB)" egl_up
  sleep 50
  no_drop_yet() { ! dropped idle; }
  check "still cached 50 s after the hide" no_drop_yet
  check "dropped about 60 s after the hide (idle)" wait_for 20 'dropped idle'
  settle_sample "70 s after the hide"
  check "EGL mtrack back near the baseline (+$((MEM_EGL - BASE_EGL)) kB)" egl_back
  show_panel
  check "image draws after the idle drop" red_shown shown-4
  hide_panel
else
  skip "idle drop (--no-idle)"
fi
