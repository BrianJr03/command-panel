package jr.brian.commandpannel.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLDecoder

class DiagnosticsReportTest {

    private val info = DiagnosticsReport.Info("0.16.1", 25, "release", "AYN Thor", "13", 33, "THOR.1.2", "2026-12-01 01:30:00 -0500")
    private val rows = listOf(
        DiagnosticRow("Hidden-API exemptions", true),
        DiagnosticRow("PServerBinder root shell", false, "PServerBinder not found in ServiceManager"),
        DiagnosticRow("Root helper connected", false, "no root shell to start it from"),
    )

    private fun body(url: String) = URLDecoder.decode(url.substringAfter("&body="), "UTF-8")

    @Test
    fun `the report names the build, the device and why each check failed`() {
        val report = DiagnosticsReport.build(info, rows, listOf("12-01 01:30:00.000 W/RootHelper( 42): helper spawn attempt 1 failed"))
        assertTrue(report.contains("Command Panel 0.16.1 (25, release)"))
        assertTrue(report.contains("AYN Thor, Android 13 (SDK 33), build THOR.1.2"))
        assertTrue(report.contains("- PASS Hidden-API exemptions\n"))
        assertTrue(report.contains("- FAIL PServerBinder root shell: PServerBinder not found in ServiceManager"))
        assertTrue(report.contains("### Log\n```\n12-01"))
        assertTrue(report.endsWith("```"))
    }

    @Test
    fun `no log lines, no log section`() {
        assertFalse(DiagnosticsReport.build(info, rows, emptyList()).contains("### Log"))
    }

    @Test
    fun `only the bootstrap's tags make it into the report`() {
        val lines = listOf(
            "12-01 01:30:00.000 I/PrivilegedAccess( 42): init: ...",
            "12-01 01:30:00.000 I/OverlayService( 42): shown",
            "12-01 01:30:00.000 W/VendorRootShell( 42): ServiceManager.getService(PServerBinder) failed",
        )
        assertEquals(listOf(lines[0], lines[2]), DiagnosticsReport.pickLogLines(lines))
        val many = List(80) { "12-01 01:30:00.000 I/RootHelper( 42): line $it" }
        assertEquals(many.takeLast(DiagnosticsReport.MAX_LOG_LINES), DiagnosticsReport.pickLogLines(many))
    }

    @Test
    fun `the title lists the failed checks`() {
        assertEquals("Diagnostics check failed: PServerBinder root shell, Root helper connected", DiagnosticsReport.title(rows))
        assertEquals("Diagnostics report", DiagnosticsReport.title(rows.take(1)))
    }

    @Test
    fun `a short report goes into the issue whole`() {
        val report = DiagnosticsReport.build(info, rows, listOf("12-01 01:30:00.000 I/RootHelper( 42): a & b + c"))
        val url = DiagnosticsReport.issueUrl(DiagnosticsReport.title(rows), report)
        assertTrue(url.startsWith(DiagnosticsReport.NEW_ISSUE_URL + "?title="))
        assertFalse(url.contains('+'))
        assertEquals(report, body(url))
    }

    @Test
    fun `a long report drops its log from the url and asks for a paste`() {
        val log = List(50) { "12-01 01:30:00.000 I/RootHelper( 42): " + "x".repeat(150) }
        val report = DiagnosticsReport.build(info, rows, log)
        val url = DiagnosticsReport.issueUrl(DiagnosticsReport.title(rows), report)
        assertTrue(url.length <= DiagnosticsReport.MAX_URL_LENGTH)
        val body = body(url)
        assertTrue(body.contains("- FAIL PServerBinder root shell"))
        assertFalse(body.contains("### Log"))
        assertTrue(body.contains("on your clipboard"))
    }

    @Test
    fun `a hidden-API exemption that isn't available is info, not a failed check`() {
        val row = DiagnosticsReport.hiddenApiRow("Hidden-API exemptions", false, "Not available on this Android version, and not needed")
        assertEquals(null, row.ok)
        assertEquals("Not available on this Android version, and not needed", row.detail)
        assertEquals("Diagnostics report", DiagnosticsReport.title(listOf(row)))
        assertTrue(DiagnosticsReport.hiddenApiRow("Hidden-API exemptions", true, "x").ok == true)
    }
}
