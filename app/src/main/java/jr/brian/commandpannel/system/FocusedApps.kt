package jr.brian.commandpannel.system

import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.privileged.ScreenSwapPolicy
import jr.brian.commandpannel.privileged.helper.FocusedTask

/** The pure rules behind [FocusedAppWatcher] (#159): which focused apps count, and when to poll. Unit tested. */
object FocusedApps {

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

    /** The watcher polls only while it's started, the screen is on, and some subscriber is active. */
    fun shouldPoll(started: Boolean, screenOn: Boolean, anyActive: Boolean): Boolean = started && screenOn && anyActive
}

/**
 * Holds back focus changes until the focused app has stayed the same for [delayMs], so switching through apps quickly
 * doesn't flap anything, then tells each active subscriber ([K]) about it once. A subscriber that was [reset], or was
 * inactive, is told about the app focused now on the next settled offer. Pure.
 */
class FocusDebounce<K>(private val delayMs: Long) {
    private var candidate: String? = null
    private var since = 0L
    private val reported = HashMap<K, String>()

    /**
     * [pkg] is focused at [nowMs]. Returns the [active] subscribers to tell about it: none until it has settled, then
     * each one it hasn't been reported to yet. Subscribers not in [active] are forgotten.
     */
    fun offer(pkg: String, nowMs: Long, active: Collection<K>): List<K> {
        reported.keys.retainAll(active.toSet())
        if (pkg != candidate) {
            candidate = pkg
            since = nowMs
        }
        if (nowMs - since < delayMs) return emptyList()
        return active.filter { reported[it] != pkg }.onEach { reported[it] = pkg }
    }

    /** Forgets what [subscriber] was told, so the app focused now is reported to it again (its rules changed). */
    fun reset(subscriber: K) {
        reported.remove(subscriber)
    }

    /** Forgets everything, including the candidate (polling starts over). */
    fun clear() {
        candidate = null
        reported.clear()
    }
}
