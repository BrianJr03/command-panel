package jr.brian.commandpannel.system

/**
 * "Open ThorKBM when a text field is selected" (#147): which ThorKBM plugin Command Panel watches, if any. Pure, for
 * tests; [jr.brian.commandpannel.plugin.PanelPluginWatch] keeps the standby bind to it.
 *
 * Only a listed ThorKBM that can ask to be shown (contract v2 and `META_AUTO_SHOW`) qualifies; among those the release
 * build wins over the debug one, as on the Keyboard tile ([KeyboardTile.decide]).
 */
object KeyboardAutoOpen {

    /** The companion's switch, off by default. */
    const val PREF = "keyboard_auto_open"

    /**
     * The plugin to watch from [plugins] (listed plugins; [key] is `package/class`, [canAutoShow] its v2 + AUTO_SHOW
     * check), or null when the setting is off ([enabled]), Command Panel is on [standby], or no ThorKBM qualifies.
     */
    fun <T> target(
        plugins: List<T>,
        enabled: Boolean,
        standby: Boolean,
        key: (T) -> String,
        canAutoShow: (T) -> Boolean,
    ): T? {
        if (!enabled || standby) return null
        val eligible = plugins.filter(canAutoShow)
        val swap = KeyboardTile.decide(eligible.map(key), emptySet()) as? KeyboardTile.Action.Swap ?: return null
        return eligible.firstOrNull { key(it) == swap.pluginKey }
    }

    /** Whether the companion's switch can be turned on: a listed ThorKBM can ask to be shown. */
    fun <T> available(plugins: List<T>, key: (T) -> String, canAutoShow: (T) -> Boolean): Boolean =
        target(plugins, enabled = true, standby = false, key, canAutoShow) != null
}
