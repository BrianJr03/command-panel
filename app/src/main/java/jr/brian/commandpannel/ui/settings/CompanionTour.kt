package jr.brian.commandpannel.ui.settings

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.components.GamepadGlyph
import jr.brian.commandpannel.ui.components.OnboardingBackHandler
import jr.brian.commandpannel.ui.components.GamepadButton
import jr.brian.commandpannel.ui.components.onboardingControls
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.lookLabel
import jr.brian.commandpannel.ui.theme.tccDisplayTextStyle
import jr.brian.commandpannel.ui.theme.tccTextStyle
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The companion tour: a guided walk through every settings section on the real screen. Each step selects its section,
 * scrolls the pane to the part it describes, dims everything else and moves a spotlight (with a pulsing accent ring)
 * and a callout card onto it. Gamepad ([onboardingControls]): A next, B back (exits on the first step), Y skip. Touch
 * uses the callout's buttons.
 */

/** A region the tour can spotlight. [inPane] regions live in the scrolling content pane (the rest are on the rail). */
internal enum class TourSpot(val inPane: Boolean = true) {
    RAIL(false),
    /** The header of the group holding the selected section. */
    RAIL_GROUP(false),
    RAIL_GENERAL(false), RAIL_NAV_BAR(false), RAIL_TILES(false), RAIL_APPEARANCE(false), RAIL_THEMES(false), RAIL_STUDIO(false), RAIL_REPLAY(false), RAIL_KEYBOARD(false), RAIL_PER_APP(false), RAIL_CLUSTERTUNE(false), RAIL_SYSTEM_SHADE(false), RAIL_DIAGNOSTICS(false), RAIL_EXPERIMENTAL(false),
    REPLACE_STOCK, OVERLAY_EXTRAS, SHOW_NEW_DOTS, BACKUP, UPDATES, PREVIEW,
    /** General's last card, Crash reports. */
    CRASH_REPORTS,
    /** The Replay Studio card that leads Replay, with the "Play on the recorded screen" card under it. */
    REPLAY_STUDIO, REPLAY, SAVE_CLIP,
    /** Replay's on / off switch card, where the Replay Buffer tile's gear lands (#158). */
    REPLAY_BUFFER_SWITCH,
    THORKBM,
    /** The ClusterTune section's main card (#95). */
    CLUSTERTUNE_SECTION,
    /** The System Shade section's main card (#118). */
    SYSTEM_SHADE_SECTION,
    BUTTON_ORDER, QUICK_LAUNCH,
    /** Nav Bar's App dock header and card (#104, #109). */
    APP_DOCK_CARD,
    TILE_LABELS, TILE_ORDER, TILE_PICKER,
    /** General's Swap Screens card, the apps it leaves alone (#144). */
    SWAP_SCREENS_EXCLUDED,
    /** Per-app's Per-app keyboard card (#157, moved from Keyboard in #160). */
    PER_APP_KEYBOARD,
    /** Per-app's Per-app refresh rate card (#162). */
    PER_APP_REFRESH,
    /** Tiles' Swap Screens row and Nav Bar's Swap screens button switch, where the Swap Screens card's links land. */
    SWAP_SCREENS_TILE, SWAP_SCREENS_NAV_BUTTON,
    OVERLAY_THEME, FOLLOW_LOOK, RGB_ACCENT,
    /** Appearance's "System colors from Ambient LED" switch (#101), its own spot so it isn't joined to Accent's. */
    SYSTEM_COLORS,
    ACTIVE_LOOK, MIX, MY_LOOKS, PACKS, REPOS, DEFAULT_REPO, BUILTIN,
    /** The selected row in the built-in list (followed while the overlay onboarding's theme step runs). */
    BUILTIN_SELECTED,
    PRIVILEGED,
    /** Experimental's Animated backgrounds switch, where Appearance's link lands (#61). */
    ANIMATED_BACKGROUNDS,
    /** Appearance's Background image card (#57, #61). */
    BACKGROUND_IMAGE,
    /** Appearance's "Create your own animated background" card, the way into the gradient library (#67). */
    GRADIENTS,
    TOUR_REPLAY;

    companion object {
        fun railItem(category: SettingsCategory): TourSpot = when (category) {
            SettingsCategory.GENERAL -> RAIL_GENERAL
            SettingsCategory.NAV_BAR -> RAIL_NAV_BAR
            SettingsCategory.QUICK_TOGGLES -> RAIL_TILES
            SettingsCategory.APPEARANCE -> RAIL_APPEARANCE
            SettingsCategory.THEMES -> RAIL_THEMES
            SettingsCategory.STUDIO -> RAIL_STUDIO
            SettingsCategory.REPLAY -> RAIL_REPLAY
            SettingsCategory.KEYBOARD -> RAIL_KEYBOARD
            SettingsCategory.PER_APP -> RAIL_PER_APP
            SettingsCategory.CLUSTERTUNE -> RAIL_CLUSTERTUNE
            SettingsCategory.SYSTEM_SHADE -> RAIL_SYSTEM_SHADE
            SettingsCategory.DIAGNOSTICS -> RAIL_DIAGNOSTICS
            SettingsCategory.EXPERIMENTAL -> RAIL_EXPERIMENTAL
        }
    }
}

/** One line of a step's controls legend: a gamepad button badge and what it does. */
internal class TourControl(val button: GamepadButton, @StringRes val labelRes: Int)

/**
 * One stop on the tour: the [section] to show (null keeps the current one) and the [spot] to light (null: none).
 * [controls] lists buttons to teach, drawn under the body with the same badges as the tour's own buttons. [titleArg]
 * fills a `%1$s` in the title (the version in a what's-new tour's opening step).
 */
internal class TourStep(
    val section: SettingsCategory?,
    val spot: TourSpot?,
    @StringRes val titleRes: Int,
    @StringRes val bodyRes: Int,
    val controls: List<TourControl> = emptyList(),
    val titleArg: String? = null,
)

private fun sectionIntro(category: SettingsCategory, @StringRes body: Int) =
    TourStep(category, TourSpot.railItem(category), category.titleRes, body)

internal val TOUR_STEPS: List<TourStep> = run {
    val general = SettingsCategory.GENERAL
    val navBar = SettingsCategory.NAV_BAR
    val tiles = SettingsCategory.QUICK_TOGGLES
    val appearance = SettingsCategory.APPEARANCE
    val themes = SettingsCategory.THEMES
    val studio = SettingsCategory.STUDIO
    val replay = SettingsCategory.REPLAY
    val keyboard = SettingsCategory.KEYBOARD
    val perApp = SettingsCategory.PER_APP
    val clusterTune = SettingsCategory.CLUSTERTUNE
    val systemShade = SettingsCategory.SYSTEM_SHADE
    val diagnostics = SettingsCategory.DIAGNOSTICS
    val experimental = SettingsCategory.EXPERIMENTAL
    listOf(
        TourStep(null, null, R.string.tour_welcome_title, R.string.tour_welcome_body),
        TourStep(general, TourSpot.RAIL, R.string.tour_rail_title, R.string.tour_rail_body),

        sectionIntro(general, R.string.tour_general_body),
        TourStep(general, TourSpot.UPDATES, R.string.settings_update_title, R.string.tour_updates_body),
        TourStep(general, TourSpot.REPLACE_STOCK, R.string.settings_replace_stock, R.string.tour_replace_stock_body),
        TourStep(general, TourSpot.OVERLAY_EXTRAS, R.string.tour_overlay_extras_title, R.string.tour_overlay_extras_body),
        TourStep(general, TourSpot.SHOW_NEW_DOTS, R.string.settings_show_new_dots, R.string.tour_show_new_dots_body),
        TourStep(general, TourSpot.SWAP_SCREENS_EXCLUDED, R.string.settings_swap_excluded_title, R.string.tour_swap_excluded_body),
        TourStep(general, TourSpot.BACKUP, R.string.settings_backup_title, R.string.tour_backup_body),
        TourStep(general, TourSpot.PREVIEW, R.string.settings_preview_title, R.string.tour_preview_body),

        // The rail's groups and how to open and move them, on the group holding Nav Bar (it opens with it).
        TourStep(
            navBar, TourSpot.RAIL_GROUP, R.string.tour_groups_title, R.string.tour_groups_body,
            controls = listOf(
                TourControl(GamepadButton.A, R.string.tour_groups_open),
                TourControl(GamepadButton.Y, R.string.tour_groups_move_group),
                TourControl(GamepadButton.Y, R.string.tour_groups_move_section),
            ),
        ),
        sectionIntro(navBar, R.string.tour_nav_bar_body),
        TourStep(navBar, TourSpot.BUTTON_ORDER, R.string.settings_button_order, R.string.tour_button_order_body),
        TourStep(navBar, TourSpot.QUICK_LAUNCH, R.string.settings_quick_launch, R.string.tour_quick_launch_body),
        TourStep(navBar, TourSpot.APP_DOCK_CARD, R.string.settings_dock_header, R.string.tour_app_dock_body),

        sectionIntro(tiles, R.string.tour_tiles_body),
        TourStep(tiles, TourSpot.TILE_LABELS, R.string.settings_hide_tile_labels, R.string.tour_tile_labels_body),
        TourStep(tiles, TourSpot.TILE_ORDER, R.string.tour_tile_order_title, R.string.tour_tile_order_body),
        TourStep(tiles, TourSpot.TILE_PICKER, R.string.tour_tile_picker_title, R.string.tour_tile_picker_body),

        sectionIntro(appearance, R.string.tour_appearance_body),
        TourStep(appearance, TourSpot.OVERLAY_THEME, R.string.settings_overlay_theme, R.string.tour_overlay_theme_body),
        TourStep(appearance, TourSpot.GRADIENTS, R.string.settings_gradients, R.string.tour_gradients_body),
        TourStep(appearance, TourSpot.FOLLOW_LOOK, R.string.settings_companion_follow_look, R.string.tour_follow_look_body),
        TourStep(appearance, TourSpot.RGB_ACCENT, R.string.settings_rgb_accent, R.string.tour_rgb_accent_body),

        sectionIntro(themes, R.string.tour_themes_body),
        TourStep(themes, TourSpot.ACTIVE_LOOK, R.string.theme_active, R.string.tour_active_look_body),
        TourStep(themes, TourSpot.MIX, R.string.theme_mix, R.string.tour_mix_body),
        TourStep(themes, TourSpot.MY_LOOKS, R.string.theme_my_looks, R.string.tour_my_looks_body),
        TourStep(themes, TourSpot.PACKS, R.string.theme_packs, R.string.tour_packs_body),
        TourStep(themes, TourSpot.REPOS, R.string.theme_repos, R.string.tour_repos_body),
        TourStep(themes, TourSpot.DEFAULT_REPO, R.string.tour_default_repo_title, R.string.tour_default_repo_body),
        TourStep(themes, TourSpot.BUILTIN, R.string.theme_builtin, R.string.tour_builtin_body),

        sectionIntro(studio, R.string.tour_studio_body),

        sectionIntro(replay, R.string.tour_replay_section_body),
        TourStep(replay, TourSpot.REPLAY_STUDIO, R.string.settings_replay_studio, R.string.tour_replay_studio_body),
        TourStep(replay, TourSpot.SAVE_CLIP, R.string.settings_save_clip_title, R.string.tour_save_clip_body),
        TourStep(replay, TourSpot.REPLAY, R.string.tile_name_replay_buffer, R.string.tour_replay_body),

        sectionIntro(keyboard, R.string.tour_keyboard_body),
        TourStep(keyboard, TourSpot.THORKBM, R.string.settings_thorkbm_title, R.string.tour_thorkbm_body),

        sectionIntro(perApp, R.string.tour_per_app_body),
        TourStep(perApp, TourSpot.PER_APP_KEYBOARD, R.string.settings_per_app_kb_title, R.string.tour_per_app_kb_body),
        TourStep(perApp, TourSpot.PER_APP_REFRESH, R.string.settings_per_app_rr_title, R.string.tour_per_app_rr_body),

        sectionIntro(clusterTune, R.string.tour_clustertune_body),
        TourStep(clusterTune, TourSpot.CLUSTERTUNE_SECTION, R.string.settings_clustertune_title, R.string.tour_clustertune_section_body),

        sectionIntro(systemShade, R.string.tour_system_shade_body),
        TourStep(systemShade, TourSpot.SYSTEM_SHADE_SECTION, R.string.settings_system_shade_title, R.string.tour_system_shade_section_body),

        sectionIntro(diagnostics, R.string.tour_diagnostics_body),
        TourStep(diagnostics, TourSpot.PRIVILEGED, R.string.settings_privileged_layer, R.string.tour_privileged_body),

        sectionIntro(experimental, R.string.tour_experimental_body),

        TourStep(general, TourSpot.TOUR_REPLAY, R.string.tour_finish_title, R.string.tour_finish_body),
    )
}

// ---- what's new tours ----

/**
 * The version the newest what's-new tour belongs to, pinned at "ship it" to the release that brought those changes.
 * The next release's tour goes under its own key. Pinned to the shipped v0.17.1.
 */
internal const val WHATS_NEW_TOUR_VERSION = "0.18.0"

/** The opening step of a what's-new tour: "What's new in <version>", with no section or spotlight. */
private fun whatsNewIntro(version: String) =
    TourStep(null, null, R.string.whats_new_title, R.string.tour_whats_new_intro_body, titleArg = version)

/** The last step of a what's-new tour, which points at the full tour. */
private val whatsNewDone = TourStep(null, null, R.string.tour_whats_new_done_title, R.string.tour_whats_new_done_body)

/**
 * Short tours of a release's changes, keyed by version, started from the What's new dialog's Tour button. Each opens
 * with [whatsNewIntro] and ends with [whatsNewDone]. Built from `docs/whats-new-tour.md`; panel-only changes are text
 * steps (no spot), since the companion can't spotlight the panel.
 */
internal val WHATS_NEW_TOURS: Map<String, List<TourStep>> = mapOf(
    WHATS_NEW_TOUR_VERSION to listOf(
        whatsNewIntro(WHATS_NEW_TOUR_VERSION),
        // Per-app rules (#157, #160, #162), the tile gear (#158), then the panel-only Keyboard Switcher tile (#156).
        TourStep(SettingsCategory.PER_APP, TourSpot.PER_APP_KEYBOARD, R.string.settings_per_app_kb_header, R.string.tour_per_app_kb_body),
        TourStep(SettingsCategory.PER_APP, TourSpot.PER_APP_REFRESH, R.string.settings_per_app_rr_header, R.string.tour_per_app_rr_body),
        TourStep(SettingsCategory.QUICK_TOGGLES, TourSpot.TILE_PICKER, R.string.tour_new_tile_gear_title, R.string.tour_new_tile_gear_body),
        TourStep(null, null, R.string.tile_name_keyboard_switcher, R.string.tour_new_keyboard_switcher_body),
        whatsNewDone,
    ),
    "0.17.1" to listOf(
        whatsNewIntro("0.17.1"),
        // Replay Buffer: sharper, full-length clips (#150, #152), the frame rate (#93) and fill status (#153).
        TourStep(SettingsCategory.REPLAY, TourSpot.REPLAY, R.string.tour_new_replay_quality_title, R.string.tour_new_replay_quality_body),
        TourStep(SettingsCategory.REPLAY, TourSpot.REPLAY, R.string.settings_replay_fps_title, R.string.tour_new_replay_fps_body),
        TourStep(SettingsCategory.REPLAY, TourSpot.REPLAY, R.string.tour_new_replay_ready_title, R.string.tour_new_replay_ready_body),
        // Out of memory no longer crashes (#154), and saving on a still screen (#150).
        TourStep(null, null, R.string.tour_new_fixes_v0171_title, R.string.tour_new_fixes_v0171_body),
        whatsNewDone,
    ),
    "0.17.0" to listOf(
        whatsNewIntro("0.17.0"),
        // Swap Screens (#141 to #144): the tile, the Screen mode button, then the apps it leaves alone.
        TourStep(SettingsCategory.QUICK_TOGGLES, TourSpot.SWAP_SCREENS_TILE, R.string.tile_name_swap_screens, R.string.tour_new_swap_tile_body),
        TourStep(SettingsCategory.NAV_BAR, TourSpot.SWAP_SCREENS_NAV_BUTTON, R.string.settings_nav_swap_screens_button, R.string.tour_new_swap_button_body),
        TourStep(SettingsCategory.GENERAL, TourSpot.SWAP_SCREENS_EXCLUDED, R.string.settings_swap_excluded_title, R.string.tour_new_swap_excluded_body),
        TourStep(null, null, R.string.tour_new_general_groups_title, R.string.tour_new_general_groups_body),
        // Clear all tasks (#142), panel messages (#145) and the Hidden-API check (#138).
        TourStep(null, null, R.string.tour_new_fixes_v017_title, R.string.tour_new_fixes_v017_body),
        whatsNewDone,
    ),
    "0.16.3" to listOf(
        whatsNewIntro("0.16.3"),
        TourStep(SettingsCategory.GENERAL, TourSpot.CRASH_REPORTS, R.string.settings_crash_title, R.string.tour_new_crash_reports_body),
        whatsNewDone,
    ),
    "0.16.2" to listOf(
        whatsNewIntro("0.16.2"),
        // In-game FPS on by default (#4) with its accuracy fixes (#134 to #136), now a General switch (#137).
        TourStep(SettingsCategory.GENERAL, TourSpot.OVERLAY_EXTRAS, R.string.settings_task_fps, R.string.tour_new_ingame_fps_body),
        whatsNewDone,
    ),
    "0.16.1" to listOf(
        whatsNewIntro("0.16.1"),
        // The memory work (#128 to #130) has no card of its own: a text step, then the Performance card (#132) and
        // the Diagnostics report (#133).
        TourStep(null, null, R.string.tour_new_memory_v0161_title, R.string.tour_new_memory_v0161_body),
        TourStep(SettingsCategory.REPLAY, TourSpot.REPLAY, R.string.settings_performance, R.string.tour_new_replay_perf_body),
        TourStep(SettingsCategory.DIAGNOSTICS, TourSpot.PRIVILEGED, R.string.tour_new_diag_report_title, R.string.tour_new_diag_report_body),
        whatsNewDone,
    ),
    "0.16.0" to listOf(
        whatsNewIntro("0.16.0"),
        // System Shade (#116 to #125): the section, then its panel page as a text step.
        TourStep(SettingsCategory.SYSTEM_SHADE, TourSpot.SYSTEM_SHADE_SECTION, R.string.settings_system_shade_title, R.string.tour_new_system_shade_body),
        TourStep(null, null, R.string.tour_new_system_shade_panel_title, R.string.tour_new_system_shade_panel_body),
        TourStep(SettingsCategory.CLUSTERTUNE, TourSpot.CLUSTERTUNE_SECTION, R.string.settings_clustertune_title, R.string.tour_new_clustertune_body),
        // The panel's ClusterTune page (#97, #108) and its guard rails (#98, #107) are panel only: text steps.
        TourStep(null, null, R.string.tour_new_clustertune_page_title, R.string.tour_new_clustertune_page_body),
        TourStep(null, null, R.string.tour_new_clustertune_limits_title, R.string.tour_new_clustertune_limits_body),
        // Per-app (#99) is a card that shows once ClusterTune connects, so the step lights the section's main card.
        TourStep(SettingsCategory.CLUSTERTUNE, TourSpot.CLUSTERTUNE_SECTION, R.string.tour_new_clustertune_apps_title, R.string.tour_new_clustertune_apps_body),
        TourStep(SettingsCategory.NAV_BAR, TourSpot.APP_DOCK_CARD, R.string.settings_dock_header, R.string.tour_new_app_dock_body),
        TourStep(SettingsCategory.APPEARANCE, TourSpot.SYSTEM_COLORS, R.string.settings_os_monet_led, R.string.tour_new_system_colors_body),
        TourStep(null, null, R.string.tour_new_fixes_v016_title, R.string.tour_new_fixes_v016_body),
        whatsNewDone,
    ),
    "0.15.1" to listOf(
        whatsNewIntro("0.15.1"),
        TourStep(null, null, R.string.tour_new_replay_sleep_title, R.string.tour_new_replay_sleep_body),
        TourStep(null, null, R.string.tour_new_panel_sleep_title, R.string.tour_new_panel_sleep_body),
        whatsNewDone,
    ),
    "0.15.0" to listOf(
        whatsNewIntro("0.15.0"),
        TourStep(null, null, R.string.tour_new_jarn_fonts_title, R.string.tour_new_jarn_fonts_body),
        whatsNewDone,
    ),
    "0.14.0" to listOf(
        whatsNewIntro("0.14.0"),
        TourStep(SettingsCategory.GENERAL, TourSpot.OVERLAY_EXTRAS, R.string.settings_media_controls, R.string.tour_new_media_controls_body),
        TourStep(null, null, R.string.tour_new_jarn_colors_title, R.string.tour_new_jarn_colors_body),
        TourStep(null, null, R.string.tour_new_fixes_v014_title, R.string.tour_new_fixes_v014_body),
        whatsNewDone,
    ),
    "0.13.0" to listOf(
        whatsNewIntro("0.13.0"),
        TourStep(SettingsCategory.APPEARANCE, TourSpot.GRADIENTS, R.string.settings_gradients, R.string.tour_new_gradients_body),
        TourStep(SettingsCategory.APPEARANCE, TourSpot.GRADIENTS, R.string.tour_new_gradient_studio_title, R.string.tour_new_gradient_studio_body),
        TourStep(SettingsCategory.EXPERIMENTAL, TourSpot.ANIMATED_BACKGROUNDS, R.string.settings_performance, R.string.tour_new_performance_body),
        TourStep(SettingsCategory.REPLAY, TourSpot.REPLAY, R.string.tour_new_sd_card_title, R.string.tour_new_sd_card_body),
        TourStep(null, null, R.string.tour_new_background_tile_title, R.string.tour_new_tile_rename_body),
        TourStep(null, null, R.string.tour_new_fixes_title, R.string.tour_new_fixes_body),
        whatsNewDone,
    ),
    "0.12.0" to listOf(
        whatsNewIntro("0.12.0"),
        TourStep(null, null, R.string.tour_new_fan_speed_title, R.string.tour_new_fan_speed_body),
        TourStep(SettingsCategory.APPEARANCE, TourSpot.BACKGROUND_IMAGE, R.string.settings_background_image, R.string.tour_new_background_image_body),
        TourStep(SettingsCategory.EXPERIMENTAL, TourSpot.ANIMATED_BACKGROUNDS, R.string.settings_animated_backgrounds, R.string.tour_new_animated_backgrounds_body),
        TourStep(SettingsCategory.QUICK_TOGGLES, TourSpot.TILE_PICKER, R.string.tour_new_background_tile_title, R.string.tour_new_background_tile_body),
        whatsNewDone,
    ),
)

/** The what's-new tour for [version], or null when that version has none (the dialog then shows no Tour button). */
internal fun whatsNewTourFor(version: String): List<TourStep>? = WHATS_NEW_TOURS[version]?.takeIf { it.isNotEmpty() }

/** The steps of the running tour: [whatsNewVersion]'s what's-new tour, or the full tour when it's null. */
internal fun tourStepsFor(whatsNewVersion: String?): List<TourStep> =
    whatsNewVersion?.let(::whatsNewTourFor) ?: TOUR_STEPS

/** The step after [step] in a tour of [count] steps, or null when the tour ends there. */
internal fun tourNextStep(step: Int, count: Int): Int? = (step + 1).takeIf { it < count }

/** The step before [step], or null when Back leaves the tour (on its first step). */
internal fun tourBackStep(step: Int): Int? = (step - 1).takeIf { it >= 0 }

// ---- target registry ----

/**
 * Where each [TourSpot] is on screen, in root coordinates. Every node tagged with [tourTarget] reports its unclipped
 * bounds; nodes sharing a spot (a section header and its cards) are joined into one rect.
 */
@Stable
internal class TourTargets {
    private val nodes = mutableStateMapOf<Any, Pair<TourSpot, Rect>>()

    fun rectOf(spot: TourSpot): Rect? {
        var out: Rect? = null
        for ((s, r) in nodes.values) {
            if (s != spot) continue
            out = out?.let { Rect(min(it.left, r.left), min(it.top, r.top), max(it.right, r.right), max(it.bottom, r.bottom)) } ?: r
        }
        return out
    }

    fun put(token: Any, spot: TourSpot, rect: Rect) {
        if (nodes[token] != spot to rect) nodes[token] = spot to rect
    }

    fun remove(token: Any) {
        nodes.remove(token)
    }
}

/** The overlap of two rects, or null when they don't overlap. */
private fun Rect.intersectOrNull(other: Rect): Rect? = if (overlaps(other)) intersect(other) else null

/** Provided only while the tour runs, so [tourTarget] costs nothing otherwise. */
internal val LocalTourTargets = staticCompositionLocalOf<TourTargets?> { null }

/** Marks this element as (part of) [spot] for the tour's spotlight. */
@Composable
internal fun Modifier.tourTarget(spot: TourSpot): Modifier {
    val targets = LocalTourTargets.current ?: return this
    val token = remember { Any() }
    DisposableEffect(targets, spot) { onDispose { targets.remove(token) } }
    // Unclipped bounds: a card scrolled partly out of the pane still reports where it really is, so the tour can
    // work out how far to scroll.
    return onGloballyPositioned { targets.put(token, spot, Rect(it.positionInRoot(), it.size.toSize())) }
}

// ---- overlay ----

/**
 * The tour layer, drawn over the whole companion screen. [stepIndex] null hides it (it fades out). [paneBounds] is the
 * content pane's root bounds; pane spots are clipped to it so the spotlight never spills past the scrolling area.
 */
@Composable
internal fun CompanionTourOverlay(
    steps: List<TourStep>,
    stepIndex: Int?,
    targets: TourTargets,
    paneBounds: () -> Rect,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val motion = LocalTccLookSpec.current.traits.animate
    // Keeps showing the last step while the layer fades out.
    val last = remember { IntArray(1) }
    val index = stepIndex?.also { last[0] = it } ?: last[0]
    AnimatedVisibility(
        visible = stepIndex != null,
        enter = if (motion) fadeIn(tween(380)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(260)) else ExitTransition.None,
    ) {
        TourLayer(steps, index.coerceIn(0, steps.lastIndex), targets, paneBounds, motion, onNext, onBack, onSkip)
    }
}

@Composable
private fun TourLayer(
    steps: List<TourStep>,
    index: Int,
    targets: TourTargets,
    paneBounds: () -> Rect,
    motion: Boolean,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val step = steps[index]
    val density = LocalDensity.current
    var origin by remember { mutableStateOf(Offset.Zero) }
    var layerSize by remember { mutableStateOf(IntSize.Zero) }
    var calloutSize by remember { mutableStateOf(IntSize.Zero) }

    val holePad: Float
    val gap: Float
    val margin: Float
    val minHole: Float
    val calloutWidth = 420.dp
    val calloutWidthPx: Float
    with(density) {
        holePad = 8.dp.toPx(); gap = 16.dp.toPx(); margin = 14.dp.toPx(); minHole = 56.dp.toPx()
        calloutWidthPx = calloutWidth.toPx()
    }
    val w = layerSize.width.toFloat()
    val h = layerSize.height.toFloat()
    val ch = calloutSize.height.toFloat()
    val cw = min(calloutWidthPx, w - 2 * margin)

    // The spotlight's target, in this layer's coordinates.
    val spot = step.spot
    var hole: Rect? = spot?.let(targets::rectOf)
        ?.let { if (spot.inPane) it.intersectOrNull(paneBounds()) else it }
        ?.translate(-origin)
        ?.inflate(holePad)
    // Where the callout goes: beside rail spots, below (or above) pane spots, centered with no spot. On the short top
    // screen a tall target (a long list) leaves no room, so its spotlight is cut short to fit the callout underneath.
    val calloutTarget: IntOffset = hole.let { r ->
        when {
            r == null || layerSize == IntSize.Zero -> IntOffset(((w - cw) / 2).roundToInt(), ((h - ch) / 2).roundToInt())
            spot?.inPane == false -> IntOffset(
                (r.right + gap * 1.5f).coerceAtMost(w - cw - margin).roundToInt(),
                (r.center.y - ch / 2).coerceIn(margin, max(margin, h - ch - margin)).roundToInt(),
            )
            else -> {
                val x = (r.center.x - cw / 2).coerceIn(margin, max(margin, w - cw - margin))
                val y = when {
                    r.bottom + gap + ch <= h - margin -> r.bottom + gap
                    r.top - gap - ch >= margin -> r.top - gap - ch
                    else -> {
                        val capped = r.copy(bottom = max(h - margin - ch - gap, r.top + minHole))
                        hole = capped
                        capped.bottom + gap
                    }
                }
                IntOffset(x.roundToInt(), y.roundToInt())
            }
        }
    }

    // Callout position: placed without animation the first time (it's hidden until then), then springs along.
    val calloutAnim = remember { Animatable(IntOffset.Zero, IntOffset.VectorConverter) }
    var placed by remember { mutableStateOf(false) }
    LaunchedEffect(calloutTarget, calloutSize) {
        if (calloutSize == IntSize.Zero || layerSize == IntSize.Zero) return@LaunchedEffect
        if (!placed || !motion) {
            calloutAnim.snapTo(calloutTarget)
            placed = true
        } else {
            calloutAnim.animateTo(calloutTarget, spring(dampingRatio = 0.85f, stiffness = 300f))
        }
    }

    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    OnboardingBackHandler(onBack = onBack)

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot(); layerSize = it.size }
            .focusRequester(focus)
            // Takes every gamepad key so nothing under the tour moves; volume and other system keys pass through.
            .onboardingControls(onNext = onNext, onBack = onBack, onSkip = onSkip)
            .focusable()
            // Taps outside the callout don't reach the settings underneath.
            .pointerInput(Unit) {
                awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } }
            },
    ) {
        Spotlight(hole, layerSize, motion)
        TourCallout(
            steps = steps,
            index = index,
            motion = motion,
            modifier = Modifier
                .offset { calloutAnim.value }
                .width(with(density) { cw.coerceAtLeast(0f).toDp() })
                .onSizeChanged { calloutSize = it }
                .graphicsLayer { alpha = if (placed) 1f else 0f },
            onNext = onNext,
            onBack = onBack,
            onSkip = onSkip,
        )
    }
}

/**
 * The dimmed layer with a rounded hole over [hole] (in the layer's coordinates) and a pulsing accent ring. The hole
 * closes to a point when there's nothing to show, and glides and resizes between targets.
 */
@Composable
private fun Spotlight(hole: Rect?, layerSize: IntSize, motion: Boolean) {
    val density = LocalDensity.current
    val accent = p.accent
    val w = layerSize.width.toFloat()
    val h = layerSize.height.toFloat()
    val holeTarget = hole ?: Rect(Offset(w / 2, h / 2), Offset(w / 2, h / 2))
    val holeAnim = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
    val holeStarted = remember { BooleanArray(1) }
    LaunchedEffect(holeTarget, layerSize) {
        if (layerSize == IntSize.Zero) return@LaunchedEffect
        if (!holeStarted[0]) {
            holeStarted[0] = true
            holeAnim.snapTo(Rect(holeTarget.center, holeTarget.center))
        }
        holeAnim.animateTo(holeTarget, if (motion) spring(dampingRatio = 0.82f, stiffness = 260f) else snap())
    }
    val pulse = if (motion) {
        rememberInfiniteTransition(label = "tourPulse").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "tourPulse",
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }
    val radius = with(density) { 18.dp.toPx() }
    val ring = with(density) { 2.dp.toPx() }
    val halo = with(density) { 3.dp.toPx() }
    val haloReach = with(density) { 8.dp.toPx() }
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        drawRect(Color.Black.copy(alpha = 0.66f))
        val r = holeAnim.value
        if (r.width < 1f || r.height < 1f) return@Canvas
        drawRoundRect(Color.Black, r.topLeft, r.size, CornerRadius(radius), blendMode = BlendMode.Clear)
        val t = pulse.value
        val grow = ring + t * haloReach
        drawRoundRect(
            accent.copy(alpha = 0.5f * (1f - t)),
            topLeft = r.topLeft - Offset(grow, grow),
            size = Size(r.width + 2 * grow, r.height + 2 * grow),
            cornerRadius = CornerRadius(radius + grow),
            style = Stroke(halo),
        )
        drawRoundRect(accent, r.topLeft, r.size, CornerRadius(radius), style = Stroke(ring))
    }
}

/**
 * Follows the overlay onboarding's theme step on the companion: while [active], the spotlight sits on the selected
 * built-in look and glides to each preset the user taps on the bottom screen. Touches and keys pass through.
 */
@Composable
internal fun CompanionLookSpotlight(active: Boolean, targets: TourTargets, paneBounds: () -> Rect) =
    CompanionSpotlight(if (active) TourSpot.BUILTIN_SELECTED else null, targets, paneBounds)

/**
 * The tour's spotlight outside the tour: on [spot] while it's set (gliding as it moves), fading out when it's cleared
 * (the onboarding's look follower, and [PaneJump]s). Touches and keys pass through.
 */
@Composable
internal fun CompanionSpotlight(spot: TourSpot?, targets: TourTargets, paneBounds: () -> Rect) {
    val motion = LocalTccLookSpec.current.traits.animate
    // The last spot, so the hole stays put while the layer fades out.
    var shown by remember { mutableStateOf(spot) }
    if (spot != null) shown = spot
    AnimatedVisibility(
        visible = spot != null,
        enter = if (motion) fadeIn(tween(380)) else EnterTransition.None,
        exit = if (motion) fadeOut(tween(260)) else ExitTransition.None,
    ) {
        val pad = with(LocalDensity.current) { 8.dp.toPx() }
        var origin by remember { mutableStateOf(Offset.Zero) }
        var layerSize by remember { mutableStateOf(IntSize.Zero) }
        val hole = shown?.let { targets.rectOf(it) }?.intersectOrNull(paneBounds())?.translate(-origin)?.inflate(pad)
        Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot(); layerSize = it.size }) {
            Spotlight(hole, layerSize, motion)
        }
    }
}

@Composable
private fun TourCallout(
    steps: List<TourStep>,
    index: Int,
    motion: Boolean,
    modifier: Modifier,
    onNext: () -> Unit,
    onBack: () -> Unit,
    onSkip: () -> Unit,
) {
    val count = steps.size
    val lastStep = index == count - 1
    val progress by animateFloatAsState(
        (index + 1f) / count, if (motion) spring(stiffness = 300f) else snap(), label = "tourProgress",
    )
    Column(
        modifier
            // Opaque base under the look's card (which may be translucent glass), as in the update dialog.
            .clip(cardShape()).background(p.bg)
            .companionCard()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        AnimatedContent(
            targetState = index,
            transitionSpec = {
                if (!motion) {
                    EnterTransition.None togetherWith ExitTransition.None
                } else {
                    val dir = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(260, delayMillis = 70)) + slideInHorizontally(tween(340, easing = FastOutSlowInEasing)) { dir * it / 5 }) togetherWith
                        (fadeOut(tween(150)) + slideOutHorizontally(tween(260, easing = FastOutSlowInEasing)) { -dir * it / 5 }) using
                        SizeTransform(clip = false)
                }
            },
            label = "tourStep",
        ) { i -> TourStepText(steps[i.coerceIn(0, steps.lastIndex)]) }

        // Progress through the whole tour.
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(p.surfaceHigh)) {
            Box(Modifier.fillMaxWidth(progress).fillMaxHeight().clip(CircleShape).background(p.accent))
        }

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(R.string.tour_step_count, index + 1, count),
                color = p.textTertiary, fontSize = 12.sp, style = tccTextStyle(), modifier = Modifier.weight(1f),
            )
            if (!lastStep) Chip(stringResource(R.string.tour_skip), glyph = GamepadButton.Y, onClick = onSkip)
            if (index > 0) Chip(stringResource(R.string.tour_back), glyph = GamepadButton.B, onClick = onBack)
            AccentButton(stringResource(if (lastStep) R.string.tour_done else R.string.tour_next), glyph = GamepadButton.A, onClick = onNext)
        }
    }
}

@Composable
private fun TourStepText(step: TourStep) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (step.spot == null) {
            AppIconBadge(RoundedCornerShape(11.dp))
            Spacer(Modifier.height(4.dp))
        }
        // Which section this step is in, as a small eyebrow over the title.
        step.section?.takeIf { step.spot != TourSpot.TOUR_REPLAY }?.let {
            Text(
                lookLabel(stringResource(it.titleRes)).uppercase(),
                color = p.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = tccTextStyle(),
            )
        }
        val title = when {
            step.titleArg != null -> stringResource(step.titleRes, step.titleArg)
            step.titleRes == R.string.tour_welcome_title -> stringResource(step.titleRes, stringResource(R.string.app_full_name))
            else -> stringResource(step.titleRes)
        }
        Text(lookLabel(title), color = p.textPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, style = tccDisplayTextStyle())
        Text(stringResource(step.bodyRes), color = p.textSecondary, fontSize = 14.sp, lineHeight = 20.sp)
        if (step.controls.isNotEmpty()) Spacer(Modifier.height(2.dp))
        step.controls.forEach { c ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                GamepadGlyph(c.button, p.accent, tccTextStyle())
                Spacer(Modifier.width(10.dp))
                Text(stringResource(c.labelRes), color = p.textSecondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}
