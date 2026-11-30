package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDockTest {

    @Test
    fun parseKeepsOrderAndCapsAtFive() {
        val csv = (1..7).joinToString(",") { "com.app$it/.Main" }
        assertEquals((1..5).map { "com.app$it/.Main" }, AppDock.parseKeys(csv))
    }

    @Test
    fun parseDropsBlankAndBadEntries() {
        val csv = " , com.a/.Main,,nonsense,/.NoPackage,com.b/,com.c/.,com.d/com.d.Home "
        assertEquals(listOf("com.a/.Main", "com.d/com.d.Home"), AppDock.parseKeys(csv))
    }

    @Test
    fun parseDropsDuplicatesIncludingTheShortForm() {
        val csv = "com.a/.Main,com.b/.Main,com.a/.Main,com.a/com.a.Main"
        assertEquals(listOf("com.a/.Main", "com.b/.Main"), AppDock.parseKeys(csv))
    }

    @Test
    fun badEntriesDoNotCountTowardTheCap() {
        val csv = "x,y,z," + (1..5).joinToString(",") { "com.app$it/.Main" }
        assertEquals(5, AppDock.parseKeys(csv).size)
    }

    @Test
    fun nullOrEmptyParsesToNothing() {
        assertEquals(emptyList<String>(), AppDock.parseKeys(null))
        assertEquals(emptyList<String>(), AppDock.parseKeys(""))
    }

    @Test
    fun serializeRoundTripsAndCleans() {
        val keys = listOf("com.a/.Main", "com.b/.Main")
        assertEquals("com.a/.Main,com.b/.Main", AppDock.serializeKeys(keys))
        assertEquals(keys, AppDock.parseKeys(AppDock.serializeKeys(keys)))
        val messy = listOf("com.a/.Main", "com.a/.Main", "bad") + (1..6).map { "com.app$it/.Main" }
        assertEquals(AppDock.MAX, AppDock.parseKeys(AppDock.serializeKeys(messy)).size)
    }

    @Test
    fun pagerOnlyWhenEnabledWithApps() {
        assertFalse("disabled", AppDock.pagerOn(enabled = false, appCount = 3, onboarding = false))
        assertFalse("enabled, no apps", AppDock.pagerOn(enabled = true, appCount = 0, onboarding = false))
        assertTrue("enabled with apps", AppDock.pagerOn(enabled = true, appCount = 1, onboarding = false))
        assertTrue(AppDock.pagerOn(enabled = true, appCount = AppDock.MAX, onboarding = false))
        assertFalse("onboarding", AppDock.pagerOn(enabled = true, appCount = 3, onboarding = true))
    }

    @Test
    fun prefKeysMatchTheContract() {
        assertEquals("app_dock_enabled", AppDock.PREF_ENABLED)
        assertEquals("app_dock_apps", AppDock.PREF_APPS)
        assertEquals("app_dock_hide_labels", AppDock.PREF_HIDE_LABELS)
        assertEquals(5, AppDock.MAX)
    }

    @Test
    fun afterLaunchPlanFollowsQuickLaunch() {
        val top = QuickLaunchDisplay.TOP
        val bottom = QuickLaunchDisplay.BOTTOM
        assertEquals(AfterLaunchPlan(hidePanel = true, watchReturn = false), QuickLaunchAfter.CLOSE.planFor(top))
        assertEquals(AfterLaunchPlan(hidePanel = false, watchReturn = false), QuickLaunchAfter.KEEP_OPEN.planFor(top))
        // Keep open falls back to close when the app opens under the panel.
        assertEquals(AfterLaunchPlan(hidePanel = true, watchReturn = false), QuickLaunchAfter.KEEP_OPEN.planFor(bottom))
        assertEquals(AfterLaunchPlan(hidePanel = true, watchReturn = true), QuickLaunchAfter.REOPEN.planFor(top))
        assertEquals(AfterLaunchPlan(hidePanel = true, watchReturn = true), QuickLaunchAfter.REOPEN.planFor(bottom))
    }
}
