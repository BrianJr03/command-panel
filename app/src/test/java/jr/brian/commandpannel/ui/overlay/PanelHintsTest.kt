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
        ctPagerOn = true, ctSettledPage = 0, ctSeen = false,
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
    fun `never on the ClusterTune page or when the panel opened to it`() {
        assertNull(PanelHints.next(ready.copy(ctStandalone = true)))
        assertNull(PanelHints.next(ready.copy(openRequested = true)))
        assertNull(PanelHints.next(ready.copy(ctSettledPage = 1)))
        // The nav bar is hidden on the ClusterTune page, so the dock waits too.
        assertNull(PanelHints.next(ready.copy(ctSeen = true, ctSettledPage = 1)))
    }

    @Test
    fun `settling on page 1 counts as a swipe unless the open request took it there`() {
        assertTrue(PanelHints.swipeCounts(settledPage = 1, viaRequest = false))
        assertFalse(PanelHints.swipeCounts(settledPage = 1, viaRequest = true))
        assertFalse(PanelHints.swipeCounts(settledPage = 0, viaRequest = false))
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
    }
}
