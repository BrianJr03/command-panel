package jr.brian.commandpannel.privileged

import jr.brian.commandpannel.privileged.ClearTasksPolicy.TaskSnapshot

/** What a Swap Screens press did, for the panel's message and the debug log. */
sealed interface ScreenSwapResult {
    /** Both screens had an app; [topTaskId] went to the bottom screen and [bottomTaskId] to the top one. */
    data class Swapped(val topTaskId: Int, val bottomTaskId: Int) : ScreenSwapResult

    /** Only one screen had an app; task [taskId] moved from [fromDisplayId] to [toDisplayId]. */
    data class MovedOne(val taskId: Int, val fromDisplayId: Int, val toDisplayId: Int) : ScreenSwapResult

    /** Neither screen shows an app that can move (home, our own screens, one app spanning both screens). */
    object NothingToSwap : ScreenSwapResult

    /** A screen's app is on the excluded list, so nothing moved. */
    data class Excluded(val packageName: String) : ScreenSwapResult

    /** Nothing moved because the swap couldn't run; [reason] is one of the `REASON_*` names, for logs and scripts. */
    data class Unavailable(val reason: String) : ScreenSwapResult

    companion object {
        /** No root shell, so the screens' tasks couldn't be read. */
        const val REASON_NO_ROOT = "no_root"
        /** Only one display is there. */
        const val REASON_NO_BOTTOM_DISPLAY = "no_bottom_display"
        /** The activities dump came back but had no display sections. */
        const val REASON_TASKS_UNREADABLE = "tasks_unreadable"
        /** Neither the helper nor `am display move-stack` moved the task(s). */
        const val REASON_MOVE_FAILED = "move_failed"
    }

    /** Short name for logs and scripts (`ScreenSwap: result=<name>`). */
    val logName: String
        get() = when (this) {
            is Swapped -> "Swapped"
            is MovedOne -> "MovedOne"
            NothingToSwap -> "NothingToSwap"
            is Excluded -> "Excluded"
            is Unavailable -> "Unavailable"
        }
}

/**
 * Pure decision logic for Swap Screens (#139): which app on each screen moves to the other one. No Android
 * dependencies, so the rules are unit tested; the tasks come from [ClearTasksPolicy.parseActivitiesDump].
 *
 * Each screen's app is its top visible standard root task, skipping [ALWAYS_IGNORED] (both builds of this app, the
 * stock assistant, SystemUI), the home app(s), picture-in-picture and freeform windows, and a dual-screen frontend's companion (a task
 * sharing a package or app uid with a visible app on the other screen, like Cocoon's second screen). Both screens
 * have an app: they swap. One: it moves across. None: nothing moves. If either app is excluded, nothing moves at all.
 */
object ScreenSwapPolicy {
    /** Windowing modes that float over a screen rather than fill it; they stay where they are. */
    private val FLOATING_MODES = setOf("pinned", "freeform")

    /** Never moved: Command Panel (release and debug), the stock assistant and SystemUI. */
    val ALWAYS_IGNORED = setOf(
        "jr.brian.commandpannel", "jr.brian.commandpannel.debug",
        "com.odin.dualscreen.assistant", "com.android.systemui",
    )

    sealed interface Plan {
        /** Move [top] (on the top screen) down and [bottom] up; at least one is set. */
        data class Move(val top: TaskSnapshot?, val bottom: TaskSnapshot?) : Plan

        /** Nothing to move; [result] says why. */
        data class Skip(val result: ScreenSwapResult) : Plan
    }

    /**
     * Plans a swap between [topDisplayId] and [bottomDisplayId] (null when the bottom screen isn't there) from
     * [tasks] (null when the dump couldn't be read), ordered top first per display as the dump lists them.
     * [excludedPackages] is the user's list of apps that keep their screen.
     */
    fun plan(
        tasks: List<TaskSnapshot>?,
        topDisplayId: Int,
        bottomDisplayId: Int?,
        homePackages: Set<String>,
        excludedPackages: Set<String>,
    ): Plan {
        if (bottomDisplayId == null || bottomDisplayId == topDisplayId) {
            return Plan.Skip(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY))
        }
        if (tasks == null) return Plan.Skip(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_TASKS_UNREADABLE))
        val childIds = tasks.flatMapTo(HashSet()) { it.childTaskIds }
        val roots = tasks.filter { it.taskId > 0 && it.taskId !in childIds }
        val skipped = ALWAYS_IGNORED + homePackages
        fun appOn(displayId: Int): TaskSnapshot? = roots.firstOrNull {
            it.displayId == displayId && isMovableApp(it) && it.packages.none { pkg -> pkg in skipped }
        }

        val topApp = appOn(topDisplayId)
        val bottomApp = appOn(bottomDisplayId)
        // A frontend's companion: the same app shows on the other screen. Moving either half would split it.
        val top = topApp?.takeUnless { sharesApp(it, roots, bottomDisplayId) }
        val bottom = bottomApp?.takeUnless { sharesApp(it, roots, topDisplayId) }

        listOfNotNull(top, bottom).forEach { task ->
            task.packages.firstOrNull { it in excludedPackages }?.let {
                return Plan.Skip(ScreenSwapResult.Excluded(it))
            }
        }
        if (top == null && bottom == null) return Plan.Skip(ScreenSwapResult.NothingToSwap)
        return Plan.Move(top, bottom)
    }

    private fun isMovableApp(task: TaskSnapshot): Boolean =
        task.visible &&
            task.activityType == ClearTasksPolicy.ACTIVITY_TYPE_STANDARD &&
            task.windowingMode !in FLOATING_MODES &&
            task.packageName.isNotEmpty()

    /** Whether [task] shares a package or app uid with a visible standard root task on [otherDisplayId]. */
    private fun sharesApp(task: TaskSnapshot, roots: List<TaskSnapshot>, otherDisplayId: Int): Boolean {
        val pkgs = task.packages
        val uid = task.uid?.takeIf { ClearTasksPolicy.isAppUid(it) }
        return roots.any { other ->
            other.displayId == otherDisplayId &&
                other.visible &&
                other.activityType == ClearTasksPolicy.ACTIVITY_TYPE_STANDARD &&
                (other.packages.any { it in pkgs } || (uid != null && other.uid == uid))
        }
    }
}
