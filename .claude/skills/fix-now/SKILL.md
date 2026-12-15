---
name: fix-now
description: File, fix, push and close Command Panel tickets in one go. Use when the user says "fix now" or "new issue fix now" with a report. The approved plan authorizes filing, fixing, pushing and closing.
---

# Fix now

1. **Plan:** follow the `draft-ticket` skill (read-only verification, duplicate and already-fixed checks, drafts with labels, area, Priority, Size). The plan also gives each ticket's fix: files, approach, how it will be verified. Exit plan mode with the drafts for approval.
2. **File** the approved tickets with Status=In Progress (board details in the `## Squad` block).
3. **Fix** each ticket. Check for other sessions first. `./gradlew :app:compileDebugKotlin :app:testDebugUnitTest` must pass.
4. **Commit** one per ticket, `fix(scope): summary (#N)` (or `feat`), staged by explicit path, then **push `main`**. Add a what's-new tour entry if it's user-facing (see CLAUDE.md). Don't touch the version or release notes: `ship-it` / `hotfix-it` pick the change up later.
5. **Close:** follow Jeff's closing rules (`jeff-janitor` agent): check comments, the 3-day reply window, and ask before any comment a reporter would see. Otherwise comment with what changed, the commit and "ships in the next release", `gh issue close N --reason completed`, board Status=Done.
6. **Report** a table of issues, commits and status. Say what was verified only by build, not on a device.
