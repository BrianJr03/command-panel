package jr.brian.commandpannel.privileged

import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What one saved clip cost (#131). Bytes are the ring's buffer memory, not the process's. */
data class ReplayClipStats(
    /** The ring's allocated bytes (live chunks plus the spare) when the clip was cut. */
    val bufferBytes: Long,
    /** The most the ring had allocated since capture was armed. */
    val peakBytes: Long,
    /** The saved file's size. */
    val fileBytes: Long,
    /** The clip's length. */
    val lengthUs: Long,
    /** Wall time of the whole save, from the cut to the copy into the clips folder. */
    val saveMs: Long,
    /** When the save finished, in epoch milliseconds. */
    val atMs: Long,
)

/**
 * Replay Buffer stats across saves (#131): the last clip, plus the buffer memory of the last [MAX_SAMPLES] clips saved
 * with the same [configKey] for the average. A save with another config key starts the average over. Pure, so the
 * JVM tests can cover it; [ReplayStatsStore] keeps it in the prefs.
 */
data class ReplayStats(
    val configKey: String? = null,
    val last: ReplayClipStats? = null,
    /** Buffer memory at save of recent clips, oldest first, at most [MAX_SAMPLES]. */
    val samples: List<Long> = emptyList(),
) {
    val sampleCount: Int get() = samples.size

    /** Average buffer memory at save over [samples], or `null` before the first save. */
    val averageBufferBytes: Long? get() = if (samples.isEmpty()) null else samples.sum() / samples.size

    fun record(configKey: String, clip: ReplayClipStats): ReplayStats {
        val kept = if (configKey == this.configKey) samples else emptyList()
        return ReplayStats(configKey, clip, (kept + clip.bufferBytes).takeLast(MAX_SAMPLES))
    }

    /** Compact pref form: `v1;<configKey>;<last fields, comma separated, or empty>;<samples, comma separated>`. */
    fun encode(): String {
        val lastPart = last?.let { listOf(it.bufferBytes, it.peakBytes, it.fileBytes, it.lengthUs, it.saveMs, it.atMs).joinToString(",") }.orEmpty()
        return listOf(VERSION, configKey.orEmpty(), lastPart, samples.joinToString(",")).joinToString(";")
    }

    companion object {
        const val MAX_SAMPLES = 10
        private const val VERSION = "v1"
        val EMPTY = ReplayStats()

        /** The settings that change how much memory a clip needs; a change starts the average over. */
        fun configKey(preset: ReplayBitratePreset, windowSeconds: Int, target: ReplayTarget, fps: Int): String =
            "${preset.key}/$windowSeconds/${target.key}/$fps"

        /** Reads [encode]'s form back; anything missing, from another version or corrupt gives [EMPTY]. */
        fun decode(raw: String?): ReplayStats {
            if (raw.isNullOrEmpty()) return EMPTY
            val parts = raw.split(';')
            if (parts.size != 4 || parts[0] != VERSION) return EMPTY
            val key = parts[1].ifEmpty { null }
            val last = if (parts[2].isEmpty()) null else {
                val f = parts[2].split(',').map { it.toLongOrNull() ?: return EMPTY }
                if (f.size != 6) return EMPTY
                ReplayClipStats(f[0], f[1], f[2], f[3], f[4], f[5])
            }
            val samples = if (parts[3].isEmpty()) emptyList() else parts[3].split(',').map { it.toLongOrNull() ?: return EMPTY }
            return ReplayStats(key, last, samples.takeLast(MAX_SAMPLES))
        }
    }
}

/**
 * Process-wide Replay Buffer stats (#131), kept in the `replay_stats` pref so they survive restarts. The controller
 * records one sample per successful save; the companion collects [stats] and polls [liveBufferBytes].
 */
object ReplayStatsStore {
    const val PREF = "replay_stats"

    @Volatile private var prefs: SharedPreferences? = null
    private val _stats = MutableStateFlow(ReplayStats.EMPTY)
    val stats: StateFlow<ReplayStats> = _stats

    /** Reads the stored stats once per process; later calls are ignored. */
    @Synchronized
    fun init(prefs: SharedPreferences) {
        if (this.prefs != null) return
        this.prefs = prefs
        _stats.value = ReplayStats.decode(runCatching { prefs.getString(PREF, null) }.getOrNull())
    }

    /** Synchronized so the pref writes land in the same order as the flow updates. */
    @Synchronized
    fun record(configKey: String, clip: ReplayClipStats): ReplayStats {
        val next = _stats.value.record(configKey, clip)
        _stats.value = next
        prefs?.edit()?.putString(PREF, next.encode())?.apply()
        return next
    }

    @Synchronized
    fun reset() {
        _stats.value = ReplayStats.EMPTY
        prefs?.edit()?.remove(PREF)?.apply()
    }

    /** Reads the armed ring's buffer memory; set by the capture engine while it runs. */
    @Volatile private var liveSource: (() -> Long)? = null

    /** The running capture's buffer memory right now, or 0 when Replay Buffer isn't armed. Cheap; poll it ~1/s. */
    fun liveBufferBytes(): Long = liveSource?.invoke() ?: 0L

    @Synchronized
    internal fun attachLive(source: () -> Long) {
        liveSource = source
    }

    /** Clears the live reader, only if it is still [source] (another capture may have taken over). */
    @Synchronized
    internal fun detachLive(source: () -> Long) {
        if (liveSource === source) liveSource = null
    }
}
