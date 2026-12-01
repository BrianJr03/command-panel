package jr.brian.commandpannel.privileged.helper

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure parsing and math for counting a game's frames from SurfaceFlinger's per-layer present timestamps
 * (`dumpsys SurfaceFlinger --list` and `--latency <layer>`), split out so it is unit tested without a device (#136).
 * FpsReporter (the task FPS callback) sometimes reports 0 for runs of seconds while the game presents steadily; the
 * layer's own present fences don't. The same intervals also give the panel's real refresh period (#134).
 */
object LayerFrames {

    /** Presents counted for the FPS: those in the last second before the dump. */
    const val WINDOW_NS = 1_000_000_000L

    /** A layer quiet for longer than this (and 3 of its own frame intervals) is slowing down or has stopped. */
    private const val IDLE_NS = 100_000_000L

    /** Intervals up to this many vsyncs feed the period; longer ones could round to the wrong count. */
    private const val MAX_VSYNCS_PER_INTERVAL = 8

    /** An interval this far (as a fraction) off a whole number of nominal vsyncs is not on the vsync grid. */
    private const val GRID_TOLERANCE = 0.05

    /** Vsyncs needed before a measured period is trusted. */
    const val MIN_PERIOD_VSYNCS = 30

    /** Layers dumped per sample at most, best first (see [layerCandidates]). */
    const val MAX_CANDIDATES = 3

    /** What `--latency` gave: the nominal VSYNC period SurfaceFlinger reports and the layer's present times (ns). */
    data class Latency(val nominalPeriodNs: Long, val presentsNs: List<Long>)

    /**
     * Parses `--latency` output: the first line is the VSYNC period, then one "desired actual ready" line per frame.
     * Keeps the actual present times that are set (0 is no frame, Long.MAX_VALUE is a fence still pending), sorted.
     * Null when there is no period (no output); an unknown layer gives a period with no presents.
     */
    fun parseLatency(output: String): Latency? {
        val lines = output.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val period = lines.firstOrNull()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        val presents = lines.drop(1).mapNotNull { line ->
            val parts = line.split(Regex("\\s+"))
            if (parts.size != 3) return@mapNotNull null
            parts[1].toLongOrNull()?.takeIf { it > 0 && it != Long.MAX_VALUE }
        }.distinct().sorted()
        return Latency(period, presents)
    }

    /**
     * Layers of [pkg]'s windows that hold buffers, from `--list` output, best first: SurfaceView BLAST layers (where
     * games usually draw), then the activity's own buffer layer (`pkg/Activity#id`). Window containers (`<hex> pkg/…`),
     * input sinks, backgrounds and bounds layers never get buffers, so they are skipped. At most [MAX_CANDIDATES].
     */
    fun layerCandidates(listOutput: String, pkg: String): List<String> {
        if (pkg.isBlank()) return emptyList()
        val names = listOutput.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        val surfaceViews = names.filter { it.startsWith("SurfaceView[$pkg/") && it.contains("(BLAST)") }
        val main = names.filter { it.startsWith("$pkg/") }
        return (surfaceViews + main).distinct().take(MAX_CANDIDATES)
    }

    /** A layer's frame rate over the last [WINDOW_NS] before the dump, and how many presents that counted. */
    data class LayerRate(val fps: Float, val frames: Int)

    /**
     * Frames per second of the presents in the window ending at [nowNs] (the dump time, same monotonic clock).
     * While the layer keeps presenting it is frames over the span they cover, so a game locked to the refresh reads
     * the panel's real rate exactly; once the layer has been quiet for a while (3 of its intervals and at least
     * 100 ms) the span runs to [nowNs], so a game that is stopping reads lower and a stopped one reads 0.
     */
    fun rate(presentsNs: List<Long>, nowNs: Long): LayerRate {
        val recent = presentsNs.filter { it > nowNs - WINDOW_NS && it <= nowNs }
        if (recent.size < 2) return LayerRate(0f, recent.size)
        val first = recent.first()
        val last = recent.last()
        val intervals = recent.size - 1
        val span = last - first
        if (span <= 0) return LayerRate(0f, recent.size)
        val idle = nowNs - last
        val end = if (idle > maxOf(IDLE_NS, 3 * span / intervals)) nowNs else last
        return LayerRate((intervals * 1e9 / (end - first)).toFloat(), recent.size)
    }

    /**
     * Accumulates the real refresh period from present intervals across samples: each interval is rounded to whole
     * nominal vsyncs (1..8, and only when it sits on the grid), so the sum of intervals over the sum of vsyncs is the
     * real period. Only presents newer than the last one seen are added, so overlapping dumps don't count twice.
     * Starts over when the nominal period (the refresh mode) or the display changes.
     */
    class PeriodAccumulator {
        private var nominalNs = 0L
        private var displayId = Int.MIN_VALUE
        private var lastSeenNs = 0L
        private var totalNs = 0.0
        private var vsyncs = 0L

        fun reset() {
            nominalNs = 0L; displayId = Int.MIN_VALUE; lastSeenNs = 0L; totalNs = 0.0; vsyncs = 0L
        }

        /** Adds the intervals of [presentsNs] (sorted) newer than the last present seen. */
        fun add(nominalPeriodNs: Long, presentsNs: List<Long>, display: Int) {
            if (nominalPeriodNs <= 0) return
            if (nominalPeriodNs != nominalNs || display != displayId) {
                reset()
                nominalNs = nominalPeriodNs
                displayId = display
            }
            var prev = presentsNs.lastOrNull { it <= lastSeenNs }
            for (t in presentsNs) {
                if (t <= lastSeenNs) continue
                if (prev != null) {
                    val d = t - prev
                    val k = (d.toDouble() / nominalPeriodNs).roundToInt()
                    if (k in 1..MAX_VSYNCS_PER_INTERVAL && abs(d.toDouble() / k - nominalPeriodNs) <= nominalPeriodNs * GRID_TOLERANCE) {
                        totalNs += d
                        vsyncs += k
                    }
                }
                prev = t
            }
            presentsNs.lastOrNull()?.let { if (it > lastSeenNs) lastSeenNs = it }
        }

        /** The measured refresh rate in Hz, or -1 until [MIN_PERIOD_VSYNCS] vsyncs have been seen. */
        fun realHz(): Float = if (vsyncs >= MIN_PERIOD_VSYNCS) (1e9 * vsyncs / totalNs).toFloat() else -1f

        /** The nominal refresh rate in Hz of the current mode, or -1 before any sample. */
        fun nominalHz(): Float = if (nominalNs > 0) (1e9 / nominalNs).toFloat() else -1f
    }
}
