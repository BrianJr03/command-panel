package jr.brian.commandpannel.system

import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.privileged.ScreenSwapPolicy
import jr.brian.commandpannel.privileged.helper.FocusedTask

/**
 * Per-app keyboards (#157): the pure rules. The focused app (either screen) decides. Entering the first app with a
 * rule saves the keyboard in use as the restore point and switches; hopping to another app with a rule keeps that
 * restore point; leaving to an app without one puts the restore point back and clears it. A keyboard the user picks
 * by hand while a rule is in effect wins: nothing is restored later. No Android dependencies, so it's unit tested;
 * [PerAppKeyboard] feeds it and carries out what it decides.
 */
object ImeRules {

    /**
     * What survives a restart (kept with `commit`). [restorePoint] is the keyboard to put back on leaving, null while
     * no rule is in effect; [lastSet] is the keyboard a rule switched to, so a change to anything else is the user's.
     */
    data class State(val restorePoint: String? = null, val lastSet: String? = null) {
        val inEffect: Boolean get() = restorePoint != null || lastSet != null
    }

    sealed interface Action {
        data class Switch(val id: String) : Action
        data class Restore(val id: String) : Action
        data object None : Action
    }

    /**
     * [missing] is a keyboard a rule or the restore point named that isn't enabled any more (skipped). [manual] is
     * set when leaving finds the keyboard isn't the one a rule set: the user changed it, so it stays.
     */
    data class Decision(
        val action: Action,
        val state: State,
        val missing: String? = null,
        val manual: String? = null,
    )

    /** Apps that never count as the focused app: both builds of Command Panel, the stock assistant, SystemUI, ThorKBM. */
    val IGNORED: Set<String> = ScreenSwapPolicy.ALWAYS_IGNORED + KeyboardTile.THORKBM_PACKAGES

    /**
     * Whether a focused task counts: not an [IGNORED] app, not floating (picture-in-picture, freeform), and a
     * standard app or the home screen (home is an app without a rule, so going home restores). -1 is unknown and
     * passes (the usage-stats fallback can't tell).
     */
    fun counts(pkg: String, activityType: Int, windowingMode: Int): Boolean =
        pkg.isNotEmpty() && pkg !in IGNORED &&
            windowingMode != FocusedTask.WINDOWING_MODE_PINNED && windowingMode != FocusedTask.WINDOWING_MODE_FREEFORM &&
            (activityType == -1 || activityType == ClearTasksPolicy.ACTIVITY_TYPE_UNDEFINED ||
                activityType == ClearTasksPolicy.ACTIVITY_TYPE_STANDARD || activityType == ClearTasksPolicy.ACTIVITY_TYPE_HOME)

    /**
     * [pkg] took focus. [rules] maps packages to keyboard ids, [enabled] is the enabled keyboards and [current] the
     * one in use.
     */
    fun onForeground(pkg: String, rules: Map<String, String>, enabled: Set<String>, current: String?, state: State): Decision {
        val wanted = rules[pkg]
        if (wanted == null || wanted !in enabled) {
            return leave(state, enabled, current).let { if (wanted != null) it.copy(missing = wanted) else it }
        }
        // A rule already in effect whose keyboard the user changed by hand: theirs now, so no restore point is kept.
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
    fun leave(state: State, enabled: Set<String>, current: String?): Decision {
        val restore = state.restorePoint
        val cleared = State()
        if (restore == null) return Decision(Action.None, cleared)
        if (state.lastSet != null && current != state.lastSet) return Decision(Action.None, cleared, manual = current)
        if (restore !in enabled) return Decision(Action.None, cleared, missing = restore)
        if (restore == current) return Decision(Action.None, cleared)
        return Decision(Action.Restore(restore), cleared)
    }

    /** At startup (after a crash, kill or boot), anything a rule left is put back the same way as leaving. */
    fun onStartup(state: State, enabled: Set<String>, current: String?): Decision = leave(state, enabled, current)

    /**
     * The keyboard setting changed to [id]. Not what a rule set while one is in effect: the user picked it, so the
     * restore point is dropped (returns the cleared state); otherwise null (nothing to change).
     */
    fun onImeChanged(id: String?, state: State): State? =
        if (state.lastSet != null && id != state.lastSet) State() else null
}

/**
 * Holds back focus changes until the focused app has stayed the same for [delayMs], so switching through apps quickly
 * doesn't flap the keyboard. Reports each settled app once. Pure.
 */
class FocusDebounce(private val delayMs: Long) {
    private var candidate: String? = null
    private var since = 0L
    private var reported: String? = null

    /** [pkg] is focused at [nowMs]; returns it once it has settled and differs from the last one reported. */
    fun offer(pkg: String, nowMs: Long): String? {
        if (pkg != candidate) {
            candidate = pkg
            since = nowMs
        }
        if (nowMs - since < delayMs || pkg == reported) return null
        reported = pkg
        return pkg
    }

    /** Forgets the last report, so the app focused now is reported again (rules changed, startup). */
    fun reset() {
        reported = null
    }
}
