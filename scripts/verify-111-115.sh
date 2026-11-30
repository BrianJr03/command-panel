#!/usr/bin/env bash
# Verifies the "new" dots for ClusterTune and the app dock (#111) and the App dock card polish (#115) in the companion
# on the top screen (display 0), against the debug build.
#   scripts/verify-111-115.sh [--no-build]
#
# Changes the debug build's prefs (bubble baseline and seen set, the dock's prefs, the Quick Launch app) with the app
# stopped, and puts the whole prefs file back at the end. Checks, scrolling the Nav Bar pane with the D-pad:
#   - as an upgrader from 0.15.1 (baseline 23): bubbles on Panel, Nav Bar and Extras on the rail, and on the App dock
#     card; focusing the card saves card:app_dock as seen and clears it, and Nav Bar with it;
#   - pane order: Hide button names, then App dock, then Quick Launch;
#   - dock on with no apps: the empty hint shows, Hide app names doesn't; with no Quick Launch app, Open on doesn't;
#   - dock on with one app: Hide app names shows below the slots, and Open on / After launching show in Quick Launch
#     even with no Quick Launch app;
#   - dock off (app kept): neither Hide app names nor Open on shows;
#   - as a fresh install of this release (baseline 24): no bubbles.
# Every key goes through a focus guard: it stops the run unless the debug companion is in front on display 0, so the
# release app never gets a key. Screenshots go to $OUT_DIR.
set -uo pipefail
cd "$(dirname "$0")/.."

build=true
for arg in "$@"; do
  case "$arg" in
    --no-build) build=false ;;
    *) echo "unknown argument: $arg" >&2; exit 2 ;;
  esac
done

PKG="jr.brian.commandpannel.debug"
COMPANION="$PKG/jr.brian.commandpannel.MainActivity"
APP_APK="app/build/outputs/apk/debug/app-debug.apk"
PREFS="/data/user_de/0/$PKG/shared_prefs/command_panel.xml"
OUT_DIR="${OUT_DIR:-$(mktemp -d -t verify-111-115)}"
BUBBLE="is new since the last update"
DOCK_APP="com.android.settings/com.android.settings.Settings"

passes=0; fails=0
pass() { echo "  PASS  $*"; passes=$((passes + 1)); }
fail() { echo "  FAIL  $*"; fails=$((fails + 1)); }
step() { echo; echo "== $*"; }
check() { local what="$1"; shift; if "$@"; then pass "$what"; else fail "$what"; fi; }

sh_dev() { adb shell "$@" 2>/dev/null | tr -d '\r'; }

# The debug companion is the resumed activity on the top screen (display 0).
in_front() {
  sh_dev dumpsys activity activities | awk '/^Display #/{d=$2} d == "#0" && /topResumedActivity=/ && !p {print; p=1}' | grep -q "$PKG"
}
# Every key goes through here: it stops the run if anything but the debug companion would get it.
key() {
  if ! in_front; then
    fail "focus guard: the debug companion isn't in front on display 0 before $1; stopping"
    exit 1
  fi
  sh_dev input -d 0 keyevent "$1" >/dev/null
  sleep 0.8
}
# screencap -d takes the physical display id on the Thor; "-d 0" writes an empty file and still exits 0.
top_physical() {
  adb shell dumpsys display | grep -oE "type=INTERNAL[^}]*uniqueId='local:[0-9]+'" | head -1 | sed -E "s/.*local:([0-9]+)'/\1/"
}
shot() { adb exec-out screencap -d "$(top_physical)" -p > "$OUT_DIR/$1.png"; echo "  screenshot: $OUT_DIR/$1.png"; }

dump_ui() { sh_dev uiautomator dump /sdcard/verify-111-115.xml >/dev/null; adb pull /sdcard/verify-111-115.xml "$OUT_DIR/ui.xml" >/dev/null 2>&1; }
ui_has() { dump_ui; grep -q "\(text\|content-desc\)=\"[^\"]*$1" "$OUT_DIR/ui.xml"; }
bubbled() { dump_ui; grep -oE "content-desc=\"[^\"]* $BUBBLE\"" "$OUT_DIR/ui.xml" | sed -E "s/content-desc=\"(.*) $BUBBLE\"/\1/"; }
has_bubble() { bubbled | grep -qx "$1"; }
no_bubble() { ! has_bubble "$1"; }
seen_has() { sh_dev run-as "$PKG" cat "$PREFS" | grep -o '<string name="new_badge_seen">[^<]*' | grep -q "$1"; }

# Sets the prefs with the app stopped: $1 baseline, $2 dock on (true/false), $3 dock apps CSV ("" for none). Clears the
# seen set, the rail's open groups and the Quick Launch app.
set_prefs() {
  sh_dev am force-stop "$PKG"
  sleep 1
  sh_dev "run-as $PKG sed -i \
    -e '/name=\"new_badge_baseline\"/d' -e '/name=\"new_badge_seen\"/d' -e '/name=\"rail_expanded\"/d' \
    -e '/name=\"quick_launch_component\"/d' -e '/name=\"app_dock_enabled\"/d' -e '/name=\"app_dock_apps\"/d' \
    -e 's|</map>|    <int name=\"new_badge_baseline\" value=\"$1\" />\n    <boolean name=\"app_dock_enabled\" value=\"$2\" />\n    <string name=\"app_dock_apps\">$3</string>\n</map>|' $PREFS"
  sh_dev run-as "$PKG" cat "$PREFS" | grep -q "name=\"new_badge_baseline\" value=\"$1\""
}

# Opens the companion on Nav Bar and closes a What's new dialog or a tour if one comes up.
launch_nav_bar() {
  sh_dev am start -W -n "$COMPANION" --display 0 --es section nav_bar >/dev/null
  sleep 3
  local i
  for i in 1 2 3; do
    if ui_has "Got it"; then key KEYCODE_BUTTON_B; sleep 1
    elif ui_has "Skip tour"; then key KEYCODE_BUTTON_Y; sleep 1
    else break; fi
  done
}

# Moves into the pane and D-pads down through it, writing every text and description it shows to $OUT_DIR/pane.txt,
# in the order they come into view (top to bottom). Stops at the last focusable item.
scan_pane() {
  : > "$OUT_DIR/pane.txt"
  key KEYCODE_DPAD_RIGHT
  local i before after
  for i in $(seq 1 40); do
    dump_ui
    python3 -I - "$OUT_DIR/ui.xml" "$OUT_DIR/pane.txt" <<'PY'
import re, sys, xml.etree.ElementTree as ET
ui, out = sys.argv[1], sys.argv[2]
seen = set(open(out).read().splitlines())
rows = []
for n in ET.parse(ui).getroot().iter("node"):
    t = n.get("text") or n.get("content-desc")
    if not t:
        continue
    m = re.match(r"\[(\d+),(\d+)\]", n.get("bounds") or "")
    rows.append((int(m.group(2)) if m else 0, t.replace("\n", " ")))
with open(out, "a") as f:
    for _, t in sorted(rows, key=lambda r: r[0]):
        if t not in seen:
            seen.add(t)
            f.write(t + "\n")
PY
    before="$(md5 -q "$OUT_DIR/ui.xml" 2>/dev/null || md5sum "$OUT_DIR/ui.xml")"
    key KEYCODE_DPAD_DOWN
    dump_ui
    after="$(md5 -q "$OUT_DIR/ui.xml" 2>/dev/null || md5sum "$OUT_DIR/ui.xml")"
    [ "$before" = "$after" ] && break
  done
}
pane_has() { grep -q "$1" "$OUT_DIR/pane.txt"; }
pane_lacks() { ! pane_has "$1"; }
# The first line matching $1 comes before the first line matching $2 (extended regexes, any case; section headers are
# shown in capitals).
pane_before() {
  local a b
  a="$(grep -n -m1 -i -E "$1" "$OUT_DIR/pane.txt" | cut -d: -f1)"; b="$(grep -n -m1 -i -E "$2" "$OUT_DIR/pane.txt" | cut -d: -f1)"
  [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]
}

pane_before_exact() {
  local a b
  a="$(grep -n -m1 -E "$1" "$OUT_DIR/pane.txt" | cut -d: -f1)"; b="$(grep -n -m1 -E "$2" "$OUT_DIR/pane.txt" | cut -d: -f1)"
  [ -n "$a" ] && [ -n "$b" ] && [ "$a" -lt "$b" ]
}

# --- setup ----------------------------------------------------------------------------------------------------------

adb get-state >/dev/null 2>&1 || { echo "No device connected." >&2; exit 1; }
mkdir -p "$OUT_DIR"
step "Install the debug build"
if $build; then check "assembleDebug" ./gradlew -q :app:assembleDebug; fi
check "install $APP_APK" adb install -r "$APP_APK"

saved_prefs="$OUT_DIR/prefs-before.xml"
sh_dev run-as "$PKG" cat "$PREFS" > "$saved_prefs"
restore_prefs() {
  sh_dev am force-stop "$PKG"
  adb push "$saved_prefs" /data/local/tmp/verify-111-115-prefs.xml >/dev/null 2>&1
  sh_dev run-as "$PKG" cp /data/local/tmp/verify-111-115-prefs.xml "$PREFS"
  sh_dev rm /data/local/tmp/verify-111-115-prefs.xml
  # Put the home frontend back on top of the top screen.
  sh_dev am start -a android.intent.action.MAIN -c android.intent.category.HOME --display 0 >/dev/null
}
trap restore_prefs EXIT

# --- #111: dots, upgrader from 0.15.1 -------------------------------------------------------------------------------

step "Upgrader from 0.15.1 (baseline 23), dock on with no apps"
check "prefs set" set_prefs 23 true ""
launch_nav_bar
check "companion in front" in_front
for s in Panel "Nav Bar" Extras; do check "$s has a bubble on the rail" has_bubble "$s"; done
shot 01-upgrader-rail

scan_pane
shot 02-empty-dock
# The dot's TalkBack label is zero-size, so the UI dump leaves it out; the rail's Nav Bar bubble (only the card
# makes it new) clearing once the card is seen stands in for it. The dot itself shows in the tour screenshots.
check "Nav Bar's bubble came from the App dock card" seen_has "card:app_dock"
check "card:app_dock saved as seen once focus passed the card" seen_has "card:app_dock"
check "the App dock card has no bubble now" no_bubble "Swipe to app dock"
check "Nav Bar has no bubble now" no_bubble "Nav Bar"

# --- #115: layout ---------------------------------------------------------------------------------------------------

step "Nav Bar pane order and the empty dock"
check "Hide button names comes before App dock" pane_before "Hide button names" "^App dock$"
# Section headers, matched case-sensitively: the Button order list has a "Quick Launch" button row above them.
check "App dock comes before Quick Launch" pane_before_exact "^APP DOCK$" "^QUICK LAUNCH$"
check "the empty hint shows" pane_has "Add at least one app to see the dock"
check "Hide app names doesn't show with no apps" pane_lacks "Hide app names"
check "Open on doesn't show (no Quick Launch app, empty dock)" pane_lacks "Open on:"

step "Dock on with one app, no Quick Launch app"
check "prefs set" set_prefs 24 true "$DOCK_APP"
launch_nav_bar
scan_pane
shot 03-dock-one-app
check "Hide app names shows" pane_has "Hide app names"
check "Hide app names comes after the slots" pane_before "Empty slot" "Hide app names"
check "the empty hint is gone" pane_lacks "Add at least one app to see the dock"
check "Open on shows for the dock" pane_has "Open on:"
check "After launching shows for the dock" pane_has "After launching:"
check "fresh install of this release (baseline 24): no App dock bubble" pane_lacks "Swipe to app dock $BUBBLE"
check "fresh install of this release: no bubbles on the rail" test -z "$(bubbled)"

step "Dock off, app kept"
check "prefs set" set_prefs 24 false "$DOCK_APP"
launch_nav_bar
scan_pane
shot 04-dock-off
check "Hide app names doesn't show" pane_lacks "Hide app names"
check "Open on doesn't show" pane_lacks "Open on:"
check "the dock's app is still saved" sh -c "adb shell run-as $PKG cat $PREFS | grep -q 'com.android.settings'"

echo
echo "Done: $passes passed, $fails failed. Screenshots in $OUT_DIR"
echo "Needs eyes: the dot's look on the App dock card (02), and the moved card's spacing and focus ring (03)."
[ "$fails" -eq 0 ]
