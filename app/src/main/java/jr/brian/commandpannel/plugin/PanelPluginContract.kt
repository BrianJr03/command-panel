package jr.brian.commandpannel.plugin

/**
 * The Panel plugin contract, version 2: how Command Panel hands the bottom screen to another app and takes it back.
 * Version 2 adds a standby bind ([MSG_WATCH]) through which a plugin can ask to be shown ([MSG_REQUEST_SHOW]).
 * The full spec is `docs/PANEL_PLUGINS.md` in the Command Panel repo.
 *
 * Constants only, with no Android or Command Panel imports, so a plugin can copy this file as is (keeping or changing
 * the `package` line). Never renumber or rename a value: published plugins depend on them. A new message or argument
 * means a new [VERSION].
 */
object PanelPluginContract {

    /** The contract version this file describes. */
    const val VERSION = 2

    /** Intent action of the plugin's bound service (its `<intent-filter>`). Namespaced, not an app id. */
    const val ACTION_PANEL_PLUGIN = "jr.brian.commandpanel.plugin.action.PANEL_PLUGIN"

    /** `<meta-data>` on the plugin's service: the highest contract version it speaks, as an integer. */
    const val META_VERSION = "jr.brian.commandpanel.plugin.VERSION"

    /**
     * Since version 2. Optional boolean `<meta-data>` on the plugin's service: true when the plugin can ask to be shown
     * ([MSG_REQUEST_SHOW]). Command Panel only offers auto-open for a plugin that has it and speaks version 2 or later.
     */
    const val META_AUTO_SHOW = "jr.brian.commandpanel.plugin.AUTO_SHOW"

    // ---- Command Panel to plugin (Message.what) ----

    /**
     * Show the plugin's UI on the bottom screen. `arg1` is the display id to show on, `arg2` the contract version this
     * session uses, and `replyTo` the Messenger for [MSG_SHOWN] / [MSG_CLOSED].
     */
    const val MSG_SHOW = 1

    /**
     * Since version 2. Boolean in [MSG_SHOW]'s `data` Bundle: true only when this session answers the plugin's own
     * [MSG_REQUEST_SHOW]; false or missing for a session the user started (the tile or nav button). A version 1 plugin
     * never reads it.
     */
    const val EXTRA_REQUESTED = "jr.brian.commandpanel.plugin.extra.REQUESTED"

    /** Command Panel's panel is already back on screen: remove the plugin's UI from the bottom screen now. No reply. */
    const val MSG_HIDE = 2

    /**
     * Since version 2. Sent on the **standby bind** Command Panel keeps while auto-open is on (a bind separate from any
     * session's). `arg1` is 1 to start watching (the plugin may send [MSG_REQUEST_SHOW] from now on) and 0 to stop.
     * `replyTo` is the Messenger for [MSG_REQUEST_SHOW]. No reply.
     */
    const val MSG_WATCH = 3

    // ---- plugin to Command Panel (Message.what) ----

    /** The plugin's UI is drawn on the requested display. Sent once per [MSG_SHOW]. */
    const val MSG_SHOWN = 101

    /** The plugin ended the session itself. `arg1` is one of the `CLOSED_*` reasons. Command Panel restores its panel. */
    const val MSG_CLOSED = 102

    /**
     * Since version 2. Sent to the [MSG_WATCH] `replyTo`: a text field got focus, the plugin asks for the bottom screen.
     * Command Panel starts a normal session ([MSG_SHOW] and so on) only while its panel owns a visible bottom screen;
     * otherwise it ignores the request and sends no reply.
     */
    const val MSG_REQUEST_SHOW = 103

    // ---- MSG_CLOSED reasons (arg1) ----

    /** The user closed the plugin (for example its own Hide key). */
    const val CLOSED_BY_USER = 0

    /** The plugin's UI was opened outside Command Panel (its launcher icon, a notification) and left the session. */
    const val CLOSED_OPENED_ELSEWHERE = 1

    /** The plugin can't show: it doesn't speak the session's version, or its UI failed to start. */
    const val CLOSED_ERROR = 2

    /** Since version 2. The text field that the plugin was shown for lost focus. Command Panel restores its panel. */
    const val CLOSED_INPUT_DONE = 3

    // ---- timings ----

    /** Command Panel restores its panel if no [MSG_SHOWN] arrives this long after [MSG_SHOW]. */
    const val SHOWN_TIMEOUT_MS = 3_000L

    // ---- Command Panel's identity, for the plugin's `sendingUid` check ----

    /** Command Panel's release and debug packages. */
    val COMMAND_PANEL_PACKAGES = listOf("jr.brian.commandpannel", "jr.brian.commandpannel.debug")

    /** SHA-256 of Command Panel's release signing certificate (lowercase hex, no separators). Debug builds differ. */
    const val COMMAND_PANEL_CERT_SHA256 = "8ebd8e6ff20a29019a857fe25a98532649d66bf3fd778a64150db8085d988927"
}
