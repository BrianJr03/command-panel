package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.PerAppSwitch.Action
import jr.brian.commandpannel.system.PerAppSwitch.State
import jr.brian.commandpannel.ui.settings.PerAppRefreshRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Per-app refresh rate (#162): the rules through [PerAppSwitch] over [RefreshRates] values, and the prefs. */
class PerAppRefreshTest {
    private val rules = mapOf("com.game" to 120, "com.reader" to 60).mapValues { RefreshRates.forRule(it.value) }
    private val available: (String) -> Boolean = { RefreshRates.decode(it) != null }
    private val adaptive = RefreshRates.encode(60f, 120f)

    private fun fg(pkg: String, current: String, state: State) =
        PerAppSwitch.onForeground(pkg, rules, available, current, state)

    @Test
    fun `values encode min and peak, whole numbers without a decimal point`() {
        assertEquals("60:120", adaptive)
        assertEquals("120:120", RefreshRates.forRule(120))
        assertEquals("0:90.5", RefreshRates.encode(0f, 90.5f))
        assertEquals(60f to 120f, RefreshRates.decode("60:120"))
        assertEquals(0f to 90.5f, RefreshRates.decode("0:90.5"))
        assertNull(RefreshRates.decode("120"))
        assertNull(RefreshRates.decode("a:b"))
        assertNull(RefreshRates.decode("-1:60"))
    }

    @Test
    fun `entering saves the adaptive setup and switches both values`() {
        val d = fg("com.reader", adaptive, State())
        assertEquals(Action.Switch("60:60"), d.action)
        assertEquals(State(adaptive, "60:60"), d.state)
    }

    @Test
    fun `leaving puts the adaptive setup back exactly`() {
        val d = fg("com.browser", "60:60", State(adaptive, "60:60"))
        assertEquals(Action.Restore(adaptive), d.action)
        assertEquals(State(), d.state)
    }

    @Test
    fun `hopping between apps with rules keeps the original`() {
        val first = fg("com.reader", adaptive, State())
        val hop = fg("com.game", "60:60", first.state)
        assertEquals(Action.Switch("120:120"), hop.action)
        assertEquals(State(adaptive, "120:120"), hop.state)
        assertEquals(Action.Restore(adaptive), fg("com.browser", "120:120", hop.state).action)
    }

    @Test
    fun `a flip on the Frame Rate card while in the app wins`() {
        // The card writes min then peak: the first change already counts as the user's.
        assertEquals(State(), PerAppSwitch.onValueChanged("120:60", State(adaptive, "60:60")))
        assertEquals(State(), PerAppSwitch.onValueChanged("120:120", State(adaptive, "60:60")))
        // Our own switch, read back once both are written, isn't.
        assertNull(PerAppSwitch.onValueChanged("60:60", State(adaptive, "60:60")))
        assertEquals(Action.None, fg("com.browser", "120:120", State()).action)
    }

    @Test
    fun `startup and turning the feature off restore what a rule left`() {
        assertEquals(Action.Restore(adaptive), PerAppSwitch.onStartup(State(adaptive, "60:60"), available, "60:60").action)
        assertEquals(Action.Restore(adaptive), PerAppSwitch.leave(State(adaptive, "60:60"), available, "60:60").action)
        // Changed by hand while Command Panel was down: left alone.
        assertEquals(Action.None, PerAppSwitch.onStartup(State(adaptive, "60:60"), available, "120:120").action)
    }

    @Test
    fun `a rule for the rate already in use switches nothing and restores nothing`() {
        val d = fg("com.game", "120:120", State())
        assertEquals(Action.None, d.action)
        assertEquals(Action.None, fg("com.browser", "120:120", d.state).action)
    }

    @Test
    fun `rules round-trip through the pref, keeping only 60 and 120`() {
        val saved = mapOf("com.game" to 120, "com.reader" to 60)
        assertEquals(saved, PerAppRefreshPrefs.decodeRules(PerAppRefreshPrefs.encodeRules(saved)))
        assertEquals(emptyMap<String, Int>(), PerAppRefreshPrefs.decodeRules(null))
        assertEquals(emptyMap<String, Int>(), PerAppRefreshPrefs.decodeRules("not json"))
        assertEquals(mapOf("a" to 60), PerAppRefreshPrefs.decodeRules("""{" a ":"60","b":"90","c":"x"}"""))
    }

    @Test
    fun `card rows sort by label, and set refuses rates other than 60 and 120`() {
        val rows = PerAppRefreshRules.rows(
            mapOf("com.z" to 60, "com.a" to 120, "com.gone" to 60),
            mapOf("com.z" to "Zeta", "com.a" to "alpha", "com.gone" to null),
        )
        assertEquals(listOf("com.a", "com.z", "com.gone"), rows.map { it.packageName })
        val r = PerAppRefreshRules.set(emptyMap(), " com.game ", 120)
        assertEquals(mapOf("com.game" to 120), r)
        assertEquals(r, PerAppRefreshRules.set(r, "com.game", 90))
        assertEquals(r, PerAppRefreshRules.set(r, " ", 60))
        assertEquals(emptyMap<String, Int>(), PerAppRefreshRules.remove(r, "com.game"))
    }
}
