package jr.brian.commandpannel.ui.overlay

import android.content.ComponentName
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtKeepState
import jr.brian.commandpannel.system.DockApp
import jr.brian.commandpannel.system.FanControl
import jr.brian.commandpannel.system.NavBarButton
import jr.brian.commandpannel.system.OverlayLayout
import jr.brian.commandpannel.system.PanelBackground
import jr.brian.commandpannel.system.SystemShadeUiState
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.theme.CustomLook
import jr.brian.commandpannel.ui.theme.TccUiLook

/**
 * Everything the overlay renders. Phase 3 fills it with sample values that match the stock screenshots; phase 4
 * wires each field to its real source (Settings observers, telemetry, audio, etc.).
 */
data class OverlayUiState(
    val clock: String = "9:58",
    val wifiLevel: Int = 3,          // 0..3, -1 hides
    val bluetoothOn: Boolean = false,
    val netSpeed: String = "7.3KB/S",
    val batteryPercent: Int = 35,
    val charging: Boolean = false,
    val batteryEstimate: String? = null,   // fork feature: time-to-empty/full after the %
    val hideNetSpeed: Boolean = false,     // fork feature: hide the status-bar download speed
    val mediaControls: Boolean = false,    // fork feature: previous / play-pause / next centered in the status bar (#88)
    val musicActive: Boolean = false,      // something is playing, so the media control shows Pause
    val hideTileLabels: Boolean = false,   // fork feature: quick-toggle tiles show icons only

    val displayMode: Int = 0,        // 0 dual, 1 top only, 2 bottom only
    val focusLockTitle: String = "Top screen",
    val focusLock: Int = 1,          // screen_focus_lock
    val performanceMode: Int = 0,
    val fanMode: Int = 1,            // 0/1/4/5/6
    val fanSpeed: Int = 25000,
    /** The custom fan slider's `fan_speed` range, from FanProvider (fallback until it's read). */
    val fanSpeedRange: IntRange = FanControl.FALLBACK_SPEED_RANGE,
    val controllerStyle: Int = 1,    // temp_abxy_layout_mode
    val triggerMode: Int = 2,        // trigger_input_mode: 0 digital, 1 analog, 2 both

    val dualBrightness: Float = 0.5f,
    val topBrightness: Float = 0.5f,
    val bottomBrightness: Float = 0.5f,
    val topVolume: Float = 0.5f,
    val bottomVolume: Float = 0.73f,
    /** Where the Dual Screen volume slider was last left; it moves both screens' volume together. */
    val dualVolume: Float = 0.5f,

    val is120Hz: Boolean = false,
    val fps: Int = 49,
    /** The FPS is the compositor's count of all frames on both screens (no per-game reading); the panel labels it. */
    val fpsCompositor: Boolean = false,

    val tempC: Int = 60,
    val fanPercent: Int = 24,
    val cpuGhz: Float = 1.84f,
    val cpuFraction: Float = 0.58f,
    val gpuMhz: Int = 401,
    val gpuFraction: Float = 0.70f,
    /** Net battery power magnitude in watts; [powerCharging] says whether it flows in (charging) or out. */
    val powerW: Float = 4.0f,
    val powerFraction: Float = 0.16f,  // 4 W of the 0..25 W scale
    val powerCharging: Boolean = false,
    val ramGb: Float = 7.0f,
    val ramFraction: Float = 0.62f,

    val themeMode: Int = 4,          // tcc_theme_mode: 1 system, 3 light, 4 dark
    val suppressBottomTip: Boolean = false,
    val quickLaunchLabel: String? = null,  // fork feature: null = no Launch nav button
    /** Quick Launch app shown on its nav button (icon + name); null keeps the stock "Launch" glyph and label. */
    val quickLaunchApp: ComponentName? = null,
    /** Nav bar button order (companion Nav Bar section). */
    val navOrder: List<NavBarButton> = NavBarButton.entries,
    /** The app dock switch (#103, `app_dock_enabled`). */
    val dockEnabled: Boolean = false,
    /** Nav bar buttons show icons only (#108, `nav_bar_hide_labels`). */
    val navHideLabels: Boolean = false,
    /** The Screen mode tab shows a Swap screens button (#143, `nav_swap_screens_button`). */
    val swapScreensButton: Boolean = false,
    /** Swap Screens can run (root, dual); otherwise its tile and button are grayed out but still say why on a press. */
    val swapScreensAvailable: Boolean = true,
    /** Dock apps show icons only (#108, `app_dock_hide_labels`). */
    val dockHideLabels: Boolean = false,
    /**
     * The swipe hints' seen flags (#114, [PanelHints.Hint]). True by default, so previews and the Theme Studio never
     * peek; the repository reads the prefs.
     */
    val ctSwipeHintSeen: Boolean = true,
    val dockSwipeHintSeen: Boolean = true,
    val shadeSwipeHintSeen: Boolean = true,
    /** The app dock's apps in order (#103, `app_dock_apps`); missing apps keep their slot with a null label. */
    val dockApps: List<DockApp> = emptyList(),
    /** Installed Panel plugins, one nav button each (empty hides them). Filled by the service, not the repository. */
    val panelPlugins: List<PanelPluginButton> = emptyList(),
    val tiles: List<QuickTile> = QuickTile.STOCK_DEFAULTS,
    val tilePage: Int = 0,
    val layout: OverlayLayout = OverlayLayout.DEFAULT,
    val look: TccUiLook = TccUiLook.DEFAULT,
    /** The active Theme Studio look (overrides on top of [look]), or null for a built-in look. */
    val customLook: CustomLook? = null,
    /** The active background (#61 image, or #64 gradient), shown on any look; null for the look's backdrop. */
    val background: PanelBackground? = null,
    /**
     * Experimental Animated backgrounds (#61): an animated image plays only while this is on (else its first frame);
     * a gradient moves only while it's on (else it's still, #64).
     */
    val animatedBackgrounds: Boolean = false,
    /** The Background image tile (#58): false shows the look's backdrop instead of the image. */
    val backgroundImageOn: Boolean = true,
    /** When set, overrides the overlay palette accent with the Thor's ambient-LED color (fork feature, inverted). */
    val accentOverride: Int? = null,
    /** The nav tab to open on (persisted across overlay open/close, like the stock `current_navigation_interface_name`). */
    val navTab: OverlayTab = OverlayTab.SETTINGS,
    /** The first-run onboarding's current step, or null when it isn't running (always null in previews). */
    val onboardingStep: OverlayOnboardingStep? = null,
    /** "Swipe to ClusterTune" (#97): the panel pages sideways to ClusterTune ([ClusterTunePageModel.pagerOn]). */
    val clusterTuneSwipe: Boolean = false,
    /** "System Shade" (#116): the panel gets a page left of main ([PanelPageModel.shadeOn]). */
    val systemShade: Boolean = false,
    /** The ClusterTune tile is in the roster, so the repository reads ClusterTune. */
    val clusterTuneInUse: Boolean = false,
    /** What the ClusterTune page shows. */
    val clusterTune: ClusterTuneUi = ClusterTuneUi(),
    /** A profile change (page or tile) is in flight; further taps are ignored until it's done. */
    val clusterTuneBusy: Boolean = false,
    /** The ClusterTune page's keep-or-revert guard (#98). */
    val clusterTuneKeep: CtKeepState = CtKeepState.Idle,
    /** "Allow lower limits" (#98): the max sliders go below about half of stock. */
    val clusterTuneAllowLower: Boolean = false,
    /**
     * The System Shade page (#117): its switches, notification access, notifications and media card. Images are ids
     * for [OverlayActions.shadeImage], never bitmaps, so this compares cheaply.
     */
    val shade: SystemShadeUiState = SystemShadeUiState(),
)

/** A quick-settings tile: its icon (stock drawable or Material vector) and the title for its current value. */
data class QuickTile(
    val id: String,
    val icon: TileIcon,
    val title: String,
    val active: Boolean = false,
    /** Grayed out and does nothing when pressed (the Background image tile on a look without an image). */
    val unavailable: Boolean = false,
    /** Grayed out but still pressable, so the press can explain why (the ClusterTune tile, #96). */
    val pressWhenUnavailable: Boolean = false,
) {
    companion object {
        private fun stock(name: String) = TileIcon.Stock(name)
        val STOCK_DEFAULTS = listOf(
            QuickTile("focus_lock", stock("ic_screen_focus_lock_mode"), "Top screen"),
            QuickTile("performance", stock("ic_qs_performance"), "Standard\nPerformance"),
            QuickTile("fan", stock("ic_qs_fan_control"), "Quiet Mode", active = true),
            QuickTile("clear_memory", stock("ic_qs_clean"), "Clean\nMemory"),
            QuickTile("controller", stock("ic_qs_controller_style"), "Standard\nStyle"),
            QuickTile("charging_sep", stock("ic_qs_charging_separation"), "Direct Power\nSupply"),
            QuickTile("vibration", stock("ic_qs_vibrate"), "Vibration", active = true),
            QuickTile("ambient_led", stock("ic_qs_ambient_light"), "Ambient LED", active = true),
            QuickTile("force_landscape", stock("ic_landscape"), "Force\nLandscape"),
            QuickTile("theme", stock("ic_qs_theme_mode"), "Dark Theme", active = true),
        )
    }
}

enum class OverlayTab { MODE, SETTINGS }
