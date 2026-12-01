package jr.brian.commandpannel.system

import android.graphics.HardwareRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.HardwareBuffer
import android.media.ImageReader
import android.os.SystemClock
import android.util.Log

/**
 * Makes the app's render thread finish one frame off screen, so it frees GPU copies of images that are gone (#130).
 *
 * The render thread's GPU cache keeps the texture behind a drawn bitmap (for a hardware bitmap, its whole graphics
 * buffer) after the bitmap is collected, and only lets go when it next draws a frame or trims. With every window of the
 * app hidden that can take hours, so the panel's background image stayed in GPU memory after its cache dropped it. One
 * 1x1 frame into an [ImageReader] is enough to make it clear them. Blocking: call it off the main thread.
 */
object GpuCacheFlush {
    private const val TAG = "GpuCacheFlush"

    fun flush() {
        val t0 = SystemClock.uptimeMillis()
        val reader = ImageReader.newInstance(
            1, 1, PixelFormat.RGBA_8888, 1,
            HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE,
        )
        val node = RenderNode("gpu-cache-flush")
        val renderer = HardwareRenderer()
        runCatching {
            node.setPosition(0, 0, 1, 1)
            node.beginRecording(1, 1).drawColor(0)
            node.endRecording()
            renderer.setSurface(reader.surface)
            renderer.setContentRoot(node)
            renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
        }.onFailure { Log.w(TAG, "flush failed", it) }
        renderer.destroy()
        runCatching { reader.acquireLatestImage()?.close() }
        reader.close()
        node.discardDisplayList()
        Log.i(TAG, "render thread flushed in ${SystemClock.uptimeMillis() - t0} ms")
    }
}
