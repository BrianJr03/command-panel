package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.CtKeepState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #112: the hint a tap on a locked ClusterTune control shows. */
class ClusterTuneLockHintTest {

    private val h = ClusterTuneLockHint

    @Test
    fun `only a locked control shows the hint`() {
        assertTrue(h.triggers(locked = true, controlActive = false))
        assertFalse(h.triggers(locked = false, controlActive = true))
        assertFalse(h.triggers(locked = false, controlActive = false))
    }

    @Test
    fun `the keep bar never shows the hint, locked or not`() {
        val counting = CtKeepState.Counting(deadlineMs = 10_000L)
        val c = ClusterTuneLock.controls(locked = true, keep = counting)
        assertFalse(h.triggers(locked = true, controlActive = c.keepBar))
        // Everything else the lock turned off does.
        assertTrue(h.triggers(locked = true, controlActive = c.profiles))
        assertTrue(h.triggers(locked = true, controlActive = c.sliders))
        assertTrue(h.triggers(locked = true, controlActive = c.advanced))
        assertTrue(h.triggers(locked = true, controlActive = c.applyReset))
    }

    @Test
    fun `a swipe or a long press isn't a tap`() {
        assertTrue(h.isTap(maxDistancePx = 3f, durationMs = 120, slopPx = 8f))
        assertFalse(h.isTap(maxDistancePx = 8f, durationMs = 120, slopPx = 8f))
        assertFalse(h.isTap(maxDistancePx = 200f, durationMs = 90, slopPx = 8f))
        assertTrue(h.isTap(maxDistancePx = 0f, durationMs = h.MAX_TAP_MS, slopPx = 8f))
        assertFalse(h.isTap(maxDistancePx = 0f, durationMs = h.MAX_TAP_MS + 1, slopPx = 8f))
        assertFalse(h.isTap(maxDistancePx = 0f, durationMs = -1, slopPx = 8f))
    }

    @Test
    fun `the hint shows for a while, then clears`() {
        assertFalse(h.visible(shownAtMs = null, nowMs = 1_000, locked = true))
        assertTrue(h.visible(shownAtMs = 1_000, nowMs = 1_000, locked = true))
        assertTrue(h.visible(shownAtMs = 1_000, nowMs = 1_000 + h.SHOW_MS - 1, locked = true))
        assertFalse(h.visible(shownAtMs = 1_000, nowMs = 1_000 + h.SHOW_MS, locked = true))
        // A clock that went backward never shows a stale hint.
        assertFalse(h.visible(shownAtMs = 5_000, nowMs = 1_000, locked = true))
    }

    @Test
    fun `unlocking clears the hint at once`() {
        assertFalse(h.visible(shownAtMs = 1_000, nowMs = 1_100, locked = false))
    }

    @Test
    fun `remaining time counts down to zero`() {
        assertEquals(h.SHOW_MS, h.remainingMs(1_000, 1_000))
        assertEquals(h.SHOW_MS - 400, h.remainingMs(1_000, 1_400))
        assertEquals(0L, h.remainingMs(1_000, 1_000 + h.SHOW_MS + 50))
        assertEquals(0L, h.remainingMs(null, 1_000))
        assertEquals(0L, h.remainingMs(5_000, 1_000))
    }
}
