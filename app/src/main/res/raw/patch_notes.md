## Command Panel v0.16.1

Replay Buffer gets much lighter on memory, and now shows you what it uses.

### New
- **Replay Buffer Performance card.** Open Performance at the bottom of Replay Buffer to see how much memory it's using right now, plus your last clip's size, length and save time and the average over recent clips.
- **Diagnostics report.** Run check now says why a check failed. Copy the report, or open a GitHub issue with it filled in, so a problem can be tracked down.
- **Studio section.** A new Studio section in the companion shows Theme Studio, Gradient Studio and Replay Studio, each with a preview, one press away.

### Lighter on memory
- **Replay Buffer uses only what your clip needs.** It used to set aside its full size while it ran. Now it grows with the clip it keeps, so it uses much less memory, most of all on quieter screens.
- **Saving a clip needs no extra memory.** Clips are written straight from the buffer instead of from a second copy.
- **Background images give their memory back.** A still background image is let go about a minute after you close the panel, or sooner when Android needs memory. It loads again the next time you open the panel.

### Fixes
- **Dual Screen volume.** The panel's Volume card has a Dual Screen slider above Top Screen that sets both screens' volume together, like Dual Screen brightness.
- **Top screen volume lands where you leave it.** After a Dual Screen or Top Screen drag, the top screen's volume no longer slips back a step.
- **The ClusterTune tile's letter is bold** like the other tile icons, so the live profile reads at a glance.

See the [v0.16.0 notes](https://github.com/BrianJr03/command-panel/releases/tag/v0.16.0) for the previous release.

> **About `tcp-sc-0.16.1.apk`:** an optional helper app, TCP SC. It's a shortcut for Replay Buffer: open it from a home screen shortcut, a gesture app or an app like Back Button Hero to save a clip. You only need it for that, and Command Panel can install it for you from its Replay Buffer section. If you install it by hand, install it after Command Panel.

---
*Licensed under the GPL v3. Bundles OFL fonts (see THIRD_PARTY_NOTICES); AYN's icons are loaded from the stock app on your device, not shipped.*
