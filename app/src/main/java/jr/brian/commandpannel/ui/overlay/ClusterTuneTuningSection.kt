package jr.brian.commandpannel.ui.overlay

import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.ui.draw.rotate
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.SideEffect
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.pressScale
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneFloor
import jr.brian.commandpannel.system.ClusterTuneGuard
import jr.brian.commandpannel.system.ClusterTuneKeep
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.system.CtDevice
import jr.brian.commandpannel.system.CtKeepState
import jr.brian.commandpannel.ui.overlay.ClusterTuneTuningModel as M
import jr.brian.commandpannel.ui.theme.LocalTccColors
import kotlinx.coroutines.delay

/**
 * The ClusterTune page's limits (#98), below the profiles: a max slider per CPU cluster and the GPU, Advanced (min,
 * governors, "Allow lower limits"), the keep-or-revert banner, the stability warning, and Apply / Reset. Nothing goes
 * to ClusterTune until Apply. Touch only, like the rest of the panel.
 */
@Composable
internal fun ColumnScope.ClusterTuneTuning(
    ui: ClusterTuneUi,
    busy: Boolean,
    keep: CtKeepState,
    allowLower: Boolean,
    sourceText: String?,
    actions: OverlayActions,
    /** What takes touches (#107): everything but the keep bar is off while the card is locked. */
    controls: CtPageControls = CtPageControls.ALL,
) {
    val colors = LocalTccColors.current
    val device = ui.device
    if (device == null || (device.cpu.isEmpty() && device.gpu == null)) {
        Text(stringResource(R.string.overlay_clustertune_loading_limits), color = colors.tertiary, fontSize = 12.sp)
        return
    }
    val saved = remember(ui.tuning, device) { M.draftOf(ui.tuning, device) }
    var stored by remember { mutableStateOf<CtDraftState?>(null) }
    var lastKeep by remember { mutableStateOf(keep) }
    // Follows each newly read saved tuning, and goes back to the saved values when a countdown or revert ends. The
    // result is stored after every composition: deriving it from an old stored draft would bring an applied draft
    // back once a revert returns the saved tuning to what it was before.
    val rebased = stored?.let { M.rebase(it, saved) } ?: CtDraftState(saved, saved)
    val ds = if (lastKeep != keep) M.afterKeepChange(rebased, lastKeep, keep) else rebased
    SideEffect {
        stored = ds
        lastKeep = keep
    }
    fun update(next: CtDraftState) { stored = next }

    var advanced by remember { mutableStateOf(false) }
    var confirmAutoTune by remember { mutableStateOf(false) }
    val writing = busy || keep is CtKeepState.Applying || keep is CtKeepState.Reverting

    Column(
        // Part of the page's own vertical scroll (ClusterTunePage), so no weight or scroll of its own here.
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        Text(stringResource(R.string.overlay_clustertune_limits), color = colors.tertiary, fontSize = 12.sp)
        if (M.liveOverridden(ui) && sourceText != null) {
            Text(
                stringResource(R.string.overlay_clustertune_live_note, sourceText),
                color = colors.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        device.cpu.forEach { p ->
            val c = ds.draft.cpu.firstOrNull { it.id == p.id } ?: return@forEach
            val savedMax = ds.saved.cpu.firstOrNull { it.id == p.id }?.maxKhz
            MaxSlider(
                title = stringResource(R.string.overlay_clustertune_cpu, M.coresLabel(p)),
                steps = p.maxKhzSteps, stock = p.stockMaxKhz, value = c.maxKhz, savedValue = savedMax,
                live = M.liveCpuMax(ui, p.id).takeIf { M.liveOverridden(ui) },
                allowLower = allowLower, gpu = false, debugName = "ct_cpu${p.id}_max", enabled = controls.sliders,
            ) { update(M.setCpuMax(ds, p, it)) }
        }
        device.gpu?.let { g ->
            val draftGpu = ds.draft.gpu ?: return@let
            MaxSlider(
                title = stringResource(R.string.overlay_clustertune_gpu),
                steps = g.maxHzSteps, stock = g.stockMaxHz, value = draftGpu.maxHz, savedValue = ds.saved.gpu?.maxHz,
                live = M.liveGpuMax(ui).takeIf { M.liveOverridden(ui) },
                allowLower = allowLower, gpu = true, debugName = "ct_gpu_max", enabled = controls.sliders,
            ) { update(M.setGpuMax(ds, device, it)) }
        }

        Spacer(Modifier.height(4.dp))
        AdvancedHeader(open = advanced, enabled = controls.advanced) { advanced = !advanced }
        if (advanced) Advanced(ds, device, allowLower, actions, controls.advanced, ::update)
    }

    // At the end of the scrolling content: the warning, then Apply and Reset.
    Text(
        stringResource(R.string.overlay_clustertune_warning),
        color = colors.tertiary, fontSize = 11.sp, lineHeight = 14.sp, modifier = Modifier.padding(top = 6.dp),
    )
    Spacer(Modifier.height(6.dp))
    val json = M.applyJson(ds)
    if (confirmAutoTune && json != null) {
        Text(stringResource(R.string.overlay_clustertune_autotune_confirm), color = colors.primary, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PageChip(
                stringResource(R.string.overlay_clustertune_apply), lit = true,
                modifier = Modifier.debugBounds("ct_autotune_apply"), enabled = controls.applyReset,
            ) {
                confirmAutoTune = false
                if (!writing) { actions.applyClusterTuneTuning(json); update(M.submitted(ds)) }
            }
            PageChip(stringResource(R.string.overlay_clustertune_cancel), lit = false, enabled = controls.applyReset) {
                confirmAutoTune = false
            }
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val canApply = json != null && !writing
            PageChip(
                stringResource(R.string.overlay_clustertune_apply), lit = canApply, dimmed = !canApply,
                modifier = Modifier.debugBounds("ct_apply"), enabled = controls.applyReset,
            ) {
                if (json == null || writing) return@PageChip
                if (ClusterTuneGuard.needsAutoTuneConfirm(ui.state)) confirmAutoTune = true
                else { actions.applyClusterTuneTuning(json); update(M.submitted(ds)) }
            }
            PageChip(
                stringResource(R.string.overlay_clustertune_reset), lit = false, dimmed = !M.isDirty(ds),
                modifier = Modifier.debugBounds("ct_reset"), enabled = controls.applyReset,
            ) { update(M.reset(ds)) }
            // Changes no limit, so it works while the page is locked too.
            PageChip(
                stringResource(R.string.overlay_clustertune_open), lit = false,
                modifier = Modifier.debugBounds("ct_open_app"),
            ) { actions.openClusterTune() }
            if (keep is CtKeepState.Applying) {
                Text(stringResource(R.string.overlay_clustertune_applying), color = colors.secondary, fontSize = 12.sp)
            }
        }
    }
}

/** Whether the page's pinned guard bar ([ClusterTuneKeepBar]) shows for [keep]. */
internal fun keepBarShown(keep: CtKeepState): Boolean =
    keep is CtKeepState.Counting || keep is CtKeepState.Reverting || keep is CtKeepState.RetryWait || keep == CtKeepState.Stuck

/**
 * The keep-or-revert bar, pinned under the page title outside the scroll (#98) so it's always in view: "Keep these
 * limits?" with the seconds left, Keep and Revert; a line while the old limits go back; or "Limits weren't restored"
 * with Retry. A fixed height, so nothing below jumps while its text changes. Empty while the guard is idle.
 */
@Composable
internal fun ClusterTuneKeepBar(keep: CtKeepState, actions: OverlayActions) {
    if (!keepBarShown(keep)) return
    val colors = LocalTccColors.current
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).requiredHeight(52.dp).clip(RoundedCornerShape(14.dp))
            .background(colors.accent).padding(horizontal = 12.dp).debugBounds("ct_keep_bar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when (keep) {
            is CtKeepState.Counting -> {
                var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
                LaunchedEffect(keep.deadlineMs) {
                    while (true) {
                        now = SystemClock.elapsedRealtime()
                        if (now >= keep.deadlineMs) break
                        delay(250)
                    }
                }
                Column(Modifier.weight(1f)) {
                    BarText(stringResource(R.string.overlay_clustertune_keep_title), bold = true)
                    BarText(stringResource(R.string.overlay_clustertune_keep_countdown, ClusterTuneKeep.secondsLeft(keep.deadlineMs, now)))
                }
                BarButton(stringResource(R.string.overlay_clustertune_keep), filled = true, debugName = "ct_keep") {
                    actions.keepClusterTuneLimits()
                }
                BarButton(stringResource(R.string.overlay_clustertune_revert_now), filled = false, debugName = "ct_revert") {
                    actions.revertClusterTuneLimits()
                }
            }
            // A revert that needs the user: says so here for as long as it lasts, instead of a toast on every show.
            CtKeepState.Stuck -> {
                Box(Modifier.weight(1f)) { BarText(stringResource(R.string.overlay_clustertune_revert_stuck), bold = true) }
                BarButton(stringResource(R.string.overlay_clustertune_retry), filled = true, debugName = "ct_revert_retry") {
                    actions.retryClusterTuneRevert()
                }
            }
            else -> Box(Modifier.weight(1f)) { BarText(stringResource(R.string.overlay_clustertune_reverting)) }
        }
    }
}

@Composable
private fun BarText(text: String, bold: Boolean = false) {
    Text(
        text, color = Color.White, fontSize = if (bold) 14.sp else 12.sp,
        fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** A button on the accent bar: white fill with accent text, or a white outline. */
@Composable
private fun BarButton(label: String, filled: Boolean, debugName: String, onClick: () -> Unit) {
    val colors = LocalTccColors.current
    Box(
        Modifier.debugBounds(debugName)
            .pressScale()
            .clip(RoundedCornerShape(50))
            .then(if (filled) Modifier.background(Color.White) else Modifier.border(1.5.dp, Color.White, RoundedCornerShape(50)))
            .noRippleClickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (filled) colors.accent else Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * The Advanced accordion's header (#106): the title and a chevron that turns while open, like the companion's
 * Performance row. Closed every time the page opens (its state is a plain `remember`).
 */
@Composable
private fun AdvancedHeader(open: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val colors = LocalTccColors.current
    val motion = LocalTccLookSpec.current.traits.animate
    val turn by animateFloatAsState(if (open) 180f else 0f, label = "ctAdvancedChevron")
    Row(
        Modifier.fillMaxWidth().debugBounds("ct_advanced")
            .lockHintTaps(enabled)
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(12.dp))
            .then(if (enabled) Modifier.noRippleClickable(onClick = onToggle) else Modifier)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.overlay_clustertune_advanced),
            color = colors.primary, fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
        )
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = stringResource(
                if (open) R.string.overlay_clustertune_advanced_hide else R.string.overlay_clustertune_advanced_show,
            ),
            tint = colors.secondary,
            modifier = Modifier.size(24.dp).rotate(if (motion) turn else if (open) 180f else 0f),
        )
    }
}

/** Min sliders and governors per cluster, the GPU governor, and "Allow lower limits". */
@Composable
private fun Advanced(
    ds: CtDraftState,
    device: CtDevice,
    allowLower: Boolean,
    actions: OverlayActions,
    enabled: Boolean,
    update: (CtDraftState) -> Unit,
) {
    val colors = LocalTccColors.current
    Spacer(Modifier.height(8.dp))
    device.cpu.forEach { p ->
        val c = ds.draft.cpu.firstOrNull { it.id == p.id } ?: return@forEach
        Text(stringResource(R.string.overlay_clustertune_cpu, M.coresLabel(p)), color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        MinSlider(p, c.minKhz, c.maxKhz, enabled) { update(M.setCpuMin(ds, p, it)) }
        if (p.governors.isNotEmpty()) {
            // powersave and userspace get around the max floor, so they need "Allow lower limits" (unless already saved).
            val savedGov = ds.saved.cpu.firstOrNull { it.id == p.id }?.governor
            val choices = ClusterTuneGuard.governorChoices(p.governors, allowLower, savedGov)
            GovernorPicker(choices, c.governor, "ct_cpu${p.id}_gov", enabled) { update(M.setCpuGovernor(ds, p.id, it)) }
        }
        Spacer(Modifier.height(8.dp))
    }
    val gpu = device.gpu
    val draftGpu = ds.draft.gpu
    if (gpu != null && draftGpu != null && gpu.governors.isNotEmpty()) {
        Text(stringResource(R.string.overlay_clustertune_gpu), color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        val choices = ClusterTuneGuard.governorChoices(gpu.governors, allowLower, ds.saved.gpu?.governor)
        GovernorPicker(choices, draftGpu.governor, "ct_gpu_gov", enabled) { update(M.setGpuGovernor(ds, it)) }
        Spacer(Modifier.height(8.dp))
    }
    PageChip(
        stringResource(R.string.overlay_clustertune_allow_lower), lit = allowLower,
        modifier = Modifier.debugBounds("ct_allow_lower"), enabled = enabled,
    ) {
        val next = !allowLower
        // Turning it off pulls any max the user lowered under the floor back up to it.
        if (!next) update(M.enforceFloor(ds, device, lifted = false))
        actions.setClusterTuneAllowLower(next)
    }
    Text(
        stringResource(R.string.overlay_clustertune_allow_lower_desc),
        color = colors.tertiary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
    )
}

/** A max slider: detents on [allowed][ClusterTuneFloor.allowedSteps] steps only, the value, and a stock marker. */
@Composable
private fun MaxSlider(
    title: String,
    steps: List<Long>,
    stock: Long?,
    value: Long?,
    savedValue: Long?,
    live: Long?,
    allowLower: Boolean,
    gpu: Boolean,
    debugName: String,
    enabled: Boolean,
    onPick: (Long) -> Unit,
) {
    val colors = LocalTccColors.current
    val allowed = remember(steps, stock, allowLower, savedValue) { ClusterTuneFloor.allowedSteps(steps, stock, allowLower, savedValue) }
    if (allowed.isEmpty()) return
    val shown = M.shownMax(value, stock, steps) ?: return
    Column(Modifier.fillMaxWidth().alpha(if (enabled) 1f else 0.5f)) {
    val index = M.nearestIndex(shown, allowed)
    val unit = stringResource(if (gpu) R.string.unit_mhz else R.string.unit_ghz)
    fun fmt(v: Long) = if (gpu) M.mhz(v) else M.ghz(v)
    val valueText = if (value == null) stringResource(R.string.overlay_clustertune_value_stock, fmt(shown), unit)
    else stringResource(R.string.overlay_clustertune_value, fmt(shown), unit)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (live != null && live != shown) {
            Text(
                stringResource(R.string.overlay_clustertune_live, fmt(live), unit),
                color = colors.secondary, fontSize = 12.sp, modifier = Modifier.padding(end = 10.dp),
            )
        }
        Text(valueText, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    val stockIndex = stock?.let { allowed.indexOf(it) }?.takeIf { it >= 0 }
    StepSlider(allowed.size, index, stockIndex, debugName, enabled) { i -> onPick(allowed[i]) }
    if (stock != null) {
        Text(
            stringResource(R.string.overlay_clustertune_stock_marker, fmt(stock), unit),
            color = colors.tertiary, fontSize = 11.sp,
        )
    }
    Spacer(Modifier.height(6.dp))
    }
}

/** A min slider: Stock, then each min step up to the cluster's max. */
@Composable
private fun MinSlider(policy: CtCpuPolicy, min: Long?, max: Long?, enabled: Boolean, onPick: (Long?) -> Unit) {
    val colors = LocalTccColors.current
    val stops = remember(policy, max) { M.minStops(policy, max) }
    val index = if (min == null) 0 else stops.indexOf(min).takeIf { it >= 0 }
        ?: (M.nearestIndex(min, stops.drop(1).filterNotNull()) + 1)
    val unit = stringResource(R.string.unit_ghz)
    val valueText = when {
        min != null -> stringResource(R.string.overlay_clustertune_value, M.ghz(min), unit)
        policy.stockMinKhz != null -> stringResource(R.string.overlay_clustertune_value_stock, M.ghz(policy.stockMinKhz), unit)
        else -> stringResource(R.string.overlay_clustertune_stock)
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.overlay_clustertune_min), color = colors.secondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
        Text(valueText, color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
    StepSlider(stops.size, index, stockIndex = 0, debugName = "ct_cpu${policy.id}_min", enabled = enabled) { i -> onPick(stops[i]) }
    if (ClusterTuneGuard.highMin(min, M.shownMax(max, policy.stockMaxKhz, policy.maxKhzSteps))) {
        Text(
            stringResource(R.string.overlay_clustertune_high_min),
            color = colors.secondary, fontSize = 11.sp, modifier = Modifier.debugBounds("ct_cpu${policy.id}_high_min"),
        )
    }
}

/** "Default" plus the governors ClusterTune offers for this cluster; the draft's is lit. */
@Composable
private fun GovernorPicker(governors: List<String>, selected: String?, debugName: String, enabled: Boolean, onPick: (String?) -> Unit) {
    val colors = LocalTccColors.current
    Text(stringResource(R.string.overlay_clustertune_governor), color = colors.secondary, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
    FlowRow(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).debugBounds(debugName),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PageChip(stringResource(R.string.overlay_clustertune_governor_default), lit = selected == null, enabled = enabled) { onPick(null) }
        governors.forEach { g -> PageChip(g, lit = selected == g, enabled = enabled) { onPick(g) } }
    }
}

/**
 * A slider with [count] evenly spaced detents (the steps aren't evenly spaced in frequency, so position goes by step,
 * which keeps every step reachable). A tick marks [stockIndex]. Horizontal drags only, so the page still scrolls.
 */
@Composable
private fun StepSlider(count: Int, index: Int, stockIndex: Int?, debugName: String, enabled: Boolean, onIndex: (Int) -> Unit) {
    val colors = LocalTccColors.current
    val currentIndex by rememberUpdatedState(index)
    val currentOnIndex by rememberUpdatedState(onIndex)
    val fraction = M.fractionOf(index, count)
    BoxWithConstraints(
        // requiredHeight: a slider never measures to 0, even if its parent runs out of room.
        // Disabled (the card is locked, #107): nothing that consumes a touch, so a sideways drag turns the pager
        // instead; a tap only shows the lock's hint (#112).
        Modifier.fillMaxWidth().requiredHeight(36.dp).debugBounds(debugName)
            .then(
                if (!enabled) Modifier.lockHintTaps(controlActive = false)
                else Modifier
                    .pointerInput(count) {
                        detectTapGestures { o ->
                            val i = M.indexAt(o.x / size.width, count)
                            if (i != currentIndex) currentOnIndex(i)
                        }
                    }
                    .pointerInput(count) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            val i = M.indexAt(change.position.x / size.width, count)
                            if (i != currentIndex) currentOnIndex(i)
                        }
                    },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        val thumb = 22.dp
        val track = maxWidth - thumb
        Box(
            Modifier.padding(horizontal = thumb / 2).fillMaxWidth().height(8.dp)
                .clip(RoundedCornerShape(50)).background(colors.fifth),
        )
        Box(
            Modifier.padding(start = thumb / 2).width(track * fraction).height(8.dp)
                .clip(RoundedCornerShape(50)).background(colors.accent),
        )
        if (stockIndex != null) {
            Box(
                Modifier.offset(x = thumb / 2 + track * M.fractionOf(stockIndex, count) - 1.dp)
                    .width(2.dp).fillMaxHeight(0.6f).background(colors.tertiary),
            )
        }
        Box(
            Modifier.offset(x = track * fraction).size(thumb).clip(CircleShape).background(colors.accent),
        )
    }
}

