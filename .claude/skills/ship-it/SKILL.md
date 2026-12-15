---
name: ship-it
description: Release Command Panel. Use when the user says "ship it". Writes release notes and the what's-new tour, runs a README pass with Sylens, bumps the version, commits, pushes main, cuts the GitHub release, installs the released APK on the device, and checks ThorKBM. The phrase is the authorization; only stop for the questions below.
---

# Ship it

This repo ships straight from `main` (no `dev`, no PRs). If the current branch isn't `main`, ask whether to merge it into `main` first or ship that branch as-is.

## 1. Release notes, tour and README (every time)

Follow the `release-notes` skill and the `## Release notes` block in CLAUDE.md.

- Ask: **fresh page for the new version** (default; matches past releases, links back to the previous version's notes) or **append to the current page**.
- Draft from everything since the last tag (`git log <last-tag>..HEAD` plus the working tree): one line per entry, bold lead-in like the existing notes.
- Keep the heading, license footer and TCP SC note exactly as the `## Release notes` block says.
- **What's new tour:** turn the `## Unreleased` entries in `docs/whats-new-tour.md` into this version's tour steps (strings plus any new `TourSpot` targets). Show the steps with the release-notes draft. Rename the heading to `## v<version>` and start a fresh empty `## Unreleased`. Pin `WHATS_NEW_TOUR_VERSION` (`ui/settings/CompanionTour.kt`) to the shipped version (e.g. `"0.12.0"`) instead of the build's `versionName`, and start the next release's list under a new key.
- **README pass:** once the draft is ready, spawn **Sylens** (`sylens` agent) with the draft and `README.md`. Sylens finds every user-facing item (and anything since the last README change that the README misses or now gets wrong) and proposes where and how it goes. Ask the user (`AskUserQuestion`) how each item should be presented: add as proposed, reword, fold into an existing bullet, or leave out. Apply only approved edits and commit them with the release.

## 2. Version

Ask what version to ship (suggest minor for features, patch for fixes) and whether to bump `versionCode` (default yes, +1). Update `versionName` / `versionCode` in `app/build.gradle.kts`. The release-notes heading and `versionName` must match.

## 3. Build check

`./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` must pass before committing.

## 4. Commit

Stage changed files by explicit path (never keystores, `.properties` credentials or `.env`). Short message saying why, `type(scope): summary`. Nothing to commit: skip.

## 5. Push `main`

Pushing a `versionName` change also starts the workflow's early-access build; that's expected.

## 6. Cut the release

The `Build Release` workflow signs with the CI keystore and uses the release notes as the release body:

```sh
gh workflow run build-release.yml --ref main \
  -f create_release=true \
  -f release_tag=v<versionName> \
  -f release_name="Command Panel v<versionName>" \
  -f prerelease=false
```

## 7. Report and watch

Report the pushed commit and the run URL (`gh run list --workflow=build-release.yml --branch main --event workflow_dispatch --limit 1 --json url -q '.[0].url'`). Watch it; when done, report the release URL (`gh release view v<versionName> --json url -q .url`) or the failure.

## 8. Install the released APK (always, last)

Install the exact APK that shipped, not a local build:
1. `gh release download v<versionName> --pattern 'command-panel-<versionName>.apk' --dir <scratchpad>`
2. Check it: `apksigner verify --print-certs` (release key) and `aapt2 dump badging` (versionName/versionCode).
3. `adb install -r` updates `jr.brian.commandpannel` in place and keeps its data. Signature mismatch: stop and ask, never uninstall.
4. Confirm with `dumpsys package jr.brian.commandpannel | grep versionName`.

No device connected: say so, keep the APK path in the report, and install when it's back.

## 9. Check ThorKBM

In `~/Desktop/Projects/ThorKBM`, look for uncommitted work, local commits not on `origin/main`, and commits since its last tag (`git -C ~/Desktop/Projects/ThorKBM log $(git -C ~/Desktop/Projects/ThorKBM describe --tags --abbrev=0)..origin/main`). If anything needs a push or release, say what and ask whether to ship ThorKBM too, using ThorKBM's own `ship-it` skill. Mention it in the report even when nothing is pending.

## Never

Force-push, skip hooks, retag an existing release, or write em dashes into release notes.
