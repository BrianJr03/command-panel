package jr.brian.commandpannel.ui.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.text.format.DateUtils
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.CrashLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * General's last card: copy a recent crash report (newest first) to send with a bug report, on any build. Reads the
 * saved reports itself each time the companion resumes, so a crash from the last run shows up without a restart.
 */
@Composable
internal fun CrashReportCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var crashes by remember { mutableStateOf(emptyList<CrashLog.Entry>()) }
    var picked by remember { mutableIntStateOf(0) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            crashes = withContext(Dispatchers.IO) { CrashLog.list(context) }
        }
    }
    fun whenText(at: Long) = DateUtils.formatDateTime(
        context, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
    )

    Card(Modifier.tourTarget(TourSpot.CRASH_REPORTS)) {
        CardTitle(stringResource(R.string.settings_crash_title))
        CardDesc(stringResource(R.string.settings_crash_desc))
        Spacer(Modifier.height(10.dp))
        val crash = crashes.getOrNull(picked) ?: crashes.firstOrNull()
        if (crash == null) {
            InfoLine(stringResource(R.string.settings_crash_none))
            return@Card
        }
        // More than one: pick which (newest first).
        if (crashes.size > 1) {
            ChipRow {
                crashes.forEachIndexed { i, c -> Chip(whenText(c.at), selected = c == crash) { picked = i } }
            }
            Spacer(Modifier.height(6.dp))
        }
        InfoLine(stringResource(R.string.settings_crash_when, whenText(crash.at)))
        if (crash.summary.isNotEmpty()) InfoLine(crash.summary, p.textTertiary)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AccentButton(stringResource(R.string.settings_crash_copy)) {
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return@AccentButton
                clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.crash_report_clip_label), crash.report))
                // Android 13 and up shows its own confirmation when something is copied.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Toast.makeText(context, R.string.msg_crash_report_copied, Toast.LENGTH_SHORT).show()
                }
            }
            AccentButton(stringResource(R.string.settings_crash_clear)) {
                scope.launch {
                    withContext(Dispatchers.IO) { CrashLog.clear(context) }
                    crashes = emptyList()
                    picked = 0
                }
            }
        }
    }
}
