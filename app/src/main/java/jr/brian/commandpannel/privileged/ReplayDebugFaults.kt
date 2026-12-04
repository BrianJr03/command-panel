package jr.brian.commandpannel.privileged

import jr.brian.commandpannel.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Debug builds only: simulated out-of-memory errors for the Replay Buffer (#154), so a device script can check what
 * happens when the ring runs out of memory without filling the 512 MB heap. Armed by the service's
 * `DEBUG_REPLAY_OOM` broadcast; each fault fires once. Release builds never throw: [BuildConfig.DEBUG] is false there.
 */
object ReplayDebugFaults {
    private val captureFault = AtomicBoolean(false)
    private val saveFault = AtomicBoolean(false)

    /** The next new ring chunk fails, as if the heap were full while recording. */
    fun failNextChunk() {
        if (BuildConfig.DEBUG) captureFault.set(true)
    }

    /** The next save fails while cutting its clip, as if the heap were full while saving. */
    fun failNextSave() {
        if (BuildConfig.DEBUG) saveFault.set(true)
    }

    internal fun throwIfCaptureFault() {
        if (BuildConfig.DEBUG && captureFault.compareAndSet(true, false)) throw OutOfMemoryError("simulated (debug): replay chunk")
    }

    internal fun throwIfSaveFault() {
        if (BuildConfig.DEBUG && saveFault.compareAndSet(true, false)) throw OutOfMemoryError("simulated (debug): replay save")
    }
}
