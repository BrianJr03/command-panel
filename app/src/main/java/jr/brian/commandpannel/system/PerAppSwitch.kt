package jr.brian.commandpannel.system

/**
 * The pure rules behind every per-app setting (#157, #159): a setting whose value follows the focused app. Values
 * are strings, so each feature picks its own encoding (a keyboard id, or a refresh rate like `120` or `60:120`).
 *
 * Entering the first app with a rule saves the value in use as the restore point and switches; hopping to another app
 * with a rule keeps that restore point; leaving to an app without one puts the restore point back and clears it. A
 * value the user sets by hand while a rule is in effect wins: nothing is restored later. A rule whose value isn't
 * available any more is skipped, like no rule. No Android dependencies, so it's unit tested; a feature's subscriber
 * to [FocusedAppWatcher] feeds it and carries out what it decides.
 */
object PerAppSwitch {

    /**
     * What survives a restart (kept with `commit`). [restorePoint] is the value to put back on leaving, null while no
     * rule is in effect; [lastSet] is the value a rule set, so a change to anything else is the user's.
     */
    data class State(val restorePoint: String? = null, val lastSet: String? = null) {
        val inEffect: Boolean get() = restorePoint != null || lastSet != null
    }

    sealed interface Action {
        data class Switch(val value: String) : Action
        data class Restore(val value: String) : Action
        data object None : Action
    }

    /**
     * [missing] is a value a rule or the restore point named that isn't available any more (skipped). [manual] is set
     * when leaving finds the value isn't the one a rule set: the user changed it, so it stays.
     */
    data class Decision(
        val action: Action,
        val state: State,
        val missing: String? = null,
        val manual: String? = null,
    )

    /**
     * [pkg] took focus. [rules] maps packages to values, [available] says whether a value can be set now, and
     * [current] is the value in use.
     */
    fun onForeground(
        pkg: String,
        rules: Map<String, String>,
        available: (String) -> Boolean,
        current: String?,
        state: State,
    ): Decision {
        val wanted = rules[pkg]
        if (wanted == null || !available(wanted)) {
            return leave(state, available, current).let { if (wanted != null) it.copy(missing = wanted) else it }
        }
        // A rule already in effect whose value the user changed by hand: theirs now, so it becomes the restore point.
        if (state.lastSet != null && current != state.lastSet) {
            return switchTo(wanted, current, State(restorePoint = current))
        }
        return switchTo(wanted, current, State(restorePoint = state.restorePoint ?: current))
    }

    private fun switchTo(wanted: String, current: String?, base: State): Decision {
        val next = base.copy(lastSet = wanted)
        return Decision(if (current == wanted) Action.None else Action.Switch(wanted), next)
    }

    /** Leaving rules behind (an app without a rule, the feature turned off, startup): put the restore point back. */
    fun leave(state: State, available: (String) -> Boolean, current: String?): Decision {
        val restore = state.restorePoint
        val cleared = State()
        if (restore == null) return Decision(Action.None, cleared)
        if (state.lastSet != null && current != state.lastSet) return Decision(Action.None, cleared, manual = current)
        if (!available(restore)) return Decision(Action.None, cleared, missing = restore)
        if (restore == current) return Decision(Action.None, cleared)
        return Decision(Action.Restore(restore), cleared)
    }

    /** At startup (after a crash, kill or boot), anything a rule left is put back the same way as leaving. */
    fun onStartup(state: State, available: (String) -> Boolean, current: String?): Decision = leave(state, available, current)

    /**
     * The setting changed to [value]. Not what a rule set while one is in effect: the user picked it, so the restore
     * point is dropped (returns the cleared state); otherwise null (nothing to change).
     */
    fun onValueChanged(value: String?, state: State): State? =
        if (state.lastSet != null && value != state.lastSet) State() else null
}
