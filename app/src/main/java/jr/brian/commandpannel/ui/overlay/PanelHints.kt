package jr.brian.commandpannel.ui.overlay

import android.util.Log
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.pager.PagerState
import jr.brian.commandpannel.BuildConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * First-time swipe hints on the panel (#114). The panel is touch only (its window never takes focus), so each sideways
 * pager, the body's ClusterTune page (#97) and the nav bar's app dock (#103), shows its swipe by peeking once: a
 * short slide toward the hint's page and back. Body hints name their page ([Hint.page]), so each peeks in its own
 * direction (#116): ClusterTune's toward the page on main's right, a System Shade hint toward the one on its left. Each
 * has a one-shot pref ([Hint.key]), saved once its peek has run or once the user swiped to that page themselves. At
 * most one peeks per panel open, in order ClusterTune, System Shade (#121), dock, so each later one waits for a later
 * open. Someone updating has mostly seen ClusterTune's already, so System Shade's comes on their first open. Pure, so it is unit-tested; [runHintPeek] does the sliding.
 *
 * The seen flags aren't in `SettingsBackup`: they're this device's UI state, and a restore on a new device should
 * still show the swipes there. General → Updates → "Take the tour" clears them along with the onboarding's.
 */
object PanelHints {
    /** [page] is the body page the hint peeks toward, or null for the nav bar's dock, which has its own pager. */
    enum class Hint(val key: String, val page: PanelPage?) {
        CLUSTER_TUNE("hint_ct_swipe_seen", PanelPage.CLUSTERTUNE),
        SHADE("hint_shade_swipe_seen", PanelPage.SHADE),
        DOCK("hint_dock_swipe_seen", null),
    }

    /** What the panel knows right now, for [next]. */
    data class Conditions(
        /** The real panel window (previews never peek). */
        val panelWindow: Boolean,
        /** The panel has finished its show animation. */
        val settled: Boolean,
        /** The system's animator duration scale isn't 0 ("Remove animations" off). */
        val animationsOn: Boolean,
        val onboarding: Boolean,
        /** The first-run onboarding showed during this open: it's enough for one open. */
        val onboardingThisOpen: Boolean,
        val arranging: Boolean,
        /** A dialog or the bottom-screen tip is over the panel. */
        val dialogOpen: Boolean,
        val ctStandalone: Boolean,
        /** The panel opened straight to the ClusterTune page ("Open ClusterTune screen"). */
        val openRequested: Boolean,
        val peekedThisOpen: Boolean,
        val ctPagerOn: Boolean,
        /** The body pager is settled on the main page (or the body doesn't page at all). */
        val onMain: Boolean,
        val ctSeen: Boolean,
        val dockOn: Boolean,
        val dockSeen: Boolean,
        /** The System Shade page is in the body pager (#121). */
        val shadeOn: Boolean = false,
        val shadeSeen: Boolean = true,
    )

    /** The hint to peek now, or null for none. */
    fun next(c: Conditions): Hint? {
        if (!c.panelWindow || !c.settled || !c.animationsOn) return null
        if (c.onboarding || c.onboardingThisOpen || c.arranging || c.dialogOpen) return null
        if (c.ctStandalone || c.openRequested || c.peekedThisOpen) return null
        // All peek from the main page: the side pages start there, and the nav bar is hidden on them (#108).
        if (!c.onMain) return null
        if (c.ctPagerOn && !c.ctSeen) return Hint.CLUSTER_TUNE
        if (c.shadeOn && !c.shadeSeen) return Hint.SHADE
        if (c.dockOn && !c.dockSeen) return Hint.DOCK
        return null
    }

    /** The nav bar's dock pager settling on page 1 counts as the user's own swipe, unless a request took it there. */
    fun swipeCounts(settledPage: Int, viaRequest: Boolean): Boolean = settledPage == 1 && !viaRequest

    /**
     * The body pager settling on [hint]'s page counts as the user's own swipe, unless a request took it there
     * ([requestedPage]: "Open ClusterTune screen" sets ClusterTune until the pager is back on main).
     */
    fun swipeCounts(hint: Hint, settled: PanelPage, requestedPage: PanelPage?): Boolean =
        hint.page != null && settled == hint.page && requestedPage != hint.page

    /** `Settings.Global.ANIMATOR_DURATION_SCALE` 0 ("Remove animations", or animations off) skips the peeks. */
    fun animationsOn(animatorDurationScale: Float): Boolean = animatorDurationScale > 0f

    /** How far the peek slides, as a fraction of the page's width: enough to show the next page's edge. */
    const val PEEK_FRACTION = 0.12f

    /** Wait after the panel settles, so the peek isn't lost in the show animation. */
    const val START_DELAY_MS = 600L
    const val OUT_MS = 350
    const val HOLD_MS = 200L
    const val BACK_MS = 400
}

/**
 * Peeks this pager from page [home] toward page [toward] and back for [hint], then calls [onDone] (also if it's cut
 * short once started). [toward] left of [home] slides the other way (#116). A touch takes the pager over and cancels
 * the slide; any other cut (the panel hiding, say) puts it back on [home] through [snapScope], which gives way to a
 * drag already in progress. Debug builds log it for the device check.
 */
internal suspend fun PagerState.runHintPeek(
    hint: PanelHints.Hint,
    snapScope: CoroutineScope,
    toward: Int = 1,
    home: Int = 0,
    onDone: () -> Unit,
) {
    if (toward == home) return
    val distance = layoutInfo.pageSize * PanelHints.PEEK_FRACTION * (if (toward > home) 1 else -1)
    if (distance == 0f) return
    var finished = false
    if (BuildConfig.DEBUG) Log.d(OverlayDebug.TAG, "hint peek ${hint.key} start")
    try {
        animateScrollBy(distance, tween(PanelHints.OUT_MS, easing = FastOutSlowInEasing))
        delay(PanelHints.HOLD_MS)
        animateScrollToPage(home, animationSpec = tween(PanelHints.BACK_MS, easing = FastOutSlowInEasing))
        finished = true
    } finally {
        if (BuildConfig.DEBUG) Log.d(OverlayDebug.TAG, "hint peek ${hint.key} ${if (finished) "done" else "cut"}")
        onDone()
        if (!finished) snapScope.launch { runCatching { scrollToPage(home) } }
    }
}
