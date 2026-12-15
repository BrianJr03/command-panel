---
name: hotfix-it
description: Ship the current fix to Command Panel's latest release without bumping the version (rebuild and swap the release APK). Use when the user says "hotfix it". The phrase is the authorization.
---

# Hotfix it

The release keeps its tag and version; its APK is swapped for a rebuilt one.

1. **Target:** the latest release (`gh release view --json tagName -q .tagName`). It must equal `v<versionName>` in `app/build.gradle.kts`. If not, stop and ask: a hotfix never changes `versionName` / `versionCode`.
2. **Release notes:** add one short user-facing line per fix under `### Fixes` in `app/src/main/res/raw/patch_notes.md` (create the heading if missing), following the `release-notes` skill. Don't touch the version heading.
3. **Build check:** `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` must pass.
4. **Commit** on `main` (`fix(scope): …`, plus `release: v<version> hotfix notes` if separate), staged by explicit path, then **push**. No version change, so no early-access build.
5. **Swap the APK:** `gh workflow run build-release.yml --ref main -f create_release=false -f release_tag=v<versionName>` (upload mode replaces the same-named asset).
6. **Update the release text:** `gh release edit v<versionName> --notes-file app/src/main/res/raw/patch_notes.md`.
7. **Report** the run URL, wait for it, confirm the asset was replaced (`gh release view v<versionName> --json assets -q '.assets[] | .name + " " + .updatedAt'`), and give the release URL.

**Say in the report:** the in-app updater compares versions, so devices already on this version are not offered the hotfix; it reaches new downloads and reinstalls.

**Never** retag, delete the release, force-push, or change the version in a hotfix.
