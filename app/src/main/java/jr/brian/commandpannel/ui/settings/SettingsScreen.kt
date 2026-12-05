package jr.brian.commandpannel.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.LifecycleResumeEffect
import jr.brian.commandpannel.CompanionPresence
import jr.brian.commandpannel.plugin.PluginNavPrefs
import jr.brian.commandpannel.privileged.ReplayBitratePreset
import jr.brian.commandpannel.privileged.ReplaySoundStatus
import jr.brian.commandpannel.privileged.ReplayTarget
import jr.brian.commandpannel.privileged.ScreenRecorderEngine
import jr.brian.commandpannel.replay.studio.AutoDeleteRules
import jr.brian.commandpannel.system.BackgroundImageRules
import jr.brian.commandpannel.system.GradientSpec
import jr.brian.commandpannel.system.NavBarButton
import jr.brian.commandpannel.system.QuickLaunchAfter
import jr.brian.commandpannel.system.QuickLaunchDisplay
import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.system.TileCategory
import jr.brian.commandpannel.system.update.SaveClipStatus
import jr.brian.commandpannel.ui.components.TccIconButton
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.tccCard
import jr.brian.commandpannel.ui.components.tccLookBackdrop
import jr.brian.commandpannel.ui.overlay.OnboardingCommand
import jr.brian.commandpannel.ui.overlay.OverlayOnboarding
import jr.brian.commandpannel.ui.overlay.OverlayOnboardingStep
import jr.brian.commandpannel.ui.theme.CustomLook
import jr.brian.commandpannel.ui.theme.LocalTccColors
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.lookLabel
import jr.brian.commandpannel.ui.theme.tccDisplayTextStyle
import jr.brian.commandpannel.ui.theme.tccLookColors
import jr.brian.commandpannel.ui.theme.tccTextStyle
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.ui.zIndex
import jr.brian.commandpannel.BuildConfig
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.components.painter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.ColorLens
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.MonitorHeart
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Science
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Icon
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlin.math.abs
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import jr.brian.commandpannel.ui.theme.LookRef
import jr.brian.commandpannel.ui.components.OnboardingBackHandler
import jr.brian.commandpannel.ui.components.onboardingControls
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Companion settings screen on the top display. A modern, fully gamepad-navigable two-pane console: an icon nav rail
 * on the left (D-pad up/down moves between sections and auto-switches them) and the selected category's cards on the
 * right (D-pad traverses the items, A activates). Focused items brighten and scale up. By default it uses its own
 * [CompanionPalette.Default] dark style; with "Companion follows overlay look" on, [CompanionTheme] swaps in the
 * overlay's look, theme mode and accent, and the cards / backdrop / type below route through the look renderers.
 */

private enum class NavItem(val category: SettingsCategory, val icon: ImageVector, @StringRes val subtitleRes: Int) {
    GENERAL(SettingsCategory.GENERAL, Icons.Rounded.Tune, R.string.settings_cat_general_desc),
    NAV_BAR(SettingsCategory.NAV_BAR, Icons.Rounded.WebAsset, R.string.settings_cat_nav_bar_desc),
    QUICK_TOGGLES(SettingsCategory.QUICK_TOGGLES, Icons.Rounded.ViewAgenda, R.string.settings_cat_quick_toggles_desc),
    APPEARANCE(SettingsCategory.APPEARANCE, Icons.Rounded.Palette, R.string.settings_cat_appearance_desc),
    THEMES(SettingsCategory.THEMES, Icons.Rounded.Brush, R.string.settings_cat_themes_desc),
    STUDIO(SettingsCategory.STUDIO, Icons.Rounded.AutoAwesome, R.string.settings_cat_studio_desc),
    REPLAY(SettingsCategory.REPLAY, Icons.Rounded.Videocam, R.string.settings_cat_replay_desc),
    KEYBOARD(SettingsCategory.KEYBOARD, Icons.Rounded.Keyboard, R.string.settings_cat_keyboard_desc),
    CLUSTERTUNE(SettingsCategory.CLUSTERTUNE, Icons.Rounded.Speed, R.string.settings_cat_clustertune_desc),
    SYSTEM_SHADE(SettingsCategory.SYSTEM_SHADE, Icons.Rounded.Notifications, R.string.settings_cat_system_shade_desc),
    DIAGNOSTICS(SettingsCategory.DIAGNOSTICS, Icons.Rounded.MonitorHeart, R.string.settings_cat_diagnostics_desc),
    EXPERIMENTAL(SettingsCategory.EXPERIMENTAL, Icons.Rounded.Science, R.string.settings_cat_experimental_desc),
}

private fun navItemOf(category: SettingsCategory): NavItem = NavItem.entries.first { it.category == category }

/** Each rail group's header icon. */
private val RailGroup.icon: ImageVector
    get() = when (this) {
        RailGroup.PANEL -> Icons.Rounded.Dashboard
        RailGroup.LOOK -> Icons.Rounded.ColorLens
        RailGroup.STUDIO_GROUP -> Icons.Rounded.Draw
        RailGroup.EXTRAS -> Icons.Rounded.Extension
        RailGroup.ADVANCED -> Icons.Rounded.Build
    }

@Composable
fun SettingsScreen(state: SettingsState, vm: SettingsViewModel) {
    val focusedBounds = remember { FocusedBounds() }
    CompanionTheme(state) {
        CompositionLocalProvider(LocalFocusedBounds provides focusedBounds) {
            CompanionNavHost(state, vm)
            // Update / What's New dialog, over whichever screen is showing.
            state.updateDialog?.let { UpdateDialog(it, vm) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SettingsContent(
    state: SettingsState,
    vm: SettingsViewModel,
    openStudio: (CustomLook) -> Unit,
    openThemes: (ThemeLibraryTab) -> Unit,
    openReplayStudio: () -> Unit,
    openGradients: () -> Unit,
    openGradientStudio: (GradientSpec) -> Unit,
) {
    // Saveable, so coming back from Theme Studio or the Themes library lands on the same section (and scroll).
    var nav by rememberSaveable { mutableStateOf(NavItem.GENERAL) }
    // A section asked for from outside (the panel's Keyboard tile opens Keyboard), taken once.
    val requestedSection by CompanionPresence.requestedSection.collectAsState()
    LaunchedEffect(requestedSection) {
        val item = requestedSection?.let { key -> NavItem.entries.firstOrNull { it.category.key == key } } ?: return@LaunchedEffect
        nav = item
        CompanionPresence.requestedSection.value = null
    }
    // Hoisted so the content pane can send D-pad Left back to the selected rail item.
    val railRequesters = remember { NavItem.entries.associateWith { FocusRequester() } }
    val headerRequesters = remember { RailGroup.entries.associateWith { FocusRequester() } }
    // Focuses the selected section on the rail, or its group's header while that group is collapsed.
    val expandedNow by rememberUpdatedState(state.railExpanded)
    val focusRail: () -> Unit = {
        val target = railFocusTarget(nav.category, expandedNow)
        runCatching {
            when (target) {
                is RailRow.Section -> railRequesters.getValue(navItemOf(target.category))
                is RailRow.Header -> headerRequesters.getValue(target.group)
            }.requestFocus()
        }
    }
    // Showing a section (picked on the rail, by the tour, or by the onboarding's theme step) opens its group, which
    // closes any other (#82); showing General, which sits outside every group, closes them all.
    LaunchedEffect(nav) {
        val group = RailGroup.of(nav.category)
        if (group != null) vm.setRailGroupExpanded(group, true) else vm.collapseRailGroups()
    }
    // Re-detect Better Dual Screen Assistant and the other build whenever the companion comes to the front (e.g. back
    // from BDSA's app).
    LifecycleResumeEffect(Unit) {
        vm.refreshBdsa()
        vm.refreshSaveClip()
        vm.refreshThorKbm()
        vm.refreshGradients()
        onPauseOrDispose { }
    }
    val scroll = rememberScrollState()
    val focusedBounds = LocalFocusedBounds.current
    // The section the pane was last reset for: returning to this screen keeps its scroll instead of jumping to the top.
    var scrolledFor by rememberSaveable { mutableStateOf<NavItem?>(null) }
    LaunchedEffect(nav) {
        if (scrolledFor == nav) return@LaunchedEffect
        scrolledFor = nav
        scroll.scrollTo(0)
        // A new section: the previously focused control is gone, so Right from the rail picks the nearest one.
        focusedBounds?.lastInPane = null
    }
    // Root bounds of the scrolling pane (not its content), for drag-to-reorder edge auto-scroll.
    val viewport = remember { mutableStateOf(Rect.Zero) }
    val backdrop = if (LocalCompanionThemed.current) {
        Modifier.tccLookBackdrop(LocalTccLookSpec.current, LocalTccColors.current, tccLookColors())
    } else {
        Modifier.background(p.bg)
    }
    // Back from the Themes library, focus goes back to the deck card that opened it.
    val deckFocus = remember { FocusRequester() }
    var returnToDeck by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!returnToDeck) return@LaunchedEffect
        returnToDeck = false
        // After the rail's own first-focus request.
        repeat(2) { withFrameNanos { } }
        runCatching { deckFocus.requestFocus() }
    }
    // Back from Replay Studio, focus goes back to the row that opened it.
    val replayStudioFocus = remember { FocusRequester() }
    var returnToReplayStudio by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!returnToReplayStudio) return@LaunchedEffect
        returnToReplayStudio = false
        repeat(2) { withFrameNanos { } }
        runCatching { replayStudioFocus.requestFocus() }
    }
    // Back from a studio opened in the Studio section, focus goes back to that card's Open button.
    val studioFocus = remember { List(STUDIO_CARDS) { FocusRequester() } }
    var returnToStudio by rememberSaveable { mutableStateOf(-1) }
    LaunchedEffect(Unit) {
        val card = returnToStudio.takeIf { it in studioFocus.indices } ?: return@LaunchedEffect
        returnToStudio = -1
        repeat(2) { withFrameNanos { } }
        runCatching { studioFocus[card].requestFocus() }
    }
    // Back from the gradient library, focus goes back to the card's Open button.
    val gradientsFocus = remember { FocusRequester() }
    var returnToGradients by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!returnToGradients) return@LaunchedEffect
        returnToGradients = false
        repeat(2) { withFrameNanos { } }
        runCatching { gradientsFocus.requestFocus() }
    }
    val tourTargets = remember { TourTargets() }
    val touring = state.tourStep != null
    // A link to a control in another section (Appearance's to Animated backgrounds, #61), and the spot it lights up.
    val jumpTargets = remember { JumpTargets() }
    var jump by remember { mutableStateOf<PaneJump?>(null) }
    var jumpSpotlight by remember { mutableStateOf<TourSpot?>(null) }
    JumpDriver(
        jump, tourTargets, jumpTargets, scroll, viewport,
        onSection = { cat -> nav = navItemOf(cat) },
        onSpotlight = { jumpSpotlight = it },
        onDone = { jump = null },
    )
    val tourSteps = tourStepsFor(state.tourWhatsNew)
    TourDriver(tourSteps, state.tourStep, tourTargets, scroll, viewport, onSection = { cat -> nav = NavItem.entries.first { it.category == cat } })
    // While the overlay onboarding's theme step runs, the Themes section follows each preset tapped on the bottom screen.
    val overlayStep by OverlayOnboarding.activeStep.collectAsState()
    val followingLook = overlayStep == OverlayOnboardingStep.THEME && !touring
    LookFollowDriver(
        followingLook, state.overlayLookRef, tourTargets, scroll, viewport,
        onThemes = { nav = NavItem.entries.first { it.category == SettingsCategory.THEMES } },
    )
    // When the tour ends, gamepad focus goes back to the selected section.
    var wasTouring by remember { mutableStateOf(false) }
    LaunchedEffect(touring) {
        if (touring) wasTouring = true
        else if (wasTouring) focusRail()
    }
    // The overlay window can't take focus, so while its onboarding is on screen the companion catches A / B / Y for it.
    // Only while the overlay is listening: hidden mid-onboarding, the companion keeps its own controls.
    val overlayListening by OverlayOnboarding.commands.subscriptionCount.collectAsState()
    val forwardKeys = overlayStep != null && overlayListening > 0 && !touring
    val forward: (OnboardingCommand) -> Unit = {
        OverlayOnboarding.commands.tryEmit(it)
    }
    OnboardingBackHandler(enabled = forwardKeys) { forward(OnboardingCommand.BACK) }
    Box(
        Modifier.fillMaxSize().onboardingControls(
            enabled = forwardKeys,
            onNext = { forward(OnboardingCommand.NEXT) },
            onBack = { forward(OnboardingCommand.BACK) },
            onSkip = { forward(OnboardingCommand.SKIP) },
            // On the theme step the D-pad and stick move between its three looks; elsewhere they step as usual.
            onDirection = if (overlayStep == OverlayOnboardingStep.THEME) { d ->
                forward(
                    if (d < 0) OnboardingCommand.OPTION_PREV
                    else OnboardingCommand.OPTION_NEXT,
                )
            } else null,
        ),
    ) {
    CompositionLocalProvider(
        LocalTourTargets provides if (touring || followingLook || jump != null) tourTargets else null,
        LocalJumpTargets provides jumpTargets,
        LocalNewBadges provides NewBadgesHost(state.newBadges.shown(state.showNewDots), vm::markNewSeen),
    ) {
    Row(
        Modifier.fillMaxSize().then(backdrop).systemBarsPadding()
            // Y only has a job on a group header (pick it up / drop it) and in the tour. Anywhere else nothing handles
            // it, and the system turns an unhandled Y into Back, which sends Command Panel to the background.
            .onKeyEvent { it.key == Key.ButtonY },
    ) {
        // Like the pane: focus (and a section being moved) scrolls in with room for its focus ring and scale.
        PaddedBringIntoView {
            NavRail(
                nav, state.railLayout, state.railExpanded, railRequesters, headerRequesters,
                onToggle = vm::setRailGroupExpanded, onReorder = vm::reorderRailSections,
                onReorderGroups = vm::reorderRailGroups, focusSelected = focusRail,
            ) {
                nav = it
                // Focusing or tapping a section clears its own "new" bubble.
                vm.markNewSeen(NewPlace.Section(it.category))
            }
        }
        PaddedBringIntoView {
        // Marks the pane's controls, so the one you leave is remembered for D-pad Right from the rail.
        CompositionLocalProvider(LocalInContentPane provides true) {
        Column(
            modifier = Modifier.weight(1f).fillMaxHeight()
                .onGloballyPositioned { viewport.value = it.boundsInRoot() }
                // Up past the first control scrolls to the top (section title, the active look, …); Down past the
                // last scrolls to the end.
                // Left goes to a control on the same row, otherwise back to the selected rail item.
                .paneDpadNavigation(scroll) { focusRail() }
                .verticalScroll(scroll)
                .padding(start = 28.dp, end = 28.dp, top = 28.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                lookLabel(stringResource(nav.category.titleRes)), color = p.textPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                style = tccDisplayTextStyle(),
            )
            Text(stringResource(nav.subtitleRes), color = p.textSecondary, fontSize = 14.sp)
            Spacer(Modifier.height(6.dp))
            // Can't be missed: while BDSA (or the other build) controls the hardware, every section opens with the
            // standby banner. BDSA wins over the other build, since it keeps Command Panel on standby either way.
            if (state.bdsa.active) BdsaStandbyBanner(state, vm)
            else if (state.siblingOwner != null) SiblingStandbyBanner(state, vm)
            when (nav.category) {
                SettingsCategory.GENERAL -> General(state, vm) { if (!touring) jump = it }
                SettingsCategory.QUICK_TOGGLES -> QuickToggles(state, vm, scroll, viewport = { viewport.value }) { if (!touring) jump = it }
                SettingsCategory.NAV_BAR -> NavBarSettings(state, vm, scroll) { viewport.value }
                SettingsCategory.APPEARANCE -> Appearance(
                    state, vm, gradientsFocus,
                    openGradients = {
                        returnToGradients = true
                        openGradients()
                    },
                ) { if (!touring) jump = it }
                SettingsCategory.THEMES -> Themes(state, vm, openStudio, deckFocus) {
                    returnToDeck = true
                    openThemes(ThemeLibraryTab.LOCAL)
                }
                SettingsCategory.STUDIO -> StudioSection(
                    state, studioFocus,
                    openThemeStudio = { returnToStudio = 0; openStudio(it) },
                    openGradientStudio = { returnToStudio = 1; openGradientStudio(it) },
                    openReplayStudio = { returnToStudio = 2; openReplayStudio() },
                )
                SettingsCategory.REPLAY -> ReplayBufferCard(state, vm, Modifier.focusRequester(replayStudioFocus)) {
                    returnToReplayStudio = true
                    openReplayStudio()
                }
                SettingsCategory.KEYBOARD -> KeyboardSection(state, vm)
                SettingsCategory.CLUSTERTUNE -> ClusterTuneSection(state, vm)
                SettingsCategory.SYSTEM_SHADE -> SystemShadeSection(vm)
                SettingsCategory.DIAGNOSTICS -> Diagnostics(state, vm)
                SettingsCategory.EXPERIMENTAL -> Experimental(state, vm)
            }
        }
        }
        }
    }
    }
    CompanionTourOverlay(
        steps = tourSteps,
        stepIndex = state.tourStep,
        targets = tourTargets,
        paneBounds = { viewport.value },
        onNext = vm::tourNext,
        onBack = vm::tourBack,
        onSkip = vm::endTour,
    )
    CompanionLookSpotlight(followingLook, tourTargets, paneBounds = { viewport.value })
    CompanionSpotlight(jumpSpotlight, tourTargets, paneBounds = { viewport.value })
    }
}

/**
 * Opens Themes and scrolls the selected built-in look to the middle of the pane, again each time [look] changes, so
 * the spotlight can glide onto it.
 */
@Composable
private fun LookFollowDriver(
    active: Boolean,
    look: LookRef,
    targets: TourTargets,
    scroll: ScrollState,
    viewport: State<Rect>,
    onThemes: () -> Unit,
) {
    val motion = LocalTccLookSpec.current.traits.animate
    LaunchedEffect(active) { if (active) onThemes() }
    LaunchedEffect(active, look) {
        if (!active) return@LaunchedEffect
        // Waits for the section (and the newly selected row) to lay out before measuring.
        scrollPaneTo(targets, TourSpot.BUILTIN_SELECTED, scroll, viewport, motion, PaneAlign.CENTER)
    }
}

/**
 * Moves the screen to each tour step: selects its section, then scrolls the pane so the spotlit part sits near the
 * top, leaving room for the callout underneath.
 */
@Composable
private fun TourDriver(
    steps: List<TourStep>,
    stepIndex: Int?,
    targets: TourTargets,
    scroll: ScrollState,
    viewport: State<Rect>,
    onSection: (SettingsCategory) -> Unit,
) {
    val motion = LocalTccLookSpec.current.traits.animate
    val topInset = with(LocalDensity.current) { FOCUS_SCROLL_MARGIN.toPx() }
    LaunchedEffect(steps, stepIndex) {
        val step = stepIndex?.let(steps::getOrNull) ?: return@LaunchedEffect
        step.section?.let(onSection)
        val spot = step.spot?.takeIf { it.inPane } ?: return@LaunchedEffect
        // Waits for the section to compose and lay out (and its scroll reset to land) before measuring.
        scrollPaneTo(targets, spot, scroll, viewport, motion, PaneAlign.TOP, topInset)
    }
}

/**
 * The settings rail: General on top, then the collapsible groups. Sections of a collapsed group aren't composed, so
 * focus can't land on them. Focusing a header doesn't change the pane; only sections do.
 */
@Composable
private fun NavRail(
    selected: NavItem,
    layout: RailLayout,
    expanded: Set<RailGroup>,
    requesters: Map<NavItem, FocusRequester>,
    headerRequesters: Map<RailGroup, FocusRequester>,
    onToggle: (RailGroup, Boolean) -> Unit,
    onReorder: (RailGroup, List<String>) -> Unit,
    onReorderGroups: (List<String>) -> Unit,
    focusSelected: () -> Unit,
    onSelect: (NavItem) -> Unit,
) {
    val focusedBounds = LocalFocusedBounds.current
    LaunchedEffect(Unit) { focusSelected() }
    val themed = LocalCompanionThemed.current
    val navShape = controlShape(13.dp)
    // Scrolls when the sections don't all fit; its bounds drive edge auto-scroll while a section is dragged.
    val railScroll = rememberScrollState()
    val railBounds = remember { mutableStateOf(Rect.Zero) }
    val scope = rememberCoroutineScope()
    // Groups move among themselves. While one is lifted every group shows collapsed, so the rows being moved are all
    // header height and the plain list reorder works as is.
    val groupKeys = layout.groups.map { it.key }
    val groupReorder = remember(railScroll) { ReorderListState(groupKeys, scope, railScroll) { railBounds.value } }
    groupReorder.onCommit = onReorderGroups
    LaunchedEffect(groupKeys) { groupReorder.sync(groupKeys) }
    val movingGroup = groupReorder.grabbed != null || groupReorder.dragged != null
    val shown = if (movingGroup) emptySet() else expanded
    // Sections move only inside their own group, so each group has its own reorder state.
    val reorders = RailGroup.entries.associateWith { g ->
        val keys = layout.sectionsOf(g).map { it.key }
        val r = remember(railScroll, g) { ReorderListState(keys, scope, railScroll) { railBounds.value } }
        r.onCommit = { onReorder(g, it) }
        LaunchedEffect(r, keys) { r.sync(keys) }
        r
    }
    val moving = movingGroup || reorders.values.any { it.grabbed != null }
    // The group whose section is picked up (gamepad or touch): rows outside it are dimmed, since it can't move there.
    val sectionGroup = reorders.entries.firstOrNull { (_, r) -> r.grabbed != null || r.dragged != null }?.key
    val hint = railMoveHint(
        grabbed = groupReorder.grabbed ?: reorders.values.firstNotNullOfOrNull { it.grabbed },
        dragged = groupReorder.dragged ?: reorders.values.firstNotNullOfOrNull { it.dragged },
    )
    val focusManager = LocalFocusManager.current
    // A on a section goes into the pane: the control you left there, else the nearest one to the right.
    val openPane: () -> Unit = {
        if (focusedBounds?.returnToPane() != true) focusManager.moveFocus(FocusDirection.Right)
    }
    val rows = layout.visibleRows(shown)
    val motion = LocalTccLookSpec.current.traits.animate
    // The focused row's own bring-into-view stops it flush with the padded edge, which leaves the app header scrolled
    // off. Focusing the first (or last) visible row scrolls the rail all the way to that end instead. Skipped while a
    // section is picked up, since moving it already brings it into view.
    val edgeScroll: (String) -> Unit = { id ->
        val atTop = id == rows.firstOrNull()?.id
        if (!moving && (atTop || id == rows.lastOrNull()?.id)) scope.launch {
            // Wait a frame so this runs after (and cancels) the focus bring-into-view instead of being undone by it.
            withFrameNanos { }
            val target = if (atTop) 0 else railScroll.maxValue
            if (motion) railScroll.animateScrollTo(target) else railScroll.scrollTo(target)
        }
    }
    Column(
        // Themed rails are translucent so pattern backdrops (aurora, grids) read across the whole screen.
        Modifier.width(248.dp).fillMaxHeight().background(if (themed) p.rail.copy(alpha = 0.6f) else p.rail)
            .tourTarget(TourSpot.RAIL)
            // Coming back from the content pane (D-pad Left) lands on the selected section (or its collapsed group's
            // header), not the geometrically nearest rail item.
            .focusProperties { onEnter = { focusSelected() } }
            .focusGroup()
            // D-pad Right returns to the control you left in the content pane, not just the nearest one.
            .onKeyEvent { e ->
                e.key == Key.DirectionRight && e.type == KeyEventType.KeyDown && focusedBounds?.returnToPane() == true
            },
    ) {
    Column(
        // The scrolling part; the move hint under it takes its own room, so it never covers the last row.
        modifier = Modifier.weight(1f).fillMaxWidth()
            .onGloballyPositioned { railBounds.value = it.boundsInRoot() }
            .verticalScroll(railScroll)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(RAIL_ITEM_SPACING),
    ) {
        Row(Modifier.padding(start = 6.dp, top = 8.dp, bottom = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            AppIconBadge(if (themed) LocalTccLookSpec.current.tile.buttonShape else RoundedCornerShape(11.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                // Debug builds show their launcher name ("TCP Debug"), so the two installs are easy to tell apart.
                Text(stringResource(if (BuildConfig.DEBUG) R.string.app_name else R.string.app_full_name), color = p.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, style = tccTextStyle())
                Text(lookLabel(stringResource(R.string.navigation_system_set_text)), color = p.textTertiary, fontSize = 11.sp, style = tccTextStyle())
            }
        }
        val pinned = navItemOf(RailGroup.PINNED)
        key(pinned.category.key) {
            RailItem(
                pinned, pinned == selected, requesters.getValue(pinned), null, navShape, onSelect, openPane,
                dimmed = movingGroup || sectionGroup != null,
            ) { edgeScroll(pinned.category.key) }
        }
        groupReorder.items.forEach { gk ->
            val g = RailGroup.fromKey(gk) ?: return@forEach
            // The whole group (header and its sections) is keyed, so it moves as one block. Keying only the header let
            // a reopened group's sections take its slot, which recreated the header and threw away its focus.
            key(gk) {
                RailGroupBlock(
                    g, g in shown, selected, headerRequesters, requesters, reorders.getValue(g), groupReorder, navShape,
                    dimmed = sectionGroup != null && sectionGroup != g, onToggle, onSelect, openPane, edgeScroll,
                )
            }
        }
    }
    RailMoveHintBar(hint)
    }
}

/**
 * Pinned under the rail's scrolling rows while a group or section is picked up, so it's clear the D-pad now moves it:
 * "Moving Replay Buffer" over its controls (or "Release to drop" for a touch drag).
 */
@Composable
private fun RailMoveHintBar(hint: RailMoveHint?) {
    val motion = LocalTccLookSpec.current.traits.animate
    // Keeps showing the last hint while it animates out.
    val last = remember { arrayOfNulls<RailMoveHint>(1) }
    if (hint != null) last[0] = hint
    AnimatedVisibility(
        visible = hint != null,
        enter = if (motion) fadeIn() + expandVertically() else EnterTransition.None,
        exit = if (motion) fadeOut() + shrinkVertically() else ExitTransition.None,
    ) {
        val shown = hint ?: last[0] ?: return@AnimatedVisibility
        val shape = controlShape(13.dp)
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
                .clip(shape).background(p.accent.copy(alpha = 0.22f)).border(1.dp, p.accent, shape)
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.SwapVert, null, tint = p.accent, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    lookLabel(stringResource(R.string.settings_rail_moving, stringResource(shown.nameRes))),
                    color = p.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(shown.controlsRes),
                    color = p.textSecondary, fontSize = 12.sp, style = tccTextStyle(),
                )
            }
        }
    }
}

@Composable
private fun RailGroupBlock(
    g: RailGroup,
    open: Boolean,
    selected: NavItem,
    headerRequesters: Map<RailGroup, FocusRequester>,
    requesters: Map<NavItem, FocusRequester>,
    reorder: ReorderListState,
    groupReorder: ReorderListState,
    navShape: Shape,
    dimmed: Boolean,
    onToggle: (RailGroup, Boolean) -> Unit,
    onSelect: (NavItem) -> Unit,
    openPane: () -> Unit,
    edgeScroll: (String) -> Unit,
) {
    // A one-section group is just that section's row, moved as the group (like General, but not pinned).
    g.single?.let { only ->
        val item = navItemOf(only)
        RailItem(
            item, item == selected, requesters.getValue(item), groupReorder, navShape, onSelect, openPane,
            dimmed = dimmed, reorderKey = g.key,
        ) { edgeScroll(only.key) }
        return
    }
    val header = RailRow.Header(g).id
    // Opening a group from its header moves focus to its first section, so it takes one press less to get there.
    var focusFirst by remember { mutableStateOf(false) }
    val motion = LocalTccLookSpec.current.traits.animate
    // Keyed on [open] only: clearing the flag here must not restart (and so cancel) the effect before it focuses.
    LaunchedEffect(open) {
        if (!open || !focusFirst) return@LaunchedEffect
        // Let the group slide open first (like the onboarding's moves), then focus lands on its first section.
        if (motion) delay(RAIL_GROUP_SLIDE_MS.toLong() + RAIL_FOCUS_SETTLE_MS) else withFrameNanos { }
        val first = reorder.items.firstNotNullOfOrNull { k -> NavItem.entries.firstOrNull { it.category.key == k } }
        if (first != null) runCatching { requesters.getValue(first).requestFocus() }
        focusFirst = false
    }
    // One child of the rail per group, so the rail's spacing sits between groups and the gap under the header animates
    // with the sections below.
    Column {
        RailGroupHeader(
            g, open, holdsSelected = RailGroup.of(selected.category) == g, headerRequesters.getValue(g), navShape,
            groupReorder, dimmed, onToggle = { expand -> if (expand) focusFirst = true; onToggle(g, expand) },
        ) { edgeScroll(header) }
        // The sections slide open and shut (#82: opening a group can close another, so both animate at once). The gap
        // above them is inside the animated part, so it grows and shrinks with them instead of popping. A closing group's
        // rows can't take focus while they animate out.
        AnimatedVisibility(
            visible = open,
            enter = if (motion) fadeIn(railGroupSlide()) + expandVertically(railGroupSlide(), expandFrom = Alignment.Top) else EnterTransition.None,
            exit = if (motion) fadeOut(railGroupSlide()) + shrinkVertically(railGroupSlide(), shrinkTowards = Alignment.Top) else ExitTransition.None,
        ) {
            Column(
                Modifier.padding(top = RAIL_ITEM_SPACING).focusProperties { canFocus = open },
                verticalArrangement = Arrangement.spacedBy(RAIL_ITEM_SPACING),
            ) {
                reorder.items.forEach { k ->
                    val item = NavItem.entries.firstOrNull { it.category.key == k } ?: return@forEach
                    key(k) {
                        RailItem(
                            item, item == selected, requesters.getValue(item), reorder, navShape, onSelect, openPane,
                            dimmed = dimmed, indent = true, onLeft = { runCatching { headerRequesters.getValue(g).requestFocus() } },
                        ) { edgeScroll(k) }
                    }
                }
            }
        }
    }
}

/**
 * A rail group's header. A, a tap, or D-pad Right (while collapsed) opens it; A, a tap, or D-pad Left (while open)
 * closes it. D-pad Right on an open header goes to the pane, like a section. Focusing it doesn't change the pane.
 * Moving the group: Y picks it up (A is open / close here), the D-pad moves it, and A, Y or B drops it. Touch: drag the
 * trailing handle. [dimmed] while a section of another group is picked up, since that section can't move here.
 */
@Composable
private fun RailGroupHeader(
    group: RailGroup,
    open: Boolean,
    holdsSelected: Boolean,
    requester: FocusRequester,
    shape: Shape,
    reorder: ReorderListState,
    dimmed: Boolean,
    onToggle: (Boolean) -> Unit,
    onFocused: () -> Unit,
) {
    val key = group.key
    val f = focusState()
    val lifted = reorder.isLifted(key)
    val grabbed = reorder.grabbed == key
    val scale by focusScale(f.value || lifted, if (lifted) 1.06f else 1.04f, "navScale")
    val alpha by railDimAlpha(dimmed)
    val spacingPx = with(LocalDensity.current) { RAIL_ITEM_SPACING.toPx() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val bring = remember { BringIntoViewRequester() }
    val handleCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LiftFeedback(grabbed, bring)
    // Losing focus while picked up (e.g. a tap elsewhere) drops the group where it is.
    LaunchedEffect(f.value) { if (!f.value && reorder.grabbed == key) reorder.drop() }
    // Moving the header row to its new place drops its focus, so once the group is put down (gamepad or touch), focus
    // comes back to it instead of landing on the selected section.
    val wasLifted = remember { booleanArrayOf(false) }
    LaunchedEffect(lifted) {
        if (lifted) { wasLifted[0] = true; return@LaunchedEffect }
        if (!wasLifted[0]) return@LaunchedEffect
        wasLifted[0] = false
        // After its group's sections open again and the rail settles.
        repeat(2) { withFrameNanos { } }
        runCatching { requester.requestFocus() }
    }
    // Where the header sat when a touch drag began, and its place in the list then. Groups above it fold as the drag
    // starts, which moves it up; the first layout after that shifts the drag by the same amount so the header stays
    // under the finger.
    val dragStart = remember { floatArrayOf(Float.NaN, -1f) }
    val headerTop = remember { floatArrayOf(0f) }
    // A collapsed group holding the selected section keeps its highlight, so you can see where you are.
    val bg by focusColor(
        when { lifted -> railLiftedFill(); f.value -> p.surfaceHigh; holdsSelected && !open -> p.accentSoft; else -> Color.Transparent },
        "navBg",
    )
    val motion = LocalTccLookSpec.current.traits.animate
    val turn by animateFloatAsState(
        if (open) 180f else 0f,
        if (motion) tween(180) else snap(),
        label = "railChevron",
    )
    val label = stringResource(group.titleRes)
    val badges = LocalNewBadges.current
    val isNew = badges.state.groupNew(group)
    val lit = f.value || lifted || holdsSelected
    Row(
        modifier = Modifier.fillMaxWidth()
            .then(if (holdsSelected) Modifier.tourTarget(TourSpot.RAIL_GROUP) else Modifier)
            .onSizeChanged { reorder.slotPx = it.height + spacingPx }
            // Before graphicsLayer, so this is the laid-out spot, without the drag translation.
            .onGloballyPositioned { c ->
                val top = c.positionInRoot().y
                val from = dragStart[0]
                if (!from.isNaN() && top != from) {
                    // Only the fold, not a slot swap (those already adjust the drag themselves).
                    if (reorder.dragged == key && reorder.items.indexOf(key) == dragStart[1].toInt()) reorder.shiftDrag(from - top)
                    dragStart[0] = Float.NaN
                }
                headerTop[0] = top
            }
            .zIndex(if (lifted) 1f else 0f)
            .graphicsLayer {
                translationY = reorder.translationOf(key)
                scaleX = scale; scaleY = scale
                this.alpha = alpha
                shadowElevation = if (lifted) 10.dp.toPx() else 0f
                this.shape = shape
            }
            .bringIntoViewRequester(bring)
            .clip(shape).background(bg)
            .then(
                when {
                    grabbed -> Modifier.border(2.dp, p.accent, shape)
                    f.value -> Modifier.border(1.5.dp, p.accent, shape)
                    else -> Modifier
                },
            )
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) { badges.onSeen(NewPlace.Group(group)); onFocused() } }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (grabbed) return@onKeyEvent when (e.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        reorder.moveGrabbed(up = e.key == Key.DirectionUp)
                        scope.launch { bring.bringIntoView() }
                        true
                    }
                    // Stays on the rail while a group is picked up.
                    Key.DirectionLeft, Key.DirectionRight -> true
                    Key.ButtonY, Key.Back, Key.ButtonB, Key.Escape -> { reorder.drop(); true }
                    else -> false
                }
                when (e.key) {
                    Key.ButtonY -> { reorder.grab(key); true }
                    Key.DirectionRight -> if (!open) { onToggle(true); true } else false
                    Key.DirectionLeft -> if (open) { onToggle(false); true } else false
                    else -> false
                }
            }
            .focusControl(f) { if (grabbed) reorder.drop() else onToggle(!open) }
            .noRippleClickable {
                badges.onSeen(NewPlace.Group(group))
                // Closing by touch while one of its sections has focus: keep focus on the rail, on this header.
                if (open) runCatching { requester.requestFocus() }
                onToggle(!open)
            }
            .padding(start = 14.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The "new" dot sits on the icon's top-left corner, so it reads as part of the row focused or not.
        Icon(
            group.icon, null, tint = if (lit) p.accent else p.textSecondary,
            modifier = Modifier.size(20.dp).newCornerDot(isNew, p.accent, if (bg.alpha == 0f) p.rail else bg),
        )
        Spacer(Modifier.width(13.dp))
        Text(
            lookLabel(label),
            color = if (lit) p.textPrimary else p.textSecondary,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            style = tccTextStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isNew) NewBadgeLabel(label)
        Icon(
            Icons.Rounded.ExpandMore,
            contentDescription = stringResource(if (open) R.string.settings_rail_collapse else R.string.settings_rail_expand, label),
            tint = if (f.value) p.accent else p.textTertiary,
            modifier = Modifier.size(30.dp).rotate(turn).padding(5.dp),
        )
        Icon(
            if (lifted) Icons.Rounded.SwapVert else Icons.Rounded.DragHandle,
            contentDescription = stringResource(R.string.settings_rail_move, label),
            tint = if (lifted || f.value) p.accent else p.textTertiary,
            modifier = Modifier.size(30.dp)
                .onGloballyPositioned { handleCoords[0] = it }
                .pointerInput(key) {
                    detectDragGestures(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            // Its sections fold away while it moves: keep focus on the rail, on this header.
                            runCatching { requester.requestFocus() }
                            dragStart[0] = headerTop[0]
                            dragStart[1] = reorder.items.indexOf(key).toFloat()
                            reorder.startDrag(key, handleCoords[0]?.localToRoot(it)?.y ?: 0f)
                        },
                        onDrag = { change, amount -> change.consume(); reorder.dragBy(amount.y) },
                        onDragEnd = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); dragStart[0] = Float.NaN; reorder.endDrag() },
                        onDragCancel = { dragStart[0] = Float.NaN; reorder.endDrag() },
                    )
                }
                .padding(5.dp),
        )
    }
}

/**
 * One rail section. Focus selects it and A goes into the pane ([onOpen]). Y picks it up (like a group header), the
 * D-pad moves it (within its group), and A, Y or B drops it. Touch: tap selects, and dragging the trailing handle moves
 * it. With no [reorder] (General, which is pinned) it can't be moved. [onLeft] is where D-pad Left goes (a grouped
 * section's header). [dimmed] while something it can't sit beside is picked up.
 */
@Composable
private fun RailItem(
    item: NavItem,
    on: Boolean,
    requester: FocusRequester,
    reorder: ReorderListState?,
    shape: Shape,
    onSelect: (NavItem) -> Unit,
    onOpen: () -> Unit,
    dimmed: Boolean = false,
    indent: Boolean = false,
    onLeft: (() -> Unit)? = null,
    /** The key [reorder] knows this row by: the section's, or its group's for a one-section group. */
    reorderKey: String = item.category.key,
    onFocused: () -> Unit,
) {
    val key = reorderKey
    val isNew = LocalNewBadges.current.state.sectionNew(item.category)
    val f = focusState()
    val lifted = reorder?.isLifted(key) == true
    val grabbed = reorder?.grabbed == key
    val scale by focusScale(f.value || lifted, if (lifted) 1.06f else 1.04f, "navScale")
    val alpha by railDimAlpha(dimmed)
    val bg by focusColor(
        when { lifted -> railLiftedFill(); f.value -> p.surfaceHigh; on -> p.accentSoft; else -> Color.Transparent },
        "navBg",
    )
    val spacingPx = with(LocalDensity.current) { RAIL_ITEM_SPACING.toPx() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val bring = remember { BringIntoViewRequester() }
    val handleCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    LiftFeedback(grabbed, bring)
    // During the tour, the section it's on scrolls into view on the rail, so its spotlight isn't off screen.
    val touring = LocalTourTargets.current != null
    LaunchedEffect(on, touring) {
        if (!on || !touring) return@LaunchedEffect
        withFrameNanos { }
        bring.bringIntoView()
    }
    // Losing focus while picked up (e.g. a tap elsewhere) drops the section where it is.
    LaunchedEffect(f.value) { if (!f.value && reorder?.grabbed == key) reorder.drop() }
    Row(
        modifier = Modifier.fillMaxWidth()
            .tourTarget(TourSpot.railItem(item.category))
            .onSizeChanged { reorder?.slotPx = it.height + spacingPx }
            .zIndex(if (lifted) 1f else 0f)
            .graphicsLayer {
                translationY = reorder?.translationOf(key) ?: 0f
                scaleX = scale; scaleY = scale
                this.alpha = alpha
                shadowElevation = if (lifted) 10.dp.toPx() else 0f
                this.shape = shape
            }
            .bringIntoViewRequester(bring)
            .clip(shape).background(bg)
            .then(
                when {
                    grabbed -> Modifier.border(2.dp, p.accent, shape)
                    f.value -> Modifier.border(1.5.dp, p.accent, shape)
                    else -> Modifier
                },
            )
            .focusRequester(requester)
            .onFocusChanged { if (it.isFocused) { onSelect(item); onFocused() } }
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                if (!grabbed || reorder == null) return@onKeyEvent when {
                    // Y picks it up, like a group header.
                    e.key == Key.ButtonY && reorder != null -> { reorder.grab(key); true }
                    // Left from a grouped section goes up to its header.
                    e.key == Key.DirectionLeft && onLeft != null -> { onLeft(); true }
                    else -> false
                }
                when (e.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        reorder.moveGrabbed(up = e.key == Key.DirectionUp)
                        scope.launch { bring.bringIntoView() }
                        true
                    }
                    // Stays on the rail while a section is picked up.
                    Key.DirectionLeft, Key.DirectionRight -> true
                    Key.ButtonY, Key.Back, Key.ButtonB, Key.Escape -> { reorder.drop(); true }
                    else -> false
                }
            }
            .focusControl(f) { if (grabbed) reorder?.drop() else onOpen() }
            .noRippleClickable { onSelect(item) }
            .padding(start = if (indent) 26.dp else 14.dp, end = 4.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // The "new" dot sits on the icon's top-left corner, so it reads as part of the row focused or not.
        Icon(
            item.icon, null, tint = if (on || f.value || lifted) p.accent else p.textSecondary,
            modifier = Modifier.size(20.dp).newCornerDot(isNew, p.accent, if (bg.alpha == 0f) p.rail else bg),
        )
        Spacer(Modifier.width(13.dp))
        Text(
            lookLabel(stringResource(item.category.titleRes)),
            color = if (on || f.value || lifted) p.textPrimary else p.textSecondary,
            fontSize = 15.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            style = tccTextStyle(),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (isNew) NewBadgeLabel(stringResource(item.category.titleRes))
        // General is pinned: no handle, but the same room, so every row is the same height.
        if (reorder == null) { Spacer(Modifier.size(30.dp)); return@Row }
        Icon(
            if (lifted) Icons.Rounded.SwapVert else Icons.Rounded.DragHandle,
            contentDescription = stringResource(R.string.settings_rail_move, stringResource(item.category.titleRes)),
            tint = if (lifted || f.value) p.accent else p.textTertiary,
            // Small enough that a row is no taller than before the handle, so every section fits on the rail.
            modifier = Modifier.size(30.dp)
                .onGloballyPositioned { handleCoords[0] = it }
                .pointerInput(key) {
                    detectDragGestures(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            reorder.startDrag(key, handleCoords[0]?.localToRoot(it)?.y ?: 0f)
                        },
                        onDrag = { change, amount -> change.consume(); reorder.dragBy(amount.y) },
                        onDragEnd = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove); reorder.endDrag() },
                        onDragCancel = reorder::endDrag,
                    )
                }
                .padding(5.dp),
        )
    }
}

private val RAIL_ITEM_SPACING = 6.dp

/** A rail group's slide open or shut (#82): the onboarding's ease, kept short so it feels quick. */
private const val RAIL_GROUP_SLIDE_MS = 87

/** A short beat after the slide before focus lands on the opened group's first section. */
private const val RAIL_FOCUS_SETTLE_MS = 13L

private fun <T> railGroupSlide() = tween<T>(RAIL_GROUP_SLIDE_MS, easing = FastOutSlowInEasing)

/** The fill of a rail row that's picked up: stronger than the selected row's [CompanionPalette.accentSoft]. */
@Composable
private fun railLiftedFill(): Color = p.accent.copy(alpha = 0.3f)

/** Rows a picked-up row can't move past fade back, so you can see where it can go. */
@Composable
private fun railDimAlpha(dimmed: Boolean): State<Float> {
    val to = if (dimmed) 0.35f else 1f
    return if (LocalTccLookSpec.current.traits.animate) animateFloatAsState(to, label = "railDim")
    else animateFloatAsState(to, snap(), label = "railDim")
}

/**
 * A light tick when a rail row is picked up or put down with the gamepad (touch drags tick in their own gesture), and
 * once it's picked up, scrolls it back into view after the move hint has taken its room at the bottom of the rail.
 */
@Composable
private fun LiftFeedback(grabbed: Boolean, bring: BringIntoViewRequester) {
    val haptics = LocalHapticFeedback.current
    val was = remember { booleanArrayOf(grabbed) }
    LaunchedEffect(grabbed) {
        if (grabbed == was[0]) return@LaunchedEffect
        was[0] = grabbed
        haptics.performHapticFeedback(if (grabbed) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove)
        if (!grabbed) return@LaunchedEffect
        // The hint grows in over the default animation spec; once it's in, the row may sit under the new bottom edge.
        delay(400)
        bring.bringIntoView()
    }
}

/**
 * The launcher icon (its adaptive background + foreground layers) clipped to [shape]. The background is drawn at the
 * adaptive 108/72 ratio so it fills the badge; the foreground is drawn smaller so its tiles get breathing room.
 */
@Composable
internal fun AppIconBadge(shape: Shape) {
    Box(Modifier.size(38.dp).clip(shape), contentAlignment = Alignment.Center) {
        val full = 38.dp * 108f / 72f
        Image(painterResource(R.drawable.ic_launcher_background), null, Modifier.requiredSize(full))
        Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.requiredSize(full * 0.72f))
    }
}

// ---- General ----

@Composable
private fun General(state: SettingsState, vm: SettingsViewModel, onJump: (PaneJump) -> Unit) {
    // Swap Screens' apps to leave alone (#144): re-read on entry; leaving the section closes its picker.
    val swapExcluded by vm.swapExcluded.state.collectAsState()
    val swapFocus = rememberSwapExcludedFocus()
    DisposableEffect(Unit) {
        vm.swapExcluded.refresh()
        onDispose { vm.swapExcluded.closePicker() }
    }
    if (swapExcluded.pickerOpen) {
        SwapExcludedPicker(swapExcluded, vm.swapExcluded, swapFocus)
        return
    }
    BdsaInactiveNote(state, vm)
    SectionHeader(stringResource(R.string.settings_general_app_header), Modifier.tourTarget(TourSpot.UPDATES))
    // First: updates, so a new version and What's new are one press away.
    UpdatesCard(state, vm)
    SwitchCard(
        stringResource(R.string.settings_replace_stock),
        when {
            state.bdsa.active -> stringResource(R.string.settings_replace_stock_paused, stringResource(R.string.bdsa_name))
            state.siblingOwner != null -> stringResource(R.string.settings_replace_stock_sibling, state.siblingOwner)
            else -> stringResource(R.string.settings_replace_stock_desc)
        },
        state.replaceStock, vm::setReplaceStock,
        Modifier.tourTarget(TourSpot.REPLACE_STOCK),
    )
    SectionHeader(stringResource(R.string.settings_general_panel_header), Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS))
    SwitchCard(
        stringResource(R.string.settings_battery_estimate),
        stringResource(R.string.settings_battery_estimate_desc),
        state.batteryEstimate, vm::setBatteryEstimate,
        Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS),
    )
    SwitchCard(
        stringResource(R.string.settings_hide_net_speed),
        stringResource(R.string.settings_hide_net_speed_desc),
        state.hideNetSpeed, vm::setHideNetSpeed,
        Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS),
    )
    SwitchCard(
        stringResource(R.string.settings_media_controls),
        stringResource(R.string.settings_media_controls_desc),
        state.mediaControls, vm::setMediaControls,
        Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS),
    )
    SwitchCard(
        stringResource(R.string.settings_keep_on_screen),
        stringResource(R.string.settings_keep_on_screen_desc),
        state.keepOnScreen, vm::setKeepOnScreen,
        Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS),
    )
    // On by default since #4; moved out of Experimental (#137).
    SwitchCard(
        stringResource(R.string.settings_task_fps),
        stringResource(R.string.settings_task_fps_desc),
        state.taskFps, vm::setTaskFps,
        Modifier.tourTarget(TourSpot.OVERLAY_EXTRAS),
    )
    SwitchCard(
        stringResource(R.string.settings_show_new_dots),
        stringResource(R.string.settings_show_new_dots_desc),
        state.showNewDots, vm::setShowNewDots,
        Modifier.tourTarget(TourSpot.SHOW_NEW_DOTS),
    )
    SwapExcludedCard(swapExcluded, vm.swapExcluded, swapFocus, onJump)
    SectionHeader(stringResource(R.string.settings_general_more_header), Modifier.tourTarget(TourSpot.BACKUP))
    Card(Modifier.tourTarget(TourSpot.BACKUP)) {
        CardTitle(stringResource(R.string.settings_backup_title))
        CardDesc(stringResource(R.string.settings_backup_desc))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AccentButton(stringResource(R.string.settings_backup_export), onClick = vm::exportBackup)
            AccentButton(stringResource(R.string.settings_backup_restore), onClick = vm::restoreLatestBackup)
        }
        state.backupMessage?.let { Spacer(Modifier.height(10.dp)); InfoLine(it) }
    }
    Card(Modifier.tourTarget(TourSpot.PREVIEW)) {
        CardTitle(stringResource(R.string.settings_preview_title))
        CardDesc(stringResource(R.string.settings_preview_desc))
        Spacer(Modifier.height(10.dp))
        AccentButton(stringResource(R.string.settings_preview_open), onClick = vm::showOverlay)
    }
    // Last: copy a recent crash report for a bug report.
    CrashReportCard()
}

@Composable
private fun ReplayBufferCard(
    state: SettingsState,
    vm: SettingsViewModel,
    studioModifier: Modifier,
    onOpenStudio: () -> Unit,
) {
    // First: Replay Studio, with the newest clip, like the active look at the top of Themes.
    ReplayStudioCard(studioModifier, onOpenStudio)
    // Replay Studio plays clips on the screen they were recorded on (#47).
    ReplaySourceScreenCard()
    SwitchCard(
        stringResource(R.string.tile_name_replay_buffer),
        stringResource(R.string.settings_replay_desc),
        state.replayEnabled, vm::setReplayEnabled,
        Modifier.tourTarget(TourSpot.REPLAY).jumpTarget(TourSpot.REPLAY_BUFFER_SWITCH),
    )
    // First after the main switch: TCP SC, the shortcut that saves clips from other apps and launchers.
    SaveClipCard(state, vm)
    Card(Modifier.tourTarget(TourSpot.REPLAY)) {
        CardTitle(stringResource(R.string.settings_replay_options))
        Spacer(Modifier.height(6.dp))
        SwitchRow(
            stringResource(R.string.settings_replay_double_press),
            stringResource(R.string.settings_replay_double_press_desc),
            state.replayDoublePress, vm::setReplayDoublePress,
        )
        SwitchRow(
            stringResource(R.string.settings_replay_game_audio),
            stringResource(R.string.settings_replay_game_audio_desc),
            state.replayGameAudio, vm::setReplayGameAudio,
        )
        SwitchRow(
            stringResource(R.string.settings_replay_mic),
            stringResource(R.string.settings_replay_mic_desc),
            state.replayMic, vm::setReplayMic,
        )
        val soundNote = ReplaySoundStatus.note(
            soundOn = state.replayGameAudio || state.replayMic,
            helperDown = state.replayHelperDown,
            armed = state.replayEnabled,
            videoOnly = state.replaySoundVideoOnly,
        )
        soundNote?.let { note ->
            val text = when (note) {
                ReplaySoundStatus.Note.NO_HELPER -> R.string.settings_replay_sound_no_helper
                ReplaySoundStatus.Note.VIDEO_ONLY -> R.string.settings_replay_sound_video_only
            }
            Spacer(Modifier.height(8.dp))
            InfoLine(stringResource(text), p.danger)
        }
    }
    // Right after the options card: what happens to saved clips over time (#50).
    ReplayAutoDeleteCard(state.replayAutoDelete, vm::setReplayAutoDelete)
    Card(Modifier.tourTarget(TourSpot.REPLAY)) {
        CardTitle(stringResource(R.string.settings_replay_capture))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ReplayTarget.entries.forEach { target ->
                Chip(stringResource(target.labelRes), selected = state.replayTarget == target) { vm.setReplayTarget(target) }
            }
        }
        Spacer(Modifier.height(14.dp))
        CardTitle(stringResource(R.string.settings_replay_save_last))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(15, 30, 60, 90).forEach { secs ->
                Chip(stringResource(R.string.settings_replay_seconds, secs), selected = state.replayWindowSeconds == secs) { vm.setReplayWindowSeconds(secs) }
            }
        }
        Spacer(Modifier.height(14.dp))
        CardTitle(stringResource(R.string.settings_replay_fps_title))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ScreenRecorderEngine.REPLAY_FPS_OPTIONS.forEach { fps ->
                Chip(stringResource(R.string.settings_replay_fps, fps), selected = state.replayFps == fps) { vm.setReplayFps(fps) }
            }
        }
        Spacer(Modifier.height(8.dp))
        InfoLine(stringResource(R.string.settings_replay_fps_note))
        Spacer(Modifier.height(14.dp))
        CardTitle(stringResource(R.string.settings_replay_quality))
        ReplayBitratePreset.entries.forEach { preset ->
            RadioRow(stringResource(preset.labelRes), state.replayPreset == preset) { vm.setReplayPreset(preset) }
        }
        Spacer(Modifier.height(14.dp))
        CardTitle(stringResource(R.string.settings_replay_location))
        Spacer(Modifier.height(10.dp))
        // The system folder picker; clips are written by the root helper, so no lasting folder permission is needed.
        val pickFolder = rememberLauncherForActivityResult(
            ActivityResultContracts.OpenDocumentTree(),
        ) { uri -> if (uri != null) vm.onReplayFolderPicked(uri) }
        // A refused pick (#74) keeps focus on Choose folder, so the user can try again right away.
        val chooseFolderFocus = remember { FocusRequester() }
        LaunchedEffect(state.replayFolderMessage) {
            if (state.replayFolderMessage != null) runCatching { chooseFolderFocus.requestFocus() }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip(stringResource(R.string.settings_replay_location_default), selected = state.replayClipsLocation == null) { vm.setReplayClipsLocation(null) }
            Box(Modifier.focusRequester(chooseFolderFocus)) {
                Chip(stringResource(R.string.settings_replay_location_custom), selected = state.replayClipsLocation != null) { pickFolder.launch(null) }
            }
            Chip(stringResource(R.string.settings_replay_location_open)) { vm.openReplayClipsFolder() }
        }
        state.replayFolderMessage?.let { Spacer(Modifier.height(8.dp)); InfoLine(it, p.danger) }
        Spacer(Modifier.height(8.dp))
        InfoLine(state.replayLocationLine)
        // The chosen card was removed (#75): say where clips go meanwhile. The choice comes back with the card.
        if (state.replayClipsCardMissing) { Spacer(Modifier.height(6.dp)); InfoLine(stringResource(R.string.settings_replay_location_card_missing), p.danger) }
        Spacer(Modifier.height(12.dp))
        AccentButton(stringResource(R.string.settings_replay_save_now), enabled = state.replayEnabled, onClick = vm::saveReplayClip)
        // How much a save would hold while the armed buffer is still filling (#153).
        ReplayFillLine(Modifier.padding(top = 8.dp))
        state.replayMessage?.let { Spacer(Modifier.height(10.dp)); InfoLine(it) }
    }
    // Last in the section: what the buffer costs, live and per saved clip (#132).
    ReplayPerformanceCard(state.replayStats, vm::resetReplayStats)
}

/**
 * "Auto-delete old clips" (#50): off by default; when on, an age rule and a size cap, each with its own switch and
 * preset chips. The chips show only while their rule is on. Runs after each save and when Replay Studio opens.
 */
@Composable
private fun ReplayAutoDeleteCard(
    rules: AutoDeleteRules,
    onChange: (AutoDeleteRules) -> Unit,
) {
    val presets = AutoDeleteRules
    val isNew = LocalNewBadges.current.state.cardNew(SettingsCategory.REPLAY, NewItems.CARD_REPLAY_AUTO_DELETE)
    val title = stringResource(R.string.settings_replay_autodelete)
    Card(
        Modifier.tourTarget(TourSpot.REPLAY)
            .newCard(SettingsCategory.REPLAY, NewItems.CARD_REPLAY_AUTO_DELETE).newCornerDot(isNew, p.accent, p.bg),
    ) {
        // In a Box, so the zero-size label (the corner dot, described for TalkBack) adds no gap to the card's column.
        Box {
            SwitchRow(
                title,
                stringResource(R.string.settings_replay_autodelete_desc),
                rules.enabled,
            ) { onChange(rules.copy(enabled = it)) }
            if (isNew) NewBadgeLabel(title)
        }
        if (!rules.enabled) return@Card
        SwitchRow(
            stringResource(R.string.settings_replay_autodelete_age),
            stringResource(R.string.settings_replay_autodelete_age_desc),
            rules.ageOn,
        ) { onChange(rules.copy(ageOn = it)) }
        if (rules.ageOn) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                presets.AGE_DAY_PRESETS.forEach { days ->
                    Chip(
                        pluralStringResource(R.plurals.settings_replay_autodelete_days, days, days),
                        selected = rules.ageDays == days,
                    ) { onChange(rules.copy(ageDays = days)) }
                }
            }
        }
        SwitchRow(
            stringResource(R.string.settings_replay_autodelete_size),
            stringResource(R.string.settings_replay_autodelete_size_desc),
            rules.sizeOn,
        ) { onChange(rules.copy(sizeOn = it)) }
        if (rules.sizeOn) {
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                presets.SIZE_GB_PRESETS.forEach { gb ->
                    Chip(
                        stringResource(R.string.settings_replay_autodelete_gb, gb),
                        selected = rules.sizeGb == gb,
                    ) { onChange(rules.copy(sizeGb = gb)) }
                }
            }
        }
        if (!rules.active) {
            Spacer(Modifier.height(4.dp))
            InfoLine(stringResource(R.string.settings_replay_autodelete_no_rule))
        }
    }
}

/**
 * TCP SC (TCP Save Clip), the Replay Buffer shortcut other apps and launchers open to save a clip: whether it's installed and paired
 * with this build. Install / Reinstall fetches the one from this version's release; once it's ready, its status pill
 * says it's already installed when pressed. Debug builds pair only with a locally built trigger (signature
 * permission), so they get a note instead.
 */
@Composable
private fun SaveClipCard(state: SettingsState, vm: SettingsViewModel) {
    val status = state.saveClip
    Card(Modifier.tourTarget(TourSpot.SAVE_CLIP)) {
        CardTitle(stringResource(R.string.settings_save_clip_title))
        CardDesc(stringResource(R.string.settings_save_clip_desc))
        Spacer(Modifier.height(10.dp))
        when {
            status is SaveClipStatus.Ready && !BuildConfig.DEBUG ->
                // installSaveClip only toasts that it's already installed.
                SaveClipAction(stringResource(R.string.settings_save_clip_ready, status.version), filled = false, onClick = vm::installSaveClip)
            status is SaveClipStatus.Ready ->
                Text(stringResource(R.string.settings_save_clip_ready, status.version), color = p.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle())
            else -> Text(
                stringResource(
                    if (status is SaveClipStatus.NoPermission) R.string.settings_save_clip_no_permission
                    else R.string.settings_save_clip_missing,
                ),
                color = if (status is SaveClipStatus.NoPermission) p.textPrimary else p.textSecondary,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
            )
        }
        if (BuildConfig.DEBUG) {
            Spacer(Modifier.height(6.dp))
            InfoLine(stringResource(R.string.settings_save_clip_debug_note))
        } else if (status !is SaveClipStatus.Ready) {
            Spacer(Modifier.height(10.dp))
            // Stays pressable while busy (a disabled control drops gamepad focus); installSaveClip ignores repeats.
            SaveClipAction(
                stringResource(
                    when {
                        state.saveClipBusy -> R.string.settings_save_clip_installing
                        status is SaveClipStatus.NoPermission -> R.string.settings_save_clip_reinstall
                        else -> R.string.settings_save_clip_install
                    },
                ),
                filled = true,
                onClick = vm::installSaveClip,
            )
        }
        state.saveClipMessage?.let { Spacer(Modifier.height(10.dp)); InfoLine(it) }
    }
}

/**
 * ThorKBM, the keyboard and mouse app: Install fetches its latest release once; after that the card shows the
 * installed version and Open, and ThorKBM's own updater takes over. Status and Install follow the release only; a
 * debug build gets a note, and Open falls back to it when it's the only one.
 */
@Composable
private fun ThorKbmCard(state: SettingsState, vm: SettingsViewModel) {
    val isNew = LocalNewBadges.current.state.cardNew(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM)
    Card(
        Modifier.tourTarget(TourSpot.THORKBM)
            .newCard(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM).newCornerDot(isNew, p.accent, p.bg),
    ) {
        // The preview sits beside the details so the whole card fits on the top screen; on a card too narrow for that
        // (a wide look, a big font scale) it goes above them instead of squeezing the text.
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val fontScale = LocalDensity.current.fontScale
            if (maxWidth >= THORKBM_PREVIEW_WIDTH + THORKBM_PREVIEW_GAP + THORKBM_MIN_DETAILS_WIDTH * fontScale) {
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        ThorKbmDetails(state, vm, previewAbove = false)
                    }
                    Spacer(Modifier.width(THORKBM_PREVIEW_GAP))
                    ThorKbmPreview()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) { ThorKbmDetails(state, vm, previewAbove = true) }
            }
        }
    }
}

/** The ThorKBM card's text and buttons, with the preview between the description and the status when [previewAbove]. */
/**
 * Keyboard section, under the ThorKBM card (#43): show or hide ThorKBM's nav bar button, and add or remove the Keyboard
 * tile (the same switch as in Tiles). The nav bar switch only shows while a ThorKBM with plugin mode is listed, since
 * only that one has a nav bar button; otherwise one line says why instead of a disabled switch, which the D-pad would
 * skip. The tile switch always shows: without ThorKBM the tile opens this section to install it.
 */
/** Extras → Keyboard: ThorKBM, its panel toggles and per-app keyboards (#157), whose picker and chooser take over while open. */
@Composable
private fun KeyboardSection(state: SettingsState, vm: SettingsViewModel) {
    val perApp by vm.perAppKeyboard.state.collectAsState()
    val perAppFocus = rememberSwapExcludedFocus()
    DisposableEffect(Unit) {
        vm.perAppKeyboard.refresh()
        onDispose { vm.perAppKeyboard.closeSubViews() }
    }
    when {
        perApp.pickerOpen -> PerAppKeyboardPicker(perApp, vm.perAppKeyboard, perAppFocus)
        perApp.chooser != null -> PerAppKeyboardChooserView(perApp, vm.perAppKeyboard, perAppFocus)
        else -> {
            ThorKbmCard(state, vm)
            ThorKbmPanelToggles(state, vm)
            PerAppKeyboardCard(perApp, vm.perAppKeyboard, perAppFocus)
        }
    }
}

@Composable
private fun ThorKbmPanelToggles(state: SettingsState, vm: SettingsViewModel) {
    val badges = LocalNewBadges.current.state
    SectionHeader(stringResource(R.string.settings_thorkbm_panel_header))
    Card {
        if (state.thorKbmPluginKeys.isNotEmpty()) {
            val isNew = badges.cardNew(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM_NAV)
            val title = stringResource(R.string.settings_thorkbm_nav_title)
            Box(Modifier.newCard(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM_NAV).newCornerDot(isNew, p.accent, p.surface)) {
                SwitchRow(
                    title, stringResource(R.string.settings_thorkbm_nav_desc),
                    PluginNavPrefs.shown(state.thorKbmPluginKeys, state.navHiddenPlugins),
                    vm::setThorKbmNavShown,
                )
                if (isNew) NewBadgeLabel(title)
            }
        } else {
            // Lined up with the switch rows' text.
            Box(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                InfoLine(stringResource(R.string.settings_thorkbm_nav_unavailable), tone = p.textTertiary)
            }
        }
        val tileKey = QuickSettingTileId.KEYBOARD.key
        val tileNew = badges.cardNew(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM_TILE)
        val tileTitle = stringResource(R.string.settings_thorkbm_tile_title)
        Box(Modifier.newCard(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM_TILE).newCornerDot(tileNew, p.accent, p.surface)) {
            SwitchRow(tileTitle, stringResource(R.string.settings_thorkbm_tile_desc), tileKey in state.enabledTiles) {
                vm.setTileEnabled(tileKey, it)
            }
            if (tileNew) NewBadgeLabel(tileTitle)
        }
    }
}

@Composable
private fun ThorKbmDetails(state: SettingsState, vm: SettingsViewModel, previewAbove: Boolean) {
    val status = state.thorKbm
    Row {
        CardTitle(stringResource(R.string.settings_thorkbm_title))
        // Zero-size: the card's corner dot, described for TalkBack.
        if (LocalNewBadges.current.state.cardNew(SettingsCategory.KEYBOARD, NewItems.CARD_THORKBM)) {
            NewBadgeLabel(stringResource(R.string.settings_thorkbm_title))
        }
    }
    CardDesc(stringResource(R.string.settings_thorkbm_desc))
    InfoLine(stringResource(R.string.settings_thorkbm_plugin_note), tone = p.textTertiary)
    if (previewAbove) {
        Spacer(Modifier.height(10.dp))
        ThorKbmPreview()
    }
    Spacer(Modifier.height(10.dp))
    Text(
        status.releaseVersion?.let { stringResource(R.string.settings_thorkbm_installed, it) }
            ?: stringResource(R.string.settings_thorkbm_missing),
        color = if (status.releaseInstalled) p.accent else p.textSecondary,
        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
    )
    status.debugVersion?.let {
        Spacer(Modifier.height(6.dp))
        InfoLine(stringResource(R.string.settings_thorkbm_debug_also, it))
    }
    Spacer(Modifier.height(10.dp))
    // Wraps on a narrow column (Open on GitHub drops to its own row); the D-pad moves across and down between them.
    // The Keyboard tile's gear lands on the first button (#158).
    FlowRow(
        Modifier.jumpTarget(TourSpot.THORKBM),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (!status.releaseInstalled) {
            // Stays pressable while busy (a disabled control drops gamepad focus); installThorKbm ignores repeats.
            SaveClipAction(
                stringResource(if (state.thorKbmBusy) R.string.settings_thorkbm_installing else R.string.settings_thorkbm_install),
                filled = true,
                onClick = vm::installThorKbm,
            )
        }
        if (status.openPackage != null) {
            SaveClipAction(stringResource(R.string.settings_thorkbm_open), filled = status.releaseInstalled, onClick = vm::openThorKbm)
        }
        SaveClipAction(stringResource(R.string.settings_thorkbm_github), filled = false, onClick = vm::openThorKbmGitHub)
    }
    state.thorKbmMessage?.let { Spacer(Modifier.height(10.dp)); InfoLine(it) }
}

/** ThorKBM on the bottom screen, shown whether or not it's installed. Not a focus target. */
@Composable
private fun ThorKbmPreview() {
    // A black frame (the capture's own background) around the screenshot, so its keys and trackpad don't touch the
    // rounded border.
    Box(
        Modifier.size(THORKBM_PREVIEW_WIDTH, THORKBM_PREVIEW_HEIGHT).clip(cardShape())
            .background(THORKBM_PREVIEW_FRAME).padding(THORKBM_PREVIEW_MARGIN),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(R.drawable.thorkbm_preview),
            contentDescription = stringResource(R.string.settings_thorkbm_preview_desc),
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Fit,
        )
    }
}

/**
 * The ThorKBM preview's size (its asset is a 1240x1080 bottom-screen capture), sized so the card fits on the 1080px top
 * screen under the section header, and the narrowest the details column may get (times the font scale) beside it.
 */
private val THORKBM_PREVIEW_HEIGHT = 200.dp
private val THORKBM_PREVIEW_WIDTH = THORKBM_PREVIEW_HEIGHT * (1240f / 1080f)
private val THORKBM_PREVIEW_GAP = 20.dp
/** The frame between the screenshot and the preview's rounded border, in the capture's own black. */
private val THORKBM_PREVIEW_MARGIN = 10.dp
private val THORKBM_PREVIEW_FRAME = Color.Black
private val THORKBM_MIN_DETAILS_WIDTH = 220.dp

/**
 * The TCP SC and ThorKBM cards' controls: the Install button ([filled]) and the "Installed" status pill. Focus is unmistakable on
 * any look: a solid accent fill, a bright outline and a bigger scale.
 */
@Composable
private fun SaveClipAction(text: String, filled: Boolean, onClick: () -> Unit) {
    val f = focusState()
    val shape = controlShape(12.dp)
    val scale by focusScale(f.value, 1.08f, "saveClipScale")
    val bg by focusColor(
        when { f.value -> p.accentFocused; filled -> p.accent; else -> p.accentSoft },
        "saveClipBg",
    )
    val fg = if (f.value || filled) p.onAccent else p.accent
    Box(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(bg)
            .border(if (f.value) 2.5.dp else 1.5.dp, if (f.value) p.textPrimary else p.accent, shape)
            .focusControl(f, onClick)
            .noRippleClickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 11.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(lookLabel(text), color = fg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle())
    }
}

@Composable
private fun QuickLaunchCard(state: SettingsState, vm: SettingsViewModel, dock: AppDockUi) {
    Card(Modifier.tourTarget(TourSpot.QUICK_LAUNCH)) {
        CardTitle(stringResource(R.string.settings_quick_launch))
        CardDesc(stringResource(R.string.settings_quick_launch_desc))
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            state.quickLaunchComponent?.takeIf { state.quickLaunchLabel != null }?.let { cn ->
                Image(TileIcon.App(cn).painter(), null, Modifier.size(32.dp))
                Spacer(Modifier.width(12.dp))
            }
            Text(state.quickLaunchLabel ?: stringResource(R.string.settings_no_app_chosen), color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AccentButton(stringResource(R.string.settings_choose_app), onClick = vm::openAppPicker)
            if (state.quickLaunchLabel != null) AccentButton(stringResource(R.string.settings_clear), onClick = vm::clearQuickLaunch)
        }
        // Dock apps open with these too, so they show for a dock-only setup as well (#115).
        if (AppDockSlots.showLaunchOptions(state.quickLaunchLabel != null, dock.enabled, dock.keys)) {
            Spacer(Modifier.height(10.dp))
            CardDesc(stringResource(R.string.settings_open_on))
            QuickLaunchDisplay.entries.forEach { d ->
                RadioRow(stringResource(d.labelRes), state.quickLaunchDisplay == d) { vm.setQuickLaunchDisplay(d) }
            }
            Spacer(Modifier.height(10.dp))
            CardDesc(stringResource(R.string.settings_after_launch))
            QuickLaunchAfter.entries.forEach { a ->
                RadioRow(stringResource(a.labelRes), state.quickLaunchAfter == a) { vm.setQuickLaunchAfter(a) }
            }
            val after = state.quickLaunchAfter
            if (after.effectiveFor(state.quickLaunchDisplay) != after) {
                CardDesc(stringResource(R.string.settings_after_launch_keep_open_note))
            } else if (after == QuickLaunchAfter.REOPEN) {
                CardDesc(stringResource(R.string.settings_after_launch_reopen_note))
            }
        }
    }
}

@Composable
private fun AppPicker(state: SettingsState, vm: SettingsViewModel) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.settings_choose_an_app), color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        AccentButton(stringResource(R.string.settings_back), onClick = vm::closeAppPicker)
    }
    Spacer(Modifier.height(6.dp))
    if (state.apps.isEmpty()) {
        CardDesc(stringResource(R.string.settings_loading))
    } else {
        Card {
            state.apps.forEach { app ->
                RadioRow(app.label, selected = false) { vm.pickApp(app.component) }
            }
        }
    }
}

// ---- Quick Toggles ----

@Composable
private fun QuickToggles(
    state: SettingsState,
    vm: SettingsViewModel,
    scroll: ScrollState,
    viewport: () -> Rect,
    onJump: (PaneJump) -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    SwitchCard(
        stringResource(R.string.settings_hide_tile_labels),
        stringResource(R.string.settings_hide_tile_labels_desc),
        state.hideTileLabels, vm::setHideTileLabels,
        Modifier.tourTarget(TourSpot.TILE_LABELS),
    )
    SectionHeader(stringResource(R.string.settings_order), Modifier.tourTarget(TourSpot.TILE_ORDER))
    OrderCard(
        modifier = Modifier.tourTarget(TourSpot.TILE_ORDER),
        items = state.orderedEnabledTiles,
        description = stringResource(R.string.settings_tile_order_desc),
        label = { QuickSettingTileId.fromKey(it)?.let { id -> stringResource(id.labelRes) } ?: it },
        leading = { key -> QuickSettingTileId.fromKey(key)?.let { QuickToggleIcon(state, it) } },
        onCommit = vm::reorderTiles,
        scroll = scroll,
        viewport = viewport,
    )
    TileCategory.entries.forEach { cat ->
        SectionHeader(stringResource(cat.titleRes), Modifier.tourTarget(TourSpot.TILE_PICKER))
        Card(Modifier.tourTarget(TourSpot.TILE_PICKER)) {
            QuickSettingTileId.entries.filter { it.category == cat }.forEach { tile ->
                val checked = tile.key in state.enabledTiles
                // A tile new in this update carries a "new" bubble until its row gets focus or a touch.
                val newCard = NewItems.TILE_CARDS[tile.key]
                val isNew = newCard != null && LocalNewBadges.current.state.cardNew(SettingsCategory.QUICK_TOGGLES, newCard)
                val label = stringResource(tile.labelRes)
                // A tile with its own settings elsewhere (#158): a gear, shown while the row has focus (D-pad Right
                // reaches it, Left goes back), and a long press on the row, both jump there.
                val settingsJump = tileSettingsJump(tile)
                val rowFocus = remember { FocusRequester() }
                val gearFocus = remember { FocusRequester() }
                var rowFocused by remember { mutableStateOf(false) }
                var gearFocused by remember { mutableStateOf(false) }
                Box(
                    (if (newCard != null) Modifier.newCard(SettingsCategory.QUICK_TOGGLES, newCard) else Modifier)
                        .then(if (tile == QuickSettingTileId.SWAP_SCREENS) Modifier.jumpTarget(TourSpot.SWAP_SCREENS_TILE) else Modifier)
                        .then(
                            if (settingsJump == null) Modifier else Modifier.focusRequester(rowFocus)
                                // hasFocus: the row, its switch or the gear inside it.
                                .onFocusChanged { rowFocused = it.hasFocus }
                                .onPreviewKeyEvent { e ->
                                    if (e.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                                    when (e.key) {
                                        // Consumed on the gear too, so Right doesn't go on to the switch.
                                        Key.DirectionRight -> gearFocused || runCatching { gearFocus.requestFocus() }.isSuccess
                                        Key.DirectionLeft -> gearFocused && runCatching { rowFocus.requestFocus() }.isSuccess
                                        else -> false
                                    }
                                },
                        )
                        .newCornerDot(isNew, p.accent, p.surface),
                ) {
                    FocusRow(
                        selected = false,
                        onClick = { vm.setTileEnabled(tile.key, !checked) },
                        onLongClick = settingsJump?.let { j ->
                            {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onJump(j)
                            }
                        },
                    ) {
                        QuickToggleIcon(state, tile)
                        Spacer(Modifier.width(14.dp))
                        Text(label, color = p.textPrimary, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (isNew) NewBadgeLabel(label)
                        if (settingsJump != null) {
                            Spacer(Modifier.width(8.dp))
                            TileSettingsGearSlot(
                                visible = tileGearVisible(rowFocused, gearFocused),
                                tileLabel = label,
                                modifier = Modifier.focusRequester(gearFocus).onFocusChanged { gearFocused = it.isFocused },
                            ) { onJump(settingsJump) }
                            Spacer(Modifier.width(12.dp))
                        }
                        AccentSwitch(checked) { vm.setTileEnabled(tile.key, it) }
                    }
                }
            }
        }
    }
}

/**
 * A quick toggle's icon as the overlay draws it: the overlay look's tile chrome and tint, and the dark / light art for
 * its theme, so it changes along with the look. (Its on / off state isn't shown; this is a settings row.)
 */
@Composable
private fun QuickToggleIcon(state: SettingsState, tile: QuickSettingTileId) {
    OverlayLookScope(state) {
        TccIconButton(
            icon = tile.icon,
            label = stringResource(tile.labelRes),
            circleSize = 34.dp,
            showLabel = false,
        )
    }
}

/**
 * A drag-and-drop order list (touch: handle or long-press; gamepad: A to pick up, D-pad, A to drop). [items] are
 * keys; [label] names each row and [note] adds an optional second line. [onCommit] receives the new order.
 */
@Composable
private fun OrderCard(
    items: List<String>,
    description: String,
    label: @Composable (String) -> String,
    note: @Composable (String) -> String? = { null },
    /** Optional icon drawn before each row's name. */
    leading: (@Composable (String) -> Unit)? = null,
    onCommit: (List<String>) -> Unit,
    scroll: ScrollState,
    viewport: () -> Rect,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val reorder = remember(scroll) { ReorderListState(items, scope, scroll, viewport) }
    reorder.onCommit = onCommit
    LaunchedEffect(items) { reorder.sync(items) }
    Card(modifier) {
        CardDesc(description)
        Spacer(Modifier.height(6.dp))
        OrderList(reorder, label, note, leading)
    }
}

/**
 * The rows of an order list over [reorder] (Button Order, Tiles, the App dock #104). With [onOpen], A or a tap on a
 * row opens it instead of picking it up, and the row's handle takes focus: A on the handle picks the row up, the
 * D-pad moves it, A drops it. [trailing] adds controls before the handle; [focusOf] lets the caller move focus to a row.
 */
@Composable
internal fun OrderList(
    reorder: ReorderListState,
    label: @Composable (String) -> String,
    note: @Composable (String) -> String? = { null },
    leading: (@Composable (String) -> Unit)? = null,
    onOpen: ((String) -> Unit)? = null,
    trailing: (@Composable (String) -> Unit)? = null,
    focusOf: ((String) -> FocusRequester)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(ORDER_ROW_SPACING)) {
        reorder.items.forEachIndexed { index, k ->
            key(k) {
                OrderRow(
                    index, k, label(k), note(k), reorder, leading?.let { { it(k) } },
                    onOpen = onOpen?.let { { it(k) } },
                    trailing = trailing?.let { { it(k) } },
                    focusRequester = focusOf?.invoke(k),
                )
            }
        }
    }
}

private val ORDER_ROW_SPACING = 4.dp

@Composable
private fun OrderRow(
    index: Int,
    key: String,
    label: String,
    note: String?,
    reorder: ReorderListState,
    leading: (@Composable () -> Unit)? = null,
    onOpen: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    focusRequester: FocusRequester? = null,
) {
    val f = focusState()
    // With onOpen, the handle is its own control and does the pick up / drop.
    val handleFocus = focusState()
    val grabFocused = if (onOpen != null) handleFocus.value else f.value
    val rowFocused = f.value || handleFocus.value
    val lifted = reorder.isLifted(key)
    val grabbed = reorder.grabbed == key
    val shape = controlShape(12.dp)
    val scale by focusScale(lifted || rowFocused, if (lifted) 1.03f else 1.015f, "orderScale")
    val bg by focusColor(if (lifted || rowFocused) p.surfaceHigh else Color.Transparent, "orderBg")
    val spacingPx = with(LocalDensity.current) { ORDER_ROW_SPACING.toPx() }
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val bring = remember { BringIntoViewRequester() }
    val rowCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val handleCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    // Losing focus while picked up (e.g. touch elsewhere) drops the tile where it is.
    LaunchedEffect(grabFocused) { if (!grabFocused && reorder.grabbed == key) reorder.drop() }

    fun begin(coords: LayoutCoordinates?, local: Offset) {
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        reorder.startDrag(key, coords?.localToRoot(local)?.y ?: 0f)
    }

    Row(
        Modifier.fillMaxWidth()
            .onSizeChanged { reorder.slotPx = it.height + spacingPx }
            .zIndex(if (lifted) 1f else 0f)
            .graphicsLayer {
                translationY = reorder.translationOf(key)
                scaleX = scale; scaleY = scale
                shadowElevation = if (lifted) 10.dp.toPx() else 0f
                this.shape = shape
            }
            .onGloballyPositioned { rowCoords[0] = it }
            .bringIntoViewRequester(bring)
            .clip(shape).background(bg)
            .then(
                when {
                    grabbed -> Modifier.border(2.dp, p.accent, shape)
                    rowFocused -> Modifier.border(1.5.dp, p.accent, shape)
                    else -> Modifier
                },
            )
            .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
            .onKeyEvent { e ->
                if (!grabbed || e.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionUp, Key.DirectionDown -> {
                        reorder.moveGrabbed(up = e.key == Key.DirectionUp)
                        scope.launch { bring.bringIntoView() }
                        true
                    }
                    Key.Back, Key.ButtonB, Key.Escape -> { reorder.drop(); true }
                    else -> false
                }
            }
            .focusControl(f) {
                when {
                    onOpen != null -> onOpen()
                    grabbed -> reorder.drop()
                    else -> reorder.grab(key)
                }
            }
            .then(if (onOpen != null) Modifier.noRippleClickable(onClick = onOpen) else Modifier)
            .pointerInput(key) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { begin(rowCoords[0], it) },
                    onDrag = { change, amount -> change.consume(); reorder.dragBy(amount.y) },
                    onDragEnd = reorder::endDrag,
                    onDragCancel = reorder::endDrag,
                )
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("${index + 1}", color = p.textTertiary, fontSize = 13.sp, style = tccTextStyle(), modifier = Modifier.width(26.dp))
        leading?.let { it(); Spacer(Modifier.width(12.dp)) }
        Column(Modifier.weight(1f)) {
            Text(lookLabel(label), color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
            if (note != null) Text(note, color = p.textTertiary, fontSize = 12.sp)
        }
        trailing?.let { Spacer(Modifier.width(8.dp)); it(); Spacer(Modifier.width(8.dp)) }
        Icon(
            Icons.Rounded.DragHandle,
            contentDescription = stringResource(R.string.settings_drag_to_reorder),
            tint = if (lifted || grabFocused || (onOpen == null && f.value)) p.accent else p.textTertiary,
            modifier = Modifier.size(36.dp)
                .onGloballyPositioned { handleCoords[0] = it }
                .then(
                    if (onOpen != null) {
                        Modifier.clip(CircleShape)
                            .background(if (handleFocus.value || grabbed) p.accentSoft else Color.Transparent)
                            .focusControl(handleFocus) { if (grabbed) reorder.drop() else reorder.grab(key) }
                    } else Modifier,
                )
                .pointerInput(key) {
                    detectDragGestures(
                        onDragStart = { begin(handleCoords[0], it) },
                        onDrag = { change, amount -> change.consume(); reorder.dragBy(amount.y) },
                        onDragEnd = reorder::endDrag,
                        onDragCancel = reorder::endDrag,
                    )
                }
                .padding(6.dp),
        )
    }
}

// ---- Nav Bar ----

@Composable
private fun NavBarSettings(state: SettingsState, vm: SettingsViewModel, scroll: ScrollState, viewport: () -> Rect) {
    if (state.appPickerOpen) {
        AppPicker(state, vm)
        return
    }
    // App dock (#104): re-read on entry (an app may be gone since); leaving the section closes its picker.
    val dock by vm.appDock.state.collectAsState()
    val dockFocus = rememberAppDockFocus()
    DisposableEffect(Unit) {
        vm.appDock.refresh()
        onDispose { vm.appDock.closePicker() }
    }
    if (dock.pickerOpen) {
        AppDockPicker(dock, vm.appDock, dockFocus)
        return
    }
    SectionHeader(stringResource(R.string.settings_button_order), Modifier.tourTarget(TourSpot.BUTTON_ORDER))
    OrderCard(
        modifier = Modifier.tourTarget(TourSpot.BUTTON_ORDER),
        items = state.navOrder,
        description = stringResource(R.string.settings_button_order_desc),
        label = { key ->
            val button = NavBarButton.fromKey(key)
            if (button == NavBarButton.LAUNCH && state.quickLaunchLabel != null && state.quickLaunchShowApp) {
                state.quickLaunchLabel
            } else {
                button?.let { stringResource(it.labelRes) } ?: key
            }
        },
        note = { key ->
            when (NavBarButton.fromKey(key)) {
                NavBarButton.MODE -> stringResource(R.string.settings_nav_note_mode)
                NavBarButton.TASK -> stringResource(R.string.settings_nav_note_task)
                NavBarButton.LAUNCH ->
                    stringResource(if (state.quickLaunchLabel == null) R.string.settings_nav_note_launch_hidden else R.string.settings_quick_launch)
                NavBarButton.SETTINGS -> stringResource(R.string.settings_nav_note_settings)
                NavBarButton.APP -> stringResource(R.string.settings_nav_note_app)
                null -> null
            }
        },
        onCommit = vm::reorderNavBar,
        scroll = scroll,
        viewport = viewport,
    )
    SwitchCard(
        stringResource(R.string.settings_nav_hide_labels),
        stringResource(R.string.settings_nav_hide_labels_desc),
        state.navHideLabels, vm::setNavHideLabels,
    )
    SwitchCard(
        stringResource(R.string.settings_nav_swap_screens_button),
        stringResource(R.string.settings_nav_swap_screens_button_desc),
        state.navSwapScreensButton, vm::setNavSwapScreensButton,
        Modifier.jumpTarget(TourSpot.SWAP_SCREENS_NAV_BUTTON),
    )
    AppDockCard(dock, vm.appDock, dockFocus, scroll, viewport)
    SectionHeader(stringResource(R.string.settings_quick_launch), Modifier.tourTarget(TourSpot.QUICK_LAUNCH))
    QuickLaunchCard(state, vm, dock)
    SwitchCard(
        stringResource(R.string.settings_show_app_on_launch),
        stringResource(R.string.settings_show_app_on_launch_desc),
        state.quickLaunchShowApp, vm::setQuickLaunchShowApp,
        Modifier.tourTarget(TourSpot.QUICK_LAUNCH),
    )
}

// ---- Appearance ----

@Composable
private fun Appearance(
    state: SettingsState,
    vm: SettingsViewModel,
    gradientsFocus: FocusRequester,
    openGradients: () -> Unit,
    onJump: (PaneJump) -> Unit,
) {
    Card(Modifier.tourTarget(TourSpot.OVERLAY_THEME)) {
        CardTitle(stringResource(R.string.settings_overlay_theme))
        Spacer(Modifier.height(6.dp))
        listOf(
            1 to R.string.settings_theme_follow_system, 3 to R.string.settings_theme_light, 4 to R.string.settings_theme_dark,
        ).forEach { (mode, label) ->
            RadioRow(stringResource(label), state.themeMode == mode) { vm.setThemeMode(mode) }
        }
    }
    BackgroundImageCard(state, vm, onJump)
    GradientsCard(state, vm, gradientsFocus, openGradients, onJump)
    SectionHeader(stringResource(R.string.settings_overlay_look))
    Card { CardDesc(stringResource(R.string.settings_overlay_look_moved)) }
    SwitchCard(
        stringResource(R.string.settings_companion_follow_look),
        stringResource(R.string.settings_companion_follow_look_desc),
        state.companionFollowLook, vm::setCompanionFollowLook,
        Modifier.tourTarget(TourSpot.FOLLOW_LOOK),
    )
    SwitchCard(
        stringResource(R.string.settings_rgb_accent),
        stringResource(R.string.settings_rgb_accent_desc),
        state.rgbAccentSync, vm::setRgbAccentSync,
        Modifier.tourTarget(TourSpot.RGB_ACCENT),
    )
    SwitchCard(
        stringResource(R.string.settings_os_monet_led),
        stringResource(R.string.settings_os_monet_led_desc),
        state.osMonetFromLed, vm::setOsMonetFromLed,
        Modifier.tourTarget(TourSpot.SYSTEM_COLORS),
    )
}

/**
 * The panel's background image (#61): one picture behind every look, built-in or custom, with each look's backdrop as
 * its backup. Choose (or change) opens the system file picker; Remove goes back to the backdrop.
 */
@Composable
private fun BackgroundImageCard(state: SettingsState, vm: SettingsViewModel, onJump: (PaneJump) -> Unit) {
    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.importBackgroundImage(uri) }
    val image = state.backgroundImage
    // Remove disappears once pressed; focus goes to Choose instead of falling to the screen's first control.
    val chooseFocus = remember { FocusRequester() }
    Card(Modifier.tourTarget(TourSpot.BACKGROUND_IMAGE)) {
        CardTitle(stringResource(R.string.settings_background_image))
        CardDesc(stringResource(R.string.settings_background_image_desc))
        if (image != null) {
            InfoLine(
                stringResource(
                    if (image.animated) R.string.settings_background_image_current_animated else R.string.settings_background_image_current,
                    image.fileName,
                ),
            )
            // One source at a time (#64): say so when a gradient is showing instead of the stored image.
            state.gradients.firstOrNull { it.id == state.activeGradientId }?.let { g ->
                InfoLine(stringResource(R.string.settings_background_image_not_showing, g.name.ifBlank { stringResource(R.string.gradient_unnamed) }), p.textTertiary)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            // The Background image tile's gear lands here (#158).
            Box(Modifier.focusRequester(chooseFocus).jumpTarget(TourSpot.BACKGROUND_IMAGE)) {
                Chip(stringResource(if (image == null) R.string.settings_background_image_choose else R.string.settings_background_image_change)) {
                    launcher.launch(BackgroundImageRules.MIME_TYPES)
                }
            }
            if (image != null) Chip(stringResource(R.string.settings_background_image_remove)) {
                vm.removeBackgroundImage()
                runCatching { chooseFocus.requestFocus() }
            }
        }
        // The image is the background but the panel's tile hides it (#78). The gradient card says so for a gradient.
        if (image != null && !state.backgroundTileOn &&
            GradientLibrary.showing(state.activeGradientId, state.gradients, hasImage = true) == GradientLibrary.Showing.IMAGE
        ) {
            BackgroundTileOffHint {
                vm.turnOnBackgroundTile()
                runCatching { chooseFocus.requestFocus() }
            }
        }
        state.backgroundMessage?.let { InfoLine(it, p.accent) }
        // GIFs and animated WebP are Experimental: the link opens that section on the switch, the tour's way.
        if (!state.animatedBackgrounds) {
            FocusRow(selected = false, onClick = { onJump(PaneJump(SettingsCategory.EXPERIMENTAL, TourSpot.ANIMATED_BACKGROUNDS)) }) {
                Text(stringResource(R.string.settings_background_image_animated_link), color = p.accent, fontSize = 14.sp, style = tccTextStyle())
            }
        }
    }
}

/**
 * "Create your own animated background" (#67): the way into the gradient library, with what's showing now. Use my image
 * instead (while a gradient shows and an image is stored) disappears once pressed; focus goes to Open gradients.
 * [openFocus] is where focus lands back from the library.
 */
@Composable
private fun GradientsCard(
    state: SettingsState,
    vm: SettingsViewModel,
    openFocus: FocusRequester,
    openGradients: () -> Unit,
    onJump: (PaneJump) -> Unit,
) {
    val active = state.gradients.firstOrNull { it.id == state.activeGradientId }
    Card(Modifier.tourTarget(TourSpot.GRADIENTS)) {
        CardTitle(stringResource(R.string.settings_gradients))
        CardDesc(stringResource(R.string.settings_gradients_desc))
        when {
            active != null -> InfoLine(
                stringResource(R.string.settings_gradients_showing, active.name.ifBlank { stringResource(R.string.gradient_unnamed) }),
                p.accent,
            )
            state.gradients.isNotEmpty() -> InfoLine(
                pluralStringResource(R.plurals.settings_gradients_count, state.gradients.size, state.gradients.size),
            )
        }
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.focusRequester(openFocus)) {
                Chip(stringResource(R.string.settings_gradients_open), onClick = openGradients)
            }
            if (GradientLibrary.canUseImage(state.activeGradientId, state.gradients, state.backgroundImage != null)) {
                Chip(stringResource(R.string.settings_gradients_use_image)) {
                    vm.useBackgroundImage()
                    runCatching { openFocus.requestFocus() }
                }
            }
        }
        // A gradient is the background but the panel's tile hides it (#78).
        if (active != null && GradientLibrary.hiddenByTile(state.activeGradientId, state.gradients, state.backgroundImage != null, state.backgroundTileOn)) {
            BackgroundTileOffHint {
                vm.turnOnBackgroundTile()
                runCatching { openFocus.requestFocus() }
            }
        }
        // Gradient motion is Experimental: the link opens that section on the switch, like the image card's.
        if (!state.animatedBackgrounds) {
            FocusRow(selected = false, onClick = { onJump(PaneJump(SettingsCategory.EXPERIMENTAL, TourSpot.ANIMATED_BACKGROUNDS)) }) {
                Text(stringResource(R.string.settings_gradients_animated_link), color = p.accent, fontSize = 14.sp, style = tccTextStyle())
            }
        }
    }
}

// ---- Experimental ----

@Composable
private fun Experimental(state: SettingsState, vm: SettingsViewModel) {
    SwitchCard(
        stringResource(R.string.settings_animated_backgrounds),
        stringResource(R.string.settings_animated_backgrounds_desc),
        state.animatedBackgrounds, vm::setAnimatedBackgrounds,
        // Where Appearance's link lands.
        Modifier.jumpTarget(TourSpot.ANIMATED_BACKGROUNDS),
    )
    // What moving backgrounds cost (#80), right under the switch.
    BackgroundPerformanceCard()
}

// ---- Diagnostics ----

@Composable
private fun Diagnostics(state: SettingsState, vm: SettingsViewModel) {
    Card(Modifier.tourTarget(TourSpot.PRIVILEGED)) {
        CardTitle(stringResource(R.string.settings_privileged_layer))
        CardDesc(stringResource(R.string.settings_privileged_layer_desc))
        Spacer(Modifier.height(10.dp))
        AccentButton(stringResource(if (state.diagnosticsRunning) R.string.settings_running else R.string.settings_run_check), enabled = !state.diagnosticsRunning, onClick = vm::runDiagnostics)
        if (state.diagnostics.isNotEmpty()) Spacer(Modifier.height(12.dp))
        state.diagnostics.forEach { row ->
            val (mark, tone) = when (row.ok) {
                true -> stringResource(R.string.diag_pass) to p.success
                false -> stringResource(R.string.diag_fail) to p.danger
                else -> stringResource(R.string.diag_info) to p.textTertiary
            }
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
                Text(mark, color = tone, fontSize = 12.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, modifier = Modifier.width(48.dp))
                Column {
                    Text(row.text, color = p.textPrimary, fontSize = 13.sp)
                    // Why a check failed (#133), so it can be read off the screen or sent in the report.
                    row.detail?.let { Text(it, color = p.textTertiary, fontSize = 12.sp) }
                }
            }
        }
        if (state.diagnostics.isNotEmpty() && !state.diagnosticsRunning) {
            Spacer(Modifier.height(12.dp))
            CardDesc(stringResource(R.string.settings_diag_report_desc))
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AccentButton(stringResource(R.string.settings_diag_copy_report), onClick = vm::copyDiagnosticsReport)
                AccentButton(stringResource(R.string.settings_diag_open_issue), onClick = vm::openDiagnosticsIssue)
            }
        }
    }
}
