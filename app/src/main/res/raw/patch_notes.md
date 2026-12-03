## Command Panel v0.16.3

A fix for a ClusterTune crash, and an easy way to send us a crash report.

### New
- **Crash reports.** If Command Panel crashes, the report is kept at the bottom of General. Copy it and paste it into a bug report so we can see what went wrong.

### Fixes
- **No more crash loop with ClusterTune.** Turning on the ClusterTune tile when ClusterTune was missing or too old crashed Command Panel, and it kept crashing until you reinstalled it. It now says ClusterTune isn't installed, or asks you to update it. If Command Panel won't open for you, install this version over it: your settings are kept.
- **ClusterTune is found without a restart.** Install or update ClusterTune and Command Panel picks it up the next time you open it or turn the screen on.

> **Updated or reinstalled ClusterTune and it says "App automation needs attention"?** Restart your Thor. An older ClusterTune can keep running in the background after an update, and a restart clears it. Command Panel will connect to ClusterTune again on its own.

See the [v0.16.2 notes](https://github.com/BrianJr03/command-panel/releases/tag/v0.16.2) for the previous release.

> **About `tcp-sc-0.16.3.apk`:** an optional helper app, TCP SC. It's a shortcut for Replay Buffer: open it from a home screen shortcut, a gesture app or an app like Back Button Hero to save a clip. You only need it for that, and Command Panel can install it for you from its Replay Buffer section. If you install it by hand, install it after Command Panel.

---
*Licensed under the GPL v3. Bundles OFL fonts (see THIRD_PARTY_NOTICES); AYN's icons are loaded from the stock app on your device, not shipped.*
