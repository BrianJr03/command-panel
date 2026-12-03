package jr.brian.commandpannel.ui.settings

import java.net.URLEncoder

/** One Diagnostics row: a check (or an info line) and, for a failed check, why it failed. */
data class DiagnosticRow(val text: String, val ok: Boolean?, val detail: String? = null)

/**
 * The Diagnostics report (#133): what a user copies or sends as a GitHub issue when a check fails. It's Markdown for
 * GitHub and read by maintainers, so its frame stays in English; the check names come from the app's strings.
 */
internal object DiagnosticsReport {
    const val NEW_ISSUE_URL = "https://github.com/BrianJr03/command-panel/issues/new"

    /** Browsers and GitHub cope with URLs well past this, but a longer one gets cut off on some. */
    const val MAX_URL_LENGTH = 7_500

    /** The tags of the startup bootstrap the checks run, the only log lines a report carries. */
    val LOG_TAGS = listOf("PrivilegedAccess", "HiddenApi", "VendorRootShell", "RootHelper", "PermissionGranter")
    const val MAX_LOG_LINES = 50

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

    /** The last [max] lines of `logcat -v time` output that come from one of [LOG_TAGS]. */
    fun pickLogLines(lines: List<String>, max: Int = MAX_LOG_LINES): List<String> =
        lines.filter { line -> LOG_TAGS.any { tag -> line.contains("/$tag(") || line.contains(" $tag:") } }.takeLast(max)

    fun build(info: Info, rows: List<DiagnosticRow>, logLines: List<String>): String = buildString {
        appendLine("### Diagnostics report")
        appendLine("- App: Command Panel ${info.appVersion} (${info.versionCode}, ${info.buildType})")
        appendLine("- Device: ${info.device}, Android ${info.android} (SDK ${info.sdk}), build ${info.buildId}")
        appendLine("- Taken: ${info.takenAt}")
        appendLine()
        appendLine("### Checks")
        for (row in rows) {
            val mark = when (row.ok) { true -> "PASS"; false -> "FAIL"; null -> "INFO" }
            append("- ").append(mark).append(' ').append(row.text)
            row.detail?.let { append(": ").append(it) }
            appendLine()
        }
        if (logLines.isNotEmpty()) {
            appendLine()
            appendLine("### Log")
            appendLine("```")
            logLines.forEach(::appendLine)
            appendLine("```")
        }
    }.trimEnd()

    /**
     * The hidden-API row (#138). Android 11 and up blocks the app process from exempting itself, and nothing there
     * needs it (the root helper exempts its own process), so a failure is shown as info rather than a failed check.
     */
    fun hiddenApiRow(label: String, exempted: Boolean, unavailableNote: String): DiagnosticRow =
        if (exempted) DiagnosticRow(label, true) else DiagnosticRow(label, null, unavailableNote)

    /** The issue's title: it names the failed checks, so similar reports are easy to spot. */
    fun title(rows: List<DiagnosticRow>): String {
        val failed = rows.filter { it.ok == false }.map { it.text }
        return if (failed.isEmpty()) "Diagnostics report" else "Diagnostics check failed: ${failed.joinToString(", ")}"
    }

    /**
     * A new-issue link with [title] and [report] filled in. When that's too long for a URL, the body keeps the
     * report up to its log and asks the user to paste the full one (the caller copies it to the clipboard).
     */
    fun issueUrl(title: String, report: String): String {
        val full = url(title, report)
        if (full.length <= MAX_URL_LENGTH) return full
        val head = report.substringBefore("\n### Log").trimEnd()
        val short = "$head\n\n_The full report with its log is on your clipboard. Paste it here._"
        val shortUrl = url(title, short)
        if (shortUrl.length <= MAX_URL_LENGTH) return shortUrl
        return url(title, "_The diagnostics report is on your clipboard. Paste it here._")
    }

    private fun url(title: String, body: String) = "$NEW_ISSUE_URL?title=${encode(title)}&body=${encode(body)}"

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")
}
