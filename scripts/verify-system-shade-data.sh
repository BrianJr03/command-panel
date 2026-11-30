#!/usr/bin/env bash
# Verifies #117 on the debug build: the System Shade's notification listener and data (no UI; that's #3 / #4).
#   scripts/verify-system-shade-data.sh [--no-build] [--no-install] [--clear]
#
# Debug build only (jr.brian.commandpannel.debug). It turns System Shade on in the debug build's prefs, shows and hides
# the panel with broadcasts, posts test notifications from the shell, and reads the state through the debug-only
# DEBUG_SHADE broadcast (needs DUMP, so adb only), which logs one "SystemShade: dump ..." line.
# No keys or touches are sent. The only top-screen action is starting the debug companion to bring its service up, and
# only after checking that the release Command Panel doesn't have focus there. At the end the prefs file is put back
# and, if the listener wasn't allowed before the run, its access is taken back.
# Checks:
#   - with the shade on, the listener is allowed and live in `dumpsys notification`;
#   - with the panel shown, three posted notifications raise the logged count by three (or reach the 50 cap), in one
#     coalesced read or a few, not one per post;
#   - with the panel hidden, a post doesn't trigger a read ("notifications n=" stays quiet);
#   - when a media session is active, play/pause through the shade flips its state in `dumpsys media_session` (and
#     flips it back). With no session, SKIP: start any player first to cover it.
#   - with --clear only: Clear all removes every clearable notification (it clears your real ones too).
#   - with the shade off again, the access Command Panel granted is taken back.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true; install=true; clear=false
for arg in "$@"; do
  case "$arg" in
    --no-build) build=false ;;
    --no-install) install=false ;;
    --clear) clear=true ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

BG_SCRIPT_NAME=verify-system-shade-data
# shellcheck source=lib/background-helpers.sh
source scripts/lib/background-helpers.sh

LISTENER="$PKG/jr.brian.commandpannel.service.ShadeListenerService"
TAG_PREFIX="cpshade$$"

shade() { broadcast DEBUG_SHADE --es op "$1"; sleep 0.8; }
# The last "SystemShade: dump" line's value for $1 (enabled, access, live, listener, n, pkg, playing).
dump_value() {
  adb logcat -d -s SystemShade:I 2>/dev/null | tr -d '\r' | grep 'dump ' | tail -1 | grep -oE "$1=[^ ]*" | cut -d= -f2
}
# A fresh dump: waits for a new dump line, so a stale one from before a restart can't answer (right after a start the
# app may still be registering its debug receiver). The broadcast is sent again each second until one comes.
dump_count() { adb logcat -d -s SystemShade:I 2>/dev/null | grep -c 'dump '; }
dump_now() {
  local c0 i; c0="$(dump_count)"
  for i in 1 2 3 4 5 6; do
    shade dump
    [ "$(dump_count)" -gt "$c0" ] && { dump_value "$1"; return; }
    sleep 1
  done
}
# Reads only: the debug dump line also says "notifications n=", so it is left out of the count.
reads_logged() { adb logcat -d -s SystemShade:I 2>/dev/null | tr -d '\r' | grep -v 'dump ' | grep -c 'notifications n=' ; }
listener_allowed() { sh_dev settings get secure enabled_notification_listeners | tr ':' '\n' | grep -qx "$LISTENER"; }
listener_live() { sh_dev dumpsys notification | grep -A10 'Live notification listeners' | grep -q "$LISTENER"; }
# The state of the first session listed in `dumpsys media_session`, as the PlaybackState int.
session_state() { sh_dev dumpsys media_session | grep -oE 'state=PlaybackState \{state=[0-9]+' | head -1 | grep -oE '[0-9]+$'; }

set_shade_pref() {
  sh_dev am force-stop "$PKG"
  sleep 1
  sh_dev "run-as $PKG sed -i -e '/name=\"system_shade_enabled\"/d' \
    -e 's|</map>|    <boolean name=\"system_shade_enabled\" value=\"$1\" />\n</map>|' $PREFS"
  # Allowed, the notification listener is bound again within a second of a force-stop, so the process may be
  # back with the old prefs in memory: stop it again so the next start reads the file.
  sh_dev am force-stop "$PKG"
  [ "$(pref system_shade_enabled)" = "$1" ]
}

start_guarded() { guard_focus; start_service; }

step "Device"
if ! adb get-state >/dev/null 2>&1; then fail "no device connected"; echo; echo "$passes passed, $fails failed, $skips skipped"; exit 1; fi
echo "  output: $OUT_DIR"
if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; exit 1; }; fi
if $install; then check "debug app installed" sh -c "adb install -r '$APP_APK' >/dev/null"; fi
bottom="$(sh_dev dumpsys display | grep -oE "type=EXTERNAL, valid=true, isActive=true, displayId=[0-9]+, uniqueId='local:[0-9]+'" | head -1)"
BOTTOM_ID="$(echo "$bottom" | grep -oE 'displayId=[0-9]+' | cut -d= -f2)"
[ -n "$BOTTOM_ID" ] || { fail "no bottom display found"; exit 1; }

saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
allowed_before=false; listener_allowed && allowed_before=true
# The test notifications are canceled at the end by force-stopping com.android.shell (its own notifications only),
# and only when the shell had none before the run.
shell_notifications() { sh_dev dumpsys notification --noredact | grep -c "NotificationRecord(.*pkg=com.android.shell"; }
shell_before="$(shell_notifications)"
echo "  listener allowed before: $allowed_before"

restore() {
  step "Restore"
  broadcast HIDE_OVERLAY
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-shade-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-shade-prefs.xml "$PREFS"
  # Allowed, the notification listener is bound again within a second of a force-stop, so the process may be
  # back with the old prefs in memory: stop it again so the next start reads the file.
  sh_dev am force-stop "$PKG"
  sh_dev rm /data/local/tmp/verify-shade-prefs.xml
  if ! $allowed_before; then sh_dev cmd notification disallow_listener "$LISTENER"; fi
  if [ "$shell_before" -eq 0 ] && [ "$(shell_notifications)" -gt 0 ]; then
    sh_dev am force-stop com.android.shell; sleep 1.5
    echo "  test notifications canceled ($(shell_notifications) shell notifications left)"
  fi
  start_guarded && echo "  service restarted"
}
trap restore EXIT

step "Shade on: access and listener"
check "system_shade_enabled saved as true" set_shade_pref true
adb logcat -c 2>/dev/null
check "service running" start_guarded
check "listener allowed (dumpsys notification)" wait_for 15 listener_allowed
check "listener live (dumpsys notification)" wait_for 15 listener_live
check "repository reports access GRANTED" test "$(dump_now access)" = GRANTED

step "Notifications while the panel shows"
broadcast SHOW_OVERLAY
wait_for 8 '[ "$(panel_windows)" -ge 1 ]' || fail "the debug panel didn't show"
sleep 1.5
before="$(dump_now n)"; before="${before:-0}"
reads_before="$(reads_logged)"
# One quoted string for the device shell, or the title's words split into the tag (and every post replaces the last).
# All three in one device shell call, so they land inside one throttle window (300 ms), not one adb round trip apart.
sh_dev "for i in 1 2 3; do cmd notification post -t \"Shade test \$i\" $TAG_PREFIX-\$i 'Posted by verify-system-shade-data'; done" >/dev/null
sleep 1.5
after="$(dump_now n)"; after="${after:-0}"
note "notifications before=$before after=$after"
expected=$((before + 3)); [ "$expected" -gt 50 ] && expected=50
check "count rose by three ($before to $after)" test "$after" -eq "$expected"
reads=$(( $(reads_logged) - reads_before ))
note "reads for 3 posts: $reads"
check "burst coalesced (reads $reads, at most 2)" test "$reads" -le 2

step "Notifications while the panel is hidden"
broadcast HIDE_OVERLAY
wait_for 8 '[ "$(panel_windows)" -eq 0 ]'
sleep 1
check "repository not live while hidden" test "$(dump_now live)" = false
reads_before="$(reads_logged)"
sh_dev "cmd notification post -t 'Shade test hidden' '$TAG_PREFIX-hidden' 'Posted while hidden'" >/dev/null
sleep 1.5
check "no read while hidden" test "$(reads_logged)" -eq "$reads_before"
broadcast SHOW_OVERLAY
wait_for 8 '[ "$(panel_windows)" -ge 1 ]'
sleep 1.5
shown="$(dump_now n)"
expected=$((after + 1)); [ "$expected" -gt 50 ] && expected=50
check "read once on show ($shown, expected $expected)" test "${shown:-0}" -eq "$expected"

step "Media transport"
state0="$(session_state)"
pkg="$(dump_now pkg)"
if [ -z "$state0" ] || [ "$pkg" = "null" ] || [ -z "$pkg" ]; then
  skip "no media session on the card (start a player and run again)"
else
  note "media card: $pkg, session state $state0"
  shade playpause; sleep 1.5
  state1="$(session_state)"
  check "play/pause changed the session state ($state0 to $state1)" test "$state1" != "$state0"
  shade playpause; sleep 1.5
  state2="$(session_state)"
  check "second play/pause restored it ($state2)" test "$state2" = "$state0"
fi

if $clear; then
  step "Clear all"
  shade clear; sleep 1.5
  left="$(dump_now n)"
  note "after Clear all: $left left (ongoing ones stay)"
  check "test notifications cleared" sh -c "! adb shell dumpsys notification --noredact 2>/dev/null | grep -q '$TAG_PREFIX'"
fi

step "Shade off: access taken back"
broadcast HIDE_OVERLAY
check "system_shade_enabled saved as false" set_shade_pref false
check "service running" start_guarded
check "repository reports enabled=false" test "$(dump_now enabled)" = false
check "notification list empty" test "$(dump_now n)" = 0
if $allowed_before; then
  skip "access was allowed by hand before the run, so it stays"
else
  # The startup grant step takes back the access Command Panel gave once the shade is off.
  check "listener no longer allowed" wait_for 15 '! listener_allowed'
fi

echo
echo "Done: $passes passed, $fails failed, $skips skipped. Output in $OUT_DIR"
[ "$fails" -eq 0 ]
