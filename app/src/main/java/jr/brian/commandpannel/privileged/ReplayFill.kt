package jr.brian.commandpannel.privileged

/**
 * How much of the Replay Buffer window a save would cover right now (#153). Right after arming (or a setting change
 * re-arms it) a clip only holds what has been recorded since, so the companion shows "N of W s ready" until it's full.
 */
data class ReplayFill(val readySeconds: Int, val windowSeconds: Int) {
    val isFull: Boolean get() = readySeconds >= windowSeconds

    companion object {
        /** A span this close to the window counts as full, so a 30 fps ring that holds 89.97 s reads as 90 of 90. */
        const val FULL_TOLERANCE_US = 500_000L

        /**
         * From the ring's buffered video span ([bufferedUs], newest minus oldest kept frame) and its window. The span
         * can run past the window by the keyframe slack, so it is capped there; short of full, seconds round down, so
         * it never claims more than a save would hold.
         */
        fun of(bufferedUs: Long, windowUs: Long): ReplayFill {
            val window = windowUs.coerceAtLeast(0L)
            val windowSeconds = ((window + 500_000L) / 1_000_000L).toInt()
            val buffered = bufferedUs.coerceAtLeast(0L)
            val ready = if (buffered + FULL_TOLERANCE_US >= window) {
                windowSeconds
            } else {
                (buffered / 1_000_000L).toInt().coerceAtMost(windowSeconds)
            }
            return ReplayFill(ready, windowSeconds)
        }
    }
}

/**
 * A clip saved before the buffer was full (#153): "Saved a [clipSeconds] s clip. Full [windowSeconds] s clips in
 * [fullInSeconds] seconds."
 */
data class ReplayEarlySave(val clipSeconds: Int, val windowSeconds: Int, val fullInSeconds: Int) {
    companion object {
        /**
         * From the fill when the clip was cut and the clip's own length, or `null` when the buffer was full (a save
         * then reads as it always has). The clip length is rounded and kept under the window, and the wait is what's
         * left of the window after it (at least 1 s), so the two always add up to the window.
         */
        fun of(fill: ReplayFill?, clipDurationUs: Long): ReplayEarlySave? {
            if (fill == null || fill.isFull || fill.windowSeconds <= 1) return null
            val window = fill.windowSeconds
            val clip = ((clipDurationUs.coerceAtLeast(0L) + 500_000L) / 1_000_000L).toInt().coerceIn(1, window - 1)
            return ReplayEarlySave(clip, window, window - clip)
        }
    }
}

/**
 * Process-wide: the armed Replay Buffer's fill, read on demand. The capture engine attaches a reader while it runs
 * (not for debug captures); the companion polls [current] about once a second.
 */
object ReplayFillStatus {
    @Volatile private var source: (() -> ReplayFill?)? = null

    /** The running capture's fill, or `null` when Replay Buffer isn't armed. */
    fun current(): ReplayFill? = source?.invoke()

    @Synchronized
    internal fun attach(reader: () -> ReplayFill?) {
        source = reader
    }

    /** Clears the reader, only if it is still [reader] (another capture may have taken over). */
    @Synchronized
    internal fun detach(reader: () -> ReplayFill?) {
        if (source === reader) source = null
    }
}
