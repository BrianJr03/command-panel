# Command Panel

Global rules in `~/.claude/CLAUDE.md` apply. Release commands (`ship-it`, `hotfix-it`, `install-release`) are global skills driven by the `## Release` block below and `.claude/release.md`. Project skill: `fix-now`. "New issue" uses the global `draft-ticket` skill with the board details below.

## UI strings

- New strings go in `app/src/main/res/values/strings.xml`, under the matching prefix group (`settings_*`, `overlay_*`, `tile_*`, `dialog_*`, `nav_*`, `look_*`, `unit_*`, `msg_*`, …).
- If the text matches an existing key in `stock_strings.xml` exactly, reuse that key (it already has ja/ko/zh translations). Don't edit `stock_strings.xml`; it mirrors the AYN stock app and is exempt from the American English rule.
- Write `\n` for forced line breaks.
- Also leave as literals: drawable names (`"ic_..."`), animation debug labels, and the Terminal look's decorative glyphs.

## Gamepad focus and scrolling (companion)

- Focused items scale up and draw a focus ring, so anything inside a scrolling container needs room at its edges. Compose's default `BringIntoViewSpec` scrolls a focused item only until it's flush with the viewport edge, which clips the first/last item's ring and scale.
- Wrap scrolling content in `PaddedBringIntoView { ... }` (`ui/settings/CompanionWidgets.kt`), which provides a `PaddedBringIntoViewSpec` through `LocalBringIntoViewSpec` to every nested scrollable. The settings pane and Theme Studio already do this. A new full-screen companion view must wrap its own content.
- Give horizontally scrolling rows content padding (padding applied after `horizontalScroll`, as `ChipRow` does) so the first and last items aren't clipped at rest.
- Never put a raw `BasicTextField` / `TextField` in the companion: it traps the D-pad and B falls through to Back and closes the app. Use `GamepadTextField` (`CompanionWidgets.kt`): focus stops on it, A starts editing, D-pad up/down or B stop editing.

## ThorKBM (sister repo)

- ThorKBM is part of this project: the on-screen keyboard and trackpad for the Thor's lower screen, and the first Command Panel add-on (panel plugin). GitHub `BrianJr03/Thor-Ergo-Android`, sibling clone `../ThorKBM`. App id `jr.brian.thorkbm` (debug `.debug`), its own releases (`ThorKBM-v<version>.apk`) and in-app updater.
- The squad works in both repos and its tickets follow the same flow. Read its `CLAUDE.md` and `docs/ARCHITECTURE.md` before changing it.
- It is signed with a different key (`thor-ergo`), so Command Panel's signature permissions don't cover it. Never re-sign it with Command Panel's key.
- Cross-repo changes (e.g. the panel plugin contract) land in both repos; say in each ticket which side it covers and which version of the other it needs.

## Promo videos

Videos live in the private repo `BrianJr03/command-panel-reveal` (sibling clone `../command-panel-reveal`). Read its `CLAUDE.md` before starting a new one (Audrea's territory).

## What's new tour notes

Every release gets a short "what's new" tour (the **Tour** button next to "Got it" in the What's new dialog), built from notes in `docs/whats-new-tour.md`.

- **Whenever a user-facing change lands on `main`** (closed ticket, direct fix, squad commit), add an entry under `## Unreleased` in that file, in the same commit or right after. Skip refactors, tests, scripts and dev tooling.
- One entry per thing the user can see or do:
  ```
  - **<Short title>** (#N)
    - Where: <companion section + card, or "panel: <tile/dialog>">
    - Spot: <existing TourSpot, "new: <NAME>" if the card needs a tourTarget, or "none" for a text-only step>
    - Callout: <one or two short sentences for the tour card, user-facing, American English, no em dashes>
  ```
- Panel-only changes (bottom-screen overlay) get `Spot: none` and a callout that says where to find it.
- If a later change replaces or removes something already noted, edit or delete that entry.
- `ship-it` turns `## Unreleased` into the version's tour steps.

## Release

- Ships from: `main`, directly (no `dev`, no PRs). Full procedures for ship it and hotfix it: `.claude/release.md`.
- Cut: `build-release.yml` workflow dispatch (`create_release=true`, `release_tag=v<versionName>`, `release_name="Command Panel v<versionName>"`).
- Version: `versionName` / `versionCode` (default +1) in `app/build.gradle.kts`.
- Build check: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest`.
- Hotfix: workflow upload mode (`create_release=false`, `release_tag=v<versionName>`), adds `### Fixes` lines to the release notes. The release must equal `versionName`.
- Install: app id `jr.brian.commandpannel` (debug `.debug`). After every ship, install the shipped asset `command-panel-<versionName>.apk` from the GitHub release.
- Sister repo: ThorKBM (`../ThorKBM`), checked at every ship.

## Release notes

- File: `app/src/main/res/raw/patch_notes.md` (shown in the app and used as the GitHub release body; keep the file name).
- Format: one page per version, heading `## Command Panel v<version>`, linking back to the previous version's notes. One line per entry with a bold lead-in.
- Footer, kept exactly: `*Licensed under the GPL v3. Bundles OFL fonts (see THIRD_PARTY_NOTICES); AYN's icons are loaded from the stock app on your device, not shipped.*` (no "Personal project for the AYN Thor").
- The TCP SC note is the last thing before the footer's `---`, word for word except `<version>`: `> **About \`tcp-sc-<version>.apk\`:** an optional helper app, TCP SC. It's a shortcut for Replay Buffer: open it from a home screen shortcut, a gesture app or an app like Back Button Hero to save a clip. You only need it for that, and Command Panel can install it for you from its Replay Buffer section. If you install it by hand, install it after Command Panel.`
- Version: `versionName` / `versionCode` in `app/build.gradle.kts`; the heading must match `versionName`.
- Written at release time (`ship-it`, or `### Fixes` lines in `hotfix-it`), not per commit. Per-commit notes go in the what's-new tour file instead.

## Squad

- Board: **#1** "Command Panel" (owner `BrianJr03`). It auto-adds new issues; wait for the item to show up and `gh project item-add` only if it doesn't.
- Labels: `bug` / `enhancement` / `chore` plus one area label: `area:overlay`, `area:replay`, `area:settings`, `area:theme`, `area:privileged`.
- Base branch: `main`, and **no PRs**: each verified ticket is one commit pushed straight to `main`, then Jeff closes it right away (comment, close, Status=Done) under his usual rules.
- Build + test: `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest`.
- Verification: adb scripts (install, drive the UI, read settings/logcat/dumpsys, screenshots). Ask before installing on the device and before changing settings on a release build. The user checks only looks, feel, lid open/close and audio.
- Files that serialize tickets (same co-worker or one after another): `OverlayService`, `SettingsRepository`, the overlay UI.
- Angles: Aloy covers gamepad behavior (focus, D-pad, B/back, both screens). Luigi includes privileged paths, lid and overlay.
- Brief co-workers with: the UI strings rules above, gamepad focus, the what's-new tour entry, ThorKBM cross-repo notes.
