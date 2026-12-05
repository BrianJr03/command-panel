package jr.brian.commandpannel.system

import android.content.Context
import android.media.MediaFormat
import android.net.Uri
import android.os.SystemClock
import android.util.Log
import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.privileged.ReplayAudio
import jr.brian.commandpannel.privileged.ReplayBitratePreset
import jr.brian.commandpannel.privileged.ReplayCaptureEngine
import jr.brian.commandpannel.privileged.ReplayEarlySave
import jr.brian.commandpannel.privileged.ReplayFill
import jr.brian.commandpannel.privileged.ReplayTarget
import jr.brian.commandpannel.privileged.ReplayClipWriter
import jr.brian.commandpannel.privileged.ReplayClipStats
import jr.brian.commandpannel.privileged.ReplayClipsLocation
import jr.brian.commandpannel.privileged.ReplayVolumes
import jr.brian.commandpannel.privileged.ReplayRingBuffer
import jr.brian.commandpannel.privileged.ReplayStats
import jr.brian.commandpannel.privileged.ReplayStatsStore
import jr.brian.commandpannel.privileged.RootShell
import jr.brian.commandpannel.privileged.ScreenRecorderEngine
import jr.brian.commandpannel.replay.studio.ClipAutoDelete
import jr.brian.commandpannel.replay.studio.ClipRepository
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * Orchestrates the Replay Buffer: arms/disarms the [ReplayCaptureEngine] from the `replay_*` prefs and saves the
 * last-N-seconds clip (mux to the app cache, then root-copy into the user's clips folder on shared storage).
 */
class ReplayBufferController(
    private val context: Context,
    private val privileged: PrivilegedAccess,
    /** Whether saves go into [ReplayStatsStore] (#131). Off for the debug receiver's own controller. */
    private val recordStats: Boolean = true,
) {
    private val tag = "ReplayBuffer"
    private val prefs = Prefs.of(context)
    private val engine = ReplayCaptureEngine(context, privileged, publishLive = recordStats)

    /**
     * Called (on a background thread) after the capture stopped because it ran out of memory (#154) and the Replay
     * Buffer was turned off, so the service can tell the user.
     */
    @Volatile var onStoppedOutOfMemory: (() -> Unit)? = null

    init {
        if (recordStats) ReplayStatsStore.init(prefs)
        engine.onOutOfMemory = ::onEngineOutOfMemory
    }

    /**
     * Held while a save cuts its clip from the running capture, so [disarmAfterSave] (the screen going off, #91) waits
     * for that instead of pulling the ring out from under it. Muxing and copying the cut clip run outside it.
     */
    private val cutLock = Mutex()

    val isArmed: Boolean get() = engine.isRunning

    /** What the running capture records. */
    val armedTarget: ReplayTarget get() = engine.target

    private fun windowSeconds(): Int =
        ScreenRecorderEngine.normalizeReplayWindowSeconds(
            prefs.getInt("replay_window_seconds", ScreenRecorderEngine.DEFAULT_REPLAY_WINDOW_SECONDS),
        )

    private fun preset(): ReplayBitratePreset = ReplayBitratePreset.fromKey(prefs.getString("replay_bitrate", null))

    private fun target(): ReplayTarget = ReplayTarget.fromKey(prefs.getString("replay_target", null))

    private fun fps(): Int =
        ScreenRecorderEngine.normalizeReplayFps(prefs.getInt(PREF_FPS, ScreenRecorderEngine.DEFAULT_REPLAY_FPS))

    private fun sound(): ReplayAudio = ReplayAudio(
        game = prefs.getBoolean(PREF_GAME_AUDIO, true),
        mic = prefs.getBoolean(PREF_MIC, false),
    )

    /**
     * Whether the last [save] went to TCP Clips because the chosen SD card or USB drive wasn't mounted (#75). The
     * chosen folder is kept, and clips go back to it once the card is back.
     */
    @Volatile var lastSaveFellBack: Boolean = false
        private set

    /** Set by a successful [save] cut before the buffer was full (#153), else `null`. */
    @Volatile var lastSaveEarly: ReplayEarlySave? = null
        private set

    /** The armed capture's window in seconds, or `null` when not armed (#153: the "ready in" toast). */
    fun armedWindowSeconds(): Int? = engine.fill()?.windowSeconds

    /**
     * The clips folder: the user's custom folder while it still exists, else TCP Clips. A custom folder deleted outside
     * the app is dropped (pref cleared) rather than silently recreated. If the check itself fails, the folder is kept.
     * A folder on a removable volume that isn't mounted now (#75) is kept, and this save goes to TCP Clips.
     */
    private suspend fun clipsLocation(mounted: Set<String>): ReplayClipsLocation {
        val custom = ReplayClipsLocation.parse(prefs.getString(ClipRepository.PREF_CLIPS_DIR, null))
            ?: return ReplayClipsLocation.DEFAULT
        if (custom.volume != null && custom.volume !in mounted) {
            Log.i(tag, "clips volume ${custom.volume} isn't mounted; saving to the default folder, keeping the choice")
            lastSaveFellBack = true
            return ReplayClipsLocation.DEFAULT
        }
        if (privileged.shell("[ -d ${RootShell.q(custom.path)} ] && echo yes || echo no")?.trim() != "no") return custom
        Log.i(tag, "custom clips folder '${custom.path}' is gone; saving to the default folder")
        prefs.edit().remove(ClipRepository.PREF_CLIPS_DIR).apply()
        return ReplayClipsLocation.DEFAULT
    }

    /**
     * Arms or disarms capture to match the `replay_enabled` pref. Without [allowArm] (the screen is off, #91) it only
     * disarms; the pref is left alone, so the buffer comes back on screen on.
     */
    fun applyEnabledState(allowArm: Boolean = true) {
        if (allowArm && prefs.getBoolean("replay_enabled", false)) arm() else disarm()
    }

    /** Persists the enabled pref and arms/disarms to match (see [applyEnabledState] for [allowArm]). */
    fun setEnabled(enable: Boolean, allowArm: Boolean = true) {
        prefs.edit().putBoolean("replay_enabled", enable).apply()
        applyEnabledState(allowArm)
    }

    /**
     * The capture ran out of memory and stopped itself (#154): the Replay Buffer turns off (the companion switch and
     * the panel tile follow the pref), so it doesn't re-arm into the same wall. The debug receiver's own controller
     * leaves the user's switch alone.
     */
    private fun onEngineOutOfMemory() {
        if (recordStats) prefs.edit().putBoolean("replay_enabled", false).apply()
        Log.w(tag, "replay buffer turned off: out of memory")
        onStoppedOutOfMemory?.invoke()
    }

    fun arm(): Boolean = engine.start(windowSeconds(), preset(), target(), sound(), fps())

    fun disarm() = engine.stop()

    /** Disarms once a save under way has cut its clip, so the clip still saves (#91). */
    suspend fun disarmAfterSave() = cutLock.withLock { disarm() }

    /**
     * Restarts a running capture with the current prefs, so a new target, window or bitrate applies now. The buffered
     * footage is dropped. Returns whether capture is armed afterward.
     */
    fun rearm(): Boolean {
        engine.stop()
        return arm().also { if (!it) Log.w(tag, "re-arm after a settings change failed") }
    }

    fun bufferedSeconds(): Int = (engine.bufferedDurationUs() / 1_000_000L).toInt()

    /** How long a clip saved now would be: what's buffered, up to the save window, and at least 1 s. */
    fun clipSeconds(): Int = bufferedSeconds().coerceIn(1, windowSeconds())

    /** Saves the buffered clip (it waits on audio and the root copy). Returns the saved path, or `error:<code>`. */
    suspend fun save(): String {
        val startedMs = SystemClock.elapsedRealtime()
        lastSaveEarly = null
        // Everything read from the running capture is read here, under [cutLock]; the rest works on the cut clip.
        val cut = cutLock.withLock {
            if (!engine.isRunning) return "error:${ScreenRecorderEngine.REPLAY_ERR_NOT_ARMED}"
            val format = engine.videoFormat ?: return "error:${ScreenRecorderEngine.REPLAY_ERR_START_FAILED}"
            // A save right after arming would otherwise beat the first audio packet and come out video only.
            engine.awaitAudio(AUDIO_READY_TIMEOUT_MS)
            // Cutting can copy packets larger than a chunk (#154): out of memory here fails this save, not the app, and
            // the buffer keeps running.
            val slice = try {
                engine.slice()
            } catch (e: OutOfMemoryError) {
                Log.w(tag, "save ran out of memory cutting the clip; the buffer keeps running", e)
                return "error:${ScreenRecorderEngine.REPLAY_ERR_OUT_OF_MEMORY}"
            }
            Cut(
                slice, format, engine.audioFormat, engine.target.mode,
                engine.allocatedBytes(), engine.peakAllocatedBytes(),
                ReplayStats.configKey(preset(), windowSeconds(), engine.target, fps()),
                engine.fill(),
            )
        }
        val (slice, format, audioFormat, mode) = cut
        when (slice) {
            null, is ReplayRingBuffer.Slice.Failure -> {
                val code = (slice as? ReplayRingBuffer.Slice.Failure)?.error?.let {
                    if (it == ReplayRingBuffer.SliceError.NO_KEYFRAME) ScreenRecorderEngine.REPLAY_ERR_NO_KEYFRAME
                    else ScreenRecorderEngine.REPLAY_ERR_EMPTY
                } ?: ScreenRecorderEngine.REPLAY_ERR_EMPTY
                return "error:$code"
            }
            is ReplayRingBuffer.Slice.Clip -> {
                val tmp = File(context.cacheDir, "replay_tmp.mp4")
                // The clip points into the ring's chunks: release them as soon as it's muxed, whatever happened.
                val written = try {
                    ReplayClipWriter.write(slice, format, audioFormat, tmp)
                } finally {
                    slice.release()
                }
                if (!written) return "error:${ScreenRecorderEngine.REPLAY_ERR_WRITE_FAILED}"
                lastSaveFellBack = false
                val mounted = ReplayStorage.mountedIds(context)
                val location = clipsLocation(mounted)
                val basePath = ScreenRecorderEngine.buildReplayClipPath(
                    targetMode = mode,
                    baseDir = "${location.path}/${ScreenRecorderEngine.replayTargetFolder(mode)}",
                )
                if (!ScreenRecorderEngine.isValidReplayClipOutputPath(basePath, mounted)) {
                    runCatching { tmp.delete() }
                    return "error:${ScreenRecorderEngine.REPLAY_ERR_INVALID_PATH}"
                }
                val parent = basePath.substringBeforeLast('/')
                // Root lists the folder (the app can't always see it), so a second save in the same second gets `_2`.
                // The folder is made only while the volume's root is there (a card pulled since the check).
                val taken = privileged.shell("${ReplayVolumes.mkdirsCommand(location.root, parent)} && ls -1 ${RootShell.q(parent)} 2>/dev/null; echo $LIST_END")
                    ?.takeIf { it.contains(LIST_END) }
                    ?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet()
                val path = taken?.let { ScreenRecorderEngine.pickFreeReplayClipPath(basePath, it) }
                    ?.takeIf { ScreenRecorderEngine.isValidReplayClipOutputPath(it, mounted) }
                val copied = path != null && privileged.shell(
                    ClipCopy.command(tmp.absolutePath, path, COPY_OK),
                    ClipCopy.TIMEOUT_MS,
                )?.contains(COPY_OK) == true
                if (!copied || path == null) {
                    Log.w(tag, "couldn't copy the clip into $parent (name ${path ?: "unavailable"})")
                    path?.let { privileged.shell(ClipCopy.cleanupCommand(it)) }
                    runCatching { tmp.delete() }
                    return "error:${ScreenRecorderEngine.REPLAY_ERR_WRITE_FAILED}"
                }
                // Percent-encoded, so a folder name with spaces ("TCP Clips") still makes a valid URI. The media scanner
                // indexes it on whichever volume it's on, so SD card clips show in the gallery too.
                val uri = Uri.fromFile(File(path))
                privileged.run("am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE", "-d", uri.toString())
                val bytes = tmp.length()
                runCatching { tmp.delete() }
                // Replay Studio keeps listing this folder after the user picks another one.
                ClipRepository.rememberDir(prefs, location)
                Log.i(tag, "saved replay clip -> $path")
                // Auto-delete old clips (#50), in the background so the save reports right away.
                ClipAutoDelete.afterSave(context, privileged, path, bytes)
                if (recordStats) recordStats(cut, bytes, slice.durationUs, SystemClock.elapsedRealtime() - startedMs)
                lastSaveEarly = ReplayEarlySave.of(cut.fill, slice.durationUs)
                return path
            }
        }
    }

    /** Records a successful save's stats (#131) and logs them for scripts/verify-replay-memory.sh. */
    private fun recordStats(cut: Cut, fileBytes: Long, lengthUs: Long, saveMs: Long) {
        val clip = ReplayClipStats(cut.bufferBytes, cut.peakBytes, fileBytes, lengthUs, saveMs, System.currentTimeMillis())
        val stats = ReplayStatsStore.record(cut.configKey, clip)
        Log.i(
            tag,
            "replay stats: buffer=${clip.bufferBytes} peak=${clip.peakBytes} size=$fileBytes lengthUs=$lengthUs " +
                "saveMs=$saveMs avg=${stats.averageBufferBytes ?: 0} n=${stats.sampleCount} config=${cut.configKey}",
        )
    }

    /** What [save] reads from the running capture before it lets go of [cutLock]. */
    private data class Cut(
        val slice: ReplayRingBuffer.Slice?,
        val format: MediaFormat,
        val audioFormat: MediaFormat?,
        val mode: Int,
        /** The ring's buffer memory and its peak when the clip was cut (#131). */
        val bufferBytes: Long,
        val peakBytes: Long,
        val configKey: String,
        /** How full the ring was when the clip was cut (#153). */
        val fill: ReplayFill?,
    )

    companion object {
        const val PREF_GAME_AUDIO = "replay_game_audio"
        const val PREF_MIC = "replay_mic"
        /** Capture frame rate, 30 or 60 (#93); see [ScreenRecorderEngine.normalizeReplayFps]. */
        const val PREF_FPS = "replay_fps"

        /**
         * The message for a save that failed with [code]: out of memory in plain words (#154), any other code as
         * "Save failed (code)" like before.
         */
        fun saveFailedMessage(context: Context, code: String): String =
            saveFailedMessageRes(code)?.let(context::getString) ?: context.getString(R.string.msg_save_failed, code)

        /** The string for [code] when it has its own message, else null. Pure, for tests. */
        fun saveFailedMessageRes(code: String): Int? = when (code) {
            ScreenRecorderEngine.REPLAY_ERR_OUT_OF_MEMORY -> R.string.msg_replay_save_out_of_memory
            else -> null
        }

        /** Longest a save waits for audio to start flowing after arming. [save] runs off the main thread. */
        const val AUDIO_READY_TIMEOUT_MS = 500L

        /** Shell output markers: the folder listing finished, and the copy succeeded. */
        private const val LIST_END = "__CP_LS_END__"
        private const val COPY_OK = "__CP_COPY_OK__"
    }
}
