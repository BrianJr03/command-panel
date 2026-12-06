package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.PerAppSwitch.Action
import jr.brian.commandpannel.system.PerAppSwitch.State
import org.junit.Assert.assertEquals
import org.junit.Test

/** The generic rules over values other than keyboards, e.g. a refresh rate encoded as `min:peak`. */
class PerAppSwitchTest {
    private val rules = mapOf("com.game" to "120:120", "com.reader" to "60:60")
    private val supported = setOf("60:60", "60:120", "120:120")

    @Test
    fun `values are opaque strings, so any encoding cycles through enter, hop and leave`() {
        val enter = PerAppSwitch.onForeground("com.game", rules, supported::contains, "60:120", State())
        assertEquals(Action.Switch("120:120"), enter.action)
        assertEquals(State("60:120", "120:120"), enter.state)
        val hop = PerAppSwitch.onForeground("com.reader", rules, supported::contains, "120:120", enter.state)
        assertEquals(Action.Switch("60:60"), hop.action)
        assertEquals(State("60:120", "60:60"), hop.state)
        val leave = PerAppSwitch.onForeground("com.browser", rules, supported::contains, "60:60", hop.state)
        assertEquals(Action.Restore("60:120"), leave.action)
        assertEquals(State(), leave.state)
    }

    @Test
    fun `an unavailable value is skipped like no rule`() {
        val d = PerAppSwitch.onForeground("com.game", rules, { it == "60:60" }, "60:60", State())
        assertEquals(Action.None, d.action)
        assertEquals("120:120", d.missing)
    }

    @Test
    fun `a manual change wins`() {
        assertEquals(State(), PerAppSwitch.onValueChanged("60:60", State("60:120", "120:120")))
        val d = PerAppSwitch.leave(State("60:120", "120:120"), supported::contains, "60:60")
        assertEquals(Action.None, d.action)
        assertEquals("60:60", d.manual)
    }
}
