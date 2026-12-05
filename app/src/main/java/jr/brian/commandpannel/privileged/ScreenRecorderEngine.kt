package jr.brian.commandpannel.privileged

import androidx.annotation.StringRes
import jr.brian.commandpannel.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Which screen(s) the Replay Buffer captures (`replay_target` pref); [mode] is the [ScreenRecorderEngine] target. */
enum class ReplayTarget(val key: String, val mode: Int, @StringRes val labelRes: Int) {
    TOP("top", ScreenRecorderEngine.TARGET_TOP, R.string.replay_target_top),
    BOTTOM("bottom", ScreenRecorderEngine.TARGET_BOTTOM, R.string.replay_target_bottom),
    BOTH("both", ScreenRecorderEngine.TARGET_BOTH, R.string.replay_target_both);

    companion object {
        val DEFAULT = TOP

        fun fromKey(key: String?): ReplayTarget = entries.firstOrNull { it.key == key } ?: DEFAULT
    }
}

/**
 * Replay-buffer sizing, bitrate and clip-path math (ported from the fork, feature 11). The actual screen capture is
 * Command Panel's own [ReplayCaptureEngine]; these pure helpers decide how big the ring buffer is, what bitrate to
 * encode at, and where a saved clip may be written.
 */
object ScreenRecorderEngine {

    // Capture targets.
    const val TARGET_TOP = 0
    const val TARGET_BOTTOM = 1
    const val TARGET_BOTH = 2

    const val AUDIO_BIT_RATE = 192_000

    const val REPLAY_STORAGE_ROOT = "/storage/emulated/0"
    const val DEFAULT_REPLAY_CLIPS_RELATIVE_DIR = "TCP Clips"
    const val REPLAY_CLIPS_DIR = "$REPLAY_STORAGE_ROOT/$DEFAULT_REPLAY_CLIPS_RELATIVE_DIR"
    internal const val MAX_REPLAY_DIR_DEPTH = 8
    private const val MAX_REPLAY_DIR_SEGMENT_LENGTH = 64
    private val REPLAY_DIR_FORBIDDEN_CHARS = Regex("[\\\\:*?\"<>|\\u0000-\\u001F]")
    val REPLAY_WINDOW_OPTIONS_SECONDS = listOf(15, 30, 60, 90)
    const val DEFAULT_REPLAY_WINDOW_SECONDS = 30
    /**
     * Safety ceiling for the ring (#152), well above what any preset, target and frame rate needs for the longest
     * window (Both on High at 60 fps for 90 s needs about 332 MB), so the selected length always fits. The ring only
     * allocates what the live clip needs, so a high ceiling costs nothing by itself.
     */
    const val MAX_REPLAY_BUFFER_BYTES = 512L * 1024L * 1024L // 512 MB
    private const val MIN_REPLAY_BUFFER_BYTES = 8L * 1024L * 1024L
    /** Room over the target bitrate: CBR stays within a few percent of it (#150), VBR overshot it by up to 45%. */
    private const val REPLAY_HEADROOM_CBR = 1.25
    private const val REPLAY_HEADROOM_VBR = 1.5
    /** Highest `_n` tried for clips saved in the same second; nobody saves 99 clips a second. */
    const val MAX_REPLAY_NAME_ATTEMPTS = 99
    /** `Replay_<ts>[_<n>]_<Top|Bottom|Both>[_trim].mp4`; groups: timestamp, `_n`, screen, `_trim`. */
    private val REPLAY_CLIP_NAME_REGEX =
        Regex("^(Replay_[0-9]{8}_[0-9]{6})(_[0-9]+)?_(Top|Bottom|Both)(_trim)?\\.mp4$")

    // Error / stop-reason codes shared with the app.
    const val REPLAY_ERR_ALREADY_ARMED = "already_armed"
    const val REPLAY_ERR_NOT_ARMED = "not_armed"
    const val REPLAY_ERR_SAVING = "saving"
    const val REPLAY_ERR_LOW_STORAGE = "low_storage"
    const val REPLAY_ERR_EMPTY = "empty"
    const val REPLAY_ERR_NO_KEYFRAME = "no_keyframe"
    const val REPLAY_ERR_INVALID_PATH = "invalid_path"
    const val REPLAY_ERR_START_FAILED = "start_failed"
    const val REPLAY_ERR_OUT_OF_MEMORY = "out_of_memory"
    const val REPLAY_ERR_WRITE_FAILED = "write_failed"

    /** Longest side of a single captured screen in the encoded clip; both screens share this width. */
    const val REPLAY_MAX_EDGE = 1280

    /** A screen's place in the encoded frame, in pixels from the top-left corner. */
    data class Region(val left: Int, val top: Int, val width: Int, val height: Int)

    /** The encoded frame size and where each captured screen goes in it (null for a screen that isn't captured). */
    data class ReplayLayout(val width: Int, val height: Int, val top: Region?, val bottom: Region?)

    /**
     * Encoder frame for [target], given each screen's real size. One screen is scaled to fit [REPLAY_MAX_EDGE] (never
     * up). Both screens are stacked like the device: the top screen above, the bottom one centered under it, at the
     * same scale (the Thor's panels have the same pixel density), with black around the smaller one. Frame sides are
     * multiples of 16, which every H.264 encoder accepts.
     */
    fun replayLayout(target: ReplayTarget, topW: Int, topH: Int, bottomW: Int, bottomH: Int): ReplayLayout {
        fun align16(v: Float) = ((v / 16f).roundToInt() * 16).coerceAtLeast(16)
        fun scaleFor(longest: Int) = minOf(1f, REPLAY_MAX_EDGE.toFloat() / longest)
        return when (target) {
            ReplayTarget.TOP, ReplayTarget.BOTTOM -> {
                val (w, h) = if (target == ReplayTarget.TOP) topW to topH else bottomW to bottomH
                val s = scaleFor(maxOf(w, h))
                val region = Region(0, 0, align16(w * s), align16(h * s))
                ReplayLayout(
                    region.width, region.height,
                    region.takeIf { target == ReplayTarget.TOP }, region.takeIf { target == ReplayTarget.BOTTOM },
                )
            }
            ReplayTarget.BOTH -> {
                val s = scaleFor(maxOf(topW, bottomW))
                val tw = (topW * s).roundToInt(); val th = (topH * s).roundToInt()
                val bw = (bottomW * s).roundToInt(); val bh = (bottomH * s).roundToInt()
                val width = (maxOf(tw, bw) + 15) / 16 * 16
                val height = (th + bh + 15) / 16 * 16
                ReplayLayout(
                    width, height,
                    Region((width - tw) / 2, 0, tw, th),
                    Region((width - bw) / 2, th, bw, bh),
                )
            }
        }
    }

    /** Replay Buffer frame rates (#93); anything else, like a missing or corrupt pref, falls back to the default. */
    val REPLAY_FPS_OPTIONS = listOf(30, 60)
    const val DEFAULT_REPLAY_FPS = 30

    fun normalizeReplayFps(fps: Int): Int = if (fps in REPLAY_FPS_OPTIONS) fps else DEFAULT_REPLAY_FPS

    fun normalizeReplayWindowSeconds(seconds: Int): Int =
        REPLAY_WINDOW_OPTIONS_SECONDS.minByOrNull { abs(it - seconds) } ?: DEFAULT_REPLAY_WINDOW_SECONDS

    /** Screen Record video bitrate table (bps); the Replay Buffer scales it by its preset. */
    fun recordingVideoBitRate(targetMode: Int, fps: Int): Int = when (targetMode) {
        TARGET_TOP -> if (fps >= 60) 16_000_000 else 10_000_000
        TARGET_BOTTOM -> if (fps >= 60) 14_000_000 else 8_000_000
        else -> if (fps >= 60) 24_000_000 else 14_000_000
    }

    fun replayVideoBitRate(targetMode: Int, fps: Int, preset: ReplayBitratePreset): Int =
        (recordingVideoBitRate(targetMode, fps) * preset.bitRateScale).toInt()

    /** Ring bytes per second of capture: (video + audio bitrate) / 8 x headroom ([cbr]: the encoder holds its target). */
    private fun replayBufferBytesPerSecond(targetMode: Int, fps: Int, preset: ReplayBitratePreset, withAudio: Boolean, cbr: Boolean): Double {
        val bitsPerSecond = replayVideoBitRate(targetMode, fps, preset).toLong() + if (withAudio) AUDIO_BIT_RATE else 0
        return bitsPerSecond / 8.0 * if (cbr) REPLAY_HEADROOM_CBR else REPLAY_HEADROOM_VBR
    }

    /**
     * Ring arena size the window needs: (video + audio bitrate) x (window + keyframe slack) + headroom, with no
     * ceiling. Compare with [estimateReplayBufferBytes] to tell whether a ceiling cuts the window.
     */
    fun neededReplayBufferBytes(
        targetMode: Int,
        fps: Int,
        preset: ReplayBitratePreset,
        windowSeconds: Int,
        withAudio: Boolean,
        cbr: Boolean = true,
    ): Long {
        val seconds = windowSeconds + ReplayRingBuffer.DEFAULT_SLACK_US / 1_000_000.0
        val bytes = (replayBufferBytesPerSecond(targetMode, fps, preset, withAudio, cbr) * seconds).toLong()
        return bytes.coerceAtLeast(MIN_REPLAY_BUFFER_BYTES)
    }

    /**
     * Ring arena size: [neededReplayBufferBytes], clamped to [ceilingBytes] (at most [MAX_REPLAY_BUFFER_BYTES]). This
     * is the most the ring can hold; it only allocates what the live clip needs (see [ReplayRingBuffer]), so a lower
     * real bitrate uses less.
     */
    fun estimateReplayBufferBytes(
        targetMode: Int,
        fps: Int,
        preset: ReplayBitratePreset,
        windowSeconds: Int,
        withAudio: Boolean,
        cbr: Boolean = true,
        ceilingBytes: Long = MAX_REPLAY_BUFFER_BYTES,
    ): Long {
        val ceiling = ceilingBytes.coerceIn(MIN_REPLAY_BUFFER_BYTES, MAX_REPLAY_BUFFER_BYTES)
        return neededReplayBufferBytes(targetMode, fps, preset, windowSeconds, withAudio, cbr).coerceAtMost(ceiling)
    }

    /** Window the ring covers once [estimateReplayBufferBytes] is clamped to [ceilingBytes]; the full window if it fits. */
    fun effectiveReplayWindowSeconds(
        targetMode: Int,
        fps: Int,
        preset: ReplayBitratePreset,
        windowSeconds: Int,
        withAudio: Boolean,
        cbr: Boolean = true,
        ceilingBytes: Long = MAX_REPLAY_BUFFER_BYTES,
    ): Int {
        val capacity = estimateReplayBufferBytes(targetMode, fps, preset, windowSeconds, withAudio, cbr, ceilingBytes)
        if (capacity >= neededReplayBufferBytes(targetMode, fps, preset, windowSeconds, withAudio, cbr)) return windowSeconds
        val coverable = capacity / replayBufferBytesPerSecond(targetMode, fps, preset, withAudio, cbr) -
            ReplayRingBuffer.DEFAULT_SLACK_US / 1_000_000.0
        return minOf(windowSeconds, coverable.toInt().coerceAtLeast(1))
    }

    /**
     * Normalizes a folder relative to [REPLAY_STORAGE_ROOT], or returns `null` if it is not allowed: empty,
     * `.` / `..` / hidden segments, illegal characters, anything under `Android/`, or too deep.
     */
    fun normalizeReplayClipsRelativeDir(raw: String?): String? {
        val segments = raw.orEmpty().trim().trim('/').split('/').map { it.trim() }
        if (segments.isEmpty() || segments.size > MAX_REPLAY_DIR_DEPTH) return null
        for (segment in segments) {
            if (segment.isEmpty() ||
                segment.startsWith(".") ||
                segment.length > MAX_REPLAY_DIR_SEGMENT_LENGTH ||
                REPLAY_DIR_FORBIDDEN_CHARS.containsMatchIn(segment)
            ) {
                return null
            }
        }
        if (segments.first().equals("Android", ignoreCase = true)) return null
        return segments.joinToString("/")
    }

    fun buildReplayClipPath(
        timestampStr: String = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()),
        targetMode: Int,
        baseDir: String = REPLAY_CLIPS_DIR,
    ): String {
        return "${baseDir.trimEnd('/')}/Replay_${timestampStr}_${replayTargetFolder(targetMode)}.mp4"
    }

    /**
     * The first free clip path for [basePath] (from [buildReplayClipPath]), given the file names already in its folder
     * ([taken]): [basePath] itself, else the same name with `_2`, `_3`, ... before the screen suffix
     * (`Replay_<ts>_2_Top.mp4`, or `Replay_<ts>_2_Top_trim.mp4` for a trimmed copy), so two saves in the same second
     * don't overwrite each other. A `_n` already in [basePath] is replaced, not stacked. `null` if
     * [MAX_REPLAY_NAME_ATTEMPTS] are all taken or [basePath] isn't a clip name. Pure.
     */
    fun pickFreeReplayClipPath(basePath: String, taken: Set<String>): String? {
        val dir = basePath.substringBeforeLast('/', missingDelimiterValue = "")
        val leaf = basePath.substringAfterLast('/')
        val match = REPLAY_CLIP_NAME_REGEX.matchEntire(leaf) ?: return null
        if (leaf !in taken) return basePath
        val (head, _, screen, trim) = match.destructured
        for (n in 2..MAX_REPLAY_NAME_ATTEMPTS) {
            val candidate = "${head}_${n}_$screen$trim.mp4"
            if (candidate !in taken) return if (dir.isEmpty()) candidate else "$dir/$candidate"
        }
        return null
    }

    /**
     * The base path for a trimmed copy of the clip at [sourcePath]: same folder, same timestamp and screen, with
     * `_trim` (`Replay_<ts>_Top_trim.mp4`). The source's `_n` is dropped and a trim of a trim gets the same base, so
     * pass the result to [pickFreeReplayClipPath] for a free name. `null` if [sourcePath] isn't a clip name. Pure.
     */
    fun replayTrimClipPath(sourcePath: String): String? {
        val dir = sourcePath.substringBeforeLast('/', missingDelimiterValue = "")
        val match = REPLAY_CLIP_NAME_REGEX.matchEntire(sourcePath.substringAfterLast('/')) ?: return null
        val (head, _, screen) = match.destructured
        val leaf = "${head}_${screen}_trim.mp4"
        return if (dir.isEmpty()) leaf else "$dir/$leaf"
    }

    /** What a clip captured ("Top" / "Bottom" / "Both"): its subfolder under the clips folder and its file-name suffix. */
    fun replayTargetFolder(targetMode: Int): String = when (targetMode) {
        TARGET_TOP -> "Top"
        TARGET_BOTTOM -> "Bottom"
        else -> "Both"
    }

    /**
     * Confined to a [normalizeReplayClipsRelativeDir]-valid folder with a strict leaf name, on internal shared storage
     * or (#75) on one of [mountedVolumes], the removable volumes mounted and writable right now
     * ([ReplayVolumes.storageRoots] keeps only valid ids). Every root-run write and delete of a clip checks this first.
     */
    internal fun isValidReplayClipOutputPath(path: String, mountedVolumes: Collection<String> = emptySet()): Boolean {
        val roots = ReplayVolumes.storageRoots(mountedVolumes)
        val root = roots.firstOrNull { path.startsWith("$it/") } ?: return false
        val relative = path.removePrefix("$root/")
        val leaf = relative.substringAfterLast('/')
        if (!REPLAY_CLIP_NAME_REGEX.matches(leaf)) return false
        val relativeDir = relative.substringBeforeLast('/', missingDelimiterValue = "")
        val normalizedDir = normalizeReplayClipsRelativeDir(relativeDir) ?: return false
        if (normalizedDir != relativeDir) return false
        return PrivilegedHelperMain.isValidScopedMediaOutputPath(
            path = path,
            subDirs = normalizedDir.split('/'),
            requiredExtension = ".mp4",
            storageRoots = roots,
        )
    }
}
