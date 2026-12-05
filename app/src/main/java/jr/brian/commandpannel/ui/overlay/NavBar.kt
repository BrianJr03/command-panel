package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.R
import androidx.compose.ui.res.stringResource
import android.content.ComponentName
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import jr.brian.commandpannel.overlay.LocalOverlayPanelSettled
import jr.brian.commandpannel.system.AppDock
import jr.brian.commandpannel.system.DockApp
import jr.brian.commandpannel.system.NavBarButton
import jr.brian.commandpannel.ui.components.TccTileVariant
import jr.brian.commandpannel.ui.theme.LocalTccColors
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import androidx.compose.ui.draw.clip
import jr.brian.commandpannel.ui.components.TccCard
import jr.brian.commandpannel.ui.components.TccIconButton
import jr.brian.commandpannel.ui.components.TileIcon

/**
 * Stock bottom navigation bar: Mode, Task, Settings, plus the fork's Quick Launch and App buttons, drawn in the
 * user's [order] (companion Nav Bar section). Launch only shows once an app is chosen; with [quickLaunchApp] set it
 * shows that app's icon and name instead of the stock glyph and "Launch". (Stock's hidden "app manage" button is not
 * shown.) [forceLaunch] shows Launch with no app chosen (the first-run onboarding points at it), and
 * [onLaunchPositioned] reports where it is. Each installed Panel plugin ([plugins]) adds a button after the user's
 * order, shown only while one is installed; picking it calls [onPlugin] with the plugin's key.
 *
 * While the buttons fit they're spaced evenly, like stock. When they don't (several plugins, say) the row scrolls
 * sideways by touch instead of squeezing them, with [EDGE_PADDING] at both ends so the first and last aren't cut off.
 * [scrollEnabled] is off in Arrange mode, so dragging the bar always wins over scrolling it.
 *
 * With [dockApps] set (the app dock is on, #103) the bar pages sideways to them ([DockPager]); picking one calls
 * [onDockApp]. With none, the bar is the plain row.
 *
 * [showLabels] and [dockShowLabels] off draw icons only on the nav row and the dock (#108); the names stay as the
 * icons' accessibility labels.
 *
 * [dockPeek] peeks the dock once (#114, [PanelHints]) and calls [onDockPeeked] after; [onDockSwiped] runs whenever the
 * user settles the bar on the dock page.
 */
@Composable
fun NavBar(
    activeTab: OverlayTab,
    modifier: Modifier = Modifier,
    quickLaunchLabel: String? = null,
    quickLaunchApp: ComponentName? = null,
    forceLaunch: Boolean = false,
    onLaunchPositioned: (Rect) -> Unit = {},
    order: List<NavBarButton> = NavBarButton.entries,
    onMode: () -> Unit = {},
    onTask: () -> Unit = {},
    onLaunch: () -> Unit = {},
    onSettings: () -> Unit = {},
    onApp: () -> Unit = {},
    plugins: List<PanelPluginButton> = emptyList(),
    onPlugin: (key: String) -> Unit = {},
    scrollEnabled: Boolean = true,
    dockApps: List<DockApp> = emptyList(),
    onDockApp: (ComponentName) -> Unit = {},
    showLabels: Boolean = true,
    dockShowLabels: Boolean = true,
    dockPeek: Boolean = false,
    onDockPeeked: () -> Unit = {},
    onDockSwiped: () -> Unit = {},
) {
    val row: @Composable () -> Unit = {
        NavButtonsRow(
            activeTab, quickLaunchLabel, quickLaunchApp, forceLaunch, onLaunchPositioned, order,
            onMode, onTask, onLaunch, onSettings, onApp, plugins, onPlugin, scrollEnabled, showLabels,
        )
    }
    TccCard(modifier.debugBounds("nav_bar")) {
        // No dock apps (the dock is off, or onboarding): the plain row, exactly as before, with no pager or dots.
        if (dockApps.isEmpty()) row()
        else DockPager(dockApps, scrollEnabled, onDockApp, dockShowLabels, dockPeek, onDockPeeked, onDockSwiped, row)
    }
}

/**
 * The app dock (#103): page 0 is the nav row, page 1 the dock. The row's own overflow scroll runs first; once it hits
 * its edge, the rest of the drag (and the fling) goes to the pager through nested scrolling. Locked while
 * [scrollEnabled] is off (Arrange mode), which also brings it back to the nav row. Each panel show builds a new
 * panel, so it always opens on page 0, and turning the dock off drops the pager altogether.
 */
@Composable
private fun DockPager(
    apps: List<DockApp>,
    scrollEnabled: Boolean,
    onDockApp: (ComponentName) -> Unit,
    showLabels: Boolean,
    peek: Boolean,
    onPeeked: () -> Unit,
    onSwiped: () -> Unit,
    row: @Composable () -> Unit,
) {
    val colors = LocalTccColors.current
    // The real panel reopens on the page it was left on (buttons or dock); previews always show the buttons.
    val panelWindow = LocalOverlayPanelSettled.current != null
    val pagerState = rememberPagerState(initialPage = if (panelWindow && scrollEnabled) PanelPages.restore(PanelPages.nav, 2) else 0) { 2 }
    if (panelWindow) LaunchedEffect(pagerState.settledPage) { PanelPages.nav = pagerState.settledPage }
    LaunchedEffect(scrollEnabled) { if (!scrollEnabled && pagerState.currentPage != 0) pagerState.scrollToPage(0) }
    // The first-time swipe hint (#114): nothing else moves this pager to page 1, so settling there is the user's swipe.
    val peeked by rememberUpdatedState(onPeeked)
    val swiped by rememberUpdatedState(onSwiped)
    val peekScope = rememberCoroutineScope()
    LaunchedEffect(peek) {
        if (!peek) return@LaunchedEffect
        delay(PanelHints.START_DELAY_MS)
        pagerState.runHintPeek(PanelHints.Hint.DOCK, peekScope) { peeked() }
    }
    LaunchedEffect(pagerState.settledPage) {
        if (PanelHints.swipeCounts(pagerState.settledPage, viaRequest = false)) swiped()
    }
    Box(Modifier.fillMaxSize()) {
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize(),
            userScrollEnabled = scrollEnabled,
            verticalAlignment = Alignment.CenterVertically,
        ) { page ->
            if (page == 0) row() else DockRow(apps, onDockApp, showLabels, Modifier.debugBounds("dock_page"))
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            repeat(2) { i ->
                Box(
                    Modifier.padding(horizontal = 3.dp).size(5.dp).clip(CircleShape)
                        .background(if (i == pagerState.currentPage) colors.accent else colors.secondary)
                )
            }
        }
    }
}

/** A nav button's circle: larger when names are hidden, which still fits in the height a named button takes. */
private fun navCircle(showLabels: Boolean): Dp = if (showLabels) 44.dp else 52.dp

/** A dock app's circle: a step bigger than the nav buttons', since launcher art carries its own margin. */
private fun dockCircle(showLabels: Boolean): Dp = if (showLabels) 52.dp else 60.dp

/** The dock's apps, spaced like the nav buttons. A missing app shows the stock glyph and a "Not installed" label. */
@Composable
private fun DockRow(apps: List<DockApp>, onDockApp: (ComponentName) -> Unit, showLabels: Boolean, modifier: Modifier) {
    val nav = TccTileVariant.NAV_BAR
    val missing = stringResource(R.string.overlay_dock_missing)
    Row(
        modifier = modifier.fillMaxSize().padding(horizontal = EDGE_PADDING, vertical = 5.dp),
        horizontalArrangement = NavBarArrangement(minGap = MIN_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        apps.take(AppDock.MAX).forEachIndexed { index, app ->
            TccIconButton(
                icon = TileIcon.App(app.component), label = app.label ?: missing, circleSize = dockCircle(showLabels),
                contentDescription = stringResource(R.string.overlay_dock_open, app.label ?: missing),
                modifier = Modifier.debugBounds("dock_app_$index"),
                variant = nav, index = index, showLabel = showLabels, onClick = { onDockApp(app.component) },
            )
        }
    }
}

/** The nav buttons in a row that scrolls sideways when they don't fit (see [NavBar]). */
@Composable
private fun NavButtonsRow(
    activeTab: OverlayTab,
    quickLaunchLabel: String?,
    quickLaunchApp: ComponentName?,
    forceLaunch: Boolean,
    onLaunchPositioned: (Rect) -> Unit,
    order: List<NavBarButton>,
    onMode: () -> Unit,
    onTask: () -> Unit,
    onLaunch: () -> Unit,
    onSettings: () -> Unit,
    onApp: () -> Unit,
    plugins: List<PanelPluginButton>,
    onPlugin: (key: String) -> Unit,
    scrollEnabled: Boolean,
    showLabels: Boolean,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scroll = rememberScrollState()
        Row(
            // Padding after the scroll is content padding: it scrolls with the row and keeps the end buttons clear of
            // the card's edge at rest. The minimum width fills the bar, so buttons that fit spread out as before.
            modifier = Modifier.fillMaxHeight()
                .horizontalScroll(scroll, enabled = scrollEnabled)
                .padding(horizontal = EDGE_PADDING, vertical = 5.dp)
                .then(
                    if (constraints.hasBoundedWidth) Modifier.widthIn(min = (maxWidth - EDGE_PADDING * 2).coerceAtLeast(0.dp))
                    else Modifier
                ),
            horizontalArrangement = NavBarArrangement(minGap = MIN_GAP),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val nav = TccTileVariant.NAV_BAR
            val shown = order.filter { it != NavBarButton.LAUNCH || quickLaunchLabel != null || forceLaunch }
            val launchModifier = Modifier.onGloballyPositioned { onLaunchPositioned(it.boundsInRoot()) }
            shown.forEachIndexed { index, button ->
                when (button) {
                    NavBarButton.MODE -> TccIconButton(
                        "ic_screen_control", stringResource(R.string.navigation_screen_control_text), circleSize = navCircle(showLabels), active = activeTab == OverlayTab.MODE,
                        variant = nav, index = index, showLabel = showLabels, onClick = onMode,
                    )
                    NavBarButton.TASK -> TccIconButton("ic_task_manage", stringResource(R.string.navigation_task_manage_text), circleSize = navCircle(showLabels), variant = nav, index = index, showLabel = showLabels, onClick = onTask)
                    NavBarButton.LAUNCH -> if (quickLaunchApp != null) {
                        TccIconButton(
                            // Default inset, like the other buttons: the app icon gets the same box, so it matches their size
                            // and its label lines up with theirs.
                            icon = TileIcon.App(quickLaunchApp), label = quickLaunchLabel ?: stringResource(R.string.nav_launch), circleSize = navCircle(showLabels),
                            modifier = launchModifier, variant = nav, index = index, showLabel = showLabels, onClick = onLaunch,
                        )
                    } else {
                        TccIconButton("ic_app_manage", stringResource(R.string.nav_launch), circleSize = navCircle(showLabels), modifier = launchModifier, variant = nav, index = index, showLabel = showLabels, onClick = onLaunch)
                    }
                    NavBarButton.SETTINGS -> TccIconButton(
                        "ic_system_set", stringResource(R.string.navigation_system_set_text), circleSize = navCircle(showLabels), active = activeTab == OverlayTab.SETTINGS,
                        variant = nav, index = index, showLabel = showLabels, onClick = onSettings,
                    )
                    NavBarButton.APP -> TccIconButton(
                        icon = TileIcon.Vector(Icons.Filled.OpenInNew),
                        label = stringResource(R.string.nav_app), circleSize = navCircle(showLabels), variant = nav, index = index, showLabel = showLabels, onClick = onApp,
                    )
                }
            }
            plugins.forEachIndexed { i, plugin ->
                TccIconButton(
                    icon = TileIcon.Plugin(plugin.service), label = plugin.label, circleSize = navCircle(showLabels),
                    contentDescription = stringResource(R.string.nav_plugin_open, plugin.label),
                    variant = nav, index = shown.size + i, showLabel = showLabels, onClick = { onPlugin(plugin.key) },
                )
            }
        }
    }
}

/** Room at both ends of the nav bar's row (stock's side padding). */
private val EDGE_PADDING = 32.dp

/** The smallest gap between nav buttons before the row scrolls instead. */
private val MIN_GAP = 12.dp

/** A Panel plugin's nav bar button: its service, the tile label, and the key the session uses. */
data class PanelPluginButton(val service: ComponentName, val label: String) {
    val key: String get() = service.flattenToString()
}
