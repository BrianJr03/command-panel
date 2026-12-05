package jr.brian.commandpannel.privileged

import android.content.Context
import android.os.ParcelFileDescriptor
import android.util.Log
import android.view.Surface
import jr.brian.commandpannel.privileged.helper.FocusedTask
import jr.brian.commandpannel.privileged.helper.ShellRunner
import jr.brian.commandpannel.privileged.helper.TaskFps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.lang.reflect.InvocationTargetException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single entry point the rest of Command Panel uses for privileged work. Hides the two-tier design: the long-lived
 * root [RootHelper] is the fast path; [VendorRootShell] is the bootstrap and fallback.
 *
 * Phase 1 exposes init, a root shell, and per-display brightness. Later phases add window/cover operations, task
 * management, screen capture and settings-file I/O as methods on the helper.
 */
@Singleton
class PrivilegedAccess @Inject constructor() {

    /**
     * One per-task FPS reading from the helper; [fps] is -1 when no standard task is on the display. [trackedMs] is
     * how long the callback has been registered for [taskId], -1 when it isn't (or the helper predates the key).
     * [layerFps] is the FPS the helper counted from the game's layer presents (-1 without a reading, #136), and
     * [panelHz] / [nominalHz] the game display's measured and nominal refresh rates (-1 until measured).
     */
    data class TaskFpsSample(
        val fps: Float,
        val taskId: Int,
        val packageName: String?,
        val displayId: Int,
        val ageMs: Long,
        val trackedMs: Long = -1L,
        val layerFps: Float = -1f,
        val layerFrames: Int = -1,
        val panelHz: Float = -1f,
        val nominalHz: Float = -1f,
    )

    /** The focused root task (#157): its app, display, activity type and windowing mode (-1 when unknown). */
    data class FocusedTaskInfo(val packageName: String, val displayId: Int, val activityType: Int, val windowingMode: Int)

    data class InitResult(
        val hiddenApi: Boolean,
        val rootShell: Boolean,
        val helper: Boolean,
        val grant: PermissionGranter.Result?,
        val helperIdentity: String?,
        /** Why each failed check failed (null when it passed or the reason is unknown), for the Diagnostics report. */
        val hiddenApiError: String? = null,
        val rootShellError: String? = null,
        val helperError: String? = null,
    )

    /** One-time bootstrap: exemptions, self-grant, helper launch. Safe to call again; it no-ops once connected. */
    suspend fun initialize(context: Context): InitResult = withContext(Dispatchers.IO) {
        val hidden = HiddenApi.exempt()
        val shell = VendorRootShell.isAvailable()
        val grant = if (shell) PermissionGranter.ensureGranted(context) else null
        val helperUp = if (shell) RootHelper.ensureConnected(context) else false
        val identity = if (helperUp) runCatching { RootHelper.binder?.identity() }.getOrNull()?.let {
            "uid=${it.getInt("uid")} pid=${it.getInt("pid")} ctx=${it.getString("context")}"
        } else null
        InitResult(
            hidden, shell, helperUp, grant, identity,
            hiddenApiError = if (hidden) null else HiddenApi.lastError,
            rootShellError = if (shell) null else VendorRootShell.lastError,
            helperError = if (helperUp) null else RootHelper.lastFailure ?: "skipped: no root shell".takeUnless { shell },
        ).also {
            Log.i("PrivilegedAccess", "init: $it")
        }
    }

    val isHelperConnected: Boolean get() = RootHelper.isConnected

    /** Whether root work can run now: the helper is connected, or the vendor root shell is there. */
    val isRootAvailable: Boolean get() = RootHelper.isConnected || VendorRootShell.isAvailable()

    /** The helper's connection state, to act when it (re)connects. */
    val helperState: StateFlow<RootHelper.State> get() = RootHelper.state

    /**
     * Runs one command as root, with each of [argv] quoted ([RootShell.command]), so nothing in an argument (a path,
     * a package, a value) is read as shell syntax. Prefer this to [shell] whenever the command needs no pipes,
     * redirects, `&&` or loops. Returns stdout, or null on a timeout or when root isn't available.
     */
    suspend fun run(vararg argv: String, timeoutMs: Int = 5_000): String? = shell(RootShell.command(*argv), timeoutMs)

    /**
     * Runs a shell script as root: helper fast path when connected, PServerBinder otherwise. Returns stdout, or null
     * on a timeout. Every value put into [script] goes through [RootShell.q] (`RootShellTest` checks the literals).
     *
     * A root process takes 100 ms or more, so this suspends and runs on [Dispatchers.IO]: it can't be called from the
     * main thread by accident. Code that truly must wait (teardown) says so with `runBlocking`.
     *
     * Not cancellable: a root command can't be interrupted anyway, and cleanup after a canceled caller must still run.
     */
    suspend fun shell(script: String, timeoutMs: Int = 5_000): String? = withContext(Dispatchers.IO + NonCancellable) {
        RootHelper.binder?.let { h ->
            return@withContext runCatching {
                h.exec(script, timeoutMs).takeIf { it.getInt("exit") != ShellRunner.FAILED }?.getString("out")
            }.getOrNull()
        }
        VendorRootShell.exec(script)
    }

    fun getDisplayBrightness(displayId: Int): Float? =
        RootHelper.binder?.let { runCatching { it.getDisplayBrightness(displayId) }.getOrNull() }

    /**
     * Covers a display with the helper's black SurfaceFlinger layer, above the status bar and every app (helper
     * only). False when the helper is down or the layer couldn't be added.
     */
    fun showBlankLayer(displayId: Int): Boolean =
        RootHelper.binder?.let { runCatching { it.showBlankLayer(displayId) }.getOrDefault(false) } ?: false

    /** Removes that layer. False when the helper is down (its layers went with it) or removing it failed. */
    fun hideBlankLayer(displayId: Int): Boolean =
        RootHelper.binder?.let { runCatching { it.hideBlankLayer(displayId) }.getOrDefault(false) } ?: false

    /** Removes a recent task by id (helper only). Returns true if removed. */
    fun removeTask(taskId: Int): Boolean =
        RootHelper.binder?.let { runCatching { it.removeTask(taskId) }.getOrDefault(false) } ?: false

    /** Which path moved the tasks in [swapDisplayTasks]. */
    enum class SwapVia(val logName: String) { HELPER("helper"), SHELL("shell") }

    /**
     * Swap Screens: root task [topTaskId] moves to [bottomDisplayId] and [bottomTaskId] to [topDisplayId] (either may
     * be -1 to move only the other). The helper does it over binder; when it's down, or the call fails (an older
     * helper), `am display move-stack` runs as root instead. Returns the path that worked, or null when every move
     * didn't go through.
     */
    suspend fun swapDisplayTasks(topTaskId: Int, topDisplayId: Int, bottomTaskId: Int, bottomDisplayId: Int): SwapVia? =
        withContext(Dispatchers.IO + NonCancellable) {
            RootHelper.binder?.let { h ->
                val ok = runCatching { h.swapDisplayTasks(topTaskId, topDisplayId, bottomTaskId, bottomDisplayId) }
                    .onFailure { Log.w("PrivilegedAccess", "swapDisplayTasks failed", it) }
                    .getOrDefault(false)
                if (ok) return@withContext SwapVia.HELPER
            }
            // Same order as the helper: the top screen's task moves last, so it keeps the focus.
            val movedUp = bottomTaskId <= 0 || moveStack(bottomTaskId, topDisplayId)
            val movedDown = topTaskId <= 0 || moveStack(topTaskId, bottomDisplayId)
            if (movedUp && movedDown) SwapVia.SHELL else null
        }

    /** `am display move-stack`; `am` exits non-zero when the move throws, so `ok` is only printed on success. */
    private suspend fun moveStack(taskId: Int, displayId: Int): Boolean =
        shell(RootShell.command("am", "display", "move-stack", taskId.toString(), displayId.toString()) + " && echo ok")
            ?.trim()?.endsWith("ok") == true

    /** False when the helper is down or the call failed, so a restore can be kept and retried. */
    fun setDisplayBrightness(displayId: Int, brightness: Float, temporary: Boolean): Boolean =
        RootHelper.binder?.let {
            runCatching { it.setDisplayBrightness(displayId, brightness, temporary) }.getOrDefault(false)
        } ?: false

    /** Mirrors a physical display's layer stack onto [surface] via the root helper (Replay Buffer capture). */
    fun startDisplayMirror(surface: Surface, layerStack: Int, srcW: Int, srcH: Int, dstW: Int, dstH: Int): Boolean =
        RootHelper.binder?.let {
            runCatching { it.startDisplayMirror(surface, layerStack, srcW, srcH, dstW, dstH) }.getOrDefault(false)
        } ?: false

    /** Adds a mirror of another display without stopping the current one (Replay Buffer's both-screens capture). */
    fun addDisplayMirror(surface: Surface, layerStack: Int, srcW: Int, srcH: Int, dstW: Int, dstH: Int): Boolean =
        RootHelper.binder?.let {
            runCatching { it.addDisplayMirror(surface, layerStack, srcW, srcH, dstW, dstH) }.getOrDefault(false)
        } ?: false

    fun stopDisplayMirror() {
        RootHelper.binder?.let { runCatching { it.stopDisplayMirror() } }
    }

    /** Has the root helper stream game audio and/or the mic into [out] as PCM (Replay Buffer); false if unavailable. */
    fun startAudioCapture(out: ParcelFileDescriptor, game: Boolean, mic: Boolean): Boolean =
        RootHelper.binder?.let { runCatching { it.startAudioCapture(out, game, mic) }.getOrDefault(false) } ?: false

    fun stopAudioCapture() {
        RootHelper.binder?.let { runCatching { it.stopAudioCapture() } }
    }

    /**
     * FPS of the game task (helper only), looked for on [preferredDisplayId] after the focused task and before the
     * other displays; null when the helper is down or the call fails.
     */
    fun taskFps(preferredDisplayId: Int): TaskFpsSample? =
        RootHelper.binder?.let { h ->
            runCatching {
                val b = h.taskFps(preferredDisplayId)
                TaskFpsSample(
                    fps = b.getFloat(TaskFps.KEY_FPS, -1f),
                    taskId = b.getInt(TaskFps.KEY_TASK_ID, -1),
                    packageName = b.getString(TaskFps.KEY_PACKAGE),
                    displayId = b.getInt(TaskFps.KEY_DISPLAY_ID, -1),
                    ageMs = b.getLong(TaskFps.KEY_AGE_MS, -1L),
                    trackedMs = b.getLong(TaskFps.KEY_TRACKED_MS, -1L),
                    layerFps = b.getFloat(TaskFps.KEY_LAYER_FPS, -1f),
                    layerFrames = b.getInt(TaskFps.KEY_LAYER_FRAMES, -1),
                    panelHz = b.getFloat(TaskFps.KEY_PANEL_HZ, -1f),
                    nominalHz = b.getFloat(TaskFps.KEY_NOMINAL_HZ, -1f),
                )
            }.onFailure { Log.w("PrivilegedAccess", "taskFps failed", it) }.getOrNull()
        }

    fun stopTaskFps() {
        RootHelper.binder?.let { runCatching { it.stopTaskFps() } }
    }

    /** SurfaceFlinger's global composite counter straight over the helper binder; null without the helper. */
    fun surfaceFlingerFrameCount(): Long? =
        RootHelper.binder?.let { h -> runCatching { h.surfaceFlingerFrameCount() }.getOrNull()?.takeIf { it >= 0 } }

    /** The focused root task (helper only); null when the helper is down, the call fails or nothing is focused. */
    fun focusedTask(): FocusedTaskInfo? =
        RootHelper.binder?.let { h ->
            runCatching {
                val b = h.focusedTask()
                b.getString(FocusedTask.KEY_PACKAGE)?.let { pkg ->
                    FocusedTaskInfo(
                        packageName = pkg,
                        displayId = b.getInt(FocusedTask.KEY_DISPLAY_ID, -1),
                        activityType = b.getInt(FocusedTask.KEY_ACTIVITY_TYPE, -1),
                        windowingMode = b.getInt(FocusedTask.KEY_WINDOWING_MODE, -1),
                    )
                }
            }.onFailure { Log.w("PrivilegedAccess", "focusedTask failed", it) }.getOrNull()
        }

    /** AYN's keyboard screen pin (helper only); -1 when the helper is down or the firmware lacks it. */
    fun getPinScreenMode(): Int =
        RootHelper.binder?.let { runCatching { it.getPinScreenMode() }.getOrDefault(-1) } ?: -1

    /** Sets that pin (0 = not pinned); false when the helper is down or the call failed. */
    fun setPinScreenMode(mode: Int): Boolean =
        RootHelper.binder?.let { runCatching { it.setPinScreenMode(mode) }.getOrDefault(false) } ?: false

    /**
     * Arms or disarms the helper's stock recovery: when armed and this app goes away for good (uninstall,
     * force-stop, a crash it doesn't come back from), the helper restores the stock assistant before exiting.
     */
    fun setStockRecoveryArmed(armed: Boolean) {
        RootHelper.stockRecoveryArmed = armed
    }
}

/** "Class: message" for a failed check, unwrapping reflection's wrapper so the real cause shows. */
internal fun describeFailure(t: Throwable): String {
    val cause = (t as? InvocationTargetException)?.targetException ?: t
    return listOfNotNull(cause.javaClass.simpleName.ifEmpty { cause.javaClass.name }, cause.message?.take(200)).joinToString(": ")
}
