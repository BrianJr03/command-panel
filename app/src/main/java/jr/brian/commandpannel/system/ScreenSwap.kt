package jr.brian.commandpannel.system

import android.content.Context
import android.util.Log
import android.view.Display
import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.privileged.ScreenSwapPolicy
import jr.brian.commandpannel.privileged.ScreenSwapResult

/**
 * Swap Screens (#139): moves the top screen's app to the bottom screen and the bottom one's to the top, as the same
 * tasks (moved, not relaunched). The screens' tasks come from a root `dumpsys activity activities`, so the helper and
 * the shell fallback see the same list; [ScreenSwapPolicy] picks what moves and [PrivilegedAccess.swapDisplayTasks]
 * moves it.
 */
class ScreenSwap(context: Context, private val privileged: PrivilegedAccess) {
    private val topology = DisplayTopology(context)

    /**
     * Runs one swap, leaving the apps in [excludedPackages] (and both screens, if either shows one) where they are.
     * Logs one `ScreenSwap` line once the moves have returned. Call off the main thread.
     */
    suspend fun swap(excludedPackages: Set<String> = emptySet()): ScreenSwapResult {
        val topDisplayId = Display.DEFAULT_DISPLAY
        val bottomDisplayId = topology.bottomDisplay?.displayId
        var via = if (privileged.isHelperConnected) PrivilegedAccess.SwapVia.HELPER else PrivilegedAccess.SwapVia.SHELL
        var moved: Pair<Int?, Int?> = null to null
        val result = run {
            val dump = privileged.run("dumpsys", "activity", "activities")
                ?: return@run ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_ROOT)
            val home = ClearTasksPolicy.parseHomeResolve(
                privileged.run(
                    "cmd", "package", "resolve-activity", "--brief",
                    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME",
                ).orEmpty()
            )
            val plan = ScreenSwapPolicy.plan(
                tasks = ClearTasksPolicy.parseActivitiesDump(dump),
                topDisplayId = topDisplayId,
                bottomDisplayId = bottomDisplayId,
                homePackages = home,
                excludedPackages = excludedPackages,
            )
            val move = when (plan) {
                is ScreenSwapPolicy.Plan.Skip -> return@run plan.result
                is ScreenSwapPolicy.Plan.Move -> plan
            }
            // The policy only plans a move with a bottom display.
            val bottomId = bottomDisplayId ?: return@run ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY)
            val top = move.top?.taskId
            val bottom = move.bottom?.taskId
            via = privileged.swapDisplayTasks(top ?: -1, topDisplayId, bottom ?: -1, bottomId)
                ?: return@run ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_MOVE_FAILED)
            moved = top to bottom
            when {
                top != null && bottom != null -> ScreenSwapResult.Swapped(top, bottom)
                top != null -> ScreenSwapResult.MovedOne(top, topDisplayId, bottomId)
                bottom != null -> ScreenSwapResult.MovedOne(bottom, bottomId, topDisplayId)
                else -> ScreenSwapResult.NothingToSwap
            }
        }
        Log.i(TAG, logLine(result, moved.first, moved.second, via))
        return result
    }

    companion object {
        private const val TAG = "ScreenSwap"

        /**
         * `result=<name> [app=<pkg>|reason=<reason>] top=<root task id|-> bottom=<root task id|-> via=<helper|shell>`.
         * [top] / [bottom] are the root tasks that moved off the top / bottom screen (`-` when none did); `via` is the
         * path that moved them, or the one that would have when nothing moved. Device scripts parse this line.
         */
        fun logLine(result: ScreenSwapResult, top: Int?, bottom: Int?, via: PrivilegedAccess.SwapVia): String {
            val extra = when (result) {
                is ScreenSwapResult.Excluded -> " app=${result.packageName}"
                is ScreenSwapResult.Unavailable -> " reason=${result.reason}"
                else -> ""
            }
            return "result=${result.logName}$extra top=${top ?: "-"} bottom=${bottom ?: "-"} via=${via.logName}"
        }
    }
}
