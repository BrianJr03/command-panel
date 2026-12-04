#!/usr/bin/env bash
# Verifies that Replay Buffer clips reach their target bitrate at a steady frame rate (#150), on the debug build.
#   scripts/verify-replay-bitrate.sh [--no-build] [--targets "top bottom both"] [--window 15] [--quality high]
#                                    [--fps 60] [--no-motion]
# Full-length check (#152): --quality high --window 90 (the combos the old 160 MB cap cut short); about 2.5 min per
# target. --quality sets replay_bitrate and --fps sets replay_fps (30 or 60, #93) for the run (the prefs go back at
# the end; without --fps the app's own setting is used). At 60 FPS the test video is 60 FPS too, average fps must be
# at least 55, and Both must be encoded at H.264 level 4.2. Compare the CPU / GPU lines of a 30 and a 60 run.
#
# For each screen target it stops the debug app, sets replay_target (and the window) in its prefs, brings the service
# back up and arms Replay Buffer with the REPLAY_SET_ENABLED broadcast, then prints ReplayCapture's "replay capture
# armed" line (size, target bitrate, rate mode, profile and level). Unless --no-motion, a high-motion test video plays
# in Gallery's movie player on the captured screen (the top one for Both), launched after the service so nothing covers
# it, and the player must be the focused window there (CBR can still undershoot on a static screen, so the bitrate check
# needs moving content). With --no-motion the screens stay as they are, which shows how a static screen records.
# While armed it samples the app's CPU and the GPU's busy time (the capture's cost). After the window fills, it saves
# a clip with REPLAY_SAVE, pulls it and checks the video track with ffprobe:
#   - video bitrate >= 70% of the target (from the quality pref), over the video track's own span,
#   - average fps >= 28 (the capture runs at 30), and no gap between frames over 3 frame intervals,
#   - the clip is at least the window setting minus 1 s, and the ring logged no "replay buffer capped" warning,
#   - the app's Java heap grew no more than the live data plus a few chunks while armed (TOTAL PSS is logged too),
#   - no MediaCodec / Codec2 errors in logcat (the Qualcomm filters' teardown noise aside), and no
#     "rejected the tuned format" fallback.
# Then it deletes the clip and turns Replay Buffer off. The prefs go back at the end.
#
# No key events are sent. Everything goes to the debug package; the release app's settings are never touched. Closing
# the player would take a key, so it is left open at the end for you to close.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; targets="top bottom both"; window=15; motion=true; set_quality=""; set_fps=""
while [ $# -gt 0 ]; do
  case "$1" in
    --no-build) build=false ;;
    --targets) targets="$2"; shift ;;
    --window) window="$2"; shift ;;
    --quality) set_quality="$2"; shift ;;
    --fps) set_fps="$2"; shift ;;
    --no-motion) motion=false ;;
    *) echo "unknown argument: $1" >&2; exit 2 ;;
  esac
  shift
done

BG_SCRIPT_NAME=verify-replay-bitrate
# Constants (debug package, prefs path), pass/fail counters and broadcast/pref helpers.
source scripts/lib/background-helpers.sh
mkdir -p "$OUT_DIR"

MIN_BITRATE_PCT=70
MOTION_DEV="/sdcard/Movies/cp-bitrate-motion.mp4"
PLAYER="com.android.gallery3d/.app.MovieActivity"
PREFS_BACKUP="$OUT_DIR/command_panel.xml"
RESULTS="$OUT_DIR/results.txt"

summary() { echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"; [ -f "$RESULTS" ] && cat "$RESULTS"; }
app_pid() { sh_dev pidof "$PKG"; }
# Only the debug app's lines: the release build logs the same tags, and its clip paths must never be pulled or deleted.
log_tail() { adb logcat -d --pid="$(app_pid)" -s ReplayCapture:* ReplayBuffer:* AssistantService:* StackedMirror:* 2>/dev/null | tr -d '\r'; }
# Codec errors from any process (the encoder runs in the vendor media process), since the last logcat clear. The
# Qualcomm encoder's pre-processing filters log errors on every normal stop (and their caps helper on every start),
# so those are left out.
codec_errors() {
  adb logcat -d -v brief '*:E' 2>/dev/null | tr -d '\r' |
    grep -E '^E/(MediaCodec|CCodec|CCodecBufferChannel|CCodecConfig|Codec2Client|ACodec|GraphicBufferSource|C2[A-Za-z]*|OMX[A-Za-z]*|QC2[A-Za-z]*)' |
    grep -vE 'QC2Filter.*\[(imgTxrFilter|cvpFilter)_[0-9]+\].*(Bad state to process stop|stop returned retval|FilterCore not available|release returned error)|QC2V4l2Driver.*Invalid device driver fd|QC2ImgTxrFilterCapsHelper.*Missing dependency|QC2Comp.*\[avcE_[0-9]+\].*non-existant input-index' || true
}
# "total_pss java_pss" in kB for the debug app, from one meminfo dump.
mem_row() {
  sh_dev dumpsys meminfo "$PKG" | awk '/Java Heap:/ { java = $3 } /TOTAL PSS:/ { tot = $3 } END { printf "%s %s", tot + 0, java + 0 }'
}
set_replay() { sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SET_ENABLED" --ez enable "$1" -p "$PKG" >/dev/null; }

# Sets (or replaces) one pref in the stopped app's prefs file. $1 type (string|int), $2 name, $3 value.
put_pref() {
  local line
  case "$1" in
    string) line="<string name=\"$2\">$3</string>" ;;
    boolean) line="<boolean name=\"$2\" value=\"$3\" />" ;;
    *) line="<int name=\"$2\" value=\"$3\" />" ;;
  esac
  sh_dev "run-as $PKG sed -i '/name=\"$2\"/d' $PREFS"
  sh_dev "run-as $PKG sed -i 's|</map>|$line\\n</map>|' $PREFS"
}

# ScreenRecorderEngine.recordingVideoBitRate at $FPS x the preset's scale, in bps. $1 target, $2 quality key.
target_bps() {
  local base scale
  if [ "$FPS" -ge 60 ]; then
    case "$1" in top) base=16000000 ;; bottom) base=14000000 ;; *) base=24000000 ;; esac
  else
    case "$1" in top) base=10000000 ;; bottom) base=8000000 ;; *) base=14000000 ;; esac
  fi
  case "$2" in high) scale=100 ;; low) scale=25 ;; *) scale=50 ;; esac
  echo $((base * scale / 100))
}

# The focused window on display $1.
focused_on() {
  sh_dev dumpsys window displays | awk -v d="mDisplayId=$1" '/Display: mDisplayId=/ { cur = $2 } cur == d && /mCurrentFocus=/ { print; exit }'
}
# The app's CPU (% of one core) and the GPU's busy % over $1 seconds, as "cpu gpu".
cost_over() {
  local pid g1 g2 cpu
  pid="$(app_pid)"
  g1="$(sh_dev cat /sys/class/kgsl/kgsl-3d0/gpubusy)"
  cpu="$(sh_dev top -b -q -n 2 -d "$1" -p "$pid" -o %CPU | tail -1 | xargs)"
  g2="$(sh_dev cat /sys/class/kgsl/kgsl-3d0/gpubusy)"
  # gpubusy is "busy total" cycles since the last read; the second read covers the interval.
  echo "${cpu:-?} $(echo "$g2" | awk '$2 > 0 { printf "%.1f", $1 * 100 / $2; exit } { print "?" }')"
}

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; summary; exit 1; fi
echo "  output: $OUT_DIR"
[ -x "$FFPROBE" ] || { fail "ffprobe not found at $FFPROBE (set FFMPEG)"; summary; exit 1; }
if $build; then
  ./gradlew -q :app:assembleDebug && adb install -r "$APP_APK" >/dev/null && pass "debug app built and installed" || { fail "build or install"; summary; exit 1; }
fi
check "service running" start_service
bottom="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
BOTTOM_ID="$(echo "$bottom" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
echo "  bottom display: ${BOTTOM_ID:-?}"

step "Back up the debug prefs"
sh_dev run-as "$PKG" cat "$PREFS" > "$PREFS_BACKUP"
if [ -s "$PREFS_BACKUP" ] && grep -q "</map>" "$PREFS_BACKUP"; then pass "prefs saved to $PREFS_BACKUP"; else fail "could not read $PREFS"; summary; exit 1; fi
made=()
motion_uri=""
cleanup() {
  step "Cleanup"
  set_replay false
  for f in "${made[@]}"; do sh_dev rm -f "'$f'"; echo "  removed $f"; done
  sleep 1
  # Stop the app first so it can't write the prefs back over the restore.
  sh_dev am force-stop "$PKG"
  adb push "$PREFS_BACKUP" /data/local/tmp/cp-replay-bitrate-prefs.xml >/dev/null &&
    sh_dev chmod 644 /data/local/tmp/cp-replay-bitrate-prefs.xml &&
    sh_dev run-as "$PKG" cp /data/local/tmp/cp-replay-bitrate-prefs.xml "$PREFS" &&
    echo "  prefs restored"
  sh_dev rm -f /data/local/tmp/cp-replay-bitrate-prefs.xml
  start_service >/dev/null
  if [ -n "$motion_uri" ]; then
    sh_dev rm -f "$MOTION_DEV"
    sh_dev am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MOTION_DEV" >/dev/null
    echo "  test video removed; Gallery's movie player may still be open, close it by hand"
  fi
  summary
}
trap cleanup EXIT

quality="${set_quality:-$(pref replay_bitrate)}"; quality="${quality:-balanced}"
# ScreenRecorderEngine.normalizeReplayFps: 30 or 60, anything else is 30.
FPS="${set_fps:-$(pref replay_fps)}"; [ "$FPS" = 60 ] || FPS=30
if [ "$FPS" = 60 ]; then MIN_AVG_FPS=55; else MIN_AVG_FPS=28; fi
echo "  quality: $quality, window: ${window}s, fps: $FPS, motion: $motion"

if $motion; then
  step "Test video"
  # Full-frame noise over a moving pattern: hard to compress, so the encoder needs its whole budget.
  # Longer than one target's capture (the window plus about 30 s of arming and saving).
  [ -s "$OUT_DIR/motion.mp4" ] || "$FFMPEG" -v error -y -f lavfi -i "testsrc2=s=640x360:r=$FPS:d=$((window + 45))" -vf "noise=alls=60:allf=t+u" \
    -c:v libx264 -preset ultrafast -crf 23 -pix_fmt yuv420p "$OUT_DIR/motion.mp4"
  adb push "$OUT_DIR/motion.mp4" "$MOTION_DEV" >/dev/null &&
    sh_dev am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$MOTION_DEV" >/dev/null
  sleep 2
  id="$(sh_dev content query --uri content://media/external/video/media --projection _id \
    --where "_display_name=\'$(basename "$MOTION_DEV")\'" | grep -oE '_id=[0-9]+' | head -1 | cut -d= -f2)"
  if [ -n "$id" ]; then
    motion_uri="content://media/external/video/media/$id"
    pass "test video at $motion_uri"
  else
    fail "the test video isn't in MediaStore"; exit 1
  fi
fi
# Whether the player is the focused window on $PLAY_DISPLAY (read first: grep -q closing the pipe early would trip pipefail).
player_focused() { local f; f="$(focused_on "$PLAY_DISPLAY")"; [[ "$f" == *"${PLAYER%%/*}"* ]]; }
# Plays the test video on display $1 in a fresh player task (it runs a minute, longer than one target takes), and
# succeeds once the player is the focused window there.
play_on() {
  sh_dev am start -n "$PLAYER" --display "$1" -f 0x10008000 -a android.intent.action.VIEW -d "$motion_uri" \
    -t video/mp4 --grant-read-uri-permission >/dev/null
  PLAY_DISPLAY="$1"
  wait_for 8 player_focused
}

for target in $targets; do
  step "Target: $target"
  set_replay false
  sh_dev am force-stop "$PKG"
  put_pref string replay_target "$target"
  put_pref int replay_window_seconds "$window"
  # Off until the script arms it, so the service doesn't arm on start (before the log is cleared) when it was on.
  put_pref boolean replay_enabled false
  [ -n "$set_quality" ] && put_pref string replay_bitrate "$set_quality"
  [ -n "$set_fps" ] && put_pref int replay_fps "$FPS"
  check "service back up" start_service
  broadcast HIDE_OVERLAY

  scene="static"
  if $motion; then
    display=0; [ "$target" = bottom ] && display="$BOTTOM_ID"
    if play_on "$display"; then
      scene="motion"; pass "$target: player focused on display $display: $(focused_on "$display" | xargs)"
    else
      fail "$target: the player isn't focused on display $display ($(focused_on "$display" | xargs))"; continue
    fi
    sleep 2
  fi
  read -r idle_cpu idle_gpu <<< "$(cost_over 4)"
  read -r pss_off java_off <<< "$(mem_row)"

  adb logcat -c
  set_replay true
  if wait_for 15 'log_tail | grep -q "replay capture armed"'; then
    armed="$(log_tail | grep -o 'replay capture armed.*' | tail -1)"
    pass "$armed"
  else
    fail "$target: no \"replay capture armed\" line (is root/Shizuku access granted to the debug app?)"
    continue
  fi
  mode="$(echo "$armed" | grep -oE 'rate=[A-Za-z0-9]+' || echo 'rate=?')"
  level="$(echo "$armed" | grep -oE 'profile=(High level=[0-9.]+|default)' || echo 'profile=?')"
  check "$target: armed at ${FPS} fps" sh -c "echo '$armed' | grep -q ' fps=$FPS,'"
  # 1280x1440 at 60 fps is over level 4.1's macroblock rate (#150).
  if [ "$target" = both ] && [ "$FPS" = 60 ]; then
    check "$target: H.264 level 4.2 at 60 fps ($level)" sh -c "echo '$level' | grep -q 'level=4.2'"
  fi

  sleep 3
  read -r cap_cpu cap_gpu <<< "$(cost_over 5)"
  note "$target ($scene): app CPU ${idle_cpu}% -> ${cap_cpu}% armed, GPU busy ${idle_gpu}% -> ${cap_gpu}%"
  # largeHeap (#152): the Thor's heapsize is 512m, so the app's heap limit must be about that, not the 256m default.
  heap_max="$(echo "$armed" | grep -oE 'heapMax=[0-9]+' | cut -d= -f2)"
  check "$target: heap limit ${heap_max:-?} MB >= 500 MB (largeHeap)" [ "${heap_max:-0}" -ge 500 ]
  capped="$(log_tail | grep -o 'replay buffer capped.*' | tail -1)"
  if [ -n "$capped" ]; then fail "$target: $capped"; else pass "$target: the ring fits the whole ${window}s window (no cap warning)"; fi
  # The window plus keyframe slack, plus a little.
  sleep $((window - 4))
  # Memory held while armed, with the window full (#152, #126).
  read -r pss_on java_on <<< "$(mem_row)"
  # Still the player in front at save time (motion runs).
  if [ "$scene" = motion ] && ! PLAY_DISPLAY="$display" player_focused; then
    fail "$target: the player lost focus during the capture ($(focused_on "$display" | xargs))"
  fi
  adb logcat -c
  sh_dev am broadcast -a "$ACTION_PREFIX.REPLAY_SAVE" -p "$PKG" >/dev/null
  wait_for 30 'log_tail | grep -qE "saved replay clip -> |replay save: error"'
  path="$(log_tail | grep -oE 'saved replay clip -> .*' | tail -1 | sed 's/^saved replay clip -> //')"
  save_err="$(log_tail | grep -o 'replay save: error.*' | tail -1)"
  set_replay false
  sleep 1
  errs="$(codec_errors)"
  rejected="$(log_tail | grep 'rejected the tuned format' || true)"
  if [ -z "$errs" ] && [ -z "$rejected" ]; then
    pass "$target: no codec errors in logcat"
  else
    echo "$errs$rejected" > "$OUT_DIR/codec-errors-$target.txt"
    fail "$target: codec errors (see $OUT_DIR/codec-errors-$target.txt): $(echo "$errs$rejected" | head -2 | tr '\n' ' ')"
  fi
  if [ -z "$path" ]; then
    fail "$target: no clip saved: $save_err"
    echo "$target $scene | $mode $level | no clip ($save_err) | CPU ${cap_cpu}% GPU ${cap_gpu}%" >> "$RESULTS"
    continue
  fi
  made+=("$path")
  clip="$OUT_DIR/clip-$target-$scene.mp4"
  adb pull "$path" "$clip" >/dev/null 2>&1

  # Video packets only: "pts size flags" per frame.
  "$FFPROBE" -v error -select_streams v:0 -show_entries packet=pts_time,size,flags -of csv=p=0 "$clip" |
    tr ',' ' ' | sort -g > "$OUT_DIR/packets-$target-$scene.txt"
  # frames, span (s, first to last frame plus one interval), bps over that span, longest gap (ms), keyframes.
  read -r frames span br gap keys <<< "$(awk -v fps="$FPS" '
    { n++; b += $2; if (NR > 1 && $1 - p > g) g = $1 - p; if (NR == 1) f = $1; p = $1; if ($3 ~ /K/) k++ }
    END { s = p - f + 1 / fps; if (n == 0) s = 0; printf "%d %.2f %d %d %d", n, s, (s > 0 ? b * 8 / s : 0), g * 1000, k }' \
    "$OUT_DIR/packets-$target-$scene.txt")"
  want="$(target_bps "$target" "$quality")"
  fps="$(awk -v f="$frames" -v s="$span" 'BEGIN { if (s > 0) printf "%.1f", f / s; else print 0 }')"
  mbps="$(awk -v b="$br" 'BEGIN { printf "%.2f", b / 1e6 }')"; want_mbps="$(awk -v b="$want" 'BEGIN { printf "%.1f", b / 1e6 }')"
  note "$target ($scene): $frames frames over ${span}s, $fps fps, $mbps Mbps (target $want_mbps), longest gap ${gap} ms, $keys keyframes"
  echo "$target $scene | $mode $level | $mbps/$want_mbps Mbps | $fps fps | gap ${gap} ms | span ${span}s | keys $keys | CPU ${idle_cpu}->${cap_cpu}% GPU ${idle_gpu}->${cap_gpu}% | PSS $((pss_off / 1024))->$((pss_on / 1024)) MB" >> "$RESULTS"

  bitrate_ok=$(awk -v b="$br" -v w="$want" -v p="$MIN_BITRATE_PCT" 'BEGIN { print (b * 100 >= w * p) ? 1 : 0 }')
  if [ "$bitrate_ok" = 1 ]; then
    pass "$target: bitrate >= ${MIN_BITRATE_PCT}% of the target"
  elif [ "$scene" = motion ]; then
    fail "$target: bitrate under ${MIN_BITRATE_PCT}% of the target"
  else
    skip "$target: bitrate under ${MIN_BITRATE_PCT}% of the target on a static screen"
  fi
  check "$target: average fps $fps >= $MIN_AVG_FPS" awk -v f="$fps" -v m="$MIN_AVG_FPS" 'BEGIN { exit !(f >= m) }'
  check "$target: longest frame gap ${gap} ms <= 3 frame intervals" [ "${gap:-9999}" -le $((3 * 1000 / FPS + 1)) ]
  # A frame from the middle of the clip must show the screen, not black (a mirror that never sent a frame).
  "$FFMPEG" -v error -y -ss "$(awk -v s="$span" 'BEGIN { printf "%.2f", s / 2 }')" -i "$clip" -frames:v 1 "$OUT_DIR/mid-$target-$scene.png"
  # Brightest luma in the frame: black is 16 (limited range); any text or icon on screen lifts it well past 40.
  luma="$("$FFPROBE" -v error -f lavfi -i "movie=$OUT_DIR/mid-$target-$scene.png,signalstats" \
    -show_entries frame_tags=lavfi.signalstats.YMAX -of csv=p=0 | head -1 | cut -d. -f1)"
  check "$target: the middle frame isn't black (max luma ${luma:-?}, $OUT_DIR/mid-$target-$scene.png)" [ "${luma:-0}" -ge 40 ]
  check "$target: clip is at least the ${window}s setting minus 1 s (${span}s)" awk -v s="$span" -v w="$window" 'BEGIN { exit !(s >= w - 1) }'
  # The ring holds the live data (real bitrate x (window + 2 s slack)) plus about two 4 MB chunks; allow 4 chunks plus
  # 8 MB for the encoder's buffers and sampling noise.
  java_growth=$((java_on - java_off))
  live_kb="$(awk -v b="$br" -v w="$window" 'BEGIN { printf "%d", b / 8 * (w + 2) / 1024 }')"
  bound_kb=$((live_kb + 4 * 4096 + 8192))
  note "$target ($scene): armed and full: TOTAL PSS $((pss_off / 1024)) -> $((pss_on / 1024)) MB, Java heap PSS +$((java_growth / 1024)) MB, live data ~$((live_kb / 1024)) MB"
  check "$target: Java heap growth $((java_growth / 1024)) MB <= live data + 4 chunks + 8 MB ($((bound_kb / 1024)) MB)" \
    [ "$java_growth" -le "$bound_kb" ]
done

echo
echo "  Clips: $OUT_DIR/clip-*.mp4"
echo "  Needs your eyes: play the clips and check they look sharp and smooth."
