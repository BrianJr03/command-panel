## Command Panel v0.17.1

A Replay Buffer upgrade: 60 FPS clips, sharper quality, and clips that always cover the length you pick.

### New
- **60 FPS Replay Buffer.** Pick 30 or 60 FPS under Frame rate on Replay Buffer's Capture card. 60 FPS is smoother but uses more memory, storage and battery.
- **See when Replay Buffer is ready.** After you turn it on, a message tells you when it will be ready, and the Capture card counts up the seconds ready to save. Save early and it tells you how long until full-length clips.

### Fixes
- **Sharper replay clips.** Clips now reach the full quality of your Quality setting at a steady frame rate, instead of coming out soft or choppy.
- **Saving works on a still screen.** Saving a clip no longer fails when nothing on screen is moving.
- **Clips match the length you pick.** A 90 second window now saves 90 seconds, even on Both screens at High quality.
- **No crash when memory runs low.** If memory runs out, Replay Buffer turns itself off and tells you why instead of closing Command Panel. A save that runs out of memory says so, and the buffer keeps running.
- **Replay Buffer switch stays in sync.** Turning Replay Buffer on or off from the panel tile now updates the switch in the companion.

See the [v0.17.0 notes](https://github.com/BrianJr03/command-panel/releases/tag/v0.17.0) for the previous release.

> **About `tcp-sc-0.17.1.apk`:** an optional helper app, TCP SC. It's a shortcut for Replay Buffer: open it from a home screen shortcut, a gesture app or an app like Back Button Hero to save a clip. You only need it for that, and Command Panel can install it for you from its Replay Buffer section. If you install it by hand, install it after Command Panel.

---
*Licensed under the GPL v3. Bundles OFL fonts (see THIRD_PARTY_NOTICES); AYN's icons are loaded from the stock app on your device, not shipped.*
