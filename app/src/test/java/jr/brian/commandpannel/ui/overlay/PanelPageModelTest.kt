package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ShadeMedia
import jr.brian.commandpannel.system.SystemShadeUiState
import jr.brian.commandpannel.ui.overlay.PanelPage.CLUSTERTUNE
import jr.brian.commandpannel.ui.overlay.PanelPage.MAIN
import jr.brian.commandpannel.ui.overlay.PanelPage.SHADE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #116: the panel body's pages, System Shade | main | ClusterTune, looked up by page. */
class PanelPageModelTest {

    private val none = PanelPageModel.pages(shadeOn = false, clusterTuneOn = false)
    private val shadeOnly = PanelPageModel.pages(shadeOn = true, clusterTuneOn = false)
    private val ctOnly = PanelPageModel.pages(shadeOn = false, clusterTuneOn = true)
    private val both = PanelPageModel.pages(shadeOn = true, clusterTuneOn = true)
    private val all = listOf(none, shadeOnly, ctOnly, both)

    // ---- which pages ----

    @Test
    fun `every on and off combo gives the pages left to right, main always there`() {
        assertEquals(listOf(MAIN), none)
        assertEquals(listOf(SHADE, MAIN), shadeOnly)
        assertEquals(listOf(MAIN, CLUSTERTUNE), ctOnly)
        assertEquals(listOf(SHADE, MAIN, CLUSTERTUNE), both)
    }

    @Test
    fun `the body pages sideways only with a side page on`() {
        assertFalse(PanelPageModel.pagerOn(none))
        assertTrue(PanelPageModel.pagerOn(shadeOnly))
        assertTrue(PanelPageModel.pagerOn(ctOnly))
        assertTrue(PanelPageModel.pagerOn(both))
    }

    @Test
    fun `the shade needs its switch, in the real panel, outside onboarding`() {
        assertTrue(PanelPageModel.shadeOn(enabledPref = true, onboarding = false, panelWindow = true))
        assertFalse(PanelPageModel.shadeOn(enabledPref = false, onboarding = false, panelWindow = true))
        assertFalse(PanelPageModel.shadeOn(enabledPref = true, onboarding = true, panelWindow = true))
        assertFalse(PanelPageModel.shadeOn(enabledPref = true, onboarding = false, panelWindow = false))
    }

    // ---- lookups by page ----

    @Test
    fun `main sits right of the shade, ClusterTune right of main`() {
        assertEquals(0, PanelPageModel.mainIndex(none))
        assertEquals(1, PanelPageModel.mainIndex(shadeOnly))
        assertEquals(0, PanelPageModel.mainIndex(ctOnly))
        assertEquals(1, PanelPageModel.mainIndex(both))
        assertEquals(2, PanelPageModel.indexOf(both, CLUSTERTUNE))
        assertEquals(1, PanelPageModel.indexOf(ctOnly, CLUSTERTUNE))
        assertEquals(0, PanelPageModel.indexOf(both, SHADE))
        assertEquals(-1, PanelPageModel.indexOf(ctOnly, SHADE))
        assertEquals(-1, PanelPageModel.indexOf(shadeOnly, CLUSTERTUNE))
    }

    @Test
    fun `an index maps back to its page, and one the pager doesn't have to main`() {
        for (pages in all) {
            pages.forEachIndexed { i, page -> assertEquals(page, PanelPageModel.pageAt(pages, i)) }
            assertEquals(MAIN, PanelPageModel.pageAt(pages, pages.size))
            assertEquals(MAIN, PanelPageModel.pageAt(pages, -1))
        }
    }

    // ---- open and restore ----

    @Test
    fun `a panel opens on the page it was left on, in every combo`() {
        for (pages in all) for (saved in PanelPage.entries) {
            val expected = if (saved in pages) saved else MAIN
            assertEquals("$pages, saved $saved", expected, PanelPageModel.pageAt(pages, PanelPageModel.initialPage(pages, false, saved)))
        }
        assertEquals(1, PanelPageModel.initialPage(both, openRequested = false))
    }

    @Test
    fun `open ClusterTune lands on its page wherever it sits, or main without one`() {
        assertEquals(1, PanelPageModel.initialPage(ctOnly, openRequested = true, lastPage = MAIN))
        assertEquals(2, PanelPageModel.initialPage(both, openRequested = true, lastPage = SHADE))
        // No ClusterTune page: it opens on its own, over main, never the saved shade.
        assertEquals(1, PanelPageModel.initialPage(shadeOnly, openRequested = true, lastPage = SHADE))
        assertEquals(0, PanelPageModel.initialPage(none, openRequested = true))
    }

    @Test
    fun `restore goes by page, not by index, when a side page turns on or off`() {
        // Left on ClusterTune (index 1), then the shade turned on: ClusterTune is now index 2.
        assertEquals(2, PanelPageModel.restore(both, CLUSTERTUNE))
        // Left on main (index 0), then the shade turned on: main is now index 1, not the shade.
        assertEquals(1, PanelPageModel.restore(both, MAIN))
        assertEquals(MAIN, PanelPageModel.keep(both, MAIN))
    }

    @Test
    fun `restore falls back to main when the saved page was turned off`() {
        // Left on the shade, then System Shade turned off.
        assertEquals(MAIN, PanelPageModel.keep(ctOnly, SHADE))
        assertEquals(0, PanelPageModel.restore(ctOnly, SHADE))
        assertEquals(0, PanelPageModel.restore(none, SHADE))
        // Left on ClusterTune, then its swipe turned off: main, which is index 1 with the shade still on.
        assertEquals(MAIN, PanelPageModel.keep(shadeOnly, CLUSTERTUNE))
        assertEquals(1, PanelPageModel.restore(shadeOnly, CLUSTERTUNE))
        assertEquals(0, PanelPageModel.restore(none, CLUSTERTUNE))
        // Still there: kept.
        assertEquals(SHADE, PanelPageModel.keep(shadeOnly, SHADE))
        assertEquals(0, PanelPageModel.restore(shadeOnly, SHADE))
    }

    // ---- nav bar and Arrange mode ----

    @Test
    fun `the nav bar hides on every side page and the stand-alone ClusterTune page`() {
        assertFalse(PanelPageModel.navHidden(standalone = false, pages = none, currentPage = 0))
        assertFalse(PanelPageModel.navHidden(standalone = false, pages = both, currentPage = 1))
        assertTrue(PanelPageModel.navHidden(standalone = false, pages = both, currentPage = 0))
        assertTrue(PanelPageModel.navHidden(standalone = false, pages = both, currentPage = 2))
        assertTrue(PanelPageModel.navHidden(standalone = false, pages = ctOnly, currentPage = 1))
        assertTrue(PanelPageModel.navHidden(standalone = false, pages = shadeOnly, currentPage = 0))
        assertFalse(PanelPageModel.navHidden(standalone = false, pages = shadeOnly, currentPage = 1))
        assertTrue(PanelPageModel.navHidden(standalone = true, pages = none, currentPage = 0))
        // The pager turned off while on a side page drops back to main; the stale index doesn't hide the bar.
        assertFalse(PanelPageModel.navHidden(standalone = false, pages = none, currentPage = 1))
    }

    @Test
    fun `header media buttons hide only on the shade while its card shows`() {
        val playing = SystemShadeUiState(enabled = true, mediaOn = true, media = ShadeMedia("p", "Player", "Song", "Band"))
        val nothing = playing.copy(media = null)
        val cardOff = playing.copy(mediaOn = false)
        assertTrue(PanelPageModel.headerMediaHidden(false, both, currentPage = 0, shade = playing))
        assertTrue(PanelPageModel.headerMediaHidden(false, shadeOnly, currentPage = 0, shade = playing))
        // Main, ClusterTune, or the shade's card gone: they come back.
        assertFalse(PanelPageModel.headerMediaHidden(false, both, currentPage = 1, shade = playing))
        assertFalse(PanelPageModel.headerMediaHidden(false, both, currentPage = 2, shade = playing))
        assertFalse(PanelPageModel.headerMediaHidden(false, both, currentPage = 0, shade = nothing))
        assertFalse(PanelPageModel.headerMediaHidden(false, both, currentPage = 0, shade = cardOff))
        // No shade page (index 0 is main then), or the standalone ClusterTune page over the pager.
        assertFalse(PanelPageModel.headerMediaHidden(false, ctOnly, currentPage = 0, shade = playing))
        assertFalse(PanelPageModel.headerMediaHidden(true, both, currentPage = 0, shade = playing))
    }

    @Test
    fun `arrange mode only from the settled main page`() {
        assertTrue(PanelPageModel.arrangeAllowed(none, settledPage = 0, standalone = false))
        assertTrue(PanelPageModel.arrangeAllowed(ctOnly, settledPage = 0, standalone = false))
        assertFalse(PanelPageModel.arrangeAllowed(ctOnly, settledPage = 1, standalone = false))
        assertTrue(PanelPageModel.arrangeAllowed(both, settledPage = 1, standalone = false))
        assertFalse(PanelPageModel.arrangeAllowed(both, settledPage = 0, standalone = false))
        assertFalse(PanelPageModel.arrangeAllowed(both, settledPage = 2, standalone = false))
        assertFalse(PanelPageModel.arrangeAllowed(none, settledPage = 0, standalone = true))
    }
}
