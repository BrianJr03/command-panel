package jr.brian.commandpannel.ui.overlay

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import kotlinx.coroutines.delay
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtKeepState
import jr.brian.commandpannel.ui.components.TccCard
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.pressScale
import jr.brian.commandpannel.ui.settings.ClusterTuneSourceState
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.ui.settings.clusterTuneStatusText
import jr.brian.commandpannel.ui.theme.LocalTccColors
import jr.brian.commandpannel.ui.theme.tccDisplayTextStyle
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * "Open ClusterTune screen" from the companion (#97): when it was asked for (`elapsedRealtime`), or null. The service
 * sets it before showing the panel; the panel window takes it ([ClusterTunePageModel.requestFresh]) and clears it.
 */
object ClusterTunePanelRequest {
    val requestedAt = MutableStateFlow<Long?>(null)
}

/** Where the page's locked controls report a tap (#112): [locked] while the card's lock is on. */
internal class CtLockHintSink(val locked: Boolean, val onTap: () -> Unit)

internal val LocalCtLockHint = compositionLocalOf<CtLockHintSink?> { null }

/**
 * A control turned off by the card's lock shows the lock's hint on a tap ([ClusterTuneLockHint]). It only watches: it
 * consumes nothing, so a swipe that starts on the control still turns the pager or scrolls the page.
 */
internal fun Modifier.lockHintTaps(controlActive: Boolean): Modifier = composed {
    val sink = LocalCtLockHint.current
    if (sink == null || !ClusterTuneLockHint.triggers(sink.locked, controlActive)) return@composed this
    val onTap by rememberUpdatedState(sink.onTap)
    pointerInput(Unit) {
        val slop = viewConfiguration.touchSlop
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var moved = 0f
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                    ?: return@awaitEachGesture
                moved = maxOf(moved, (change.position - down.position).getDistance())
                if (!change.pressed) {
                    if (ClusterTuneLockHint.isTap(moved, change.uptimeMillis - down.uptimeMillis, slop)) onTap()
                    return@awaitEachGesture
                }
            }
        }
    }
}

/**
 * The panel's ClusterTune page (#97): the live profile and who set it, a strip of profiles to apply, and Stock. Touch
 * only, like the rest of the panel (its window never takes focus). [onBack] adds a Back chip, for the page shown on its
 * own while "Swipe to ClusterTune" is off.
 */
@Composable
internal fun ClusterTunePage(
    ui: ClusterTuneUi,
    busy: Boolean,
    actions: OverlayActions,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    keep: CtKeepState = CtKeepState.Idle,
    allowLower: Boolean = false,
    /** The card's lock (#107), held by the panel (its pager only swipes while locked). Locked on every open. */
    locked: Boolean = false,
    onLockedChange: ((Boolean) -> Unit)? = null,
) {
    val colors = LocalTccColors.current
    val ready = ui.status == ClusterTuneStatus.Ready
    val controls = ClusterTuneLock.controls(locked, keep)
    // The lock's hint (#112): a tap on a locked control shows it in place of the title and pulses the padlock.
    var hintAt by remember { mutableStateOf<Long?>(null) }
    var pulse by remember { mutableIntStateOf(0) }
    LaunchedEffect(hintAt, locked) {
        val at = hintAt ?: return@LaunchedEffect
        if (locked) delay(ClusterTuneLockHint.remainingMs(at, SystemClock.uptimeMillis()))
        hintAt = null
    }
    val hintShown = ClusterTuneLockHint.visible(hintAt, SystemClock.uptimeMillis(), locked)
    val hintSink = remember(locked, onLockedChange != null) {
        CtLockHintSink(locked && onLockedChange != null) { hintAt = SystemClock.uptimeMillis(); pulse++ }
    }
    TccCard(modifier) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (hintShown) {
                    Text(
                        stringResource(R.string.overlay_clustertune_lock_hint),
                        // Primary, not accent: some looks' accents are too dark to read as text on the card.
                        color = colors.primary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).debugBounds("ct_lock_hint"),
                    )
                } else {
                    Text(
                        stringResource(R.string.overlay_clustertune_title),
                        color = colors.tertiary, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (onBack != null) PageChip(stringResource(R.string.overlay_clustertune_back), lit = false, onClick = onBack)
                if (ready && onLockedChange != null) {
                    if (onBack != null) Spacer(Modifier.width(10.dp))
                    LockButton(locked, pulse) { onLockedChange(!locked) }
                }
            }
            if (ready) {
                // Everything below the title scrolls (#98): with the nav bar at the bottom the page is shorter than its
                // content. Vertical drags only, so the outer pager still takes horizontal swipes and the sliders theirs.
                // `ct_page` logs the scroll area's bounds so scripts know where to swipe to bring a slider into view.
                // Pinned outside the scroll, so Keep is always in view (#98).
                ClusterTuneKeepBar(keep, actions)
                Column(
                    Modifier.weight(1f).fillMaxWidth()
                        // Scrolled content stays inside its area instead of drawing over the title.
                        .clipToBounds()
                        .verticalScroll(rememberScrollState())
                        .debugBounds("ct_page"),
                ) {
                    CompositionLocalProvider(LocalCtLockHint provides hintSink) {
                        ReadyContent(ui, busy, keep, allowLower, actions, controls)
                    }
                }
            } else {
                NotReadyContent(ui, actions)
            }
        }
    }
}

@Composable
private fun ColumnScope.ReadyContent(
    ui: ClusterTuneUi,
    busy: Boolean,
    keep: CtKeepState,
    allowLower: Boolean,
    actions: OverlayActions,
    controls: CtPageControls,
) {
    val colors = LocalTccColors.current
    val context = LocalContext.current
    val apps = ui.apps?.assignments
    val source = remember(ui.state?.effective, apps) {
        ClusterTunePageModel.sourceLine(ui.state?.effective) { pkg ->
            apps?.firstOrNull { it.packageName == pkg }?.label
                ?: runCatching {
                    val pm = context.packageManager
                    pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
                }.getOrNull()
        }
    }
    val name = ClusterTunePageModel.liveName(ui) ?: stringResource(R.string.tile_clustertune_custom)
    val sourceText = when (source) {
        is CtSourceLine.App -> stringResource(R.string.overlay_clustertune_source_app, source.app)
        CtSourceLine.Sleep -> stringResource(R.string.overlay_clustertune_source_sleep)
        is CtSourceLine.Combined -> source.app?.let { stringResource(R.string.overlay_clustertune_source_combined_app, it) }
            ?: stringResource(R.string.overlay_clustertune_source_combined)
        null -> null
    }
    Text(
        if (sourceText != null) stringResource(R.string.overlay_clustertune_header_source, name, sourceText) else name,
        color = colors.primary, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = tccDisplayTextStyle(),
        maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
    val autoLine = ClusterTunePageModel.autoTuneLine(ui.state?.autoTune)
    if (autoLine != null) {
        // ClusterTune doesn't signal Auto Tune's steps, so the page re-reads its state while Auto Tune runs.
        LaunchedEffect(Unit) {
            while (true) {
                delay(ClusterTunePageModel.AUTO_TUNE_POLL_MS)
                actions.pollClusterTuneState()
            }
        }
        val fps = when {
            autoLine.measured != null && autoLine.target != null ->
                stringResource(R.string.overlay_clustertune_autotune_measured_target, autoLine.measured, autoLine.target)
            autoLine.target != null -> stringResource(R.string.overlay_clustertune_autotune_target, autoLine.target)
            else -> stringResource(R.string.overlay_clustertune_autotune)
        }
        val status = when (autoLine.status) {
            CtAutoTuneStatus.WAITING -> stringResource(R.string.overlay_clustertune_autotune_waiting)
            CtAutoTuneStatus.OPTIMIZING -> stringResource(R.string.overlay_clustertune_autotune_optimizing)
            CtAutoTuneStatus.MONITORING -> stringResource(R.string.overlay_clustertune_autotune_monitoring)
            null -> null
        }
        Text(
            if (status != null) stringResource(R.string.overlay_clustertune_autotune_status, fps, status) else fps,
            color = colors.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.debugBounds("ct_autotune_line"),
        )
    }
    if (ClusterTunePageModel.detectionDown(ui)) {
        Text(
            stringResource(R.string.overlay_clustertune_detection_down),
            color = colors.secondary, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.debugBounds("ct_detection_down"),
        )
    }
    // Header, profiles and Stock sit together at the top; the space below is kept for the tuning sliders.
    Spacer(Modifier.height(14.dp))
    val strip = ClusterTunePageModel.stripProfiles(ui)
    if (strip.isEmpty()) {
        Text(stringResource(R.string.overlay_clustertune_no_profiles), color = colors.tertiary, fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
    } else {
        Text(stringResource(R.string.overlay_clustertune_profiles), color = colors.tertiary, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
    }
    // Wraps onto more lines instead of cutting a long name off; Stock comes last.
    val stockLive = ClusterTunePageModel.isLive(ui, Ct.PROFILE_STOCK)
    val stockLabel = ClusterTunePageModel.stockName(ui) ?: stringResource(R.string.overlay_clustertune_stock)
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        strip.forEach { profile ->
            val live = ClusterTunePageModel.isLive(ui, profile.id)
            PageChip(profile.name, lit = live, dimmed = busy && !live, enabled = controls.profiles) {
                if (ClusterTunePageModel.shouldApply(ui, profile.id, busy)) actions.applyClusterTuneProfile(profile.id)
            }
        }
        PageChip(stockLabel, lit = stockLive, dimmed = busy && !stockLive, enabled = controls.profiles) {
            if (ClusterTunePageModel.shouldApply(ui, Ct.PROFILE_STOCK, busy)) actions.applyClusterTuneProfile(Ct.PROFILE_STOCK)
        }
    }
    // The page's own limits (#98): sliders, Advanced, keep or revert, Apply.
    Spacer(Modifier.height(8.dp))
    ClusterTuneTuning(ui, busy, keep, allowLower, sourceText, actions, controls)
}

/**
 * The card's padlock (#107), top right: Lock while locked, LockOpen while unlocked, in the look's colors. Not in the
 * scroll, so scripts can always tap `ct_lock`.
 */
@Composable
private fun LockButton(locked: Boolean, pulse: Int, onToggle: () -> Unit) {
    val colors = LocalTccColors.current
    // Each new [pulse] (a tap on a locked control, #112) grows the padlock and settles it back, once.
    val motion = LocalTccLookSpec.current.traits.animate
    val scale = remember { Animatable(1f) }
    LaunchedEffect(pulse) {
        if (pulse == 0 || !motion) return@LaunchedEffect
        scale.animateTo(1.3f, tween(140))
        scale.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy))
    }
    Box(
        Modifier.debugBounds("ct_lock")
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value }
            .pressScale()
            .size(40.dp)
            .clip(CircleShape)
            .background(if (locked) colors.fifth else colors.accent)
            .noRippleClickable(onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (locked) Icons.Rounded.Lock else Icons.Rounded.LockOpen,
            contentDescription = stringResource(if (locked) R.string.overlay_clustertune_unlock else R.string.overlay_clustertune_lock),
            tint = if (locked) colors.primary else Color.White,
            modifier = Modifier.size(22.dp),
        )
    }
}

@Composable
private fun ColumnScope.NotReadyContent(ui: ClusterTuneUi, actions: OverlayActions) {
    val colors = LocalTccColors.current
    val status = ClusterTuneSourceState.from(ui).status
    Spacer(Modifier.weight(1f))
    Text(clusterTuneStatusText(status), color = colors.primary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    if (ClusterTunePageModel.showSetup(ui.status)) {
        // The companion's ClusterTune section has the way out of each state (#113): Get ClusterTune, allow access,
        // Reconnect. The panel window is touch only, so it points there.
        Text(
            stringResource(R.string.overlay_clustertune_setup_hint),
            color = colors.secondary, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PageChip(
                stringResource(R.string.overlay_clustertune_open_companion), lit = false,
                modifier = Modifier.debugBounds("ct_open_companion"),
            ) { actions.launchCompanion(SettingsCategory.CLUSTERTUNE.key) }
            PageChip(stringResource(R.string.settings_clustertune_retry), lit = false) { actions.refreshClusterTune() }
        }
    }
    Spacer(Modifier.weight(1f))
}

/** A pill-shaped button: accent fill while [lit] (the live profile), the tiles' flat fill otherwise. */
@Composable
internal fun PageChip(
    label: String,
    lit: Boolean,
    dimmed: Boolean = false,
    modifier: Modifier = Modifier,
    /**
     * False (the card is locked, #107): dimmed, and touches pass through to the page and pager. A tap shows the lock's
     * hint (#112).
     */
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val colors = LocalTccColors.current
    Box(
        modifier
            .lockHintTaps(enabled)
            .then(if (enabled) Modifier.pressScale() else Modifier)
            .alpha(if (dimmed || !enabled) 0.5f else 1f)
            .clip(RoundedCornerShape(50))
            .background(if (lit) colors.accent else colors.fifth)
            .then(if (enabled) Modifier.noRippleClickable(onClick = onClick) else Modifier)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (lit) Color.White else colors.primary,
            fontSize = 15.sp, fontWeight = if (lit) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
        )
    }
}

/** The panel's page dots, just right of the clock (#97): one per page, the current one in the accent. */
@Composable
internal fun PanelPageDots(count: Int, current: Int, modifier: Modifier = Modifier) {
    val colors = LocalTccColors.current
    val description = stringResource(R.string.overlay_page_dots, current + 1, count)
    Row(
        modifier.semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            Box(
                Modifier.size(7.dp)
                    .clip(CircleShape)
                    .background(if (i == current) colors.accent else colors.secondary),
            )
        }
    }
}
