package jr.brian.commandpannel.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwapExcludedAppsTest {

    @Test
    fun `add trims, skips blanks and never duplicates`() {
        val one = SwapExcludedApps.add(emptySet(), " com.a ")
        assertEquals(setOf("com.a"), one)
        assertEquals(one, SwapExcludedApps.add(one, "com.a"))
        assertEquals(one, SwapExcludedApps.add(one, "   "))
        assertEquals(setOf("com.a", "com.b"), SwapExcludedApps.add(one, "com.b"))
    }

    @Test
    fun `remove drops only that app, and a missing one changes nothing`() {
        val set = setOf("com.a", "com.b")
        assertEquals(setOf("com.b"), SwapExcludedApps.remove(set, "com.a"))
        assertEquals(set, SwapExcludedApps.remove(set, "com.zzz"))
        assertEquals(emptySet<String>(), SwapExcludedApps.remove(setOf("com.a"), " com.a "))
    }

    @Test
    fun `normalize cleans a stored set`() {
        assertEquals(setOf("com.a", "com.b"), SwapExcludedApps.normalize(listOf("com.b", " com.a", "", "com.b")))
    }

    @Test
    fun `rows list installed apps by label, then uninstalled ones by package`() {
        val rows = SwapExcludedApps.rows(
            setOf("com.gone", "com.z", "com.a", "com.also.gone"),
            mapOf("com.z" to "alpha", "com.a" to "Zeta", "com.gone" to null, "com.also.gone" to null),
        )
        assertEquals(listOf("com.z", "com.a", "com.also.gone", "com.gone"), rows.map { it.packageName })
        assertEquals(listOf(true, true, false, false), rows.map { it.installed })
        assertNull(rows[2].label)
    }

    @Test
    fun `rows still loading count as installed, so they aren't called uninstalled`() {
        val rows = SwapExcludedApps.rows(setOf("com.a"), emptyMap())
        assertEquals(listOf(SwapExcludedRow("com.a", null, installed = true)), rows)
    }

    @Test
    fun `picker skips excluded apps, dedupes packages and filters by query`() {
        val installed = listOf(
            SwapPickerApp("com.emu", "RetroArch"),
            SwapPickerApp("com.emu", "RetroArch (second launcher)"),
            SwapPickerApp("com.game", "Big Game"),
            SwapPickerApp("com.excluded", "Already Here"),
        )
        assertEquals(
            listOf("com.game", "com.emu"),
            SwapExcludedApps.pickable(installed, setOf("com.excluded"), "").map { it.packageName },
        )
        assertEquals(listOf("com.emu"), SwapExcludedApps.pickable(installed, emptySet(), " retro ").map { it.packageName })
        assertEquals(listOf("com.game"), SwapExcludedApps.pickable(installed, emptySet(), "COM.GA").map { it.packageName })
    }

    @Test
    fun `focus after a remove goes to the next row, else the previous, else Add`() {
        val rows = listOf("a", "b", "c")
        assertEquals("c", SwapExcludedApps.focusAfterRemove(rows, "b"))
        assertEquals("b", SwapExcludedApps.focusAfterRemove(rows, "c"))
        assertNull(SwapExcludedApps.focusAfterRemove(listOf("a"), "a"))
        assertNull(SwapExcludedApps.focusAfterRemove(rows, "zzz"))
    }
}
