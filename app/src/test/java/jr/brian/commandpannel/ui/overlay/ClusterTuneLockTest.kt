package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.CtKeepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #107: the ClusterTune card's lock. */
class ClusterTuneLockTest {

    private val counting = CtKeepState.Counting(deadlineMs = 10_000L)

    @Test
    fun `locked turns off everything but the keep bar`() {
        val c = ClusterTuneLock.controls(locked = true, keep = CtKeepState.Idle)
        assertFalse(c.profiles)
        assertFalse(c.sliders)
        assertFalse(c.advanced)
        assertFalse(c.applyReset)
    }

    @Test
    fun `unlocked works as before`() {
        val c = ClusterTuneLock.controls(locked = false, keep = CtKeepState.Idle)
        assertTrue(c.profiles && c.sliders && c.advanced && c.applyReset)
    }

    @Test
    fun `the keep bar answers during a countdown, locked or not`() {
        assertTrue(ClusterTuneLock.controls(locked = true, keep = counting).keepBar)
        assertTrue(ClusterTuneLock.controls(locked = false, keep = counting).keepBar)
        assertTrue(ClusterTuneLock.controls(locked = true, keep = CtKeepState.Stuck).keepBar)
        // The rest still follows the lock during a countdown.
        val locked = ClusterTuneLock.controls(locked = true, keep = counting)
        assertEquals(
            CtPageControls(profiles = false, sliders = false, advanced = false, applyReset = false, keepBar = true),
            locked,
        )
        // No bar shown, nothing to press.
        assertFalse(ClusterTuneLock.controls(locked = true, keep = CtKeepState.Idle).keepBar)
    }

    @Test
    fun `the pager swipes only while locked and not arranging`() {
        assertTrue(ClusterTuneLock.pagerSwipe(locked = true, arranging = false))
        assertFalse(ClusterTuneLock.pagerSwipe(locked = false, arranging = false))
        assertFalse(ClusterTuneLock.pagerSwipe(locked = true, arranging = true))
        assertFalse(ClusterTuneLock.pagerSwipe(locked = false, arranging = true))
    }
}
