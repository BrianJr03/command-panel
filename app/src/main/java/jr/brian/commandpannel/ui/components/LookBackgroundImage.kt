package jr.brian.commandpannel.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import jr.brian.commandpannel.overlay.LocalOverlayPanelSettled
import jr.brian.commandpannel.system.BackgroundImage
import jr.brian.commandpannel.system.BackgroundImageRules
import jr.brian.commandpannel.system.BackgroundImageStore
import jr.brian.commandpannel.system.GpuCacheFlush
import jr.brian.commandpannel.system.MemoryTrim
import jr.brian.commandpannel.system.PxSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

private const val TAG = "LookBackground"
/** Frames the panel window drew with the image since the last animation started (for the stop log line). */
private val renderedFrames = AtomicInteger()

/**
 * The look's background image (#57): [image] center-cropped over whatever is behind it (the backdrop) and under the
 * content, filling [modifier]'s bounds. Nothing is drawn while it loads or when the file is missing or can't be decoded,
 * so the backdrop shows instead. `null` draws nothing.
 *
 * The file is decoded at the layout's size. A still image is decoded once and cached. An animation plays on its own
 * thread at no more than 30 fps, only while this is composed (the overlay drops its view when hidden), its lifecycle
 * is started, and its display is on (screen off, lid closed).
 *
 * In the overlay, once the panel has finished showing ([LocalOverlayPanelSettled]) and the first frame is drawn, an
 * animation moves onto a [SurfaceView] under the panel window (#60): the player draws each small frame straight into it
 * and the display hardware scales it up, so the panel window doesn't repaint per frame. During the show and hide
 * animations (a surface doesn't follow the window's fade and slide) and in previews, frames are drawn in the window.
 * [fillColor] fills the surface under the frame's transparent pixels, since the backdrop can't show through it.
 * [animate] false (the Experimental Animated backgrounds switch off, #61) shows an animated file's first frame instead.
 */
@Composable
fun LookBackgroundImageLayer(image: BackgroundImage?, fillColor: Color, modifier: Modifier = Modifier, animate: Boolean = true) {
    if (image == null) return
    val context = LocalContext.current.applicationContext
    var layoutSize by remember { mutableStateOf(IntSize.Zero) }
    val frame = remember(image) { mutableStateOf<ImageBitmap?>(null) }
    // Set once, on the first frame: frame itself is only read while drawing, so frames don't recompose anything.
    var hasFrame by remember(image) { mutableStateOf(false) }
    var player by remember(image) { mutableStateOf<AnimatedBackgroundPlayer?>(null) }
    val target = PxSize(layoutSize.width, layoutSize.height)
    // With Animated backgrounds off (#61) an animated file shows its first frame, decoded like a still image.
    if (BackgroundImageRules.plays(image, animate)) {
        val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
        val displayOn = rememberDisplayOn()
        val play = layoutSize != IntSize.Zero && displayOn && lifecycleState.isAtLeast(Lifecycle.State.STARTED)
        DisposableEffect(image, target, play) {
            if (!play) return@DisposableEffect onDispose { }
            val p = AnimatedBackgroundPlayer(BackgroundImageStore.file(context, image), target) {
                frame.value = it
                if (!hasFrame) hasFrame = true
            }
            p.start()
            player = p
            onDispose {
                player = null
                p.release()
            }
        }
    } else {
        // While a still image is on screen the cache keeps it; once the panel hides it lets go after a while (#130).
        DisposableEffect(Unit) {
            StillBackgroundCache.acquire()
            onDispose { StillBackgroundCache.release() }
        }
        LaunchedEffect(image, target) {
            // The size this effect was started for, not the latest one: that one starts its own effect. (Checking the
            // latest let the first, unmeasured pass decode and cache a useless 0x0 image, #130.)
            if (target.width == 0 || target.height == 0) return@LaunchedEffect
            val t0 = SystemClock.uptimeMillis()
            // A first frame left from playing stays until the still one lands.
            frame.value = withContext(Dispatchers.IO) { StillBackgroundCache.load(context, image, target) }
            // The next frame draws it: logs the time from asking for the image to the frame that shows it.
            withFrameNanos { }
            Log.i(TAG, "still shown ${target.width}x${target.height} ${SystemClock.uptimeMillis() - t0} ms after load start")
        }
    }
    val settled = LocalOverlayPanelSettled.current?.value
    val fill = fillColor.toArgb()
    Box(modifier.onSizeChanged { layoutSize = it }) {
        Box(
            Modifier.matchParentSize().graphicsLayer().drawBehind {
                // Scaled to the current size, in case the layout changed before the next decode lands.
                frame.value?.let {
                    renderedFrames.incrementAndGet()
                    drawImage(it, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                }
            },
        )
        val p = player
        if (p != null && BackgroundImageRules.drawsOnSurface(playing = true, settled = settled, hasFirstFrame = hasFrame)) {
            // A new player (new size or file) gets a new surface.
            key(p) {
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            // Not OPAQUE: SurfaceView turns that into RGB_565, which bands smooth areas (#73). RGBX
                            // is opaque 8888; fillColor still fills under the frame's transparent pixels.
                            holder.setFormat(PixelFormat.RGBX_8888)
                            // The surface is the frame's size; the display scales it to the view.
                            holder.setFixedSize(p.frameSize.width, p.frameSize.height)
                            holder.addCallback(p.surfaceCallback)
                        }
                    },
                    modifier = Modifier.matchParentSize(),
                    update = { p.fillColor = fill },
                    onRelease = { view ->
                        view.holder.removeCallback(p.surfaceCallback)
                        p.detachSurface()
                    },
                )
            }
        }
    }
}

/** Whether the display this view is on is lit (not off or dozing). True when there's no display to ask. Shared with the gradient renderer (#66). */
@Composable
internal fun rememberDisplayOn(): Boolean {
    val view = LocalView.current
    val display = view.display ?: return true
    var on by remember(display.displayId) { mutableStateOf(display.isLit()) }
    DisposableEffect(display.displayId) {
        val dm = view.context.getSystemService(DisplayManager::class.java)
        val listener = object : DisplayManager.DisplayListener {
            override fun onDisplayChanged(id: Int) { if (id == display.displayId) on = display.isLit() }
            override fun onDisplayAdded(id: Int) = Unit
            override fun onDisplayRemoved(id: Int) = Unit
        }
        dm?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
        onDispose { dm?.unregisterDisplayListener(listener) }
    }
    return on
}

private fun Display.isLit(): Boolean = state == Display.STATE_ON || state == Display.STATE_VR

/**
 * Decodes [file] center-cropped to [target]: a bitmap for a still image, an [AnimatedImageDrawable] for an animation.
 * With [noUpscale] an image smaller than the target is cropped at its own resolution instead (the GPU scales it up when
 * drawn); [onSize] gets the size the result is decoded at.
 */
private fun decodeCover(
    file: File,
    target: PxSize,
    asDrawable: Boolean,
    noUpscale: Boolean = false,
    onSize: (PxSize) -> Unit = {},
): Any {
    val source = ImageDecoder.createSource(file)
    val listener = ImageDecoder.OnHeaderDecodedListener { decoder, info, _ ->
        // EXIF rotation is already applied to info.size (and to the pixels).
        val image = PxSize(info.size.width, info.size.height)
        val out = if (noUpscale) BackgroundImageRules.renderSize(image, target) else target
        val plan = BackgroundImageRules.cover(image, out)
        decoder.setTargetSize(plan.scaled.width, plan.scaled.height)
        decoder.crop = Rect(plan.cropLeft, plan.cropTop, plan.cropLeft + plan.crop.width, plan.cropTop + plan.crop.height)
        onSize(plan.crop)
    }
    return if (asDrawable) ImageDecoder.decodeDrawable(source, listener) else ImageDecoder.decodeBitmap(source, listener)
}

/**
 * Still images by file and size, so reopening the panel doesn't decode again. Each is a hardware bitmap (about 5 MB of
 * GPU memory at panel size), so the cache gives them back (#130): at once when Android asks for memory ([MemoryTrim]),
 * and [IDLE_DROP_MS] after the panel (or another screen drawing one) goes away. A dropped image is decoded again on the
 * next load, a few tens of ms when the panel opens; one still on screen stays there, since the screen holds its own
 * reference.
 */
private object StillBackgroundCache {
    private const val IDLE_DROP_MS = 60_000L
    /** After a trim while the panel was open: how soon after it hides its image is let go. */
    private const val AFTER_TRIM_DROP_MS = 2_000L
    private const val GC_SETTLE_MS = 500L
    private val main = Handler(Looper.getMainLooper())

    private val cache = IdleDropCache<ImageBitmap>(
        capacity = 2,
        idleDropMs = IDLE_DROP_MS,
        afterTrimDropMs = AFTER_TRIM_DROP_MS,
        scheduler = { delayMs, action -> main.postDelayed(action, delayMs) },
        onDropped = { reason, count ->
            Log.i(TAG, "still cache dropped $count ($reason)")
            // The hardware bitmap's graphics buffer goes back in two steps, and neither happens by itself while the
            // panel is hidden: a GC collects the bitmap (an idle service can go hours without one), then the render
            // thread's GPU cache lets go of the buffer on its next frame (GpuCacheFlush draws one off screen). Off the
            // main thread, and only after a drop (rare: a trim, or a minute after the panel hides).
            Thread({
                Runtime.getRuntime().gc()
                // The bitmap's native side is freed by a cleaner shortly after the GC.
                Thread.sleep(GC_SETTLE_MS)
                GpuCacheFlush.flush()
            }, "bg-cache-gc").start()
        },
    )

    init {
        MemoryTrim.register { cache.trim() }
    }

    fun acquire() = cache.acquire()

    fun release() = cache.release()

    fun load(context: Context, image: BackgroundImage, target: PxSize): ImageBitmap? {
        val key = "${image.fileName}@${target.width}x${target.height}"
        cache.get(key)?.let { return it }
        val file = BackgroundImageStore.file(context, image)
        if (!file.isFile) return null
        val t0 = SystemClock.uptimeMillis()
        return runCatching { (decodeCover(file, target, asDrawable = false) as Bitmap).asImageBitmap() }
            .onSuccess { Log.i(TAG, "still decoded ${target.width}x${target.height} in ${SystemClock.uptimeMillis() - t0} ms") }
            .onFailure { Log.w(TAG, "decode failed: ${image.fileName}", it) }
            .getOrNull()?.also { cache.put(key, it) }
    }
}

/**
 * Plays an animated image on a background thread. [AnimatedImageDrawable] drawn into a hardware canvas runs on the
 * render thread at the file's own speed, with no way to slow it, so frames are drawn here into two software buffers
 * instead, at the file's own resolution (never upscaled; the GPU scales them to the panel). The player keeps its own
 * clock: a frame starts when the drawable says the next one is due, but never sooner than
 * [BackgroundImageRules.MIN_FRAME_MS] after the last one started (30 fps).
 *
 * Each finished frame goes to the attached surface ([surfaceCallback], #60), copied in at the frame's size for the
 * display to scale; with no surface it goes to [onFrame] on the main thread, which draws it in the window.
 */
private class AnimatedBackgroundPlayer(
    private val file: File,
    private val target: PxSize,
    private val onFrame: (ImageBitmap) -> Unit,
) {
    private val thread = HandlerThread("bg-image", Process.THREAD_PRIORITY_DEFAULT).apply { start() }
    private val handler = Handler(thread.looper)
    private val main = Handler(Looper.getMainLooper())
    private var drawable: Drawable? = null
    private val buffers = arrayOfNulls<Bitmap>(2)
    private val images = arrayOfNulls<ImageBitmap>(2)
    private var next = 0
    private var lastFrameAt = 0L
    private var frames = 0
    private var startedAt = 0L
    // For the stop log line (scripts read the playback rate and draw cost from it).
    private var drawNanos = 0L
    private var surfaceFrames = 0
    /** The buffer holding the newest finished frame, or -1 before the first. */
    @Volatile private var newest = -1

    /** The surface frames go to while one is attached; guarded by [surfaceLock], which a frame holds while it posts. */
    private var surface: SurfaceHolder? = null
    private val surfaceLock = ReentrantLock()
    private val blitPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Fills the surface under transparent pixels (the look's background color). */
    @Volatile var fillColor: Int = android.graphics.Color.BLACK
    @Volatile private var released = false

    private val drawFrame = Runnable { draw() }

    /** The size frames are drawn at (at most [target]); set on the player thread when the file is decoded. */
    @Volatile var frameSize = target
        private set

    /** When the drawable last asked to be drawn again (its next frame is due), or 0 when it didn't ask. */
    private var wantedAt = 0L

    // The drawable keeps only a weak reference to its callback; this player holds the strong one. Its own scheduling
    // in software mode doesn't reliably ask again after every frame (playback stalled at a few fps), so the player
    // runs its own clock: the drawable's request is only a hint for when the next frame is due.
    private val callback = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            if (released) return
            handler.removeCallbacks(drawFrame)
            handler.post(drawFrame)
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            wantedAt = `when`
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) = Unit
    }

    fun start() {
        handler.post {
            if (released || !file.isFile) return@post
            // Frames are drawn at no more than the file's own resolution: a small GIF stays small in memory and in the
            // per-frame software draw and upload, and the GPU scales it to the panel.
            val d = runCatching { decodeCover(file, target, asDrawable = true, noUpscale = true) { frameSize = it } as Drawable }
                .onFailure { Log.w(TAG, "decode failed: ${file.name}", it) }
                .getOrNull() ?: return@post
            d.setBounds(0, 0, frameSize.width, frameSize.height)
            d.callback = callback
            drawable = d
            startedAt = SystemClock.uptimeMillis()
            renderedFrames.set(0)
            Log.i(TAG, "animation started ${file.name} ${frameSize.width}x${frameSize.height} for ${target.width}x${target.height}")
            if (d is AnimatedImageDrawable) {
                d.repeatCount = AnimatedImageDrawable.REPEAT_INFINITE
                d.start() // invalidates itself, which draws the first frame
            } else {
                draw()
            }
        }
    }

    private fun draw() {
        val d = drawable ?: return
        if (released) return
        val i = next
        val bitmap = buffers[i] ?: Bitmap.createBitmap(frameSize.width, frameSize.height, Bitmap.Config.ARGB_8888).also {
            buffers[i] = it
            images[i] = it.asImageBitmap()
        }
        // Clearing also marks the pixels changed, so the render thread uploads the new frame.
        val t0 = System.nanoTime()
        val startedFrameAt = SystemClock.uptimeMillis()
        wantedAt = 0L
        bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        d.draw(Canvas(bitmap))
        drawNanos += System.nanoTime() - t0
        lastFrameAt = startedFrameAt
        frames++
        next = 1 - i
        newest = i
        val image = images[i] ?: return
        val onSurface = surfaceLock.withLock { surface?.let { post(it, bitmap) } ?: false }
        if (onSurface) surfaceFrames++ else main.post { if (!released) onFrame(image) }
        // The next frame: when the drawable says it's due, but no sooner than 30 fps allows. Without a request, check
        // again at the 30 fps step, so playback never stalls.
        if (d is AnimatedImageDrawable) {
            val at = BackgroundImageRules.nextFrameAt(wantedAt, lastFrameAt, SystemClock.uptimeMillis())
            handler.removeCallbacks(drawFrame)
            handler.postAtTime(drawFrame, at)
        }
    }

    /** Copies [bitmap] into [holder]'s surface (sized to the frame, so it's a plain copy). Call under [surfaceLock]. */
    private fun post(holder: SurfaceHolder, bitmap: Bitmap): Boolean {
        val canvas = runCatching { holder.lockCanvas() }.getOrNull() ?: return false
        try {
            canvas.drawColor(fillColor)
            canvas.drawBitmap(bitmap, null, Rect(0, 0, canvas.width, canvas.height), blitPaint)
        } finally {
            runCatching { holder.unlockCanvasAndPost(canvas) }
        }
        return true
    }

    /**
     * The [SurfaceView]'s callbacks (main thread). The surface is sized to the frame, and the newest frame is drawn into
     * it before the window shows it ([SurfaceHolder.Callback2.surfaceRedrawNeeded]), so there's never an empty hole.
     */
    val surfaceCallback = object : SurfaceHolder.Callback2 {
        override fun surfaceCreated(holder: SurfaceHolder) = Unit

        override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

        override fun surfaceRedrawNeeded(holder: SurfaceHolder) {
            surfaceLock.withLock {
                val i = newest
                val bitmap = if (i >= 0) buffers[i] else null
                if (bitmap != null && !released) post(holder, bitmap)
                if (surface == null) Log.i(TAG, "surface attached ${file.name} ${frameSize.width}x${frameSize.height}")
                surface = holder
            }
        }

        override fun surfaceDestroyed(holder: SurfaceHolder) = detachSurface()
    }

    /** Frames go back to the window; the newest one is handed over at once so the window isn't left on an old frame. */
    fun detachSurface() {
        surfaceLock.withLock { surface.also { surface = null } } ?: return
        val i = newest
        val image = if (i >= 0) images[i] else null
        if (image != null && !released) onFrame(image)
        Log.i(TAG, "surface detached ${file.name}")
    }

    fun release() {
        released = true
        handler.post {
            (drawable as? AnimatedImageDrawable)?.stop()
            drawable?.callback = null
            drawable = null
            handler.removeCallbacksAndMessages(null)
            val ms = SystemClock.uptimeMillis() - startedAt
            if (startedAt > 0) Log.i(
                TAG,
                "animation stopped ${file.name} frames=$frames ms=$ms rendered=${renderedFrames.get()} surfaceFrames=$surfaceFrames " +
                    "drawMs=${"%.1f".format(if (frames > 0) drawNanos / frames / 1_000_000.0 else 0.0)} size=${frameSize.width}x${frameSize.height}",
            )
            thread.quitSafely()
        }
    }
}
