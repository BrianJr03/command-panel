package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.ui.overlay.PanelHints.Hint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #114: the panel's first-time swipe hints. */
class PanelHintsTest {

    /** Both pagers on and unseen, the panel settled on the main page, nothing in the way. */
    private val ready = PanelHints.Conditions(
        panelWindow = true, settled = true, animationsOn = true,
        onboarding = false, onboardingThisOpen = false, arranging = false, dialogOpen = false,
        ctStandalone = false, openRequested = false, peekedThisOpen = false,
        ctPagerOn = true, onMain = true, ctSeen = false,
        dockOn = true, dockSeen = false,
    )

    @Test
    fun `ClusterTune peeks first`() {
        assertEquals(Hint.CLUSTER_TUNE, PanelHints.next(ready))
    }

    @Test
    fun `the dock waits for a later open`() {
        assertNull(PanelHints.next(ready.copy(peekedThisOpen = true)))
        assertEquals(Hint.DOCK, PanelHints.next(ready.copy(ctSeen = true)))
    }

    @Test
    fun `the dock peeks when the ClusterTune pager is off`() {
        assertEquals(Hint.DOCK, PanelHints.next(ready.copy(ctPagerOn = false)))
    }

    @Test
    fun `nothing peeks once both are seen or off`() {
        assertNull(PanelHints.next(ready.copy(ctSeen = true, dockSeen = true)))
        assertNull(PanelHints.next(ready.copy(ctPagerOn = false, dockOn = false)))
        assertNull(PanelHints.next(ready.copy(ctSeen = true, dockOn = false)))
    }

    @Test
    fun `never before the panel settles, outside the panel window, or with animations off`() {
        assertNull(PanelHints.next(ready.copy(settled = false)))
        assertNull(PanelHints.next(ready.copy(panelWindow = false)))
        assertNull(PanelHints.next(ready.copy(animationsOn = false)))
    }

    @Test
    fun `never during or right after the onboarding, in Arrange mode, or under a dialog`() {
        assertNull(PanelHints.next(ready.copy(onboarding = true)))
        assertNull(PanelHints.next(ready.copy(onboardingThisOpen = true)))
        assertNull(PanelHints.next(ready.copy(arranging = true)))
        assertNull(PanelHints.next(ready.copy(dialogOpen = true)))
    }

    @Test
    fun `never on a side page or when the panel opened to ClusterTune`() {
        assertNull(PanelHints.next(ready.copy(ctStandalone = true)))
        assertNull(PanelHints.next(ready.copy(openRequested = true)))
        assertNull(PanelHints.next(ready.copy(onMain = false)))
        // The nav bar is hidden on the side pages, so the dock waits too.
        assertNull(PanelHints.next(ready.copy(ctSeen = true, onMain = false)))
    }

    @Test
    fun `settling on the hint's page counts as a swipe unless a request took it there`() {
        assertTrue(PanelHints.swipeCounts(Hint.CLUSTER_TUNE, PanelPage.CLUSTERTUNE, requestedPage = null))
        assertFalse(PanelHints.swipeCounts(Hint.CLUSTER_TUNE, PanelPage.CLUSTERTUNE, requestedPage = PanelPage.CLUSTERTUNE))
        assertFalse(PanelHints.swipeCounts(Hint.CLUSTER_TUNE, PanelPage.MAIN, requestedPage = null))
        // System Shade is on the other side: settling there isn't a swipe to ClusterTune (#116).
        assertFalse(PanelHints.swipeCounts(Hint.CLUSTER_TUNE, PanelPage.SHADE, requestedPage = null))
        // The dock pages in the nav bar, not the body.
        for (page in PanelPage.entries) assertFalse(PanelHints.swipeCounts(Hint.DOCK, page, requestedPage = null))
    }

    @Test
    fun `the dock settling on page 1 counts as a swipe unless a request took it there`() {
        assertTrue(PanelHints.swipeCounts(settledPage = 1, viaRequest = false))
        assertFalse(PanelHints.swipeCounts(settledPage = 1, viaRequest = true))
        assertFalse(PanelHints.swipeCounts(settledPage = 0, viaRequest = false))
    }

    @Test
    fun `body hints name the page they peek toward`() {
        assertEquals(PanelPage.CLUSTERTUNE, Hint.CLUSTER_TUNE.page)
        assertNull(Hint.DOCK.page)
    }

    @Test
    fun `animator scale 0 turns the peeks off`() {
        assertFalse(PanelHints.animationsOn(0f))
        assertTrue(PanelHints.animationsOn(0.5f))
        assertTrue(PanelHints.animationsOn(1f))
    }

    @Test
    fun `the prefs keys stay put`() {
        assertEquals("hint_ct_swipe_seen", Hint.CLUSTER_TUNE.key)
        assertEquals("hint_dock_swipe_seen", Hint.DOCK.key)
        assertEquals("hint_shade_swipe_seen", Hint.SHADE.key)
    }

    // ---- System Shade (#121) ----

    private val shadeReady = ready.copy(shadeOn = true, shadeSeen = false)

    @Test
    fun `System Shade peeks after ClusterTune and before the dock, one per open`() {
        assertEquals(Hint.CLUSTER_TUNE, PanelHints.next(shadeReady))
        assertEquals(Hint.SHADE, PanelHints.next(shadeReady.copy(ctSeen = true)))
        assertEquals(Hint.SHADE, PanelHints.next(shadeReady.copy(ctPagerOn = false)))
        assertNull(PanelHints.next(shadeReady.copy(ctSeen = true, peekedThisOpen = true)))
        assertEquals(Hint.DOCK, PanelHints.next(shadeReady.copy(ctSeen = true, shadeSeen = true)))
    }

    @Test
    fun `System Shade doesn't peek while its page is off, or away from main`() {
        assertEquals(Hint.DOCK, PanelHints.next(shadeReady.copy(ctSeen = true, shadeOn = false)))
        assertNull(PanelHints.next(shadeReady.copy(ctSeen = true, onMain = false)))
        assertNull(PanelHints.next(shadeReady.copy(ctSeen = true, onboardingThisOpen = true)))
    }

    @Test
    fun `System Shade peeks left toward its page, and settling there counts as a swipe`() {
        assertEquals(PanelPage.SHADE, Hint.SHADE.page)
        assertTrue(PanelHints.swipeCounts(Hint.SHADE, PanelPage.SHADE, requestedPage = null))
        assertFalse(PanelHints.swipeCounts(Hint.SHADE, PanelPage.MAIN, requestedPage = null))
        assertFalse(PanelHints.swipeCounts(Hint.SHADE, PanelPage.CLUSTERTUNE, requestedPage = null))
    }
}
