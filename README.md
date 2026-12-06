<p align="left">
  <a href="https://github.com/BrianJr03/command-panel/releases"><img src="https://img.shields.io/github/downloads/BrianJr03/command-panel/total?label=downloads&color=7c5cff" alt="Total downloads" /></a>
  &nbsp;&nbsp;
  <a href="https://github.com/BrianJr03/command-panel/releases/latest"><img src="https://img.shields.io/github/downloads/BrianJr03/command-panel/latest/total?label=downloads%40latest&color=7c5cff" alt="Downloads of the latest release" /></a>
</p>

<div align="center">
  <img src="assets/icon.png" width="104" alt="Command Panel icon" />
  <h1>Thor Command Panel (TCP)</h1>
  <p><b>A user-installable replacement for the AYN Thor's stock dual-screen assistant.</b></p>
  <p>The bottom-screen control panel, rebuilt as a normal app you can install yourself. It handles the essentials (screen modes, brightness, volume, quick-setting tiles, and live hardware telemetry), then goes well past the original with themes, custom and animated backgrounds, a <b>Theme Studio</b> for building your own, a companion app, and more.</p>
</div>

https://github.com/user-attachments/assets/fb2091b7-dc92-4c67-8b5d-bffaa5088878

<p align="center"><sub>Music: “Hood 2 Hood” by Pecan Pie on <a href="https://uppbeat.io/c/pecan-pie">Uppbeat</a></sub></p>

---

## Inspiration

Thor Command Panel stands on the shoulders of two projects:

- **AYN's stock Dual-Screen Assistant** (`com.odin.dualscreen.assistant`): the built-in app this replaces. Thor Command Panel rebuilds its layout, behavior and hardware integration so it feels native on the Thor.
- **[Better Dual Screen Assistant](https://github.com/stormpanda/better-dual-screen-assistant) by stormpanda**: the source-available project that first showed how a normal app can stand in for the system assistant on this hardware. Everything shipped here is either my own work or re-derived from AYN's stock app. See [Upstream & licensing](#upstream--licensing) at the bottom.

---

## Looks

Thor Command Panel ships **16 overlay themes** (plus the stock look). The whole panel re-skins live, fonts and all. Three favorites:

| Aurora Glass | Tactical HUD | Stock |
|:---:|:---:|:---:|
| ![Aurora Glass](assets/looks/aurora-glass.png) | ![Tactical HUD](assets/looks/tactical-hud.png) | ![Stock](assets/looks/stock.png) |

**[→ Browse all 17 looks](assets/looks/)** &nbsp;·&nbsp; or see the [gallery image](assets/looks-gallery.png) (Cartridge, Segment LCD, Terminal, Cockpit, Comic Panel, Neon Arcade, Bloom, Jelly, Y2K Chrome, E-Ink, Industrial, Sticker Book, Soft Console, …).

> 🎨 **Want to add your own theme?** A single Look re-skins both the overlay and the companion. See the **[Theming Guide wiki](https://github.com/BrianJr03/command-panel/wiki)**. It walks through adding one (even with an AI agent) and the gotchas to watch for.
>
> 🧩 **Prefer no code?** Build your own in the **[Theme Studio](#theme-studio)** right on the device.
>
> 📦 **Want more looks?** **[tcp-themes](https://github.com/BrianJr03/tcp-themes)** is the default pack from BrianJr03: 13 extra looks with previews. In the app, open **Themes → Theme repos**, paste `https://github.com/BrianJr03/tcp-themes` and press **Follow**.

---

## Theme Studio

**Design your own overlay look on the device. No code, no rebuild.** Open it from the companion's **Studio** section or from **Themes**: a full-screen editor with a live preview of the real overlay pinned beside it. Every change shows up immediately, and **Save and apply** restyles the overlay on the spot.

| Build it | Custom parts | Share and follow |
|:---:|:---:|:---:|
| ![Theme Studio](assets/theme-studio/studio.png) | ![Custom parts](assets/theme-studio/custom-parts.png) | ![Theme repo](assets/theme-studio/theme-repo.png) |

- **Mix and match.** Start from any of the 17 looks and swap any part from the others: Terminal's ASCII gauges on Aurora Glass cards, Cockpit dials with Jelly tiles, whatever you like. Cards, tiles, gauges, sliders, nav, backdrop and card headers are all interchangeable.
- **Build from scratch.** Every part has a **Custom** style you design yourself:
  - Fill (surface, tonal, accent, glass, gradient), opacity, border, hard shadow and glow.
  - Gauges as rings, arcs, segments or bars, with classic, accent or spectrum colors.
  - Nav highlights as a pill, underline, block or dot.
- **Shapes, colors and type:**
  - Corner style per surface: rounded, square, chamfer, squircle or pill.
  - Pinned accent, second accent, background and card colors, or follow the system theme. Text stays readable automatically.
  - Label case and letter spacing.
  - Effects: glow, scanlines, motion, backdrops.
- **Your own fonts.** Use any of the bundled fonts, or import your own TTF/OTF files.
- **Preview every size.** Switch the preview between the Settings and Mode tabs and a **Cards** view that shows each card in its other layouts (2×2 rings, ring strip, two-column TEMP/FAN, small FPS), in dark and light.
- **Share as packs.**
  - Export one look or all of them as a `.tcplooks.json` pack into `/sdcard/TCP Themes/`.
  - The fonts your looks use are copied into `/sdcard/TCP Themes/fonts/`, and a pack can list official download links (for example Google Fonts) so others can fetch fonts they don't have.
  - Packs dropped into that folder show up with previews, ready to add or use as a starting point.
- **Follow theme repos.**
  - Paste a GitHub link and its looks are added; they update when the author pushes changes.
  - **[BrianJr03/tcp-themes](https://github.com/BrianJr03/tcp-themes)** is the default pack from BrianJr03. Follow it to get its looks and future updates.
  - Start your own from the **[tcp-themes template](https://github.com/BrianJr03/tcp-themes)**: press *Use this template*, export your looks into `themes/`, push, and share the link.
  - The pack format is documented in the template's README.
- **Gamepad-first**, like the rest of the companion.

---

## Features

### Everything the stock assistant does
- **Bottom-screen overlay** answering the AYN hardware button, as a persistent service.
- **Screen modes**: dual screen, top-only, bottom-only (with real screen blanking).
- **Brightness & volume** for each screen, plus a **Dual Screen** volume slider that sets both screens together.
- **60/120 Hz toggle** with a live FPS readout that counts your game's own frames (see **In-game FPS** below). Set a rate per app in **Per-app** (see below).
- **Quick-setting tiles**: focus lock, performance mode, fan control (with stock's Custom 50 to 100% speed slider), clean memory, controller style, direct power, vibration, ambient LED, force landscape, theme.
- **Hardware telemetry**: temperature, fan, and CPU / GPU / power / RAM gauges.
- **Task** (recent apps) and **Settings** dialogs.

### What's added on top
> The reason to run this instead of the stock app.

- 🖌️ **[Theme Studio](#theme-studio)**: mix parts from any look or build one from scratch (Custom parts, shapes, colors, your own fonts) with a live preview; share looks as packs or follow GitHub theme repos for updates.
- ✨ **Studio section**: Theme Studio, Gradient Studio and Replay Studio in one place in the companion, each with a preview and one press away.
- 🔗 **Shared look for Jarn**: Jarn (the Jarngreipr frontend) can match your current look's colors and fonts, including fonts you imported. Turn it on in Jarn's Look settings.
- 🎨 **16 overlay themes**: Aurora Glass, Tactical HUD, Terminal, Segment LCD, Comic Panel, Cockpit, Neon Arcade, Bloom, Jelly, Y2K Chrome, E-Ink, and more. Each restyles cards, tiles, gauges, sliders and fonts.
- 🌄 **Backgrounds**: put your own PNG, JPG or WebP behind the panel on any look, or pick an **animated gradient**: 14 presets, or build your own in **Gradient Studio** (up to six colors, a style, a motion and a speed). Animated GIF/WebP images and moving gradients are under **Experimental**, play only while the panel is open, and a **Performance** page shows what they cost.
- 📱 **Companion settings app**: a modern, fully **gamepad-navigable** console for configuring everything, with a guided tour of every section on first launch. **Extras** holds Replay Buffer, Keyboard, Per-app, ClusterTune and System Shade.
- 🧩 **Customizable tiles**: turn each one on or off and **drag-and-drop to reorder** them. A **Background** tile switches your background image or gradient on and off right from the panel. A **ClusterTune** tile cycles your ClusterTune profiles. A **Keyboard Switcher** tile switches to your next keyboard with each tap and shows the one you're using (it needs at least two keyboards turned on). The **ThorKBM** tile opens ThorKBM. A tile with its own settings shows a gear when it has focus: press right to reach it, or hold the tile with a finger, to jump to its settings.
- ✋ **Arrange mode**: long-press the overlay to drag-and-drop its cards into any layout.
- ⏺️ **Replay Buffer**: a rolling screen-capture buffer you can dump to an MP4 clip after the moment. Capture the top screen, the bottom screen, or both stacked into one video. Pick 30 or 60 FPS under **Frame rate**; 60 FPS is smoother but uses more memory, storage and battery. After you turn it on, a message says when it will be ready, and the Capture card counts up the seconds ready to save. Save early and it tells you how long until full-length clips. Save clips to internal storage or a folder on an **SD card or USB drive**; if the card is out, clips go to TCP Clips until it's back. It pauses while the screen is off or the lid is closed, so the Thor can still reach deep sleep, and turns back on when you wake it. It only uses the memory your clip needs. If memory runs out, it turns itself off and tells you why instead of closing Command Panel. A **Performance** card at the bottom of Replay Buffer shows how much memory it's using now, plus your last clip's size, length and save time and the average over recent clips ([wiki](https://github.com/BrianJr03/command-panel/wiki/Performance)).
- ⚙️ **ClusterTune**: if you use [ClusterTune](https://github.com/AurelioB/ClusterTune/releases), set it up in **Extras → ClusterTune**. A panel tile cycles through the profiles you pick and shows the live one. Turn on **Swipe to ClusterTune** and swipe left on the panel for a ClusterTune page: see the live profile and limits, slide the CPU and GPU max limits and tap **Apply** (you get 10 seconds to keep them, or they go back on their own), watch the measured and target FPS while Auto Tune runs, or tap **Open ClusterTune**. The page opens locked, so swiping never changes a limit. Tap the padlock to unlock it. Games can have their own profile, limits or Auto Tune target. If ClusterTune isn't installed, the section offers **Get ClusterTune**, and if it's too old, **Update ClusterTune**.
- 💡 **Ambient LED colors**: the overlay accent follows the Thor's stick LED color. Turn on **System colors from Ambient LED** and Android's own colors, like quick settings and the Settings app, follow it too.
- ⌨️ **ThorKBM**: install [ThorKBM](https://github.com/BrianJr03/Thor-Ergo-Android) from **Extras → Keyboard** and it keeps itself up to date. It turns the bottom screen into a keyboard and trackpad for the top screen. Open it from the **ThorKBM** tile or its nav bar button.
- 🚀 **Quick Launch and app dock**: a one-tap app launcher button in the nav bar. Turn on **Swipe to app dock** and pick up to 5 apps, then swipe the nav bar sideways to open one. **Open on** and **After launching** apply to dock apps too. Turn on **Hide button names** to show only icons, which also makes them bigger.
- 🔀 **Swap Screens**: one tap moves the top screen's app to the bottom screen and the bottom one's to the top. Add the **Swap Screens** tile in Tiles (under Tools), or turn on **Swap Screens button** in Nav Bar for a button next to the screen modes. Some games and emulators restart when they change screens, so add them to **Apps that stay put** in General and Swap Screens leaves them where they are. Works in dual-screen mode and needs root.
- ⏯️ **Media controls**: turn on **Media Controls** in General for previous, play/pause and next buttons in the middle of the panel's status bar. They control whatever is playing, and step aside while System Shade's media card shows.
- 🎯 **In-game FPS**: the panel's FPS counts only your game's frames, so a game locked at 120 or 60 shows 120 or 60 and a paused game shows 0. On by default; turn it off in General for the screen-wide count.
- 🔔 **System Shade**: turn it on in **Extras** and allow notification access, then swipe right on the panel to see your notifications and what's playing. Tap a notification to open it on the top screen, tap X to dismiss it, or **Clear all**. Notifications you can't dismiss fold into **Ongoing**. A media card shows the art, title and artist with previous, play and next. Pick notifications, media or both. Private notifications hide their content while the Thor is locked.
- 🎛️ **Per-app**: rules that follow the app you're using, in **Extras → Per-app**. **Per-app keyboard** switches to the keyboard you pick while that app has focus, on either screen, and puts yours back when you leave. If you change the keyboard yourself in that app, yours stays. It needs the secure settings permission (see Diagnostics). **Per-app refresh rate** does the same with 60 or 120 Hz. Android has one refresh rate for both screens, so a rule changes both. It needs root.
- 🔋 **Battery time estimate** and an option to **hide the network-speed** readout.
- 💾 **Settings backup & restore.**
- 🐞 **Crash reports**: if Command Panel crashes, a card at the bottom of **General** keeps the report (the last 5, only on your device). Press **Copy report** and paste it into a bug report so we can see what went wrong.
- ⬆️ **In-app updates**: checks GitHub for new releases, shows the patch notes, and installs the update in one press (silently with root, otherwise through Android's installer). Skip a version if you like; What's New shows once after updating, with a **Tour** button that shows where each new feature lives.
- 🎮 **Full gamepad navigation** across the whole UI.
- 🧷 **Quality-of-life:** the panel reopens on the tab and page you left it on (tile page, app dock, ClusterTune page or System Shade), dots next to the clock show which page you're on, the panel nudges sideways once the first time a swipe is on, a pinned top nav bar, and a launcher icon of its own.

---

## Requirements

- An **AYN Thor** (the dual-screen Android handheld this targets).
- The **stock Dual-Screen Assistant** present on the device. Command Panel loads AYN's icons from it at runtime rather than bundling copies (see below).
- Root is obtained through the Thor's own `PServerBinder`, the same mechanism the stock app uses. No custom firmware or unlock needed.
- ClusterTune features need the [ClusterTune](https://github.com/AurelioB/ClusterTune/releases) app. System Shade needs notification access, which Command Panel asks for when you turn it on. Keyboard Switcher and Per-app keyboard need the secure settings permission, and Per-app refresh rate needs root. Diagnostics checks both.

Command Panel installs side-by-side (`.debug` builds carry a `-debug` suffix). A **Replace Stock Assistant** toggle decides whether Command Panel or the built-in app answers the hardware button.

**Coming from Better Dual Screen Assistant?** You can keep it installed. Both apps answer the same AYN button and drive the same screens, so Command Panel detects BDSA and **stands by** while BDSA's *Replace stock assistant* is on: it ignores the button, leaves the stock assistant and screens alone, and its companion shows a banner. To switch, turn that option off in BDSA, or press **Disable BDSA** in the banner (re-enable it later from the note in Command Panel's General section). Command Panel takes over automatically, and goes back to standby if BDSA takes control again.

---

## Save clips with a shortcut (TCP SC)

**TCP SC** (TCP Save Clip, `tcp-sc-<version>.apk` in each release) is a shortcut for the Replay Buffer: a tiny app that opens invisibly, asks Command Panel to save a clip, and closes. Anything that can launch an app can use it: a home screen shortcut, a gesture app, or Thor Back Button Hero.

1. Install TCP SC **after** Command Panel, or press **Install** on the TCP SC card in Replay. If you installed it first, reinstall it: Android only grants the permission it needs if Command Panel is already installed.
2. Point your shortcut at TCP SC and launch it on the bottom screen, so the game on the top screen keeps focus. In Back Button Hero, for example: pick a gesture or a Back + button combo, then **Launch app** → **TCP SC** → **bottom screen**.

It works like an AYN double press: the first press turns the Replay Buffer on, later presses save a clip. It does nothing while the screen is off or Command Panel stands by, and shows a short message if Command Panel isn't running. Only a TCP SC signed with the same key as your Command Panel works, so the release trigger pairs with the release app, and a locally built debug trigger pairs with a debug build.

---

## Build

```sh
./gradlew :app:assembleDebug        # build the debug APK
./gradlew :app:installDebug         # install on a connected Thor
./gradlew :app:testDebugUnitTest    # unit tests
./gradlew :trigger:assembleDebug    # build TCP Save Clip (the Replay Buffer shortcut)
scripts/verify-trigger.sh           # verify TCP Save Clip (builds, lint, then on a connected Thor; see the script)
```

Signed release builds are produced by CI (`.github/workflows/build-release.yml`) from a keystore in repo secrets; release notes come from `app/src/main/res/raw/patch_notes.md`.

---

## Contributing

**Sharing looks doesn't need a PR.** Build them in the [Theme Studio](#theme-studio), publish them in a repo made from the [tcp-themes template](https://github.com/BrianJr03/tcp-themes), and share the link.

To add a **built-in** Look to the app itself, contribute a **new theme (Look)**. One Look re-skins both the overlay and the companion. The **[Theming Guide wiki](https://github.com/BrianJr03/command-panel/wiki)** is a full walkthrough (including a ready-to-use AI-agent prompt): the anatomy of a Look, a remix-existing-styles path vs. a new-renderer path, the screenshot workflow, and the gotchas (palette/contrast, font clipping, OFL-fonts-only, runtime stock icons). Please include before/after screenshots of both overlay tabs in your PR. Only contribute fonts/art/code you have the right to ship.

---

## Upstream & licensing

Command Panel was **inspired by** stormpanda's Better Dual Screen Assistant (a source-available, personal-use project), and care was taken to respect that license. At a high level:

- **No upstream code is shipped.** BDSA was read as prior art; every technical fact was re-derived from AYN's own stock app. The app contains no stormpanda code.
- **Only my own work was ported.** Features I wrote in my personal BDSA fork are mine to reuse; the few places that sat on upstream base code were **rewritten clean-room**, and the staging area that once held that work was **purged from this repo's git history**.
- **No AYN art is redistributed.** The stock icons are loaded **at runtime** from the Thor's installed stock app; the repo and APK bundle **zero** AYN drawables.
- **Fonts** are SIL OFL 1.1, shipped with their notices.

The full, auditable record lives in **[`docs/reference/LICENSE_COMPLIANCE.md`](docs/reference/LICENSE_COMPLIANCE.md)**.

## AI disclosure

I'm an Android dev of 5+ years and built this with Claude as a pair programmer. I directed the design, reviewed the code and tested everything on my own Thor.

## License

Copyright © 2026 Brian Jr

Command Panel is free software: you can redistribute it and/or modify it under the terms of the **GNU General Public License, version 3** (or, at your option, any later version), as published by the Free Software Foundation. It is distributed in the hope that it will be useful, but **without any warranty**; see the [`LICENSE`](LICENSE) file for the full text.

The bundled fonts keep their own license, the SIL Open Font License 1.1 (see [`THIRD_PARTY_NOTICES.txt`](app/src/main/assets/THIRD_PARTY_NOTICES.txt)). AYN's stock icons are not part of this project: they're loaded at runtime from the stock app on your device.
