package jr.brian.commandpannel.system

import android.content.Context
import android.util.Log
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Keeps a report of each recent crash (General > Crash reports), so a user on a release build can copy one into a bug
 * report. An uncaught exception is written to `files/crashes` before Android's own handler ends the process. Like the
 * Diagnostics report, it's Markdown for GitHub and read by maintainers, so its frame stays in English.
 */
object CrashLog {
    private const val TAG = "CrashLog"
    private const val DIR = "crashes"
    const val MAX_REPORTS = 5

    data class Info(
        val appVersion: String,
        val versionCode: Int,
        val buildType: String,
        val device: String,
        val android: String,
        val sdk: Int,
        val buildId: String,
        val takenAt: String,
    )

    /** One saved report: when it happened, the exception's first line, and the whole report to copy. */
    data class Entry(val file: String, val at: Long, val summary: String, val report: String)

    /** Chains to the existing handler, so Android still shows its crash dialog and ends the process. */
    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching { write(app, thread, error) }.onFailure { Log.e(TAG, "couldn't save the crash report", it) }
            previous?.uncaughtException(thread, error)
        }
    }

    private fun write(context: Context, thread: Thread, error: Throwable) {
        val now = System.currentTimeMillis()
        val info = Info(
            appVersion = jr.brian.commandpannel.BuildConfig.VERSION_NAME,
            versionCode = jr.brian.commandpannel.BuildConfig.VERSION_CODE,
            buildType = jr.brian.commandpannel.BuildConfig.BUILD_TYPE,
            device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            android = android.os.Build.VERSION.RELEASE,
            sdk = android.os.Build.VERSION.SDK_INT,
            buildId = android.os.Build.DISPLAY,
            takenAt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(now)),
        )
        val dir = File(context.filesDir, DIR).apply { mkdirs() }
        File(dir, "crash_$now.md").writeText(build(info, thread.name, stackTrace(error)))
        prune(dir)
    }

    fun build(info: Info, thread: String, trace: String): String = buildString {
        appendLine("### Crash report")
        appendLine("- App: Command Panel ${info.appVersion} (${info.versionCode}, ${info.buildType})")
        appendLine("- Device: ${info.device}, Android ${info.android} (SDK ${info.sdk}), build ${info.buildId}")
        appendLine("- When: ${info.takenAt}")
        appendLine("- Thread: $thread")
        appendLine()
        appendLine("```")
        appendLine(trace.trimEnd())
        appendLine("```")
    }.trimEnd()

    /** The exception's first line (its class and message), for the card. */
    fun summary(report: String): String =
        report.lines().dropWhile { it != "```" }.drop(1).firstOrNull { it.isNotBlank() && it != "```" }.orEmpty()

    private fun stackTrace(error: Throwable): String =
        StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()

    /** Keeps the newest [MAX_REPORTS]. */
    private fun prune(dir: File) {
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_REPORTS)?.forEach { it.delete() }
    }

    /** Saved reports, newest first. Reads files: call off the main thread. */
    fun list(context: Context): List<Entry> =
        File(context.filesDir, DIR).listFiles().orEmpty()
            .sortedByDescending { it.lastModified() }
            .mapNotNull { file ->
                runCatching { file.readText() }.getOrNull()?.let { Entry(file.name, file.lastModified(), summary(it), it) }
            }

    fun clear(context: Context) {
        File(context.filesDir, DIR).listFiles()?.forEach { it.delete() }
    }
}
