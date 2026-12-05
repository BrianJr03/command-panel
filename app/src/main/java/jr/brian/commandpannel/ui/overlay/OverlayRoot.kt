package jr.brian.commandpannel.ui.overlay

import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalContext
import jr.brian.commandpannel.BuildConfig
import jr.brian.commandpannel.R
import androidx.compose.ui.res.stringResource
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.Alignment
import jr.brian.commandpannel.overlay.LocalOverlayPanelSettled
import jr.brian.commandpannel.overlay.LocalOverlayWindowBlur
import jr.brian.commandpannel.system.AppDock
import jr.brian.commandpannel.system.BackgroundImageTile
import jr.brian.commandpannel.system.NavBarPosition
import jr.brian.commandpannel.system.PanelBackground
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.specForLook
import jr.brian.commandpannel.ui.theme.tccLookColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import jr.brian.commandpannel.system.OverlayCardId
import jr.brian.commandpannel.system.UserFontStore
import jr.brian.commandpannel.ui.theme.toSpec
import jr.brian.commandpannel.ui.components.GradientBackgroundLayer
import jr.brian.commandpannel.ui.components.LookBackgroundImageLayer
import jr.brian.commandpannel.ui.components.tccLookBackdrop
import jr.brian.commandpannel.ui.components.tccLookScanlines
import androidx.compose.ui.graphics.graphicsLayer
import jr.brian.commandpannel.ui.overlay.arrange.ArrangeToolbar
import jr.brian.commandpannel.ui.overlay.arrange.ArrangeableCard
import jr.brian.commandpannel.ui.overlay.arrange.arrangeContentArea
import jr.brian.commandpannel.ui.overlay.arrange.longPressToArrange
import jr.brian.commandpannel.ui.overlay.arrange.rememberArrangeController
import jr.brian.commandpannel.ui.theme.LocalTccColors
import jr.brian.commandpannel.ui.theme.resolveLookPalette
import jr.brian.commandpannel.ui.theme.TccTheme

/**
 * Root of the bottom-screen overlay. Picks the palette from `tcc_theme_mode` (1 = follow system night, 3 = light,
 * else pure black), then stacks the status bar, the active tab, and the nav bar over the theme background.
 * [showStatusBar] false leaves out the clock / network / battery row (look previews in the companion).
 */
@Composable
fun OverlayRoot(
    state: OverlayUiState = OverlayUiState(),
    actions: OverlayActions = OverlayActions.None,
    showStatusBar: Boolean = true,
) {
    val nightActive = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    // When the LED→accent sync is on, the Thor's ambient-LED color becomes the overlay accent, even over a look's own.
    val colors = resolveLookPalette(state.themeMode, nightActive, state.accentOverride, state.customLook?.colors)
    val context = LocalContext.current
    val lookSpec = remember(state.look, state.customLook) {
        state.customLook?.toSpec(UserFontStore.resolver(context)) ?: specForLook(state.look)
    }
    TccTheme(colors) {
      CompositionLocalProvider(
          LocalTccLookSpec provides lookSpec,
      ) {
        val spec = LocalTccLookSpec.current
        val lookColors = tccLookColors()
        // Aurora Blur asks the overlay window to blur what's behind it; previews have no window and stay opaque.
        val windowBlur = LocalOverlayWindowBlur.current
        val blurRadius = spec.traits.blurRadiusDp.takeIf { spec.traits.blurBehind }
        LaunchedEffect(windowBlur, blurRadius) { windowBlur?.request(blurRadius) }
        val arrange = rememberArrangeController(state.layout) { actions.setOverlayLayout(it) }
        // Open on the last-used tab and persist changes, so a reopen lands where the user left off. Keyed on navTab so a
        // caller that picks the tab (Theme Studio's preview) switches it.
        var tab by remember(state.navTab) { mutableStateOf(state.navTab) }
        var dialog by remember { mutableStateOf(OverlayDialogKind.NONE) }
        var showBottomTip by remember { mutableStateOf(false) }
        // The dummy bool: onboarding shows the Launch button (and points at it) even before an app is chosen.
        val onboarding = state.onboardingStep != null

        // The body pages sideways (#97, #116): System Shade | main | ClusterTune, each side page only while it's on. With
        // both off, the panel is as before. Every lookup goes by page (PanelPageModel), never by a fixed index.
        val panelWindow = windowBlur != null
        val ctPagerOn = ClusterTunePageModel.pagerOn(state.clusterTuneSwipe, state.clusterTuneInUse, onboarding, panelWindow)
        val shadeOn = PanelPageModel.shadeOn(state.systemShade, onboarding, panelWindow)
        val pages = remember(shadeOn, ctPagerOn) { PanelPageModel.pages(shadeOn, ctPagerOn) }
        val pagerOn = PanelPageModel.pagerOn(pages)
        val pagesNow by rememberUpdatedState(pages)
        // Each show builds a new panel: it opens on the page the user left it on, or ClusterTune when "Open ClusterTune
        // screen" asked just now.
        val openRequested = remember {
            panelWindow && ClusterTunePageModel.requestFresh(
                ClusterTunePanelRequest.requestedAt.value, SystemClock.elapsedRealtime(),
            )
        }
        val initialPage = remember {
            PanelPageModel.initialPage(pages, openRequested, if (panelWindow) PanelPages.body else PanelPage.MAIN)
        }
        val pagerState = rememberPagerState(initialPage = initialPage) { pages.size }
        // The page showing, by page: a side page turning on or off moves the indexes, not the user.
        var bodyPage by remember { mutableStateOf(PanelPageModel.pageAt(pages, initialPage)) }
        LaunchedEffect(pagerState.settledPage) {
            bodyPage = PanelPageModel.pageAt(pagesNow, pagerState.settledPage)
        }
        // A side page turning on keeps the user where they are; turning off the one showing (or onboarding starting)
        // drops back to main, so turning it on again starts there.
        LaunchedEffect(pages) {
            val target = PanelPageModel.keep(pages, bodyPage)
            val index = PanelPageModel.indexOf(pages, target)
            if (pagerState.currentPage != index) pagerState.requestScrollToPage(index)
            bodyPage = target
        }
        LaunchedEffect(bodyPage) {
            if (panelWindow) PanelPages.body = bodyPage
            if (BuildConfig.DEBUG && panelWindow) Log.d(OverlayDebug.TAG, "panel page ${bodyPage.name}")
        }
        // A request took the pager to this page ("Open ClusterTune screen"), so settling there isn't the user's swipe
        // (#114). Cleared once the pager is back on main.
        var requestedPage by remember { mutableStateOf(if (openRequested) PanelPage.CLUSTERTUNE else null) }
        // The ClusterTune page on its own, with a Back chip (the open-screen button while the pager is off).
        var ctStandalone by remember {
            mutableStateOf(
                openRequested &&
                    ClusterTunePageModel.openTarget(ctPagerOn, state.clusterTuneInUse) == ClusterTunePageModel.OpenTarget.STANDALONE,
            )
        }
        // The ClusterTune card's lock (#107): not saved, and locked again whenever the page is left (another page settled,
        // or the stand-alone page opened or closed), so it's locked every time the page opens.
        var ctLocked by remember { mutableStateOf(true) }
        LaunchedEffect(bodyPage) { if (bodyPage != PanelPage.CLUSTERTUNE) ctLocked = true }
        LaunchedEffect(ctStandalone) { ctLocked = true }
        val uiScope = rememberCoroutineScope()
        if (panelWindow) {
            val pagerOnNow by rememberUpdatedState(ctPagerOn)
            val inUseNow by rememberUpdatedState(state.clusterTuneInUse)
            val settled by rememberUpdatedState(LocalOverlayPanelSettled.current?.value == true)
            LaunchedEffect(Unit) {
                ClusterTunePanelRequest.requestedAt.collect { at ->
                    if (at == null) return@collect
                    ClusterTunePanelRequest.requestedAt.value = null
                    if (!ClusterTunePageModel.requestFresh(at, SystemClock.elapsedRealtime())) return@collect
                    when (ClusterTunePageModel.openTarget(pagerOnNow, inUseNow)) {
                        ClusterTunePageModel.OpenTarget.PAGER_PAGE -> {
                            ctStandalone = false
                            val index = PanelPageModel.indexOf(pagesNow, PanelPage.CLUSTERTUNE)
                            if (index < 0) return@collect
                            requestedPage = PanelPage.CLUSTERTUNE
                            if (settled) pagerState.animateScrollToPage(index) else pagerState.scrollToPage(index)
                        }
                        ClusterTunePageModel.OpenTarget.STANDALONE -> ctStandalone = true
                        ClusterTunePageModel.OpenTarget.NONE -> Unit
                    }
                }
            }
        }
        // A nav tab also leaves a side page for the main one.
        val selectTab: (OverlayTab) -> Unit = {
            tab = it
            actions.setNavTab(it)
            ctStandalone = false
            val main = PanelPageModel.mainIndex(pages)
            if (pagerOn && pagerState.currentPage != main) uiScope.launch { pagerState.animateScrollToPage(main) }
        }
        val arrangeAllowed = PanelPageModel.arrangeAllowed(pages, pagerState.settledPage, ctStandalone)
        var launchBounds by remember { mutableStateOf<Rect?>(null) }

        // Modal tiles open a dialog; instant tiles run their action.
        val onTile: (String) -> Unit = { id ->
            val d = dialogForTile(id)
            if (d != null) dialog = d else actions.onTileClick(id)
        }
        // "Only top screen" shows the wake tip first unless suppressed.
        val onRequestMode: (Int) -> Unit = { mode ->
            if (mode == 1 && !state.suppressBottomTip) showBottomTip = true else actions.selectMode(mode)
        }

        val dockOn = AppDock.pagerOn(state.dockEnabled, state.dockApps.size, onboarding)
        // First-time swipe hints (#114): once the panel settles, an unseen pager peeks toward page 1 and back, one per
        // open, ClusterTune first. The animator scale is read once per open; with animations off there's no peek.
        val animationsOn = remember {
            PanelHints.animationsOn(
                Settings.Global.getFloat(
                    context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f,
                ),
            )
        }
        var peekedThisOpen by remember { mutableStateOf(false) }
        var onboardingThisOpen by remember { mutableStateOf(onboarding) }
        LaunchedEffect(onboarding) { if (onboarding) onboardingThisOpen = true }
        val hint = PanelHints.next(
            PanelHints.Conditions(
                panelWindow = panelWindow,
                settled = LocalOverlayPanelSettled.current?.value == true,
                animationsOn = animationsOn,
                onboarding = onboarding,
                onboardingThisOpen = onboardingThisOpen,
                arranging = arrange.isArranging,
                dialogOpen = dialog != OverlayDialogKind.NONE || showBottomTip,
                ctStandalone = ctStandalone,
                openRequested = openRequested,
                peekedThisOpen = peekedThisOpen,
                ctPagerOn = ctPagerOn,
                onMain = !pagerOn || PanelPageModel.pageAt(pages, pagerState.settledPage) == PanelPage.MAIN,
                ctSeen = state.ctSwipeHintSeen,
                dockOn = dockOn,
                dockSeen = state.dockSwipeHintSeen,
                shadeOn = PanelPage.SHADE in pages,
                shadeSeen = state.shadeSwipeHintSeen,
            ),
        )
        // Body hints peek toward their own page, left or right of main (#116); the dock's runs in the nav bar.
        LaunchedEffect(hint) {
            val peek = hint?.takeIf { it.page != null } ?: return@LaunchedEffect
            val toward = PanelPageModel.indexOf(pagesNow, peek.page!!)
            if (toward < 0) return@LaunchedEffect
            delay(PanelHints.START_DELAY_MS)
            pagerState.runHintPeek(peek, uiScope, toward = toward, home = PanelPageModel.mainIndex(pagesNow)) {
                peekedThisOpen = true
                actions.markPanelHintSeen(peek)
            }
        }
        LaunchedEffect(bodyPage) {
            for (h in PanelHints.Hint.entries) {
                if (PanelHints.swipeCounts(h, bodyPage, requestedPage)) actions.markPanelHintSeen(h)
            }
            if (bodyPage == PanelPage.MAIN) requestedPage = null
        }
        val navBar: @Composable () -> Unit = {
            ArrangeableCard(OverlayCardId.NAV_BAR, arrange, Modifier.fillMaxWidth().height(84.dp).padding(horizontal = 15.dp)) {
                NavBar(
                    activeTab = tab,
                    modifier = Modifier.fillMaxSize(),
                    quickLaunchLabel = state.quickLaunchLabel,
                    quickLaunchApp = state.quickLaunchApp,
                    forceLaunch = onboarding,
                    onLaunchPositioned = { launchBounds = it },
                    order = state.navOrder,
                    onMode = { selectTab(OverlayTab.MODE) },
                    onTask = { actions.openRecents() },
                    onLaunch = { if (!onboarding) actions.quickLaunch() },
                    onSettings = { selectTab(OverlayTab.SETTINGS) },
                    onApp = { actions.launchCompanion() },
                    plugins = if (onboarding) emptyList() else state.panelPlugins,
                    onPlugin = { actions.openPanelPlugin(it) },
                    // In Arrange mode the bar is dragged, never scrolled.
                    scrollEnabled = !arrange.isArranging,
                    // The app dock (#103): with it off (or no apps, or onboarding) the bar is the plain row. It follows
                    // the prefs live, so turning it off on the dock page drops back to the nav row.
                    dockApps = if (dockOn) state.dockApps else emptyList(),
                    onDockApp = { actions.launchDockApp(it) },
                    showLabels = !state.navHideLabels,
                    dockShowLabels = !state.dockHideLabels,
                    dockPeek = hint == PanelHints.Hint.DOCK,
                    onDockPeeked = {
                        peekedThisOpen = true
                        actions.markPanelHintSeen(PanelHints.Hint.DOCK)
                    },
                    onDockSwiped = { actions.markPanelHintSeen(PanelHints.Hint.DOCK) },
                )
            }
        }
        // Nav bar sits at the top or bottom per the user's arrangement (drag it in Arrange mode); default top.
        val navAtTop = state.layout.navBarPosition == NavBarPosition.TOP
        // The background (an image or, since #64, a gradient; one for every look) sits over the look's backdrop, which
        // stays as the backup: with the Background image tile off and under Aurora Blur the backdrop shows (and an
        // animation isn't decoded at all).
        val background = BackgroundImageTile.shown(
            state.background, on = state.backgroundImageOn, blurBehind = spec.traits.blurBehind,
        )
        val backdrop = Modifier.tccLookBackdrop(
            spec, LocalTccColors.current, lookColors, windowBlur = windowBlur?.active == true, scanlines = background == null,
        )
        Box(Modifier.fillMaxSize()) {
            if (background != null) {
                // Backdrop, background and panel each get a layer of their own; once the panel is shown, a GIF draws on
                // its own surface under the panel (#60). The scanlines stay over the panel's content.
                Box(Modifier.matchParentSize().graphicsLayer().then(backdrop))
                when (background) {
                    is PanelBackground.Image -> LookBackgroundImageLayer(
                        background.image, LocalTccColors.current.primaryBackground, Modifier.matchParentSize(),
                        animate = state.animatedBackgrounds,
                    )
                    // A moving gradient also draws on its own surface once the panel is shown (#66).
                    is PanelBackground.Gradient -> GradientBackgroundLayer(
                        background.spec, Modifier.matchParentSize(), animate = state.animatedBackgrounds,
                    )
                }
            }
            Column(
                modifier = Modifier.fillMaxSize()
                    .then(if (background != null) Modifier.graphicsLayer().tccLookScanlines(spec, LocalTccColors.current) else backdrop)
                    // Not on the ClusterTune page: there's nothing to arrange there, and a long press is a tap.
                    .then(if (arrangeAllowed) Modifier.longPressToArrange(arrange) else Modifier),
            ) {
                Spacer(Modifier.height(10.dp))
                // The header's media buttons step aside while the shade's media card has them (#123).
                val headerMediaHidden = PanelPageModel.headerMediaHidden(ctStandalone, pages, pagerState.currentPage, state.shade)
                LaunchedEffect(headerMediaHidden) {
                    if (BuildConfig.DEBUG && panelWindow) {
                        Log.d(OverlayDebug.TAG, "header media ${if (headerMediaHidden) "hidden" else "shown"}")
                    }
                }
                if (showStatusBar) {
                    StatusBar(
                        state, actions, pager = pagerState.takeIf { pagerOn && !ctStandalone },
                        hideMediaControls = headerMediaHidden,
                    )
                }
                // The nav bar slides away on the side pages to give them the room (#108, #116), toward its own edge.
                val navShown = !PanelPageModel.navHidden(ctStandalone, pages, pagerState.currentPage)
                LaunchedEffect(navShown) {
                    if (BuildConfig.DEBUG && panelWindow) Log.d(OverlayDebug.TAG, "panel nav ${if (navShown) "shown" else "hidden"}")
                }
                val navSlide: @Composable (Alignment.Vertical) -> Unit = { edge ->
                    AnimatedVisibility(
                        visible = navShown,
                        enter = expandVertically(expandFrom = edge) + fadeIn(),
                        exit = shrinkVertically(shrinkTowards = edge) + fadeOut(),
                        label = "navBarVisibility",
                    ) { navBar() }
                }
                if (navAtTop) { if (showStatusBar) Spacer(Modifier.height(8.dp)); navSlide(Alignment.Top) }
                val tabContent: @Composable (Modifier) -> Unit = { m ->
                    Column(
                        modifier = m.padding(horizontal = 15.dp, vertical = 5.dp).arrangeContentArea(arrange),
                    ) {
                        when (tab) {
                            OverlayTab.MODE -> ModeTab(state, actions, onRequestMode, arrange, Modifier.fillMaxSize())
                            OverlayTab.SETTINGS -> SettingsTab(state, actions, onTile, arrange, Modifier.fillMaxSize())
                        }
                    }
                }
                val clusterTunePage: @Composable (Modifier, (() -> Unit)?) -> Unit = { m, onBack ->
                    ClusterTunePage(
                        state.clusterTune, state.clusterTuneBusy, actions,
                        m.padding(horizontal = 15.dp, vertical = 5.dp), onBack = onBack,
                        keep = state.clusterTuneKeep, allowLower = state.clusterTuneAllowLower,
                        locked = ctLocked, onLockedChange = { ctLocked = it },
                    )
                }
                // The System Shade page (#116, #119), with the media card on top (#120).
                val shadePage: @Composable (Modifier) -> Unit = { m ->
                    SystemShadePage(
                        state.shade,
                        actions,
                        m.padding(horizontal = 15.dp, vertical = 5.dp),
                        media = { mm -> state.shade.media?.let { SystemShadeMediaCard(it, actions, mm) } },
                    )
                }
                when {
                    ctStandalone -> clusterTunePage(Modifier.fillMaxWidth().weight(1f)) { ctStandalone = false }
                    pagerOn -> HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        // The side pages exist only while they're on screen.
                        beyondViewportPageCount = 0,
                        // Keyed by page, so a side page turning on or off keeps the one showing.
                        key = { PanelPageModel.pageAt(pages, it) },
                        // Arrange mode drags cards; the pager stays put meanwhile. An unlocked ClusterTune card (#107)
                        // stops swipes too, so a slider drag can never turn the page. The nav bar is hidden there (#108),
                        // so the way out is to lock the card and swipe back.
                        userScrollEnabled = ClusterTuneLock.pagerSwipe(ctLocked, arrange.isArranging),
                        verticalAlignment = Alignment.Top,
                    ) { index ->
                        when (PanelPageModel.pageAt(pages, index)) {
                            PanelPage.SHADE -> shadePage(Modifier.fillMaxSize())
                            PanelPage.MAIN -> tabContent(Modifier.fillMaxSize())
                            PanelPage.CLUSTERTUNE -> clusterTunePage(Modifier.fillMaxSize(), null)
                        }
                    }
                    else -> tabContent(Modifier.fillMaxWidth().weight(1f))
                }
                if (!navAtTop) navSlide(Alignment.Bottom)
                Spacer(Modifier.height(12.dp))
            }
            if (arrange.isArranging) {
                Box(Modifier.fillMaxSize().padding(top = 44.dp), contentAlignment = Alignment.TopCenter) {
                    ArrangeToolbar(
                        hint = stringResource(R.string.arrange_hint),
                        tabLabels = listOf(stringResource(R.string.navigation_screen_control_text), stringResource(R.string.navigation_system_set_text)),
                        activeTab = if (tab == OverlayTab.MODE) 0 else 1,
                        onSelectTab = { selectTab(if (it == 0) OverlayTab.MODE else OverlayTab.SETTINGS) },
                        resetLabel = stringResource(R.string.arrange_reset),
                        isResetEnabled = !state.layout.isDefault,
                        onReset = { arrange.reset() },
                        doneLabel = stringResource(R.string.arrange_done),
                        onDone = { arrange.exit() },
                        modifier = Modifier.wrapContentHeight(),
                    )
                }
            }
            // Debug builds: scripts open a dialog in the real panel window only, not in look previews.
            if (windowBlur != null) DebugDialogRequests { dialog = it }
            OverlayDialogLayer(dialog, state, actions, onDismiss = { dialog = OverlayDialogKind.NONE })
            if (showBottomTip) {
                BottomTipDialog(
                    onConfirm = { dontShow ->
                        if (dontShow) actions.setSuppressBottomTip(true)
                        showBottomTip = false
                        actions.selectMode(1)
                    },
                    onDismiss = { showBottomTip = false },
                )
            }
            state.onboardingStep?.let { step ->
                OverlayOnboardingLayer(
                    step = step,
                    arrange = arrange,
                    layout = state.layout,
                    navAtTop = navAtTop,
                    launchBounds = launchBounds,
                    currentLook = state.look.takeIf { state.customLook == null },
                    onStep = actions::setOnboardingStep,
                    onLook = actions::setLook,
                    onNeedCompanion = actions::launchCompanion,
                    onEnd = actions::endOnboarding,
                )
            }
        }
      }
    }
}
