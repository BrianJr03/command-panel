package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #106: the repository's live in-use check, activation on refresh, and the "isn't answering" watchdog. */
class ClusterTuneActivationTest {

    private val key = ClusterTuneRepository.TILE_KEY

    @Test
    fun `in use reads the roster csv itself`() {
        assertTrue(CtActivation.inUse("wifi,$key,bluetooth", key))
        assertTrue(CtActivation.inUse(key, key))
        assertTrue(CtActivation.inUse("wifi, $key", key))
        assertFalse(CtActivation.inUse("wifi,bluetooth", key))
        assertFalse(CtActivation.inUse("", key))
        assertFalse(CtActivation.inUse(null, key))
        // A key that only contains the tile's key isn't it.
        assertFalse(CtActivation.inUse("${key}_old,wifi", key))
    }

    @Test
    fun `active only while in use and someone holds it`() {
        assertTrue(CtActivation.wanted(inUse = true, serviceStarted = true, holders = 0))
        assertTrue(CtActivation.wanted(inUse = true, serviceStarted = false, holders = 1))
        assertFalse(CtActivation.wanted(inUse = true, serviceStarted = false, holders = 0))
        assertFalse(CtActivation.wanted(inUse = false, serviceStarted = true, holders = 2))
    }

    @Test
    fun `refresh activates an idle repository when the tile is on`() {
        assertEquals(CtActivation.RefreshAction.READ, CtActivation.onRefresh(active = true, inUse = true, serviceStarted = false, holders = 1))
        assertEquals(CtActivation.RefreshAction.ACTIVATE, CtActivation.onRefresh(active = false, inUse = true, serviceStarted = false, holders = 1))
        assertEquals(CtActivation.RefreshAction.ACTIVATE, CtActivation.onRefresh(active = false, inUse = true, serviceStarted = true, holders = 0))
        // Never asks ClusterTune before the switch is on, or with nobody holding it.
        assertEquals(CtActivation.RefreshAction.NONE, CtActivation.onRefresh(active = false, inUse = false, serviceStarted = true, holders = 1))
        assertEquals(CtActivation.RefreshAction.NONE, CtActivation.onRefresh(active = false, inUse = true, serviceStarted = false, holders = 0))
    }

    @Test
    fun `the watchdog checks 10 s after the start`() {
        assertEquals(10_000L, CtWatchdog.STALL_MS)
        assertEquals(10_000L, CtWatchdog.delayUntilCheck(1_000L, 1_000L))
        assertEquals(4_000L, CtWatchdog.delayUntilCheck(1_000L, 7_000L))
        assertEquals(0L, CtWatchdog.delayUntilCheck(1_000L, 30_000L))
        // A clock that went backward never waits longer than the window.
        assertEquals(10_000L, CtWatchdog.delayUntilCheck(5_000L, 1_000L))
    }

    @Test
    fun `stalled only after the wait, with the screen on and someone holding it`() {
        val u = ClusterTuneStatus.Unknown
        assertFalse(CtWatchdog.stalled(u, 0L, 9_999L, screenOn = true, held = true))
        assertTrue(CtWatchdog.stalled(u, 0L, 10_000L, screenOn = true, held = true))
        assertTrue(CtWatchdog.stalled(ClusterTuneStatus.AccessPending, 0L, 12_000L, screenOn = true, held = true))
        assertFalse(CtWatchdog.stalled(u, 0L, 12_000L, screenOn = false, held = true))
        assertFalse(CtWatchdog.stalled(u, 0L, 12_000L, screenOn = true, held = false))
        assertFalse(CtWatchdog.stalled(u, null, 12_000L, screenOn = true, held = true))
        assertFalse(CtWatchdog.stalled(u, 20_000L, 12_000L, screenOn = true, held = true))
    }

    @Test
    fun `any real answer ends the stall`() {
        listOf(
            ClusterTuneStatus.Ready, ClusterTuneStatus.NotInstalled, ClusterTuneStatus.AccessDenied,
            ClusterTuneStatus.Unavailable(null), ClusterTuneStatus.Failed("x"),
        ).forEach { s ->
            assertFalse(s.toString(), CtWatchdog.waiting(s))
            assertFalse(s.toString(), CtWatchdog.stalled(s, 0L, 60_000L, screenOn = true, held = true))
        }
    }
}
