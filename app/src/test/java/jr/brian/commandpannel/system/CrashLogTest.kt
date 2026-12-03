package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashLogTest {

    private val info = CrashLog.Info("0.16.2", 26, "release", "AYN Thor", "13", 33, "THOR.1.2", "2026-12-03 10:00:00 -0500")
    private val trace = "java.lang.IllegalStateException: boom\n\tat jr.brian.commandpannel.Foo.bar(Foo.kt:1)\n"

    @Test
    fun `the report names the build, the device and the thread, with the trace fenced`() {
        val report = CrashLog.build(info, "main", trace)
        assertTrue(report.contains("Command Panel 0.16.2 (26, release)"))
        assertTrue(report.contains("AYN Thor, Android 13 (SDK 33), build THOR.1.2"))
        assertTrue(report.contains("- Thread: main"))
        assertTrue(report.contains("```\njava.lang.IllegalStateException: boom\n\tat "))
        assertTrue(report.endsWith("```"))
    }

    @Test
    fun `the summary is the exception's first line`() {
        assertEquals("java.lang.IllegalStateException: boom", CrashLog.summary(CrashLog.build(info, "main", trace)))
    }

    @Test
    fun `a report without a trace has no summary`() {
        assertEquals("", CrashLog.summary("### Crash report"))
    }
}
