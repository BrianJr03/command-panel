package jr.brian.commandpannel.privileged.helper

import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/**
 * `dumpsys SurfaceFlinger <args>` without forking a shell: the root helper calls the SurfaceFlinger binder's dump
 * directly into a pipe (uid 0 passes its DUMP check). Used by [TaskFps] for `--list` and `--latency` (#136).
 */
internal object SurfaceFlingerDump {
    private const val TAG = "SurfaceFlingerDump"
    private const val READ_TIMEOUT_MS = 1_000L

    @Volatile
    private var binder: IBinder? = null

    private val surfaceFlinger: IBinder?
        get() = binder?.takeIf { it.isBinderAlive } ?: runCatching {
            Class.forName("android.os.ServiceManager").getMethod("getService", String::class.java)
                .invoke(null, "SurfaceFlinger") as? IBinder
        }.getOrNull().also { binder = it }

    /** The dump's text, or null when SurfaceFlinger can't be reached or the dump fails. */
    fun dump(vararg args: String): String? {
        val sf = surfaceFlinger ?: return null
        return runCatching {
            val (read, write) = ParcelFileDescriptor.createPipe()
            val out = ByteArrayOutputStream()
            // Read while SurfaceFlinger writes, so a dump bigger than the pipe buffer can't block it.
            val reader = thread(name = "sf-dump") {
                runCatching { ParcelFileDescriptor.AutoCloseInputStream(read).use { it.copyTo(out) } }
            }
            try {
                sf.dump(write.fileDescriptor, arrayOf(*args))
            } finally {
                write.close()
            }
            reader.join(READ_TIMEOUT_MS)
            // Still reading means the output never ended: no partial text (the thread ends at EOF on its own).
            if (reader.isAlive) null else out.toString(Charsets.UTF_8.name())
        }.onFailure { Log.w(TAG, "dump ${args.joinToString(" ")} failed", it) }.getOrNull()
    }
}
