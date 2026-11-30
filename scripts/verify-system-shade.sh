#!/usr/bin/env bash
# Verifies System Shade (#116 to #118), the umbrella check.
#   scripts/verify-system-shade.sh [static|settings|device|all] [--install] [--no-build]
#
# settings  Only this script's own device part (the companion's System Shade section), without the other scripts.
#
# static  No device. The pref keys in SystemShadePrefs; the section is registered (category, rail group Extras,
#         settings pane) and its keys are in the settings backup; no System Shade UI string has an em dash; the
#         section has no raw text field (it would trap the D-pad); then the build and unit tests (skipped with
#         --no-build).
# device  The companion's System Shade section (#118) on the debug build (jr.brian.commandpannel.debug), driven with
#         the gamepad's D-pad on the top screen:
#           - opens the companion on the section (--es section system_shade) and dismisses What's new if it's up
#           - main switch on: system_shade_enabled true, the Notification access card shows
#           - Notifications and Media off, then on: their prefs follow
#           - main switch off: system_shade_enabled false, the access card goes, and A on the dimmed Notifications
#             row changes nothing
#         Screenshots of the top screen at each step go to OUT_DIR; looks (the dimming) need a person.
#         Every key goes through k(), which checks first that the release Command Panel doesn't have focus on the top
#         screen and that the debug companion is in front there (key() in the helpers): the release app can catch
#         stray presses. On exit (trap) the user's prefs come back.
#         --install builds (unless --no-build) and installs the debug APK first.
# The device and all stages then run the device scripts, one at a time, when they are there:
# verify-system-shade-pages.sh (#116, #119), verify-system-shade-data.sh (#117, never with --clear) and
# verify-system-shade-media.sh (#120). They get --no-build (this script builds in its static stage) and --no-install
# unless --install was given. The static stage doesn't run them: they're device only.
set -uo pipefail
cd "$(dirname "$0")/.."

stage="all"; build=true; install=false
for arg in "$@"; do
  case "$arg" in
    static|settings|device|all) stage="$arg" ;;
    --install) install=true ;;
    --no-build) build=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

BG_SCRIPT_NAME=verify-system-shade
# Constants, pass/fail counters and the adb, focus, key and screenshot helpers.
source scripts/lib/background-helpers.sh

SRC="app/src/main/java/jr/brian/commandpannel"
PREFS_SRC="$SRC/system/SystemShadePrefs.kt"
SECTION_SRC="$SRC/ui/settings/SystemShadeSection.kt"
KEY_ENABLED="system_shade_enabled"
KEY_NOTIFICATIONS="system_shade_notifications"
KEY_MEDIA="system_shade_media"

# --- static ---------------------------------------------------------------------------------------------------------

pref_key_is() { grep -qE "const val $1 = \"$2\"" "$PREFS_SRC"; }
category_registered() {
  grep -q 'SYSTEM_SHADE("system_shade"' "$SRC/ui/settings/SettingsViewModel.kt" &&
  grep -qE 'EXTRAS\(.*SYSTEM_SHADE' "$SRC/ui/settings/RailGroups.kt" &&
  grep -q 'SettingsCategory.SYSTEM_SHADE -> SystemShadeSection' "$SRC/ui/settings/SettingsScreen.kt"
}
in_backup() { grep -q 'SystemShadePrefs.ENABLED, SystemShadePrefs.NOTIFICATIONS, SystemShadePrefs.MEDIA' "$SRC/system/SettingsBackup.kt"; }
# System Shade strings (by name, or by text mentioning it) that contain an em dash. stock_strings.xml is AYN's own.
no_em_dashes() {
  local f hits=""
  for f in app/src/main/res/values*/strings.xml; do
    hits+="$(grep -nE '<(string|item|plurals)[^>]*name="[^"]*system_shade[^"]*"|System Shade' "$f" | grep '—' | sed "s|^|$f:|")"
  done
  [ -z "$hits" ] && return 0
  echo "$hits" | sed 's/^/        /'; return 1
}
no_raw_text_field() { ! grep -qE '\b(BasicTextField|TextField|OutlinedTextField)\(' "$SECTION_SRC"; }

static_checks() {
  step "Static (#118)"
  check "SystemShadePrefs.ENABLED is $KEY_ENABLED" pref_key_is ENABLED "$KEY_ENABLED"
  check "SystemShadePrefs.NOTIFICATIONS is $KEY_NOTIFICATIONS" pref_key_is NOTIFICATIONS "$KEY_NOTIFICATIONS"
  check "SystemShadePrefs.MEDIA is $KEY_MEDIA" pref_key_is MEDIA "$KEY_MEDIA"
  check "the section is registered (category, Extras group, settings pane)" category_registered
  check "the settings backup carries the three keys" in_backup
  check "no System Shade UI string contains an em dash" no_em_dashes
  check "the section has no raw text field" no_raw_text_field
  if $build; then
    step "Build and unit tests"
    check ":app:compileDebugKotlin :app:testDebugUnitTest" ./gradlew -q :app:compileDebugKotlin :app:testDebugUnitTest
  else
    skip "build and unit tests (--no-build)"
  fi
}

# --- device ---------------------------------------------------------------------------------------------------------

# A pref with its default when it isn't saved.
pref_or() { local v; v="$(pref "$1")"; echo "${v:-$2}"; }
pref_is() { [ "$(pref_or "$1" "$2")" = "$3" ]; }
# The focused control's text and every on-screen text (uiautomator).
focus_is() { [ "$(focused_text)" = "$1" ]; }
screen_has() { dump_ui; grep -q "text=\"[^\"]*$1" "$OUT_DIR/ui.xml"; }
# The access card's header is drawn in capitals (NOTIFICATION ACCESS): match it case-insensitively.
access_card() { dump_ui; grep -qi 'text="Notification access"' "$OUT_DIR/ui.xml"; }
no_access_card() { ! access_card; }
# Scrolls the settings pane with a touch swipe on the top screen (the off note and the access card sit below the
# fold, and uiautomator only lists what's on screen). Guarded like a key. $1 = down (show the bottom) or up.
scroll_pane() {
  guard_focus
  companion_in_front || { fail "the debug companion isn't in front on the top screen: no swipe sent, stopping"; exit 1; }
  if [ "$1" = down ]; then sh_dev input -d 0 swipe 1250 900 1250 250 300 >/dev/null
  else sh_dev input -d 0 swipe 1250 250 1250 900 300 >/dev/null; fi
  sleep 1
}
# The shade's notification listener is allowed. Restoring the prefs file drops the app's "granted by Command Panel"
# marker (system_shade_listener_granted), so the app can't take back a grant the run caused: the script does.
listener_allowed() { sh_dev settings get secure enabled_notification_listeners | tr ':' '\n' | grep -qx "$PKG/jr.brian.commandpannel.service.ShadeListenerService"; }
listener_back() {
  if ! ${listener_before:-true} && listener_allowed; then
    sh_dev cmd notification disallow_listener "$PKG/jr.brian.commandpannel.service.ShadeListenerService"
    echo "  notification access taken back (it wasn't allowed before the run)"
  elif ${listener_before:-false} && ! listener_allowed; then
    # Turning the shade off mid-run took Command Panel's grant back, and the restored prefs say it granted it, so the
    # app now reads it as revoked by hand and won't grant it again by itself: allow it again, as it was.
    sh_dev cmd notification allow_listener "$PKG/jr.brian.commandpannel.service.ShadeListenerService"
    echo "  notification access allowed again (it was allowed before the run)"
  fi
}
# One key, only with the release app not focused on the top screen and the debug companion in front.
k() { guard_focus; key "$1"; }
# Presses $2 up to $3 times until the focused control's text contains $1.
walk_to() {
  local want="$1" kc="$2" max="$3" i
  for i in $(seq 0 "$max"); do
    focus_has "$want" && return 0
    [ "$i" -lt "$max" ] && k "$kc"
  done
  return 1
}
# Moves focus onto the row whose text contains $1 (Up to the top first, then Down).
focus_row() { walk_to "$1" KEYCODE_DPAD_UP 0 || { walk_to "$1" KEYCODE_DPAD_UP 8 || walk_to "$1" KEYCODE_DPAD_DOWN 12; }; }
# Focuses the row and presses A; waits for the pref to settle.
toggle_row() { focus_row "$1" || return 1; k KEYCODE_BUTTON_A; sleep 0.8; }

ROW_MAIN="Adds the page to the panel"
ROW_NOTIFICATIONS="Show your notifications on the page"
ROW_MEDIA="Show a card for what"

device_checks() {
  step "Device"
  if ! adb get-state >/dev/null 2>&1; then skip "no device connected"; return; fi
  echo "  output: $OUT_DIR"
  if $install; then
    if $build; then ./gradlew -q :app:assembleDebug || { fail "debug build"; return; }; fi
    check "debug app installed" sh -c "adb install -r '$APP_APK' >/dev/null"
  fi
  sh_dev pm list packages | grep -qx "package:$PKG" || { skip "the debug build isn't installed (use --install)"; return; }
  # A locked screen (PIN) keeps the companion from coming up on top: say so instead of failing every step.
  if keyguard_up; then skip "the device is locked: unlock it and run again (no keys sent)"; return; fi
  check "service running" start_service
  local top; top="$(sh_dev dumpsys display | grep -oE "type=INTERNAL, valid=true, isActive=true, displayId=0, uniqueId='local:[0-9]+'" | head -1)"
  TOP_PHYSICAL="$(echo "$top" | grep -oE "local:[0-9]+" | cut -d: -f2)"
  echo "  top: ${TOP_PHYSICAL:-?}"

  listener_before=false; listener_allowed && listener_before=true
  echo "  notification access before: $listener_before"
  SAVED_PREFS="$OUT_DIR/prefs-before.xml"
  sh_dev run-as "$PKG" cat "$PREFS" > "$SAVED_PREFS"
  echo "  before: enabled=$(pref_or $KEY_ENABLED false) notifications=$(pref_or $KEY_NOTIFICATIONS true) media=$(pref_or $KEY_MEDIA true)"
  trap restore_prefs EXIT

  step "Open the section (top screen)"
  guard_focus
  sh_dev am start -W -n "$COMPANION" --display 0 --es section system_shade >/dev/null
  sleep 2
  if ! companion_in_front; then fail "the debug companion didn't come to the front on the top screen: stopping"; return; fi
  # A fresh install opens with What's new over the companion. B closes it; only send B when the dialog is up (B with
  # nothing to close goes Back and leaves the app).
  if screen_has "What.s new in"; then
    k KEYCODE_BUTTON_B; sleep 1
    screen_has "What.s new in" && { fail "the What's new dialog is still up: stopping"; return; }
    pass "What's new dismissed"
  fi
  check "the section is open" screen_has "$ROW_MAIN"
  k KEYCODE_DPAD_RIGHT
  check "focus reaches the main switch" focus_row "$ROW_MAIN"

  # Start from off, whatever the device had.
  if pref_is $KEY_ENABLED false true; then toggle_row "$ROW_MAIN"; fi
  check "starts off ($KEY_ENABLED false)" pref_is $KEY_ENABLED false false
  scroll_pane down
  check "the off note shows" screen_has "Turn on System Shade to pick"
  check "no access card while off" no_access_card
  top_shot off
  scroll_pane up

  step "Main switch on"
  toggle_row "$ROW_MAIN"
  check "$KEY_ENABLED true" pref_is $KEY_ENABLED false true
  sleep 1.5
  scroll_pane down
  check "the access card shows" access_card
  if screen_has "Access allowed"; then info "access: allowed"
  elif screen_has "Allow with root"; then info "access: missing, root can grant it"
  elif screen_has "Open notification access"; then info "access: missing, no root (system screen only)"
  else info "access: state not on screen"; fi
  # Turning the shade on grants access with root in the background (#117): the card should follow the system.
  sleep 3
  if listener_allowed; then
    info "the system allows the listener now"
    check "the card says access is allowed (the system allows it)" screen_has "Access allowed"
  else
    info "the system doesn't allow the listener (yet)"
  fi
  top_shot on
  scroll_pane up

  step "Notifications and Media"
  local n0 m0; n0="$(pref_or $KEY_NOTIFICATIONS true)"; m0="$(pref_or $KEY_MEDIA true)"
  local n1 m1; n1="$([ "$n0" = true ] && echo false || echo true)"; m1="$([ "$m0" = true ] && echo false || echo true)"
  check "Notifications flips" toggle_row "$ROW_NOTIFICATIONS"
  check "$KEY_NOTIFICATIONS $n1" pref_is $KEY_NOTIFICATIONS true "$n1"
  check "Media flips" toggle_row "$ROW_MEDIA"
  check "$KEY_MEDIA $m1" pref_is $KEY_MEDIA true "$m1"
  top_shot flipped
  toggle_row "$ROW_NOTIFICATIONS"; toggle_row "$ROW_MEDIA"
  check "both back ($KEY_NOTIFICATIONS $n0, $KEY_MEDIA $m0)" sh -c "[ '$(pref_or $KEY_NOTIFICATIONS true)' = '$n0' ] && [ '$(pref_or $KEY_MEDIA true)' = '$m0' ]"

  step "Main switch off"
  toggle_row "$ROW_MAIN"
  check "$KEY_ENABLED false" pref_is $KEY_ENABLED false false
  scroll_pane down
  check "the access card is gone" no_access_card
  scroll_pane up
  check "focus stayed on the main switch" focus_has "$ROW_MAIN"
  local before; before="$(pref_or $KEY_NOTIFICATIONS true)"
  toggle_row "$ROW_NOTIFICATIONS"
  check "A on the dimmed Notifications row changes nothing ($KEY_NOTIFICATIONS $before)" pref_is $KEY_NOTIFICATIONS true "$before"
  top_shot off-dimmed
}

restore_prefs() {
  [ -n "${SAVED_PREFS:-}" ] || return 0
  step "Restore"
  sh_dev am force-stop "$PKG"
  adb push "$SAVED_PREFS" /data/local/tmp/verify-shade-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-shade-prefs.xml "$PREFS"
  # Allowed, the notification listener is bound again within a second of a force-stop, so the process may be
  # back with the old prefs in memory: stop it again so the next start reads the file.
  sh_dev am force-stop "$PKG"
  sh_dev rm -f /data/local/tmp/verify-shade-prefs.xml
  start_service && echo "  service restarted, $KEY_ENABLED=$(pref_or $KEY_ENABLED false)"
  SAVED_PREFS=""
}

info() { echo "  info  $*"; }

# --- the other tickets' checks --------------------------------------------------------------------------------------

sub_scripts() {
  local s args=(--no-build)
  $install || args+=(--no-install)
  for s in scripts/verify-system-shade-pages.sh scripts/verify-system-shade-data.sh scripts/verify-system-shade-media.sh; do
    if [ -f "$s" ]; then
      step "$(basename "$s") ${args[*]}"
      if bash "$s" "${args[@]}"; then pass "$(basename "$s")"; else fail "$(basename "$s")"; fi
    else
      skip "$(basename "$s") (not there yet)"
    fi
  done
}

case "$stage" in
  static) static_checks ;;
  device|settings) device_checks; restore_prefs ;;
  all) static_checks; device_checks; restore_prefs ;;
esac
trap - EXIT
case "$stage" in device|all) sub_scripts ;; esac
[ "$stage" = static ] || listener_back

echo; echo "$passes passed, $fails failed, $skips skipped (output: $OUT_DIR)"
[ "$fails" -eq 0 ]
