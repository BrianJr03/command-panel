package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.SystemShadeUiState

/**
 * The panel body's pages (#116), left to right: System Shade (swipe right from main), the main page, and ClusterTune
 * (swipe left from main). Main is always there; each side page only while it's on.
 */
enum class PanelPage { SHADE, MAIN, CLUSTERTUNE }

/**
 * The panel body pager's pure parts (#116): which pages it has, and every lookup by page rather than by index, so a
 * side page turning on or off never moves the user to the wrong page. Unit-tested.
 */
object PanelPageModel {

    /**
     * Whether the System Shade page is in the pager: its switch is on, the first-run onboarding isn't pointing at the
     * panel, and this is the real panel window, not a look preview in the companion.
     */
    fun shadeOn(enabledPref: Boolean, onboarding: Boolean, panelWindow: Boolean): Boolean =
        enabledPref && !onboarding && panelWindow

    /** The pager's pages, left to right. Always has [PanelPage.MAIN]. */
    fun pages(shadeOn: Boolean, clusterTuneOn: Boolean): List<PanelPage> = buildList {
        if (shadeOn) add(PanelPage.SHADE)
        add(PanelPage.MAIN)
        if (clusterTuneOn) add(PanelPage.CLUSTERTUNE)
    }

    /** Whether the body pages sideways at all (a side page is on). */
    fun pagerOn(pages: List<PanelPage>): Boolean = pages.size > 1

    /** [page]'s index, or -1 when it isn't in [pages]. */
    fun indexOf(pages: List<PanelPage>, page: PanelPage): Int = pages.indexOf(page)

    /** The main page's index (0, or 1 with System Shade on its left). */
    fun mainIndex(pages: List<PanelPage>): Int = pages.indexOf(PanelPage.MAIN).coerceAtLeast(0)

    /** The page at [index]; main for an index the pager doesn't have (a stale one, mid-change). */
    fun pageAt(pages: List<PanelPage>, index: Int): PanelPage = pages.getOrNull(index) ?: PanelPage.MAIN

    /** [saved] when the pager still has it, else main. */
    fun keep(pages: List<PanelPage>, saved: PanelPage): PanelPage = if (saved in pages) saved else PanelPage.MAIN

    /** The index to restore [saved] to: its index now, or main's when it was turned off. */
    fun restore(pages: List<PanelPage>, saved: PanelPage): Int = indexOf(pages, keep(pages, saved)).coerceAtLeast(0)

    /**
     * The page the panel opens on: ClusterTune when "Open ClusterTune screen" asked for it just now (main if the pager
     * has no ClusterTune page: the page then opens on its own), else the page the user left it on ([lastPage], see
     * [PanelPages]).
     */
    fun initialPage(pages: List<PanelPage>, openRequested: Boolean, lastPage: PanelPage = PanelPage.MAIN): Int = when {
        openRequested -> restore(pages, PanelPage.CLUSTERTUNE)
        else -> restore(pages, lastPage)
    }

    /** Long-press enters Arrange mode only on the main page, settled, and never on the stand-alone ClusterTune page. */
    fun arrangeAllowed(pages: List<PanelPage>, settledPage: Int, standalone: Boolean): Boolean =
        !standalone && pageAt(pages, settledPage) == PanelPage.MAIN

    /**
     * The nav bar slides away on every side page (#108): ClusterTune (on its own too) and System Shade. [currentPage]
     * flips halfway through a swipe, so the bar leaves as the page arrives and returns on the way back.
     */
    fun navHidden(standalone: Boolean, pages: List<PanelPage>, currentPage: Int): Boolean =
        standalone || pageAt(pages, currentPage) != PanelPage.MAIN

    /**
     * The status bar's media buttons step aside while System Shade shows its media card (#123), which has the same
     * buttons. Follows [currentPage] like [navHidden], so they leave as the shade arrives and return on the way back,
     * and come back as soon as the card goes (nothing playing, or its switch off). The standalone ClusterTune page
     * covers the pager, so the shade isn't showing then.
     */
    fun headerMediaHidden(
        standalone: Boolean,
        pages: List<PanelPage>,
        currentPage: Int,
        shade: SystemShadeUiState,
    ): Boolean = !standalone && pageAt(pages, currentPage) == PanelPage.SHADE && SystemShadePageModel.showMedia(shade)
}
