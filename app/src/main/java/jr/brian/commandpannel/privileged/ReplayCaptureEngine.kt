package jr.brian.commandpannel.privileged

import android.content.Context
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import jr.brian.commandpannel.system.DisplayTopology
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * Replay-buffer screen capture (Command Panel's own, since the fork's capture engine was upstream code): a
 * `MediaCodec` H.264 encoder with a Surface input, fed by the root helper's [PrivilegedAccess.startDisplayMirror]
 * display mirror. Each captured screen is mirrored into a [StackedMirrorCompositor], which draws it (or both, stacked)
 * into the encoder at a steady frame rate. Encoded packets drain into a
 * [ReplayRingBuffer]; [slice] cuts a clip of the last window for saving.
 */
class ReplayCaptureEngine(
    private val context: Context,
    private val privileged: PrivilegedAccess,
    /** Whether this capture's buffer memory shows as [ReplayStatsStore.liveBufferBytes] (not for debug captures). */
    private val publishLive: Boolean = true,
) {
    private companion object {
        const val TAG = "ReplayCapture"
        const val MIME = MediaFormat.MIMETYPE_VIDEO_AVC
        /** The drain loop's poll: well under [stop]'s 500 ms join, and 10x fewer idle wake-ups than 10 ms (#91). */
        const val DRAIN_TIMEOUT_US = 100_000L
        /** Java heap kept free beside the ring: the app itself, plus the chunks a save pins and the ring replaces. */
        const val HEAP_RESERVE_BYTES = 64L * 1024 * 1024
    }

    /** A physical screen to mirror: its SurfaceFlinger layer stack and real size. */
    private class Screen(val layerStack: Int, val width: Int, val height: Int)

    private val topology = DisplayTopology(context)
    private var codec: MediaCodec? = null
    private var compositor: StackedMirrorCompositor? = null
    /** Volatile so [allocatedBytes] can be read from any thread; the drain loop reads it once. */
    @Volatile private var ring: ReplayRingBuffer? = null
    private var audio: ReplayAudioEncoder? = null
    private var drainThread: Thread? = null
    @Volatile private var running = false

    /**
     * Called on a background thread after the capture stopped itself because the ring ran out of memory (#154). The
     * capture is already stopped and its memory let go by then.
     */
    @Volatile var onOutOfMemory: (() -> Unit)? = null

    /** Bumped by each [start], so an out-of-memory stop only ever stops the capture that ran out. */
    private var generation = 0L
    /** Set by the first out-of-memory error of a capture; the rest (video and audio both hitting it) are ignored. */
    private val outOfMemory = AtomicBoolean(false)

    /** Encoder output format (with CSD) once known; required to mux a clip. */
    @Volatile
    var videoFormat: MediaFormat? = null
        private set

    val isRunning: Boolean get() = running

    /** Audio encoder output format while audio is being captured; `null` for a video-only capture. */
    val audioFormat: MediaFormat? get() = audio?.format

    /**
     * Right after arming, waits (up to [timeoutMs], blocking) for the first audio packet, so an early clip still gets
     * its audio track. Returns at once for a video-only capture or once audio is flowing.
     */
    fun awaitAudio(timeoutMs: Long) {
        audio?.awaitFirstPacket(timeoutMs)
    }

    /** What the running capture records (names the saved clip). */
    @Volatile
    var target: ReplayTarget = ReplayTarget.DEFAULT
        private set

    @Synchronized
    fun start(windowSeconds: Int, preset: ReplayBitratePreset, target: ReplayTarget, sound: ReplayAudio = ReplayAudio.NONE, fps: Int = 30): Boolean {
        if (running) return true
        val top = topology.topDisplay?.let(::screenOf)
        val bottom = topology.bottomDisplay?.let(::screenOf)
        if (target != ReplayTarget.BOTTOM && top == null || target != ReplayTarget.TOP && bottom == null) {
            Log.w(TAG, "a display to capture is missing (target=$target)")
            return false
        }
        val layout = ScreenRecorderEngine.replayLayout(
            target, top?.width ?: 0, top?.height ?: 0, bottom?.width ?: 0, bottom?.height ?: 0,
        )
        val bitRate = ScreenRecorderEngine.replayVideoBitRate(target.mode, fps, preset)
        return try {
            val encoder = MediaCodec.createEncoderByType(MIME)
            // Set before configuring, so a failure below still releases it through stop().
            codec = encoder
            val tuning = configure(encoder, layout, bitRate, fps)
            val capacity = ringCapacity(target, fps, preset, windowSeconds, sound.any, tuning)
            val inputSurface = encoder.createInputSurface()
            encoder.start()
            ring = ReplayRingBuffer(capacity, windowSeconds * 1_000_000L)
            val gen = ++generation
            outOfMemory.set(false)

            if (!mirrorScreens(inputSurface, layout, top, bottom, fps)) {
                Log.w(TAG, "display mirror failed; aborting capture")
                stop()
                return false
            }
            // Audio is best effort: if the helper can't capture it, keep recording video.
            if (sound.any) {
                val audioRing = ring!!
                val enc = ReplayAudioEncoder(privileged, audioRing) { e -> onRingOutOfMemory(gen, audioRing, "audio", e) }
                if (enc.start(sound.game, sound.mic)) audio = enc else Log.w(TAG, "audio capture unavailable; video only")
            }
            ReplaySoundStatus.update(videoOnly = sound.any && audio == null)
            this.target = target
            running = true
            drainThread = thread(name = "replay-drain") { drainLoop(gen) }
            if (publishLive) {
                ReplayStatsStore.attachLive(liveReader)
                ReplayFillStatus.attach(fillReader)
            }
            Log.i(TAG, "replay capture armed: $target audio=${audio != null} ${layout.width}x${layout.height} @ ${bitRate / 1_000_000}Mbps $tuning, cap=${capacity / 1024 / 1024}MB heapMax=${Runtime.getRuntime().maxMemory() / 1024 / 1024}MB")
            true
        } catch (t: Throwable) {
            Log.w(TAG, "start failed", t)
            stop()
            false
        }
    }

    /**
     * Ring capacity that holds the whole window at the encoder's bitrate (#152), with more headroom when the encoder
     * isn't CBR. The ring's chunks are direct buffers, which ART allocates on the Java heap, so the capacity is also
     * kept under the heap room left (less [HEAP_RESERVE_BYTES] for the app and a save's pinned chunks): running out
     * would crash the drain thread. Logs a warning with the window clips will really cover when a ceiling applies.
     */
    private fun ringCapacity(
        target: ReplayTarget,
        fps: Int,
        preset: ReplayBitratePreset,
        windowSeconds: Int,
        withAudio: Boolean,
        tuning: Tuning,
    ): Int {
        val cbr = tuning.rateMode == MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
        val runtime = Runtime.getRuntime()
        val heapRoom = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory()) - HEAP_RESERVE_BYTES
        val ceiling = minOf(ScreenRecorderEngine.MAX_REPLAY_BUFFER_BYTES, heapRoom)
        val needed = ScreenRecorderEngine.neededReplayBufferBytes(target.mode, fps, preset, windowSeconds, withAudio, cbr)
        val capacity = ScreenRecorderEngine.estimateReplayBufferBytes(target.mode, fps, preset, windowSeconds, withAudio, cbr, ceiling)
        if (capacity < needed) {
            val covered = ScreenRecorderEngine.effectiveReplayWindowSeconds(target.mode, fps, preset, windowSeconds, withAudio, cbr, ceiling)
            Log.w(
                TAG,
                "replay buffer capped at ${capacity / 1024 / 1024}MB (needs ${needed / 1024 / 1024}MB, heap room " +
                    "${heapRoom / 1024 / 1024}MB): clips cover ${covered}s of the ${windowSeconds}s window",
            )
        }
        return capacity.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
    }

    /** What [configure] asked the encoder for, for the "armed" log line. */
    private class Tuning(val rateMode: Int?, val level: ReplayEncoderSettings.AvcLevel?, val fps: Int) {
        override fun toString() =
            "rate=${ReplayEncoderSettings.bitrateModeName(rateMode)} " +
                "profile=${if (level != null) "High level=${level.name}" else "default"} fps=$fps"
    }

    /**
     * Configures [encoder] for [bitRate] at [fps] (#150): CBR when the codec has it (VBR let simple content fall far
     * below the target), and High profile at the lowest level that fits when advertised. The frame rate itself comes
     * from [StackedMirrorCompositor]'s tick: the encoder's repeat-last-frame option stopped repeating on a static
     * screen on the Thor, and with an input fps cap it broke capture outright. If the codec rejects the format, falls
     * back to the plain one.
     */
    private fun configure(encoder: MediaCodec, layout: ScreenRecorderEngine.ReplayLayout, bitRate: Int, fps: Int): Tuning {
        fun baseFormat() = MediaFormat.createVideoFormat(MIME, layout.width, layout.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val caps = runCatching { encoder.codecInfo.getCapabilitiesForType(MIME) }.getOrNull()
        val rateMode = caps?.encoderCapabilities?.let {
            ReplayEncoderSettings.pickBitrateMode(
                cbrSupported = it.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR),
                vbrSupported = it.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR),
            )
        }
        val level = caps?.profileLevels?.let { levels ->
            ReplayEncoderSettings.pickAvcHighLevel(levels.map { it.profile to it.level }, layout.width, layout.height, fps, bitRate)
        }
        val tuned = baseFormat().apply {
            rateMode?.let { setInteger(MediaFormat.KEY_BITRATE_MODE, it) }
            if (level != null) {
                setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
                setInteger(MediaFormat.KEY_LEVEL, level.constant)
            }
        }
        return try {
            encoder.configure(tuned, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            Tuning(rateMode, level, fps)
        } catch (e: Exception) {
            Log.w(TAG, "encoder rejected the tuned format ($tuned); using the plain one", e)
            encoder.reset()
            encoder.configure(baseFormat(), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            Tuning(null, null, fps)
        }
    }

    /**
     * Mirrors each captured screen (the ones [layout] places) into its own compositor input, which draws them into
     * [encoderInput] at a steady [fps]. One screen goes through the compositor too, so a static screen still records
     * at the full frame rate (#150).
     */
    private fun mirrorScreens(
        encoderInput: Surface,
        layout: ScreenRecorderEngine.ReplayLayout,
        top: Screen?,
        bottom: Screen?,
        fps: Int,
    ): Boolean {
        val sources = listOfNotNull(
            layout.top?.let { region -> top?.let { it to region } },
            layout.bottom?.let { region -> bottom?.let { it to region } },
        )
        if (sources.isEmpty()) return false
        val rects = sources.map { (_, r) -> Rect(r.left, r.top, r.left + r.width, r.top + r.height) }
        val comp = StackedMirrorCompositor(encoderInput, layout.width, layout.height, rects, fps)
        if (!comp.start()) return false
        compositor = comp
        return sources.withIndex().all { (i, source) ->
            val (screen, r) = source
            // The first mirror replaces any earlier one; the rest are added alongside it.
            if (i == 0) {
                privileged.startDisplayMirror(comp.inputs[i], screen.layerStack, screen.width, screen.height, r.width, r.height)
            } else {
                privileged.addDisplayMirror(comp.inputs[i], screen.layerStack, screen.width, screen.height, r.width, r.height)
            }
        }
    }

    private fun drainLoop(gen: Long) {
        val encoder = codec ?: return
        val buffer = ring ?: return
        val info = MediaCodec.BufferInfo()
        val fillLog = FillLog()
        while (running) {
            fillLog.tick(buffer)
            val index = try {
                // Returns as soon as a packet is ready; the timeout only paces the loop while nothing is encoded.
                encoder.dequeueOutputBuffer(info, DRAIN_TIMEOUT_US)
            } catch (t: Throwable) {
                Log.w(TAG, "dequeue failed", t); break
            }
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> videoFormat = encoder.outputFormat
                index >= 0 -> {
                    val out = encoder.getOutputBuffer(index)
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    val appended = try {
                        if (out != null && info.size > 0 && !isConfig) {
                            val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                            buffer.append(true, out, info.offset, info.size, info.presentationTimeUs, info.flags, isKey)
                        }
                        true
                    } catch (e: OutOfMemoryError) {
                        onRingOutOfMemory(gen, buffer, "video", e)
                        false
                    }
                    runCatching { encoder.releaseOutputBuffer(index, false) }
                    if (!appended) break
                }
            }
        }
    }

    /**
     * The ring couldn't get memory for a packet (#154): an uncaught [OutOfMemoryError] here would end the drain (or
     * audio) thread and crash the app. Drops the buffered footage at once so the heap has room again, then stops the
     * capture from its own thread ([stop] joins the drain thread, which may be the caller) and calls [onOutOfMemory].
     * Only the first error of capture [gen] counts.
     */
    private fun onRingOutOfMemory(gen: Long, buffer: ReplayRingBuffer, source: String, error: OutOfMemoryError) {
        if (!outOfMemory.compareAndSet(false, true)) return
        runCatching { buffer.clear() }
        Log.e(TAG, "replay capture out of memory ($source): stopping", error)
        runCatching {
            thread(name = "replay-oom-stop") {
                if (stopIfGeneration(gen)) onOutOfMemory?.invoke()
            }
        }.onFailure { Log.e(TAG, "couldn't start the out-of-memory stop", it) }
    }

    /** Stops the capture if it's still capture [gen] (not stopped or re-armed since). */
    @Synchronized
    private fun stopIfGeneration(gen: Long): Boolean {
        if (gen != generation || ring == null) return false
        stop()
        Log.i(TAG, "replay capture stopped after running out of memory")
        return true
    }

    /**
     * Logs the ring filling up after arming (#153), so a device check can follow it: every [STEP_SECONDS] of ready
     * time, then once when the window is full. Checks at most once a second, and stops once full.
     */
    private class FillLog {
        private var nextCheckMs = 0L
        private var lastStep = -1
        private var done = false

        fun tick(ring: ReplayRingBuffer) {
            if (done) return
            val now = SystemClock.elapsedRealtime()
            if (now < nextCheckMs) return
            nextCheckMs = now + 1_000L
            val fill = ring.fill()
            if (fill.isFull) {
                done = true
                Log.i(TAG, "replay fill: full, ${fill.readySeconds} of ${fill.windowSeconds} s ready")
                return
            }
            val step = fill.readySeconds / STEP_SECONDS
            if (step != lastStep) {
                lastStep = step
                Log.i(TAG, "replay fill: ${fill.readySeconds} of ${fill.windowSeconds} s ready")
            }
        }

        private companion object {
            const val STEP_SECONDS = 5
        }
    }

    /** Cuts a clip of the last [windowUs] (defaults to the armed window), or null if nothing is buffered yet. */
    fun slice(): ReplayRingBuffer.Slice? = ring?.slice()

    fun bufferedDurationUs(): Long = ring?.bufferedDurationUs() ?: 0L
    fun usedBytes(): Long = ring?.usedBytes() ?: 0L

    /** The ring's buffer memory (live chunks plus the spare), or 0 when not running. */
    fun allocatedBytes(): Long = ring?.allocatedBytes() ?: 0L

    /** The most buffer memory the ring has had since it was armed, or 0 when not running. */
    fun peakAllocatedBytes(): Long = ring?.peakAllocatedBytes() ?: 0L

    private val liveReader: () -> Long = ::allocatedBytes

    /** The ring's fill (#153), or null when not running. */
    fun fill(): ReplayFill? = ring?.fill()

    private val fillReader: () -> ReplayFill? = ::fill

    @Synchronized
    fun stop() {
        running = false
        ReplayStatsStore.detachLive(liveReader)
        ReplayFillStatus.detach(fillReader)
        audio?.stop()
        audio = null
        ReplaySoundStatus.update(videoOnly = false)
        runCatching { drainThread?.join(500) }
        drainThread = null
        privileged.stopDisplayMirror()
        compositor?.release()
        compositor = null
        codec?.let { enc ->
            runCatching { enc.stop() }
            runCatching { enc.release() }
        }
        codec = null
        ring?.let {
            Log.i(TAG, "replay capture stopped: peak=${it.peakAllocatedBytes() / 1024 / 1024}MB of cap=${it.capacityBytes / 1024 / 1024}MB")
        }
        ring = null
        videoFormat = null
    }

    private fun screenOf(display: Display): Screen {
        val size = topology.realSize(display)
        return Screen(layerStackOf(display), size.x.takeIf { it > 0 } ?: 1920, size.y.takeIf { it > 0 } ?: 1080)
    }

    /**
     * The display's SurfaceFlinger layer stack, from the hidden `DisplayInfo.layerStack`. The app process usually
     * can't exempt itself from the hidden-API checks (#138), so this falls back to the display id, which is what AOSP
     * assigns as the layer stack (on the Thor too: 0 and 4).
     */
    private fun layerStackOf(display: Display): Int = runCatching {
        val infoClass = Class.forName("android.view.DisplayInfo")
        val info = infoClass.getConstructor().newInstance()
        Display::class.java.getMethod("getDisplayInfo", infoClass).invoke(display, info)
        infoClass.getField("layerStack").getInt(info)
    }.getOrElse {
        Log.w(TAG, "layer stack lookup failed for display ${display.displayId}", it)
        display.displayId
    }
}

/**
 * Process-wide: whether the armed capture asked for sound but is recording video only (the helper couldn't open game
 * audio or the mic). The companion shows a note while it is set.
 */
object ReplaySoundStatus {
    private val _videoOnly = MutableStateFlow(false)
    val videoOnly: StateFlow<Boolean> = _videoOnly

    internal fun update(videoOnly: Boolean) {
        _videoOnly.value = videoOnly
    }

    /** Why clips would come out silent, for the Replay Buffer settings; `null` when there's nothing to say. */
    enum class Note { NO_HELPER, VIDEO_ONLY }

    /**
     * The note to show. [soundOn]: game audio or the mic is turned on. [helperDown]: the root helper isn't connected
     * (and isn't mid-connect). [armed] / [videoOnly]: the running capture asked for sound but couldn't start it.
     */
    fun note(soundOn: Boolean, helperDown: Boolean, armed: Boolean, videoOnly: Boolean): Note? = when {
        !soundOn -> null
        helperDown -> Note.NO_HELPER
        armed && videoOnly -> Note.VIDEO_ONLY
        else -> null
    }
}

/** Which sounds the Replay Buffer records alongside the video. */
data class ReplayAudio(val game: Boolean, val mic: Boolean) {
    val any: Boolean get() = game || mic

    companion object {
        val NONE = ReplayAudio(game = false, mic = false)
    }
}
