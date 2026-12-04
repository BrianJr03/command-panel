package jr.brian.commandpannel.ui.settings

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.ReplayFill
import jr.brian.commandpannel.privileged.ReplayFillStatus
import jr.brian.commandpannel.ui.theme.tccTextStyle
import kotlinx.coroutines.delay

/**
 * "12 of 90 s ready" (#153): how much of the window a save would hold right now, while the armed Replay Buffer is
 * still filling (right after it turns on, or after a setting change restarts it). Polls about once a second while on
 * screen; shows nothing when Replay Buffer is off or full. Not focusable.
 */
@Composable
internal fun ReplayFillLine(modifier: Modifier = Modifier) {
    var fill by remember { mutableStateOf<ReplayFill?>(ReplayFillStatus.current()) }
    LaunchedEffect(Unit) {
        while (true) {
            fill = ReplayFillStatus.current()
            delay(1_000)
        }
    }
    val now = fill ?: return
    if (now.isFull) return
    Text(
        stringResource(R.string.settings_replay_fill_ready, now.readySeconds, now.windowSeconds),
        color = p.textSecondary, fontSize = 12.sp, style = tccTextStyle(), modifier = modifier,
    )
}
