package jr.brian.commandpannel.system

import kotlin.math.abs

/**
 * Pure parsing/formatting for the hardware telemetry the stock Settings tab shows, split out so it is unit-tested
 * without a device. Raw unit → display rules come straight from the teardown (NOTES.md §6).
 */
object TelemetryReader {

    /** Thermal zone millidegrees → °C; stock divides by 1000 when the raw value is out of the −30..250 range. */
    fun parseTempC(raw: String): Int? {
        val v = raw.trim().toDoubleOrNull() ?: return null
        val c = if (v in -30.0..250.0) v else v / 1000.0
        return c.toInt()
    }

    /** CPU `cpuinfo_cur_freq` is kHz; prime-core clock shown in GHz. */
    fun kHzToGhz(raw: String): Float? = raw.trim().toLongOrNull()?.let { it / 1_000_000f }

    /**
     * The first of [raws] that holds a number, or "" if none does. Newer Thor firmware makes `cpuinfo_cur_freq`
     * root-only (the app's read comes back empty), so the CPU clock falls back to `scaling_cur_freq` (#87).
     */
    fun firstReading(vararg raws: String): String = raws.firstOrNull { it.trim().toLongOrNull() != null } ?: ""

    /** GPU `cur_freq` is Hz; shown in MHz. */
    fun hzToMhz(raw: String): Int? = raw.trim().toLongOrNull()?.let { (it / 1_000_000L).toInt() }

    fun fraction(cur: String, max: String): Float? {
        val c = cur.trim().toDoubleOrNull() ?: return null
        val m = max.trim().toDoubleOrNull() ?: return null
        if (m <= 0.0) return null
        return (c / m).toFloat().coerceIn(0f, 1f)
    }

    /** Net battery/system power in watts: current(µA) × voltage(µV), each scaled to base units. */
    fun powerWatts(currentNowUa: String, voltageNowUv: String): Float? {
        val i = currentNowUa.trim().toDoubleOrNull() ?: return null
        val v = voltageNowUv.trim().toDoubleOrNull() ?: return null
        return ((i / 1_000_000.0) * (v / 1_000_000.0)).toFloat()
    }

    /** Top of the power ring's scale in watts (the stock charge ceiling; heavy draw on battery stays below it). */
    const val POWER_SCALE_MAX_W = 25f

    /** Net power below this magnitude counts as idle, so sensor noise around 0 W doesn't flip the charging label. */
    const val POWER_CHARGING_MIN_W = 0.1f

    /**
     * Power ring fraction: the magnitude of [watts] over 0..[POWER_SCALE_MAX_W], so the ring grows with the number
     * shown whether the battery is charging or draining. The direction is shown by [isCharging], not the ring.
     */
    fun powerFraction(watts: Float): Float = (abs(watts) / POWER_SCALE_MAX_W).coerceIn(0f, 1f)

    /** Positive net battery power means the battery is charging (it reads negative on battery). */
    fun isCharging(watts: Float): Boolean = watts > POWER_CHARGING_MIN_W

    /** Frame counter out of `service call SurfaceFlinger 1013` output, e.g. "Result: Parcel(00024f0e …)". */
    fun parseSurfaceFlingerFrames(output: String): Long? {
        val idx = output.indexOf("Parcel(")
        if (idx < 0) return null
        val hex = output.substring(idx + 7)
            .takeWhile { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }
            .take(8)
        // A valid frame-counter parcel is exactly 8 hex chars; "Parcel(Error: …)" is not one.
        return if (hex.length == 8) hex.toLongOrNull(16) else null
    }

    /**
     * Frames between two reads of the 32-bit SurfaceFlinger counter (both read as unsigned), allowing for one
     * wrap-around; null when either sample is missing.
     */
    fun frameDelta(prev: Long?, now: Long?): Long? {
        if (prev == null || now == null) return null
        val d = now - prev
        return if (d >= 0) d else d + (1L shl 32)
    }

    /** FPS from two frame-counter samples, rounded to the nearest frame; capped at the panel's refresh rate. */
    fun fps(deltaFrames: Long, deltaMs: Long, cap: Int): Int {
        if (deltaMs <= 0 || deltaFrames < 0) return 0
        val raw = Math.round(deltaFrames * 1000.0 / deltaMs).toInt()
        return raw.coerceIn(0, cap)
    }

    /** A per-task reading older than this means the callback stopped (task gone, helper restarted, game paused). */
    const val TASK_FPS_MAX_AGE_MS = 2_000L

    /**
     * How long a freshly tracked game task may go without its first report before it counts as not drawing (#135).
     * FpsReporter reports about every 500 ms while the task presents, so a running game reports well inside this;
     * it matches [TASK_FPS_MAX_AGE_MS] so "not drawing" means the same thing before and after the first report.
     * Inside the window the panel keeps showing the compositor count rather than flashing 0 on a game just brought up.
     */
    const val TASK_FPS_FIRST_REPORT_GRACE_MS = TASK_FPS_MAX_AGE_MS

    /**
     * The AYN Thor's top AMOLED (MIPI command mode) refreshes a little under its nominal rate while the OS still
     * reports the nominal VSYNC period, so a game locked to the refresh rate reads under 120 or 60 (#134). The ratio
     * of real to nominal depends on the refresh mode and differs between units, so each mode uses the slowest seen,
     * with a little margin: a faster panel's locked reading lands on the plateau in [correctTaskFps] all the same.
     *
     * 120 Hz mode: one unit measured 117.85 Hz (ratio 0.9821) from SurfaceFlinger present timestamps.
     */
    const val THOR_TOP_PANEL_CLOCK_RATIO_120 = 0.981f

    /**
     * 60 Hz mode (see [THOR_TOP_PANEL_CLOCK_RATIO_120]): one unit measured 59.49 Hz (ratio 0.9914) from present
     * timestamps; a user reported 59.21 Hz (ratio 0.9867), the slowest seen.
     */
    const val THOR_TOP_PANEL_CLOCK_RATIO_60 = 0.9867f

    /** A measured panel ratio outside this range is a bad measurement (a mode switch mid-sample, a VRR panel). */
    private const val MEASURED_RATIO_MIN = 0.95f
    private const val MEASURED_RATIO_MAX = 1.02f

    /**
     * Real over nominal refresh measured from the game's present intervals on its own display (#136), so the
     * correction fits this unit and this mode instead of the slowest panel seen. Null when there is no measurement
     * or it is implausible; a panel at or above nominal gives 1 (no correction).
     */
    fun measuredClockRatio(panelHz: Float, nominalHz: Float): Float? {
        if (!(panelHz > 0f) || !(nominalHz > 0f)) return null
        val ratio = panelHz / nominalHz
        if (ratio < MEASURED_RATIO_MIN || ratio > MEASURED_RATIO_MAX) return null
        return ratio.coerceAtMost(1f)
    }

    /** Width of the ramp under each target's real rate, as a fraction of the target (4.8 FPS under 120). */
    private const val TASK_FPS_RAMP_FRACTION = 0.04f

    /** Refresh divisors corrected: full, half, third and quarter rate (120, 60, 40, 30 at 120 Hz). */
    private const val TASK_FPS_TARGET_DIVISORS = 4

    /**
     * Panel clock ratio for a game on [displayId] with the panel's nominal peak [cap]: the Thor's top screen
     * (display 0) only, picked by refresh mode (120 Hz for a cap of 90 or more, else 60 Hz); 1 (no correction) on
     * any other device or display. With the peak at 120 and the panel dropped to 60 Hz mode, a 60 Hz lock reads at
     * most 60 x 0.9867, which is still on the 120 Hz ratio's half-rate plateau (from 60 x 0.981).
     */
    fun panelClockRatio(isThor: Boolean, displayId: Int, cap: Int): Float = when {
        !isThor || displayId != 0 -> 1f
        cap >= 90 -> THOR_TOP_PANEL_CLOCK_RATIO_120
        else -> THOR_TOP_PANEL_CLOCK_RATIO_60
    }

    /**
     * Maps a per-task FPS reading to the number shown, correcting a panel that refreshes at [clockRatio] times its
     * nominal rate (#134). For each target `cap / k` (k = 1..4), with `real = target * clockRatio`:
     * - a reading from `real` up to the target is shown as the target: a game locked to the refresh (or to every
     *   k-th refresh) reads `real`, and a game holding its own wall-clock cap at the target reads the target itself;
     * - a reading in a ramp just under `real` is stretched linearly onto the range up to the target, so one or two
     *   dropped frames step down smoothly instead of jumping from the target to a number several frames lower;
     * - any other reading is rounded as is (a game capped at 90 by its own clock still shows 90).
     * With [clockRatio] 1 (unknown device, bottom screen) this is plain rounding. Always within 0..[cap]; NaN and
     * negative readings give 0.
     */
    fun correctTaskFps(raw: Float, cap: Int, clockRatio: Float): Int {
        if (raw.isNaN() || raw <= 0f || cap <= 0) return 0
        if (raw >= cap) return cap
        if (clockRatio > 0.9f && clockRatio < 1f) {
            for (k in 1..TASK_FPS_TARGET_DIVISORS) {
                val target = cap.toFloat() / k
                val real = target * clockRatio
                val rampStart = real - target * TASK_FPS_RAMP_FRACTION
                when {
                    raw > target -> {}
                    raw >= real -> return Math.round(target).coerceIn(0, cap)
                    raw >= rampStart -> {
                        val stretched = rampStart + (raw - rampStart) * (target - rampStart) / (real - rampStart)
                        return Math.round(stretched).coerceIn(0, cap)
                    }
                }
            }
        }
        return Math.round(raw).coerceIn(0, cap)
    }

    /** An FPS value and where it came from: the game task's own frames, or every frame the compositor showed. */
    data class FpsReading(val fps: Int, val compositor: Boolean)

    /**
     * The game's FPS counted from its layer presents ([layerFps], #136) when the helper has one, else the per-task
     * FPS when the sample is fresh (either corrected by [correctTaskFps] with [clockRatio]). When a game task is
     * being tracked ([taskId] > 0 and the callback registered [trackedMs] ago) but has no fresh report, the game has
     * stopped drawing, so it shows 0 rather than the screen-wide count (#135), except within
     * [TASK_FPS_FIRST_REPORT_GRACE_MS] of registering, before its first report can be expected. Otherwise (no game,
     * helper down, registration failed) it is the global composite FPS, flagged [FpsReading.compositor] so the
     * panel can say so. Always capped at the panel's refresh rate.
     */
    fun chooseFps(
        taskFps: Float?,
        taskAgeMs: Long?,
        globalFps: Int,
        cap: Int,
        taskId: Int = -1,
        trackedMs: Long = -1L,
        clockRatio: Float = 1f,
        layerFps: Float = -1f,
    ): FpsReading {
        val fresh = taskFps != null && taskFps >= 0f && taskAgeMs != null && taskAgeMs in 0..TASK_FPS_MAX_AGE_MS
        // The helper's own count from the game's layer presents (#136) is always current. FpsReporter drops to 0 for
        // seconds while a game draws, but never counts frames that weren't shown, so the higher of the two wins: it
        // also covers a game drawing on a layer the helper didn't pick. A stopped game reads 0 on both.
        if (layerFps >= 0f) {
            val best = if (fresh) maxOf(layerFps, taskFps!!) else layerFps
            return FpsReading(correctTaskFps(best, cap, clockRatio), compositor = false)
        }
        if (fresh) return FpsReading(correctTaskFps(taskFps!!, cap, clockRatio), compositor = false)
        val tracked = taskId > 0 && trackedMs >= 0L
        if (tracked && trackedMs > TASK_FPS_FIRST_REPORT_GRACE_MS) return FpsReading(0, compositor = false)
        return FpsReading(globalFps.coerceIn(0, cap), compositor = true)
    }
}
