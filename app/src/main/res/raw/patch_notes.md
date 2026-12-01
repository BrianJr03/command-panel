## Command Panel v0.16.2

The FPS counter now counts the game you're playing, not everything on both screens.

### New
- **In-game FPS is on for everyone.** The panel's FPS counts only the frames your game draws, so the overlay, the status bar and the bottom screen no longer push the number up. The switch moved from Experimental to General, if you want the old screen-wide count back.

### Fixes
- **A game holding 120 or 60 FPS shows 120 or 60.** The Thor's top screen refreshes a little slower than its rated speed, so a locked game used to read 118 or 59. Command Panel now measures your screen and corrects for it.
- **No more drops to 0 mid-game.** The counter no longer falls to 0 for a few seconds while a game is running.
- **A paused game shows 0** instead of the count for everything on screen.

See the [v0.16.1 notes](https://github.com/BrianJr03/command-panel/releases/tag/v0.16.1) for the previous release.

> **About `tcp-sc-0.16.2.apk`:** an optional helper app, TCP SC. It's a shortcut for Replay Buffer: open it from a home screen shortcut, a gesture app or an app like Back Button Hero to save a clip. You only need it for that, and Command Panel can install it for you from its Replay Buffer section. If you install it by hand, install it after Command Panel.

---
*Licensed under the GPL v3. Bundles OFL fonts (see THIRD_PARTY_NOTICES); AYN's icons are loaded from the stock app on your device, not shipped.*
