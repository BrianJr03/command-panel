package jr.brian.commandpannel.ui.overlay

import android.content.ComponentName
import android.graphics.Bitmap
import jr.brian.commandpannel.system.OverlayLayout
import jr.brian.commandpannel.ui.theme.TccUiLook

/**
 * Controls the overlay exposes. The service's repository implements these; previews/tests pass [None].
 * `committed = false` during a slider drag (temporary write), `true` on release (persist).
 */
interface OverlayActions {
    fun selectMode(mode: Int)
    fun setTopBrightness(fraction: Float, committed: Boolean)
    fun setBottomBrightness(fraction: Float, committed: Boolean)
    fun setDualBrightness(fraction: Float, committed: Boolean)
    fun setTopVolume(fraction: Float, committed: Boolean)
    fun setBottomVolume(fraction: Float, committed: Boolean)
    /** Sets both screens' volume together (the Volume card's Dual Screen slider). */
    fun setDualVolume(fraction: Float, committed: Boolean)
    fun toggleRefreshRate()
    fun onTileClick(id: String)

    fun setFocusLock(value: Int)
    fun setPerformance(value: Int)
    fun setFanMode(value: Int)
    fun setFanSpeed(value: Int)
    fun setControllerStyle(value: Int)
    fun setThemeMode(value: Int)
    fun setTriggerMode(value: Int)
    fun takeScreenshot(target: Int)   // 0 top, 1 bottom, 2 both
    fun toggleAmbientLight()
    fun cleanMemory()
    fun setSuppressBottomTip(suppress: Boolean)
    fun quickLaunch()

    /** Nav-bar "Task" button: opens the system recents/overview (stock shows bottom-screen recents). */
    fun openRecents()

    /**
     * Opens the Command Panel companion settings app (on the top screen), on [section] (a
     * [jr.brian.commandpannel.ui.settings.SettingsCategory.key]) when given.
     */
    fun launchCompanion(section: String? = null)

    /** Persists the selected nav tab so the overlay reopens on it. */
    fun setNavTab(tab: OverlayTab)

    /** Persists a new overlay card arrangement (from Arrange mode). */
    fun setOverlayLayout(layout: OverlayLayout)

    /** Applies a built-in look to the overlay (the onboarding's theme step). */
    fun setLook(look: TccUiLook)

    /** Moves the first-run onboarding to [step]. */
    fun setOnboardingStep(step: OverlayOnboardingStep)

    /** Finishes or skips the first-run onboarding; either way it doesn't start on its own again. */
    fun endOnboarding()

    /** Opens the Panel plugin [key] in the panel's place (its nav button). The service handles it; a no-op elsewhere. */
    fun openPanelPlugin(key: String) {}

    /** The nav bar's app dock (#103): opens [component] like Quick Launch. A no-op elsewhere. */
    fun launchDockApp(component: ComponentName) {}

    /** Saves that the panel's swipe [hint] has been shown or used (#114). A no-op elsewhere. */
    fun markPanelHintSeen(hint: PanelHints.Hint) {}

    /** Status-bar media controls (#88): sends [keyCode] (a `KEYCODE_MEDIA_*`) to whatever is playing. */
    fun mediaKey(keyCode: Int) {}

    /** The ClusterTune page (#97): applies profile [id] off the main thread. A no-op elsewhere. */
    fun applyClusterTuneProfile(id: String) {}

    /** The ClusterTune page's Check again: reads ClusterTune again. A no-op elsewhere. */
    fun refreshClusterTune() {}

    /** The ClusterTune page's Open ClusterTune: opens the ClusterTune app like a Quick Launch app. A no-op elsewhere. */
    fun openClusterTune() {}

    /** The ClusterTune page, every few seconds while Auto Tune runs: reads ClusterTune's live state again. */
    fun pollClusterTuneState() {}

    /** The ClusterTune page's Apply (#98): sends [json] (`tuning.set`) and starts the keep-or-revert countdown. */
    fun applyClusterTuneTuning(json: String) {}

    /** "Keep" on the ClusterTune page's countdown banner (#98). */
    fun keepClusterTuneLimits() {}

    /** "Revert now" on the ClusterTune page's countdown banner (#98). */
    fun revertClusterTuneLimits() {}

    /** Retry on the ClusterTune page's "Limits weren't restored" line (#98). */
    fun retryClusterTuneRevert() {}

    /** The ClusterTune page's "Allow lower limits" switch (#98). */
    fun setClusterTuneAllowLower(allow: Boolean) {}

    /**
     * System Shade (#117): the bitmap behind an icon or art id from [OverlayUiState.shade] (a notification's
     * `smallIconId` / `largeIconId`, the media card's `artId`), or null when there is none. A no-op elsewhere.
     */
    fun shadeImage(id: String): Bitmap? = null

    /** System Shade: opens notification [key]'s content on the top screen and closes the panel. A no-op elsewhere. */
    fun openShadeNotification(key: String) {}

    /** System Shade: dismisses notification [key] (when it can be cleared). A no-op elsewhere. */
    fun dismissShadeNotification(key: String) {}

    /** System Shade's Clear all: dismisses every listed notification that can be cleared. A no-op elsewhere. */
    fun clearShadeNotifications() {}

    /** System Shade: opens or closes the "Ongoing" accordion (#124), remembered in a pref. A no-op elsewhere. */
    fun setShadeOngoingExpanded(expanded: Boolean) {}

    /** System Shade media card: previous track. A no-op elsewhere. */
    fun shadeMediaPrevious() {}

    /** System Shade media card: play or pause. A no-op elsewhere. */
    fun shadeMediaPlayPause() {}

    /** System Shade media card: next track. A no-op elsewhere. */
    fun shadeMediaNext() {}

    /** System Shade media card: opens the playing app's player on the top screen and closes the panel. A no-op elsewhere. */
    fun openShadeMedia() {}

    object None : OverlayActions {
        override fun selectMode(mode: Int) {}
        override fun setTopBrightness(fraction: Float, committed: Boolean) {}
        override fun setBottomBrightness(fraction: Float, committed: Boolean) {}
        override fun setDualBrightness(fraction: Float, committed: Boolean) {}
        override fun setTopVolume(fraction: Float, committed: Boolean) {}
        override fun setBottomVolume(fraction: Float, committed: Boolean) {}
        override fun setDualVolume(fraction: Float, committed: Boolean) {}
        override fun toggleRefreshRate() {}
        override fun onTileClick(id: String) {}
        override fun setFocusLock(value: Int) {}
        override fun setPerformance(value: Int) {}
        override fun setFanMode(value: Int) {}
        override fun setFanSpeed(value: Int) {}
        override fun setControllerStyle(value: Int) {}
        override fun setThemeMode(value: Int) {}
        override fun setTriggerMode(value: Int) {}
        override fun takeScreenshot(target: Int) {}
        override fun toggleAmbientLight() {}
        override fun cleanMemory() {}
        override fun setSuppressBottomTip(suppress: Boolean) {}
        override fun quickLaunch() {}
        override fun openRecents() {}
        override fun launchCompanion(section: String?) {}
        override fun setNavTab(tab: OverlayTab) {}
        override fun setOverlayLayout(layout: OverlayLayout) {}
        override fun setLook(look: TccUiLook) {}
        override fun setOnboardingStep(step: OverlayOnboardingStep) {}
        override fun endOnboarding() {}
    }
}
