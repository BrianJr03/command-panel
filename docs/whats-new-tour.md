# What's new tour notes

User-facing changes, noted as they land on `main`, so each release's "what's new" tour can be generated quickly. See "What's new tour notes" in `CLAUDE.md` for the format and when to add entries. At "ship it", `## Unreleased` becomes `## v<version>`.

The steps live in `WHATS_NEW_TOURS` (`ui/settings/CompanionTour.kt`), keyed by `WHATS_NEW_TOUR_VERSION`. At "ship it", the newest list is pinned to the shipped version and the next release's list starts under a new key.

## Unreleased

## v0.18.0

- **Keyboard Switcher tile** (#156)
  - Where: Panel > Tiles, tile picker (Tools: Keyboard Switcher), then panel: the Keyboard Switcher tile
  - Spot: none
  - Callout: Add the Keyboard Switcher tile under Tiles, then tap it on the panel to switch to your next keyboard. The tile shows the keyboard you're using.
- **Per-app keyboard** (#157)
  - Where: Per-app section, Per-app keyboard card
  - Spot: PER_APP_KEYBOARD
  - Callout: Pick a keyboard for an app, and Command Panel switches to it while that app has focus, then puts yours back when you leave.
- **Jump to a tile's settings** (#158)
  - Where: Tiles section, tile picker (ThorKBM, Keyboard Switcher, Replay Buffer, Replay Studio, ClusterTune, Swap Screens, Background image)
  - Spot: TILE_PICKER
  - Callout: Tiles with their own settings now take you there. Focus the tile and press right for its gear, or hold the tile with a finger.
- **Per-app refresh rate** (#162)
  - Where: Per-app section, Per-app refresh rate card (under Per-app keyboard)
  - Spot: PER_APP_REFRESH
  - Callout: Pick 60 or 120 Hz for an app, and Command Panel switches both screens to it while that app has focus, then puts your rate back when you leave.

## v0.17.1

- **Sharper, steadier Replay Buffer clips** (#150)
  - Where: Replay Buffer section, Capture card
  - Spot: none
  - Callout: Replay Buffer clips now keep their quality setting's full sharpness at a steady frame rate, and saving works even when nothing on screen is moving.
- **Replay clips match the length you pick** (#152)
  - Where: Replay Buffer section, Capture card
  - Spot: none
  - Callout: Saved clips now cover the full length you choose, even on Both screens at High quality.
- **60 FPS Replay Buffer** (#93)
  - Where: Replay Buffer section, Capture card
  - Spot: none
  - Callout: Pick 30 or 60 FPS for Replay Buffer clips under Frame rate. 60 FPS is smoother but uses more memory, storage and battery.
- **See when Replay Buffer is ready** (#153)
  - Where: Replay Buffer section, Capture card (under Save clip now)
  - Spot: none
  - Callout: After you turn Replay Buffer on, a toast tells you when it will be ready, and the card counts up the seconds ready to save. Saving early tells you how long until full-length clips.
- **Replay Buffer no longer crashes the app when memory runs out** (#154)
  - Where: Replay Buffer section, Capture card
  - Spot: none
  - Callout: If your device runs low on memory, Replay Buffer now turns itself off and tells you why instead of closing Command Panel.

## v0.17.0

- **Clear all tasks keeps the home app** (#142)
  - Where: panel: Clear all tasks
  - Spot: none
  - Callout: Clear all tasks now recognizes the Thor's home app and never clears it.

- **Swap screens tile** (#143)
  - Where: Panel > Tiles, tile picker (Tools: Swap Screens), then panel: the Swap Screens tile
  - Spot: SWAP_SCREENS_TILE
  - Callout: Add the Swap Screens tile and tap it on the panel to move the top screen's app to the bottom screen and the bottom one's to the top. Needs root.
- **Swap screens button** (#143)
  - Where: Panel > Nav Bar, Swap Screens button switch (under Hide button names), then panel: Screen mode tab
  - Spot: SWAP_SCREENS_NAV_BUTTON
  - Callout: Turn on Swap Screens button to get a Swap Screens button next to the screen modes on the panel's Screen mode tab.

- **Apps Swap Screens leaves alone** (#144)
  - Where: General, Swap Screens card (right before Backup & Restore)
  - Spot: SWAP_SCREENS_EXCLUDED
  - Callout: Some games and emulators restart when they change screens. Add them here and Swap Screens leaves them where they are. Its links take you to the Swap Screens tile and button.
- **General is grouped**
  - Where: General (App, Panel, Swap Screens, Backup & tools headings)
  - Spot: none
  - Callout: General's cards are now grouped under headings, so settings are easier to find.
- **Hidden-API check no longer fails** (#138)
  - Where: Diagnostics, Privileged layer card (after Run check)
  - Spot: PRIVILEGED
  - Callout: The Hidden-API check now shows as info on the Thor's Android version. Command Panel doesn't need it, so there's nothing to fix.
- **Panel messages in Only bottom screen** (#145)
  - Where: panel: messages from tiles (ClusterTune, Swap Screens and others)
  - Spot: none
  - Callout: In Only bottom screen mode, the panel's messages now show on the bottom screen, where you can see them.

## v0.16.3

- **Crash reports**
  - Where: General, Crash reports card (last card)
  - Spot: CRASH_REPORTS
  - Callout: If Command Panel crashes, its report is kept here. Copy it and paste it into a bug report so we can fix it.

## v0.16.2

- **In-game FPS, on by default** (#4, #134, #135, #136, #137)
  - Where: General, In-game FPS switch (reading shows on the panel's Frame rate card)
  - Spot: OVERLAY_EXTRAS
  - Callout: The panel's FPS now counts the game's own frames: a steady 120 or 60 when a game holds the refresh rate, and 0 when it stops drawing. Turn off In-game FPS here for the old screen-wide count.

## v0.16.1

- **Diagnostics report** (#133)
  - Where: Diagnostics, Privileged layer card (after Run check)
  - Spot: PRIVILEGED
  - Callout: Run check now says why a check failed. Copy the report, or open a GitHub issue with it filled in, so a problem can be tracked down.
- **Lighter on memory** (#128, #129, #130)
  - Where: Replay Buffer (whole feature), and panel: still background image
  - Spot: none
  - Callout: Replay Buffer now grows with the clip it keeps instead of setting aside its full size, and saving needs no extra memory. A still background image gives its memory back a minute after you close the panel.
- **Replay Buffer Performance** (#132)
  - Where: Replay Buffer section, Performance card (last in the section)
  - Spot: REPLAY
  - Callout: Open Performance at the bottom of Replay Buffer to see how much buffer memory it's using right now, plus your last clip's size, length and save time and the average over recent clips.

## v0.16.0

- **System Shade** (#116, #117, #118, #119, #120, #121)
  - Where: Extras > System Shade, main card
  - Spot: SYSTEM_SHADE_SECTION
  - Callout: Turn on System Shade and allow notification access to get a panel page with your notifications and what's playing. Pick whether it shows notifications, media or both.
- **Notifications and media on the panel** (#116, #119, #120, #121, #123, #124)
  - Where: panel: swipe right from the main page (System Shade on)
  - Spot: none
  - Callout: Swipe right on the panel to see your notifications and what's playing. Tap one to open it on the top screen, tap X to dismiss it, or Clear all. Ones you can't dismiss fold into Ongoing; tap it to show them. Play, pause and skip from the media card; the header's media buttons step aside while it shows.
- **Bigger nav bar and app dock icons**
  - Where: panel: nav bar and app dock
  - Spot: none
  - Callout: The panel's app dock icons are bigger, and with Hide button names on, the nav bar's icons grow too, so they're easier to tap.
- **Auto Tune and app detection on the ClusterTune page**
  - Where: panel: the ClusterTune page, under the profile name
  - Spot: none
  - Callout: While Auto Tune runs, the panel's ClusterTune page shows the measured and target FPS and what it's doing. If app detection stops, the page says per-app settings and Auto Tune are paused. A game's own settings now show by name instead of Custom.
- **Open ClusterTune from the panel**
  - Where: panel: the ClusterTune page, next to Apply and Reset
  - Spot: none
  - Callout: Need to make or edit a profile? Tap Open ClusterTune on the panel's ClusterTune page to jump straight to the app.
- **The panel remembers its pages**
  - Where: panel: Quick Tiles pages, the nav bar and app dock, and the ClusterTune page
  - Spot: none
  - Callout: Close the panel on a second page of tiles, the app dock or the ClusterTune page, and it opens right back there next time.
- **System colors from Ambient LED** (#101)
  - Where: Appearance, System colors from Ambient LED (under Accent from Ambient LED)
  - Spot: RGB_ACCENT
  - Callout: Turn on System colors from Ambient LED and Android's own colors, like quick settings and the Settings app, follow your Ambient LED color too.
- **Swipe hints on the panel** (#114, #121)
  - Where: panel: the body and the nav bar, the first time Swipe to ClusterTune, System Shade or Swipe to app dock is on
  - Spot: none
  - Callout: The first time a panel swipe is on, the panel nudges sideways once to show there's more. Swipe the panel for System Shade or the ClusterTune page, or the nav bar for your app dock. Take the tour again to see the hints again.
- **App dock in the nav bar** (#103, #104)
  - Where: Panel > Nav Bar, App dock card (then panel: swipe the nav bar sideways)
  - Spot: APP_DOCK_CARD (added in #109)
  - Callout: Turn on Swipe to app dock and pick up to 5 apps. Swipe the panel's nav bar sideways and tap one to open it, just like Quick Launch.
- **Launch settings for the app dock** (#115)
  - Where: Panel > Nav Bar, Quick Launch card (the App dock card now sits above it)
  - Spot: QUICK_LAUNCH
  - Callout: Using only the app dock? Open on and After launching now show in the Quick Launch card, so you can choose where dock apps open.
- **Hide nav bar names** (#108)
  - Where: Panel > Nav Bar (under Button order, and in the App dock card)
  - Spot: none
  - Callout: Turn on Hide button names or Hide app names in Panel, Nav Bar to show only icons on the panel's nav bar and app dock.
- **More room on the ClusterTune page** (#108)
  - Where: panel: the ClusterTune page
  - Spot: none
  - Callout: The nav bar slides away on the panel's ClusterTune page to give it more room. Lock the page and swipe back to bring it back.
- **ClusterTune reconnects on its own** (#106)
  - Where: Extras > ClusterTune
  - Spot: none
  - Callout: If ClusterTune ever stops answering, the ClusterTune section now says so and offers Reconnect.
- **Lock on the ClusterTune page** (#107)
  - Where: panel: the ClusterTune page, padlock in the top right
  - Spot: none
  - Callout: The panel's ClusterTune page opens locked, so swiping between pages never changes a limit. Tap the padlock in its top right corner to unlock it and make changes.
- **ClusterTune lock hint** (#112)
  - Where: panel: the ClusterTune page, any control while it's locked
  - Spot: none
  - Callout: Tap a profile or slider on the panel's ClusterTune page while it's locked and it tells you to tap the padlock, which gives a little bounce.
- **Get ClusterTune first** (#113)
  - Where: Extras > ClusterTune, top card (and panel: the ClusterTune page when it isn't ready)
  - Spot: CLUSTERTUNE_SECTION
  - Callout: Don't have ClusterTune yet? Extras, ClusterTune now says so and offers Get ClusterTune before you turn on its tile. If the panel's ClusterTune page isn't ready, tap Open companion to set it up.
- **ClusterTune limits on the panel page** (#98)
  - Where: panel: the ClusterTune page, under the profiles
  - Spot: none
  - Callout: On the panel's ClusterTune page, slide the CPU and GPU max limits and tap Apply. You get 10 seconds to keep them, or they go back on their own.
- **Per-app ClusterTune settings** (#99)
  - Where: Extras > ClusterTune, Per-app card (shows once ClusterTune connects)
  - Spot: CLUSTERTUNE_SECTION (the Per-app card is hidden until ClusterTune connects, so no spot of its own)
  - Callout: Give a game its own ClusterTune profile, custom max limits or an Auto Tune target. ClusterTune switches to it while that game is open.
- **ClusterTune page in the panel** (#97)
  - Where: panel: swipe the panel sideways (turn on Swipe to ClusterTune in Extras, ClusterTune)
  - Spot: none
  - Callout: Turn on Swipe to ClusterTune in Extras, ClusterTune, then swipe the panel sideways to see the live profile and limits. The dots next to the clock show which page you're on.
- **ClusterTune profile tile** (#96)
  - Where: panel: ClusterTune tile (turn it on in Extras > ClusterTune, or in Tiles under Tools)
  - Spot: none
  - Callout: With ClusterTune installed, turn on the ClusterTune tile in Extras, ClusterTune. Tap it in the panel to switch to the next profile. It shows the live profile's name, with its first letter as the icon.
- **ClusterTune in Extras** (#95)
  - Where: Extras > ClusterTune
  - Spot: CLUSTERTUNE_SECTION
  - Callout: Use ClusterTune? Turn on its tile here and allow Command Panel in ClusterTune, then pick the profiles each tap cycles through.
- **Keyboard screen pin holds** (#102)
  - Where: panel: the keyboard screen pin (automatic, no setting)
  - Spot: none
  - Callout: If you pin the keyboard to a screen, it now stays pinned through lock, unlock and restarts.
- **GPU ring fills again** (#105)
  - Where: panel: the GPU gauge
  - Spot: none
  - Callout: The panel's GPU ring fills with the GPU's load again instead of staying empty.

## v0.15.1

- **Replay Buffer pauses while the Thor sleeps** (#91)
  - Where: panel: Replay Buffer (automatic, no setting)
  - Spot: none
  - Callout: The Replay Buffer now pauses while the screen is off and turns back on when you wake the Thor, so it no longer drains the battery in sleep.
- **Panel stops refreshing while the screen is off** (#92)
  - Where: panel: status bar and gauges (automatic, no setting)
  - Spot: none
  - Callout: The panel stops refreshing its stats while the screen is off to save battery, and catches up the moment you wake the Thor.

## v0.15.0

- **Share your fonts with Jarn** (#89)
  - Where: Appearance, any look
  - Spot: none
  - Callout: Jarn can now use your look's fonts as well as its colors, including fonts you imported.

## v0.14.0

- **Share your colors with Jarn** (#84, #85)
  - Where: Appearance, any look
  - Spot: none
  - Callout: Jarn, the new Jarngreipr frontend, can now match your Command Panel colors, from built-in looks and your own. Turn it on in Jarn's Look settings.

- **Bluetooth and Do Not Disturb tiles**
  - Where: panel: Bluetooth and Do Not Disturb tiles
  - Spot: none
  - Callout: The Bluetooth and Do Not Disturb tiles in the panel's Quick Tiles now turn off as well as on, and light up whenever they're on.

- **CPU reading works again** (#87)
  - Where: panel: Settings tab, CPU gauge
  - Spot: none
  - Callout: The CPU gauge on the panel's Settings tab shows your processor speed again instead of 0.

- **Media controls in the status bar** (#88)
  - Where: General, Media Controls switch
  - Spot: OVERLAY_EXTRAS
  - Callout: Turn on Media Controls to get previous, play/pause and next buttons in the middle of the panel's status bar. They control whatever is playing.

## v0.13.0

- **Gradient backgrounds and their library** (#67)
  - Where: Appearance, Create your own animated background card (opens the gradient library)
  - Spot: new: GRADIENTS
  - Callout: Keep your own gradient backgrounds in a library and apply one to show it behind the panel on any look. Your image stays saved, so you can switch back anytime.

- **Built-in gradient presets** (#69)
  - Where: Appearance, Create your own animated background card, Open gradients (Presets section of the library)
  - Spot: GRADIENTS
  - Callout: Not sure where to start? Pick one of a dozen presets, or one that matches your look, and press Use to save your own copy and show it.

- **Gradient Studio** (#68)
  - Where: Appearance, Create your own animated background card, Open gradients, then New gradient or a gradient's Edit
  - Spot: GRADIENTS
  - Callout: Build your own gradient with a live preview: pick up to six colors, a style, motion and speed, or press Shuffle for colors that go together. Save and apply shows it behind the panel.

- **Performance details for animated backgrounds** (#80)
  - Where: Experimental, Performance row under the Animated backgrounds switch
  - Spot: ANIMATED_BACKGROUNDS
  - Callout: Open Performance under Animated backgrounds to see what a moving background costs. On the AYN Thor Max, a moving gradient uses about as much as an animated GIF, and only while the panel is open.

- **Background tile** (#72)
  - Where: panel: Background tile (was Background Image)
  - Spot: none
  - Callout: The Background Image tile is now called Background, since it turns a gradient on and off too. Find it in the panel's Quick Tiles.

- **Save clips to the SD card** (#75, replaces the #74 message)
  - Where: Replay Buffer, Save location (Choose folder…)
  - Spot: REPLAY
  - Callout: Choose folder now takes a folder on your SD card or a USB drive, so clips stop filling internal storage. If the card is out, clips go to TCP Clips until it's back.

- **Smoother GIF backgrounds** (#73)
  - Where: panel: an animated GIF or WebP background
  - Spot: none
  - Callout: Animated GIF and WebP backgrounds now play in full color on the panel, so smooth shades no longer show bands.

- **Links in What's new** (#53)
  - Where: What's new dialog
  - Spot: none
  - Callout: Links and notes in What's new now show properly. Move to a link with the D-pad and press A to open it.

## v0.12.0

- **Custom fan speed** (#59)
  - Where: panel: Fan Control tile, Custom option
  - Spot: none
  - Callout: At High performance, pick Custom in the panel's Fan Control tile and a slider sets the fan from 50% to 100%.
- **Background image** (#57, #61)
  - Where: Appearance, Background image card
  - Spot: new: BACKGROUND_IMAGE
  - Callout: Pick a PNG, JPG or WebP to show behind the panel on any look.
- **Animated backgrounds** (#60, #61)
  - Where: Experimental, Animated backgrounds switch
  - Spot: ANIMATED_BACKGROUNDS
  - Callout: Turn this on to use GIF and animated WebP backgrounds. They play only while the panel is open.
- **Background Image tile** (#58)
  - Where: Quick Tiles, tile picker (Tools)
  - Spot: TILE_PICKER
  - Callout: Add the Background Image tile to switch between your image and the look's backdrop from the panel.
