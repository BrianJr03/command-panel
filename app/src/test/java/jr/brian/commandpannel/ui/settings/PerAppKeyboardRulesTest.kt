package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.system.ImeSwitcher
import org.junit.Assert.assertEquals
import org.junit.Test

class PerAppKeyboardRulesTest {
    private val futo = "org.futo.inputmethod.latin/.LatinIME"
    private val gone = "com.removed.keyboard/.Ime"
    private val imes = listOf(ImeSwitcher.Ime(futo, "FUTO Keyboard"))

    @Test
    fun `rows sort by app label, mark a keyboard that isn't enabled, and put unnamed apps last`() {
        val rows = PerAppKeyboardRules.rows(
            mapOf("com.zeta" to futo, "com.alpha" to gone, "com.unknown" to futo),
            mapOf("com.zeta" to "Zeta", "com.alpha" to "alpha", "com.unknown" to null),
            imes,
        )
        assertEquals(listOf("com.alpha", "com.zeta", "com.unknown"), rows.map { it.packageName })
        assertEquals(listOf(null, "FUTO Keyboard", "FUTO Keyboard"), rows.map { it.imeLabel })
    }

    @Test
    fun `set and remove trim, and blanks change nothing`() {
        val rules = PerAppKeyboardRules.set(emptyMap(), " com.game ", futo)
        assertEquals(mapOf("com.game" to futo), rules)
        assertEquals(rules, PerAppKeyboardRules.set(rules, " ", futo))
        assertEquals(rules, PerAppKeyboardRules.set(rules, "com.other", " "))
        assertEquals(mapOf("com.game" to gone), PerAppKeyboardRules.set(rules, "com.game", gone))
        assertEquals(emptyMap<String, String>(), PerAppKeyboardRules.remove(rules, "com.game "))
    }
}
