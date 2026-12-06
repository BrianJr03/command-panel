package jr.brian.commandpannel.system

/**
 * Per-app keyboards (#157): [PerAppSwitch] over keyboard ids, where a keyboard is available while it's enabled. The
 * focused app (either screen, from [FocusedAppWatcher]) decides. No Android dependencies, so it's unit tested;
 * [PerAppKeyboard] feeds it and carries out what it decides.
 */
object ImeRules {

    fun onForeground(
        pkg: String,
        rules: Map<String, String>,
        enabled: Set<String>,
        current: String?,
        state: PerAppSwitch.State,
    ): PerAppSwitch.Decision = PerAppSwitch.onForeground(pkg, rules, enabled::contains, current, state)

    fun leave(state: PerAppSwitch.State, enabled: Set<String>, current: String?): PerAppSwitch.Decision =
        PerAppSwitch.leave(state, enabled::contains, current)

    fun onStartup(state: PerAppSwitch.State, enabled: Set<String>, current: String?): PerAppSwitch.Decision =
        PerAppSwitch.onStartup(state, enabled::contains, current)

    fun onImeChanged(id: String?, state: PerAppSwitch.State): PerAppSwitch.State? = PerAppSwitch.onValueChanged(id, state)
}
