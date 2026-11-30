package jr.brian.commandpannel.privileged.helper

import android.os.IBinder
import android.util.Log

/**
 * AYN's "pin keyboard to a screen" choice, through the vendor methods the Thor firmware adds to `IWindowManager`:
 * `getPinScreenMode()` / `setPinScreenMode(int)` (0 = not pinned, the keyboard follows focus). Runnable only from the
 * root helper. Resolved reflectively since they're not in the SDK; firmware without them reads as -1.
 */
object ImePin {
    private const val TAG = "ImePin"

    private val wm: Any? by lazy {
        runCatching {
            val binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String::class.java).invoke(null, "window") as IBinder
            Class.forName("android.view.IWindowManager\$Stub")
                .getMethod("asInterface", IBinder::class.java).invoke(null, binder)
        }.onFailure { Log.w(TAG, "IWindowManager unavailable", it) }.getOrNull()
    }

    /** The current mode, or -1 when the firmware doesn't have the API. */
    fun get(): Int {
        val w = wm ?: return -1
        return runCatching { w.javaClass.getMethod("getPinScreenMode").invoke(w) as Int }
            .onFailure { if (it !is NoSuchMethodException) Log.w(TAG, "getPinScreenMode failed", it) }
            .getOrDefault(-1)
    }

    /** True if the call went through. */
    fun set(mode: Int): Boolean {
        val w = wm ?: return false
        return runCatching {
            w.javaClass.getMethod("setPinScreenMode", Int::class.javaPrimitiveType).invoke(w, mode)
        }.onFailure { Log.w(TAG, "setPinScreenMode($mode) failed", it) }.isSuccess
    }
}
