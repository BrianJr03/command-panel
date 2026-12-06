package jr.brian.commandpannel.system

import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.system.PerAppSwitch.Action
import jr.brian.commandpannel.system.PerAppSwitch.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeRulesTest {
    private val gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
    private val futo = "org.futo.inputmethod.latin/.LatinIME"
    private val aosp = "com.android.inputmethod.latin/.LatinIME"
    private val enabled = setOf(gboard, futo, aosp)
    private val rules = mapOf("com.game" to futo, "com.notes" to aosp)

    private fun fg(pkg: String, current: String?, state: State, enabledSet: Set<String> = enabled) =
        ImeRules.onForeground(pkg, rules, enabledSet, current, state)

    @Test
    fun `entering an app with a rule saves the keyboard in use and switches`() {
        val d = fg("com.game", gboard, State())
        assertEquals(Action.Switch(futo), d.action)
        assertEquals(State(restorePoint = gboard, lastSet = futo), d.state)
    }

    @Test
    fun `leaving to an app without a rule restores and clears the restore point`() {
        val d = fg("com.browser", futo, State(gboard, futo))
        assertEquals(Action.Restore(gboard), d.action)
        assertEquals(State(), d.state)
    }

    @Test
    fun `the home screen counts as an app without a rule`() {
        assertTrue(FocusedApps.counts("com.android.launcher3", ClearTasksPolicy.ACTIVITY_TYPE_HOME, 1))
        assertEquals(Action.Restore(gboard), fg("com.android.launcher3", futo, State(gboard, futo)).action)
    }

    @Test
    fun `hopping between apps with rules keeps the original restore point`() {
        val first = fg("com.game", gboard, State())
        val second = fg("com.notes", futo, first.state)
        assertEquals(Action.Switch(aosp), second.action)
        assertEquals(State(restorePoint = gboard, lastSet = aosp), second.state)
        val out = fg("com.browser", aosp, second.state)
        assertEquals(Action.Restore(gboard), out.action)
    }

    @Test
    fun `no rule in effect and no rule here does nothing`() {
        val d = fg("com.browser", gboard, State())
        assertEquals(Action.None, d.action)
        assertEquals(State(), d.state)
    }

    @Test
    fun `a rule for the keyboard already in use saves the restore point without switching`() {
        val d = fg("com.game", futo, State())
        assertEquals(Action.None, d.action)
        assertEquals(State(futo, futo), d.state)
        // Leaving then has nothing to change.
        assertEquals(Action.None, fg("com.browser", futo, d.state).action)
    }

    @Test
    fun `a manual change while in the app wins`() {
        val inGame = fg("com.game", gboard, State()).state
        // The user picks AOSP by hand: the observer drops the restore point.
        val cleared = ImeRules.onImeChanged(aosp, inGame)
        assertEquals(State(), cleared)
        assertEquals(Action.None, fg("com.browser", aosp, cleared!!).action)
    }

    @Test
    fun `a manual change the observer missed is still caught on leaving`() {
        val d = fg("com.browser", aosp, State(gboard, futo))
        assertEquals(Action.None, d.action)
        assertEquals(State(), d.state)
        assertEquals(aosp, d.manual)
    }

    @Test
    fun `after a manual change, the next app with a rule starts a fresh restore point`() {
        val d = fg("com.notes", gboard, State(futo, futo))
        assertEquals(Action.Switch(aosp), d.action)
        assertEquals(State(restorePoint = gboard, lastSet = aosp), d.state)
    }

    @Test
    fun `our own switch isn't a manual change`() {
        assertNull(ImeRules.onImeChanged(futo, State(gboard, futo)))
        // Nothing in effect: any change is just the user's, nothing to clear.
        assertNull(ImeRules.onImeChanged(aosp, State()))
    }

    @Test
    fun `a rule whose keyboard is gone is skipped and treated as no rule`() {
        val withoutFuto = setOf(gboard, aosp)
        val fresh = fg("com.game", gboard, State(), withoutFuto)
        assertEquals(Action.None, fresh.action)
        assertEquals(futo, fresh.missing)
        assertEquals(State(), fresh.state)
        // Coming from another rule, it restores like any app without one.
        val hop = fg("com.game", aosp, State(gboard, aosp), withoutFuto)
        assertEquals(Action.Restore(gboard), hop.action)
        assertEquals(futo, hop.missing)
    }

    @Test
    fun `a restore point whose keyboard is gone is dropped`() {
        val d = ImeRules.leave(State(gboard, futo), setOf(futo, aosp), futo)
        assertEquals(Action.None, d.action)
        assertEquals(gboard, d.missing)
        assertEquals(State(), d.state)
    }

    @Test
    fun `startup after a crash or kill restores what a rule left`() {
        val d = ImeRules.onStartup(State(gboard, futo), enabled, futo)
        assertEquals(Action.Restore(gboard), d.action)
        assertEquals(State(), d.state)
        // Changed by hand while Command Panel was down: left alone.
        assertEquals(Action.None, ImeRules.onStartup(State(gboard, futo), enabled, aosp).action)
        // Nothing saved: nothing to do.
        assertEquals(Action.None, ImeRules.onStartup(State(), enabled, gboard).action)
    }

    @Test
    fun `turning the feature off restores like leaving`() {
        assertEquals(Action.Restore(gboard), ImeRules.leave(State(gboard, futo), enabled, futo).action)
    }

    @Test
    fun `rules round-trip through the pref, and a broken pref is no rules`() {
        val json = ImeRulesPrefs.encodeRules(rules)
        assertEquals(rules, ImeRulesPrefs.decodeRules(json))
        assertEquals(emptyMap<String, String>(), ImeRulesPrefs.decodeRules(null))
        assertEquals(emptyMap<String, String>(), ImeRulesPrefs.decodeRules("not json"))
        assertEquals(mapOf("a" to "b/.B"), ImeRulesPrefs.decodeRules("""{" a ":" b/.B ","c":""}"""))
    }
}
