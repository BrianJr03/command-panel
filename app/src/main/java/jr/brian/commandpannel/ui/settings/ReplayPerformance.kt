package jr.brian.commandpannel.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.ReplayStats
import jr.brian.commandpannel.privileged.ReplayStatsStore
import jr.brian.commandpannel.replay.studio.formatClipDuration
import jr.brian.commandpannel.ui.components.GamepadButton
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.tccTextStyle
import kotlinx.coroutines.delay

/** Pure formatting for the Replay Buffer Performance card (#132), kept out of the composables for the unit tests. */
internal object ReplayPerfFormat {
    enum class SizeUnit { KB, MB, GB }

    /** A byte count in one unit: KB as a whole number, MB with one decimal, GB with two. */
    data class Size(val unit: SizeUnit, val value: Double)

    private const val KIB = 1024L
    private const val MIB = 1024L * KIB
    private const val GIB = 1024L * MIB

    /**
     * [bytes] in the largest unit that reads as at least 1 (binary units). A value that would round up to 1024 of a
     * unit moves to the next one, so it never shows "1024.0 MB". Negative counts read as 0 KB.
     */
    fun size(bytes: Long): Size {
        val b = bytes.coerceAtLeast(0)
        return when {
            b >= GIB - MIB / 20 -> Size(SizeUnit.GB, b.toDouble() / GIB)
            b >= MIB - KIB / 2 -> Size(SizeUnit.MB, b.toDouble() / MIB)
            else -> Size(SizeUnit.KB, Math.round(b.toDouble() / KIB).toDouble())
        }
    }

    /** A save's wall time in seconds (one decimal on screen). Negative times read as 0. */
    fun seconds(ms: Long): Double = ms.coerceAtLeast(0) / 1000.0
}

@Composable
private fun sizeText(bytes: Long): String {
    val s = ReplayPerfFormat.size(bytes)
    return when (s.unit) {
        ReplayPerfFormat.SizeUnit.KB -> stringResource(R.string.unit_kb_value, s.value.toInt())
        ReplayPerfFormat.SizeUnit.MB -> stringResource(R.string.unit_mb_value, s.value)
        ReplayPerfFormat.SizeUnit.GB -> stringResource(R.string.unit_gb_value, s.value)
    }
}

/**
 * Replay Buffer "Performance" (#132): the last section card. Opens to show the buffer memory right now (polled about
 * once a second, only while open), the last saved clip's buffer memory, size, length and save time, and the average
 * buffer memory over recent clips. Only the header and Reset stats take focus. The open state survives leaving the
 * section, like the background Performance card.
 */
@Composable
internal fun ReplayPerformanceCard(stats: ReplayStats, onReset: () -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    var confirm by rememberSaveable { mutableStateOf(false) }
    val motion = LocalTccLookSpec.current.traits.animate
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "replayPerformanceChevron")
    Card(modifier) {
        FocusRow(selected = false, onClick = { open = !open }) {
            Text(
                stringResource(R.string.settings_performance), color = p.textPrimary, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, style = tccTextStyle(), modifier = Modifier.weight(1f),
            )
            Icon(
                Icons.Rounded.ExpandMore,
                contentDescription = stringResource(if (open) R.string.settings_replay_perf_shown else R.string.settings_replay_perf_hidden),
                tint = p.textSecondary,
                modifier = Modifier.size(24.dp).rotate(if (motion) turn else if (open) 180f else 0f),
            )
        }
        if (open) {
            var live by remember { mutableLongStateOf(ReplayStatsStore.liveBufferBytes()) }
            LaunchedEffect(Unit) {
                while (true) {
                    live = ReplayStatsStore.liveBufferBytes()
                    delay(1_000)
                }
            }
            Spacer(Modifier.height(4.dp))
            StatRow(
                stringResource(R.string.settings_replay_perf_now),
                if (live > 0) sizeText(live) else stringResource(R.string.settings_replay_perf_off),
            )
            val last = stats.last
            if (last == null) {
                Spacer(Modifier.height(6.dp))
                CardDesc(stringResource(R.string.settings_replay_perf_empty))
            } else {
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.settings_replay_perf_last), color = p.textPrimary, fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
                )
                StatRow(stringResource(R.string.settings_replay_perf_buffer), sizeText(last.bufferBytes))
                StatRow(stringResource(R.string.settings_replay_perf_size), sizeText(last.fileBytes))
                StatRow(stringResource(R.string.settings_replay_perf_length), formatClipDuration(last.lengthUs / 1000))
                StatRow(
                    stringResource(R.string.settings_replay_perf_saved_in),
                    stringResource(R.string.settings_replay_perf_seconds, ReplayPerfFormat.seconds(last.saveMs)),
                )
                stats.averageBufferBytes?.let { avg ->
                    Spacer(Modifier.height(8.dp))
                    StatRow(
                        pluralStringResource(R.plurals.settings_replay_perf_average, stats.sampleCount, stats.sampleCount),
                        sizeText(avg),
                    )
                }
                Spacer(Modifier.height(6.dp))
                InfoLine(stringResource(R.string.settings_replay_perf_note), p.textTertiary)
                Spacer(Modifier.height(8.dp))
                Row { Chip(stringResource(R.string.settings_replay_perf_reset)) { confirm = true } }
            }
        }
    }
    if (confirm) {
        ResetReplayStatsDialog(
            onCancel = { confirm = false },
            onReset = { confirm = false; onReset() },
        )
    }
}

/** One label and its value, not focusable. */
@Composable
private fun StatRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = p.textSecondary, fontSize = 13.sp, style = tccTextStyle(), modifier = Modifier.weight(1f).padding(end = 10.dp))
        Text(value, color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(), maxLines = 1)
    }
}

/** "Reset stats?": focus starts on Cancel, and B cancels too, as in the Theme Studio discard dialog. */
@Composable
private fun ResetReplayStatsDialog(onCancel: () -> Unit, onReset: () -> Unit) {
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val cancel = remember { FocusRequester() }
        LaunchedEffect(Unit) { runCatching { cancel.requestFocus() } }
        Column(
            Modifier.width(520.dp)
                // Opaque base under the look's card (which may be translucent glass), as in the update dialog.
                .clip(cardShape()).background(p.bg)
                .companionCard()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.dialog_replay_stats_reset_title), color = p.textPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            CardDesc(stringResource(R.string.dialog_replay_stats_reset_body))
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.focusRequester(cancel)) {
                    AccentButton(stringResource(R.string.dialog_replay_stats_reset_cancel), glyph = GamepadButton.B, onClick = onCancel)
                }
                Chip(stringResource(R.string.dialog_replay_stats_reset_confirm), onClick = onReset)
            }
        }
    }
}
