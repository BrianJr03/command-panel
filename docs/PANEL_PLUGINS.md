# Panel plugins, contract version 2

A Panel plugin is another app that Command Panel (CP) can hand the bottom screen to. The user opens it from a tile in
CP's panel; the plugin's UI replaces the panel on the bottom screen until the plugin closes, the user presses the AYN
button, or the lid closes and reopens. Then CP's panel comes back.

Version 2 adds **auto-open**: a plugin that declares `AUTO_SHOW` can ask CP for the bottom screen itself (ThorKBM does
when a text field on the top screen gets focus), through a standby bind CP keeps while the user has auto-open on. See
"Auto-open (version 2)".

The constants below live in `PanelPluginContract.kt`
(`app/src/main/java/jr/brian/commandpannel/plugin/`). Copy that file into your app unchanged (you may change its
`package` line). It has no Android or CP imports.

## Discovery

Declare a bound service:

```xml
<service
    android:name=".PanelPluginService"
    android:exported="true"
    android:label="@string/plugin_tile_label"
    android:icon="@drawable/ic_plugin_tile">
    <intent-filter>
        <action android:name="jr.brian.commandpanel.plugin.action.PANEL_PLUGIN" />
    </intent-filter>
    <meta-data
        android:name="jr.brian.commandpanel.plugin.VERSION"
        android:value="2" />
    <!-- Optional, version 2: the plugin can ask to be shown (MSG_REQUEST_SHOW). -->
    <meta-data
        android:name="jr.brian.commandpanel.plugin.AUTO_SHOW"
        android:value="true" />
</service>
```

- **Action** `ACTION_PANEL_PLUGIN` = `jr.brian.commandpanel.plugin.action.PANEL_PLUGIN`. This is a fixed namespace,
  not CP's app id, so it doesn't change between CP's release and debug builds.
- **Meta-data** `META_VERSION` = `jr.brian.commandpanel.plugin.VERSION`: the highest contract version the plugin
  speaks, as an integer.
- **Meta-data** `META_AUTO_SHOW` = `jr.brian.commandpanel.plugin.AUTO_SHOW` (optional, version 2): `true` when the
  plugin can ask to be shown. CP only offers auto-open for a plugin that has it **and** declares version 2 or later.
- **Label and icon**: CP's tile uses the service's `android:label` and `android:icon` (falling back to the app's).
  One tile per plugin service.

CP finds plugins with `PackageManager.queryIntentServices` on that action.

## Trust

The contract is open, but CP only lists a plugin when **every current signer of its package** has a SHA-256
certificate digest on CP's allowlist. The allowlist has one entry: ThorKBM's release key. A plugin
signed with any other key (including a debug key) isn't listed. To be added, send the SHA-256 digest of your release
certificate (`apksigner verify --print-certs your.apk`).

**Debug CP builds only** also list a plugin whose app is debuggable (`ApplicationInfo.FLAG_DEBUGGABLE`, which a debug
build of the plugin has), whatever its key, so a debug plugin build gets a real tile for testing. Release CP builds
list allowlisted keys only.

The plugin checks the caller too: on every message, `Message.sendingUid` must belong to one of
`COMMAND_PANEL_PACKAGES` (`PackageManager.getPackagesForUid`), signed with `COMMAND_PANEL_CERT_SHA256`. Ignore messages
that fail the check. A debug plugin build may relax the certificate part to test against a debug CP.

Since version 2, CP checks the plugin the same way: every message from a plugin (`MSG_SHOWN`, `MSG_CLOSED`,
`MSG_REQUEST_SHOW`) must have a `sendingUid` that belongs to the plugin's own package, and that package must still pass
the listing check above (allowlisted key; debug CP builds also accept a debuggable plugin). CP ignores anything else.

## Versions

- CP ignores a plugin whose `META_VERSION` is missing, not a positive integer, or **greater** than the version CP
  supports. That plugin needs a newer CP.
- Otherwise the session uses the plugin's version: CP talks down to an older plugin. `MSG_SHOW` carries that version in
  `arg2`.
- A plugin that gets a version it doesn't speak replies `MSG_CLOSED` with `CLOSED_ERROR`.
- Values in `PanelPluginContract.kt` never change meaning. A new message or argument comes with a new version.
- CP only sends version 2 messages (`MSG_WATCH`) to a plugin whose `META_VERSION` is 2 or more **and** that declares
  `AUTO_SHOW`. A plugin may send `MSG_REQUEST_SHOW` only to the Messenger it got with `MSG_WATCH`, and
  `CLOSED_INPUT_DONE` only in a session whose version (`MSG_SHOW`'s `arg2`) is 2 or more.

### Ship CP before a plugin declares version 2

A CP that speaks version 1 **ignores** (doesn't list) a plugin whose `META_VERSION` is 2: the plugin's tile and nav
button disappear until CP is updated. So release the CP that speaks version 2 first, and only then a plugin build that
declares `META_VERSION` 2. A plugin that has to run against older CPs can keep declaring 1 (it loses auto-open, since
CP only offers it to version 2 plugins).

## Messages

CP binds the service with `Context.BIND_AUTO_CREATE`. `onBind` returns a `Messenger`. Every message is a
`android.os.Message` with these `what` values:

| Message | Direction | Arguments | Meaning |
|---|---|---|---|
| `MSG_SHOW` (1) | CP to plugin | `arg1` display id, `arg2` session version, `replyTo` CP's Messenger; since v2, `data` Bundle boolean `EXTRA_REQUESTED` | Show your UI on that display. |
| `MSG_HIDE` (2) | CP to plugin | none | CP's panel is already back. Remove your UI now. |
| `MSG_SHOWN` (101) | plugin to CP | none | Your UI is drawn on the requested display. Once per `MSG_SHOW`. |
| `MSG_CLOSED` (102) | plugin to CP | `arg1` reason (`CLOSED_*`) | You ended the session. |
| `MSG_WATCH` (3) | CP to plugin, standby bind | `arg1` 1 = start, 0 = stop; `replyTo` CP's Messenger for requests | Since v2. Start (or stop) watching for text fields. No reply. |
| `MSG_REQUEST_SHOW` (103) | plugin to CP's `MSG_WATCH` `replyTo` | none | Since v2. A text field got focus: please start a session. No reply. |

Since version 2, `MSG_SHOW`'s `data` Bundle carries the boolean `EXTRA_REQUESTED`
(`jr.brian.commandpanel.plugin.extra.REQUESTED`): `true` only when the session answers the plugin's own
`MSG_REQUEST_SHOW`. It's `false`, or missing, for a session the user started from the tile or nav button, and in every
version 1 session.

Reasons for `MSG_CLOSED`:

- `CLOSED_BY_USER` (0): the user closed the plugin, for example its own Hide key.
- `CLOSED_OPENED_ELSEWHERE` (1): the plugin's UI was opened outside CP (see below).
- `CLOSED_ERROR` (2): the plugin can't show (unsupported version, its UI failed to start).
- `CLOSED_INPUT_DONE` (3, since v2): the text field the plugin was shown for lost focus. CP shows its panel, then sends
  `MSG_HIDE`, as for `CLOSED_BY_USER`.

Unknown reasons are treated like `CLOSED_BY_USER` (so a version 1 CP handles `CLOSED_INPUT_DONE` correctly too).

## A session

1. The user picks the plugin's tile. CP binds the service and sends `MSG_SHOW`.
2. The plugin starts its UI on display `arg1` (for example `ActivityOptions.makeBasic().setLaunchDisplayId(arg1)`)
   and, once its first frame is drawn, sends `MSG_SHOWN` to `replyTo`.
3. CP hides its panel only after `MSG_SHOWN`, so the bottom screen is never empty.
4. The session ends in one of these ways. Each time, CP's panel comes back:
   - **The plugin closes** (its Hide key, say): it sends `MSG_CLOSED`. CP shows its panel, then sends `MSG_HIDE`.
     With `CLOSED_OPENED_ELSEWHERE`, CP doesn't show its panel (see "Opened outside CP").
   - **The user presses the AYN button**: CP shows its panel, then sends `MSG_HIDE`.
   - **The lid closes and reopens**: on reopen CP shows its panel, then sends `MSG_HIDE`.
   - **The plugin never says it's shown**: no `MSG_SHOWN` within `SHOWN_TIMEOUT_MS` (3 s) of `MSG_SHOW`. CP keeps
     its panel and sends `MSG_HIDE`.
   - **The plugin dies**: the binder dies (`onServiceDisconnected` / `binderDied`). CP shows its panel.
5. CP unbinds after `MSG_HIDE` or binder death.

Don't rely on `onUnbind` to end a session: while CP also holds a standby bind (auto-open, below), unbinding the
session's bind doesn't call `onUnbind`, since Android calls it only once every client bound with that intent has
unbound. CP always sends `MSG_HIDE` when it ends a session the plugin was shown in (except after binder death). A plugin
may still treat `onUnbind` as a hide, as a fallback for a CP that died.

### What the plugin does on MSG_HIDE

CP's panel is already on screen when `MSG_HIDE` arrives, so there's no blank flash. The plugin must:

- finish or remove its bottom-screen UI right away, without an exit animation that covers the panel;
- not reply (no `MSG_CLOSED`), and not start anything on the bottom screen afterward;
- treat itself as out of plugin mode from then on (its Hide key goes back to normal).

### Lower screen power

CP owns the bottom screen's power during a session. A plugin must not turn the bottom screen off or on itself.

### Opened outside CP

A plugin is in **plugin mode** only between `MSG_SHOW` and the end of that session. Opened any other way (its
launcher icon, a notification, another app) it behaves as a normal app and sends nothing.

If the user opens the plugin's UI another way **during** a session (for example from its launcher icon on the top
screen), the session is over: the plugin sends `MSG_CLOSED` with `CLOSED_OPENED_ELSEWHERE`, leaves plugin mode, and
carries on as a normal app. CP ends the session but **doesn't** show its panel, since the plugin's own UI may now be
up on the bottom screen and the two would stack; the user's next AYN press shows the panel as usual. CP still sends
`MSG_HIDE`; the plugin ignores it for the UI it just opened elsewhere.

## Auto-open (version 2)

The user turns on auto-open in CP (for ThorKBM: Keyboard section, "Open ThorKBM when a text field is selected"). It's
only offered for a listed plugin with `META_VERSION` 2 or more and `AUTO_SHOW` = true.

### The standby bind

While auto-open is on and CP isn't on standby, CP keeps a **standby bind** to the plugin's service
(`BIND_AUTO_CREATE`), separate from any session's bind:

1. Once connected, CP sends `MSG_WATCH` with `arg1` = 1 and `replyTo` = the Messenger for requests. The plugin keeps
   that Messenger and starts watching (ThorKBM: for focused text fields on the top screen).
2. When the user turns auto-open off, CP goes on standby, or CP's service stops, CP sends `MSG_WATCH` with `arg1` = 0
   and unbinds. The plugin stops watching and drops the Messenger.
3. If the plugin's process dies, Android reconnects the bind when it's restarted and CP sends `MSG_WATCH(1)` again. If
   the binding itself dies (or the bind is refused), CP unbinds and binds again after a backoff (1 s, doubling, up to
   a minute).

Both binds use the same intent, so the plugin's `onBind` runs once and both get the same `Messenger`. The standby bind
only keeps the plugin's small service alive, not its UI.

### A request

When a text field gets focus, the plugin sends `MSG_REQUEST_SHOW` to the `MSG_WATCH` `replyTo`. CP then starts a
normal session (`MSG_SHOW` on the session's own bind, `MSG_SHOWN`, and so on, as in "A session") only if its panel owns
a visible bottom screen. CP **ignores** the request, with no reply, when:

- a session is running, in any phase (binding, waiting for `MSG_SHOWN`, or shown), for this plugin or another;
- CP is on standby (another app answers the AYN button);
- the screen is off (the lid is closed);
- a screen mode blanked the bottom screen;
- CP's panel isn't up on the bottom screen (it's hidden, so another app may have the bottom screen), or there's no
  bottom screen;
- auto-open is off, or the request came from anything other than the watched plugin (the `sendingUid` check).

So a plugin must not assume a request is answered. It knows it has the bottom screen only once `MSG_SHOW` arrives.

That `MSG_SHOW` carries `EXTRA_REQUESTED` = `true`, so the plugin knows this session answers its request (and, for
example, should close itself when the field loses focus) without matching by timing. A session the user starts from
the tile has it `false`, even right after a request, and stays open until the user ends it.

When the text field loses focus, the plugin sends `MSG_CLOSED` with `CLOSED_INPUT_DONE` to the **session's** `replyTo`
(the one from `MSG_SHOW`). CP shows its panel, then sends `MSG_HIDE`. Every other way a session ends (the AYN button,
the plugin's Hide key, the lid) works as in version 1.

If the user hides the plugin by hand while the field still has focus, the plugin shouldn't ask again for that same
field; CP doesn't track it.

## Checklist for a plugin

- [ ] Exported service with the `ACTION_PANEL_PLUGIN` filter, `META_VERSION` meta-data, `android:label`, `android:icon`.
- [ ] Release build signed with a key on CP's allowlist.
- [ ] Every incoming message checked against `sendingUid`.
- [ ] `MSG_SHOWN` sent once the UI is drawn on the given display, well under 3 s.
- [ ] `MSG_CLOSED` sent when the plugin closes itself or is opened elsewhere mid-session.
- [ ] `MSG_HIDE` removes the UI immediately, with no reply.
- [ ] No changes to the bottom screen's power.
- [ ] Session ends handled on `MSG_HIDE`, not only in `onUnbind`.

For auto-open (version 2):

- [ ] `META_VERSION` 2 and `AUTO_SHOW` = true, released only after a CP that speaks version 2.
- [ ] `MSG_WATCH(1)` starts watching and keeps its `replyTo`; `MSG_WATCH(0)` stops and drops it.
- [ ] `MSG_REQUEST_SHOW` sent to the `MSG_WATCH` `replyTo` when a field gets focus, without expecting a reply.
- [ ] `EXTRA_REQUESTED` read from `MSG_SHOW`'s `data`: only a session where it's `true` closes itself with
      `CLOSED_INPUT_DONE`.
- [ ] `MSG_CLOSED` with `CLOSED_INPUT_DONE` sent to the session's `replyTo` when the field loses focus.
- [ ] No repeat request for a field after the user hid the plugin by hand.
