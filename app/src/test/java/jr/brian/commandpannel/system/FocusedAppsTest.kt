package jr.brian.commandpannel.system

import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.privileged.helper.FocusedTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FocusedAppsTest {
    private val keyboard = "keyboard"
    private val refresh = "refresh"

    @Test
    fun `ignored apps and floating windows don't count`() {
        for (pkg in listOf(
            "jr.brian.commandpannel", "jr.brian.commandpannel.debug", "com.android.systemui",
            "com.odin.dualscreen.assistant", "jr.brian.thorkbm", "jr.brian.thorkbm.debug",
        )) assertFalse(pkg, FocusedApps.counts(pkg, ClearTasksPolicy.ACTIVITY_TYPE_STANDARD, 1))
        assertFalse(FocusedApps.counts("com.video", ClearTasksPolicy.ACTIVITY_TYPE_STANDARD, FocusedTask.WINDOWING_MODE_PINNED))
        assertFalse(FocusedApps.counts("com.video", ClearTasksPolicy.ACTIVITY_TYPE_STANDARD, FocusedTask.WINDOWING_MODE_FREEFORM))
        assertFalse(FocusedApps.counts("com.android.launcher3", ClearTasksPolicy.ACTIVITY_TYPE_RECENTS, 1))
        assertFalse(FocusedApps.counts("", ClearTasksPolicy.ACTIVITY_TYPE_STANDARD, 1))
        assertTrue(FocusedApps.counts("com.game", ClearTasksPolicy.ACTIVITY_TYPE_STANDARD, 1))
        assertTrue(FocusedApps.counts("com.android.launcher3", ClearTasksPolicy.ACTIVITY_TYPE_HOME, 1))
        // The usage-stats fallback knows neither.
        assertTrue(FocusedApps.counts("com.game", -1, -1))
    }

    @Test
    fun `polls only while started, with the screen on and an active subscriber`() {
        assertTrue(FocusedApps.shouldPoll(started = true, screenOn = true, anyActive = true))
        assertFalse(FocusedApps.shouldPoll(started = false, screenOn = true, anyActive = true))
        assertFalse(FocusedApps.shouldPoll(started = true, screenOn = false, anyActive = true))
        assertFalse(FocusedApps.shouldPoll(started = true, screenOn = true, anyActive = false))
    }

    @Test
    fun `focus settles only after the delay, and each app is reported once`() {
        val d = FocusDebounce<String>(300)
        val active = listOf(keyboard)
        assertEquals(emptyList<String>(), d.offer("com.game", 0, active))
        assertEquals(emptyList<String>(), d.offer("com.game", 250, active))
        assertEquals(active, d.offer("com.game", 300, active))
        assertEquals(emptyList<String>(), d.offer("com.game", 600, active))
    }

    @Test
    fun `a quick hop through an app never reports it`() {
        val d = FocusDebounce<String>(300)
        val active = listOf(keyboard)
        d.offer("com.browser", 0, active)
        assertEquals(active, d.offer("com.browser", 300, active))
        assertEquals(emptyList<String>(), d.offer("com.game", 400, active))
        assertEquals(emptyList<String>(), d.offer("com.browser", 550, active))
        // Back on the one already reported: nothing new.
        assertEquals(emptyList<String>(), d.offer("com.browser", 900, active))
        assertEquals(emptyList<String>(), d.offer("com.notes", 1000, active))
        assertEquals(active, d.offer("com.notes", 1300, active))
    }

    @Test
    fun `a reset re-reports the focused app to that subscriber only`() {
        val d = FocusDebounce<String>(300)
        val both = listOf(keyboard, refresh)
        d.offer("com.game", 0, both)
        assertEquals(both, d.offer("com.game", 300, both))
        d.reset(refresh)
        assertEquals(listOf(refresh), d.offer("com.game", 350, both))
        assertEquals(emptyList<String>(), d.offer("com.game", 400, both))
    }

    @Test
    fun `only active subscribers hear, and one turning on later gets the app focused now`() {
        val d = FocusDebounce<String>(300)
        d.offer("com.game", 0, listOf(keyboard))
        assertEquals(listOf(keyboard), d.offer("com.game", 300, listOf(keyboard)))
        assertEquals(listOf(refresh), d.offer("com.game", 400, listOf(keyboard, refresh)))
    }

    @Test
    fun `a subscriber that went inactive is told again when it comes back`() {
        val d = FocusDebounce<String>(300)
        d.offer("com.game", 0, listOf(keyboard))
        assertEquals(listOf(keyboard), d.offer("com.game", 300, listOf(keyboard)))
        assertEquals(emptyList<String>(), d.offer("com.game", 400, emptyList()))
        assertEquals(listOf(keyboard), d.offer("com.game", 500, listOf(keyboard)))
    }

    @Test
    fun `clear starts over, including the settle delay`() {
        val d = FocusDebounce<String>(300)
        d.offer("com.game", 0, listOf(keyboard))
        d.offer("com.game", 300, listOf(keyboard))
        d.clear()
        assertEquals(emptyList<String>(), d.offer("com.game", 400, listOf(keyboard)))
        assertEquals(listOf(keyboard), d.offer("com.game", 700, listOf(keyboard)))
    }
}
