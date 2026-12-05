package jr.brian.commandpannel.privileged.helper

import android.content.ComponentName
import android.os.Bundle
import android.util.Log
import jr.brian.commandpannel.privileged.ClearTasksPolicy

/**
 * The focused root task (the one taking input, on either screen) via the hidden
 * `IActivityTaskManager.getFocusedRootTaskInfo`, for per-app keyboards (#157). Runnable only from the root helper.
 * Polled by the app; a read is one binder call, no shell.
 */
object FocusedTask {
    private const val TAG = "FocusedTask"

    const val KEY_PACKAGE = "pkg"
    const val KEY_DISPLAY_ID = "displayId"
    /** `WindowConfiguration` activity type ([ClearTasksPolicy.ACTIVITY_TYPE_STANDARD], home, ...). */
    const val KEY_ACTIVITY_TYPE = "activityType"
    /** `WindowConfiguration` windowing mode; [WINDOWING_MODE_PINNED] and [WINDOWING_MODE_FREEFORM] float. -1 unknown. */
    const val KEY_WINDOWING_MODE = "windowingMode"

    const val WINDOWING_MODE_PINNED = 2
    const val WINDOWING_MODE_FREEFORM = 5

    private val activityTaskManager: Any? by lazy {
        runCatching {
            Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)
        }.getOrNull()
    }

    /** The focused root task, or an empty bundle when there is none or it can't be read. */
    fun read(): Bundle {
        val out = Bundle()
        val atm = activityTaskManager ?: return out
        val info = runCatching { atm.javaClass.getMethod("getFocusedRootTaskInfo").invoke(atm) }
            .onFailure { Log.w(TAG, "getFocusedRootTaskInfo failed", it) }
            .getOrNull() ?: return out
        val pkg = runCatching { (info.javaClass.getField("topActivity").get(info) as? ComponentName)?.packageName }
            .getOrNull() ?: return out
        out.putString(KEY_PACKAGE, pkg)
        out.putInt(KEY_DISPLAY_ID, runCatching { info.javaClass.getField("displayId").getInt(info) }.getOrDefault(-1))
        out.putInt(
            KEY_ACTIVITY_TYPE,
            runCatching { info.javaClass.getMethod("getActivityType").invoke(info) as Int }
                .recoverCatching { info.javaClass.getField("topActivityType").getInt(info) }
                .getOrDefault(ClearTasksPolicy.ACTIVITY_TYPE_UNDEFINED),
        )
        out.putInt(
            KEY_WINDOWING_MODE,
            runCatching { info.javaClass.getMethod("getWindowingMode").invoke(info) as Int }.getOrDefault(-1),
        )
        return out
    }
}
