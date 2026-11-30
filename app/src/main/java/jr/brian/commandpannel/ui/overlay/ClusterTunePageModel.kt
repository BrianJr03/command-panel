package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtAutoTune
import jr.brian.commandpannel.system.CtEffective
import jr.brian.commandpannel.system.CtKeepState
import jr.brian.commandpannel.system.CtProfile

/** Who set the live limits, when it isn't the user's own pick: shown after the profile name in the page's header. */
sealed interface CtSourceLine {
    /** A per-app assignment for [app] (its label, or its package when the label isn't known). */
    data class App(val app: String) : CtSourceLine

    /** The sleep profile. */
    data object Sleep : CtSourceLine

    /** ClusterTune combined an app's assignment with another source; [app] is null when no package came with it. */
    data class Combined(val app: String?) : CtSourceLine
}

/**
 * The panel's ClusterTune page (#97), the pure parts: when the panel pages sideways, what the header says, which
 * profile chip is lit, and which page the panel opens on. Unit-tested.
 */
object ClusterTunePageModel {

    /**
     * Whether the panel body is a two-page pager: "Swipe to ClusterTune" is on, the ClusterTune tile is in the roster
     * (otherwise the repository is idle and the page would have nothing to show), the first-run onboarding isn't
     * pointing at the panel, and this is the real panel window, not a look preview in the companion.
     */
    fun pagerOn(swipePref: Boolean, tileInUse: Boolean, onboarding: Boolean, panelWindow: Boolean): Boolean =
        swipePref && tileInUse && !onboarding && panelWindow

    /**
     * What the companion's "Open ClusterTune screen" does in the panel: go to page 1 of the pager, or, with the pager
     * off, show the page on its own (with a Back chip). Nothing while the tile isn't in use.
     */
    fun openTarget(pagerOn: Boolean, tileInUse: Boolean): OpenTarget = when {
        pagerOn -> OpenTarget.PAGER_PAGE
        tileInUse -> OpenTarget.STANDALONE
        else -> OpenTarget.NONE
    }

    enum class OpenTarget { PAGER_PAGE, STANDALONE, NONE }

    /**
     * The page the panel opens on: ClusterTune when the open-screen button asked for it just now, else the page the
     * user left it on ([lastPage], see [PanelPages]). Always the main page while the pager is off.
     */
    fun initialPage(pagerOn: Boolean, openRequested: Boolean, lastPage: Int = 0): Int = when {
        !pagerOn -> 0
        openRequested -> 1
        else -> PanelPages.restore(lastPage, 2)
    }

    /** Long-press enters Arrange mode only on the main page, settled, and never on the stand-alone ClusterTune page. */
    fun arrangeAllowed(pagerOn: Boolean, settledPage: Int, standalone: Boolean): Boolean =
        !standalone && (!pagerOn || settledPage == 0)

    /**
     * The nav bar slides away while the ClusterTune page is showing (#108): on its own, or as the pager's page 1.
     * [currentPage] flips halfway through a swipe, so the bar leaves as the page arrives and returns on the way back.
     */
    fun navHidden(standalone: Boolean, pagerOn: Boolean, currentPage: Int): Boolean =
        standalone || (pagerOn && currentPage == 1)

    /** A request older than this (the panel couldn't show at the time) is dropped instead of surprising a later open. */
    const val REQUEST_TTL_MS = 3_000L

    fun requestFresh(requestedAtMs: Long?, nowMs: Long): Boolean =
        requestedAtMs != null && nowMs >= requestedAtMs && nowMs - requestedAtMs <= REQUEST_TTL_MS

    /**
     * The header's source part, or null when the user's own pick is live (`normal`, `manual`, `stock`) or nothing
     * says. [labelFor] turns a package into its app label (null when unknown, then the package shows).
     */
    fun sourceLine(effective: CtEffective?, labelFor: (String) -> String?): CtSourceLine? {
        val e = effective ?: return null
        val app = e.packages.firstOrNull()?.let { pkg -> labelFor(pkg)?.takeIf { it.isNotBlank() } ?: pkg }
        return when (e.source) {
            SOURCE_APP -> app?.let { CtSourceLine.App(it) }
            SOURCE_SLEEP -> CtSourceLine.Sleep
            SOURCE_COMBINED -> CtSourceLine.Combined(app)
            else -> null
        }
    }

    /**
     * Whether the not-ready page points to the companion (#113), with Open companion and Check again: once ClusterTune
     * has answered with something other than ready. Not while it's still being asked.
     */
    fun showSetup(status: ClusterTuneStatus): Boolean =
        status != ClusterTuneStatus.Unknown && status != ClusterTuneStatus.Ready

    /** The live profile's name, or null for custom values (no profile; shown as Custom, like the tile). */
    fun liveProfileName(ui: ClusterTuneUi): String? = ui.state?.profile?.name

    /**
     * The header's name: the live profile's, else the name ClusterTune gives the setting that applied the values (for
     * example a game's own settings), else null for Custom.
     */
    fun liveName(ui: ClusterTuneUi): String? =
        liveProfileName(ui) ?: ui.state?.effective?.name?.takeIf { it.isNotBlank() }

    /** What the Auto Tune line says while Auto Tune runs, or null when it isn't running. */
    fun autoTuneLine(auto: CtAutoTune?): CtAutoTuneLine? {
        if (auto?.active != true) return null
        val status = when (auto.status) {
            AUTO_WAITING -> CtAutoTuneStatus.WAITING
            AUTO_OPTIMIZING -> CtAutoTuneStatus.OPTIMIZING
            AUTO_MONITORING -> CtAutoTuneStatus.MONITORING
            else -> null
        }
        val measured = auto.measuredFps?.takeIf { it >= 0 && status != CtAutoTuneStatus.WAITING }?.let { Math.round(it).toInt() }
        return CtAutoTuneLine(auto.targetFps?.takeIf { it > 0 }, measured, status)
    }

    /** How often the page re-reads ClusterTune's state while Auto Tune runs. */
    const val AUTO_TUNE_POLL_MS = 2_000L

    /**
     * Whether to say app detection is down: per-app settings and Auto Tune only act while it's connected, so only when
     * one of them is set up.
     */
    fun detectionDown(ui: ClusterTuneUi): Boolean {
        val connected = (ui.state?.appDetection ?: ui.apps?.appDetection)?.connected ?: return false
        if (connected) return false
        return ui.state?.autoTune?.enabled == true || ui.apps?.autoTuneEnabled == true || !ui.apps?.assignments.isNullOrEmpty()
    }

    /** Whether the chip for [profileId] is the live one. Nothing is lit until ClusterTune is ready. */
    fun isLive(ui: ClusterTuneUi, profileId: String): Boolean =
        ui.status == ClusterTuneStatus.Ready && ui.state?.profile?.id == profileId

    /** The profile strip: every profile in ClusterTune's order, minus Stock, which has a button of its own. */
    fun stripProfiles(ui: ClusterTuneUi): List<CtProfile> =
        ui.profiles?.profiles.orEmpty().filter { it.id != Ct.PROFILE_STOCK }

    /** Stock's name from `profile.list`, or null to use our own label. */
    fun stockName(ui: ClusterTuneUi): String? =
        ui.profiles?.profiles?.firstOrNull { it.id == Ct.PROFILE_STOCK }?.name?.takeIf { it.isNotBlank() }

    /**
     * Whether a tap on a profile should call ClusterTune: ready, not already live, and no earlier call in flight
     * (taps while one is in flight are ignored, like the tile's).
     */
    fun shouldApply(ui: ClusterTuneUi, profileId: String, busy: Boolean): Boolean =
        !busy && ui.status == ClusterTuneStatus.Ready && !isLive(ui, profileId)

    const val AUTO_WAITING = "waiting_for_frames"
    const val AUTO_OPTIMIZING = "optimizing"
    const val AUTO_MONITORING = "monitoring"

    const val SOURCE_APP = "app"
    const val SOURCE_SLEEP = "sleep"
    const val SOURCE_COMBINED = "combined"
}

/** The Auto Tune line's parts; any can be missing. [measured] is rounded FPS. */
data class CtAutoTuneLine(val target: Int?, val measured: Int?, val status: CtAutoTuneStatus?)

enum class CtAutoTuneStatus { WAITING, OPTIMIZING, MONITORING }

/** Which of the ClusterTune page's controls take touches right now (#107). */
data class CtPageControls(
    /** The profile chips and Stock. */
    val profiles: Boolean,
    /** The max sliders. */
    val sliders: Boolean,
    /** The Advanced header and everything under it (min sliders, governors, "Allow lower limits"). */
    val advanced: Boolean,
    /** Apply, Reset and the Auto Tune confirm. */
    val applyReset: Boolean,
    /** The pinned keep-or-revert bar (Keep, Revert, Retry), whenever it shows. */
    val keepBar: Boolean,
) {
    companion object {
        val ALL = CtPageControls(profiles = true, sliders = true, advanced = true, applyReset = true, keepBar = true)
    }
}

/**
 * The ClusterTune card's lock (#107). Locked every time the page opens, so a swipe between pages can't change a
 * limit. Pure, so it is unit-tested.
 */
object ClusterTuneLock {
    /**
     * Locked: everything is inactive but the keep-or-revert bar, which answers whenever it shows (a countdown is never
     * stuck behind the lock). Unlocked: everything works.
     */
    fun controls(locked: Boolean, keep: CtKeepState): CtPageControls {
        val all = CtPageControls.ALL.copy(keepBar = keepBarShown(keep))
        return if (!locked) all
        else all.copy(profiles = false, sliders = false, advanced = false, applyReset = false)
    }

    /**
     * Whether the panel's pager takes swipes: only while the card is locked (unlocked, a slider drag must never turn
     * the page) and not in Arrange mode. The nav bar is hidden on the page (#108), so locking it and swiping back is
     * the way out.
     */
    fun pagerSwipe(locked: Boolean, arranging: Boolean): Boolean = locked && !arranging
}

/**
 * The lock's hint (#112): a tap on a control the lock turned off shows "Tap the padlock to make changes" for a moment
 * and pulses the padlock once. Pure, so it is unit-tested.
 */
object ClusterTuneLockHint {
    /** How long the hint shows after the last such tap. */
    const val SHOW_MS = 2_500L

    /** A press held longer than this isn't a tap (no hint). */
    const val MAX_TAP_MS = 500L

    /**
     * Whether a tap on a control shows the hint: only while the card is locked and only on a control the lock turned
     * off. The keep-or-revert bar works while locked, so a tap there never shows it.
     */
    fun triggers(locked: Boolean, controlActive: Boolean): Boolean = locked && !controlActive

    /**
     * Whether a press was a tap rather than a swipe or a scroll: it never moved [slopPx] or more from where it went
     * down, and it was let go within [MAX_TAP_MS]. Swipes turn the pager or scroll the page and never show the hint.
     */
    fun isTap(maxDistancePx: Float, durationMs: Long, slopPx: Float): Boolean =
        maxDistancePx < slopPx && durationMs in 0..MAX_TAP_MS

    /** Whether the hint shows: shown at [shownAtMs] (null: never), not timed out, and the card still locked. */
    fun visible(shownAtMs: Long?, nowMs: Long, locked: Boolean): Boolean =
        locked && shownAtMs != null && nowMs >= shownAtMs && nowMs - shownAtMs < SHOW_MS

    /** How long the hint has left (0 once it's gone), to time its removal. */
    fun remainingMs(shownAtMs: Long?, nowMs: Long): Long =
        if (shownAtMs == null || nowMs < shownAtMs) 0L else (SHOW_MS - (nowMs - shownAtMs)).coerceAtLeast(0L)
}
