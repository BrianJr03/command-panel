package jr.brian.commandpannel.privileged

import jr.brian.commandpannel.privileged.ScreenSwapPolicy.Plan
import jr.brian.commandpannel.system.ScreenSwap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenSwapPolicyTest {

    private val home = setOf("jr.brian.home")

    private fun plan(dump: String, bottom: Int? = 4, excluded: Set<String> = emptySet()) =
        ScreenSwapPolicy.plan(ClearTasksPolicy.parseActivitiesDump(dump), 0, bottom, home, excluded)

    private fun moved(p: Plan): Pair<Int?, Int?> {
        val move = p as Plan.Move
        return move.top?.taskId to move.bottom?.taskId
    }

    // Shaped like `dumpsys activity activities` on the Thor (Android 13): display 0 is the top screen, 4 the bottom.
    private fun dump(top: String, bottom: String) = """
ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
Display #0 (activities from top to bottom):
$top
  * Task{2a1b3c4 #2 type=home I=jr.brian.home/.MainActivity U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{1a2b3c4 u0 jr.brian.home/.MainActivity} t2}
Display #4 (activities from top to bottom):
$bottom
  * Task{5c6d7e8 #333 type=standard A=10215:jr.brian.home U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{49e0d7e u0 jr.brian.home/.MainActivity} t333}
""".trimIndent()

    private val retroArchTop = """
  * Task{8dd6c93 #355 type=standard A=10207:com.retroarch U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    topResumedActivity=ActivityRecord{5040cc9 u0 com.retroarch/.browser.retroactivity.RetroActivityFuture} t355}
    * Hist  #0: ActivityRecord{5040cc9 u0 com.retroarch/.browser.retroactivity.RetroActivityFuture} t355}
"""
    private val firefoxBottom = """
  * Task{6593dec #351 type=standard A=10148:org.mozilla.firefox U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{3c4d5e6 u0 org.mozilla.firefox/.App} t351}
"""
    private val homeBottom = """
  * Task{d2d5f00 #340 type=standard A=10215:jr.brian.home U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{7e8f9a0 u0 jr.brian.home/.MainActivity} t340}
"""
    private val homeTop = """
  * Task{1b2c3d4 #3 type=home I=jr.brian.home/.MainActivity U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{2b3c4d5 u0 jr.brian.home/.MainActivity} t3}
"""

    @Test
    fun `an app on each screen swaps both`() {
        assertEquals(355 to 351, moved(plan(dump(retroArchTop, firefoxBottom))))
    }

    @Test
    fun `one app moves across, either way`() {
        assertEquals(355 to null, moved(plan(dump(retroArchTop, homeBottom))))
        assertEquals(null to 351, moved(plan(dump(homeTop, firefoxBottom))))
    }

    @Test
    fun `home on both screens is nothing to swap`() {
        assertEquals(Plan.Skip(ScreenSwapResult.NothingToSwap), plan(dump(homeTop, homeBottom)))
    }

    @Test
    fun `an excluded app on either screen stops the whole swap and is named`() {
        assertEquals(
            Plan.Skip(ScreenSwapResult.Excluded("org.mozilla.firefox")),
            plan(dump(retroArchTop, firefoxBottom), excluded = setOf("org.mozilla.firefox")),
        )
        assertEquals(
            Plan.Skip(ScreenSwapResult.Excluded("com.retroarch")),
            plan(dump(retroArchTop, homeBottom), excluded = setOf("com.retroarch")),
        )
    }

    @Test
    fun `our own screens, the stock assistant and SystemUI never move`() {
        val ownTop = """
  * Task{aa11bb2 #360 type=standard A=10301:jr.brian.commandpannel.debug U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{bb22cc3 u0 jr.brian.commandpannel.debug/jr.brian.commandpannel.ui.MainActivity} t360}
"""
        val stockBottom = """
  * Task{cc33dd4 #361 type=standard A=10120:com.odin.dualscreen.assistant U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{dd44ee5 u0 com.odin.dualscreen.assistant/.MainActivity} t361}
"""
        assertEquals(Plan.Skip(ScreenSwapResult.NothingToSwap), plan(dump(ownTop, stockBottom)))
        assertEquals(null to 351, moved(plan(dump(ownTop, firefoxBottom))))
    }

    @Test
    fun `a frontend spanning both screens stays put`() {
        // Cocoon's main screen on top and its companion task on the bottom: same package, same uid.
        val cocoonTop = """
  * Task{e1e1e1e #370 type=standard A=10230:com.cocoon U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{e2e2e2e u0 com.cocoon/.MainActivity} t370}
"""
        val cocoonBottom = """
  * Task{f1f1f1f #371 type=standard A=10230:com.cocoon:companion U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{f2f2f2f u0 com.cocoon/.CompanionActivity} t371}
"""
        assertEquals(Plan.Skip(ScreenSwapResult.NothingToSwap), plan(dump(cocoonTop, cocoonBottom)))
    }

    @Test
    fun `a companion with the same uid but another package is still the same app`() {
        val gameTop = """
  * Task{a0a0a0a #380 type=standard A=10240:org.frontend U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{a1a1a1a u0 org.frontend/.Main} t380}
"""
        val companionBottom = """
  * Task{b0b0b0b #381 type=standard A=10240:org.frontend.second U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{b1b1b1b u0 org.frontend.second/.Companion} t381}
"""
        assertEquals(Plan.Skip(ScreenSwapResult.NothingToSwap), plan(dump(gameTop, companionBottom)))
    }

    @Test
    fun `picture-in-picture and freeform windows are skipped for the app under them`() {
        val pipOverRetroArch = """
  * Task{c0c0c0c #390 type=standard A=10250:com.google.android.youtube U=0 visible=true visibleRequested=true mode=pinned translucent=false sz=1}
    * Hist  #0: ActivityRecord{c1c1c1c u0 com.google.android.youtube/.Watch} t390}
""" + retroArchTop
        val freeformOverHome = """
  * Task{d0d0d0d #391 type=standard A=10251:com.example.notes U=0 visible=true visibleRequested=true mode=freeform translucent=false sz=1}
    * Hist  #0: ActivityRecord{d1d1d1d u0 com.example.notes/.Main} t391}
""" + homeBottom
        assertEquals(355 to null, moved(plan(dump(pipOverRetroArch, freeformOverHome))))
    }

    @Test
    fun `an app under a full-screen one is not visible and doesn't move`() {
        val hiddenUnderRetroArch = retroArchTop + """
  * Task{e0e0e0e #392 type=standard A=10252:com.other U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{e3e3e3e u0 com.other/.Main} t392}
"""
        assertEquals(355 to null, moved(plan(dump(hiddenUnderRetroArch, homeBottom))))
    }

    @Test
    fun `no bottom display or an unreadable task list is unavailable`() {
        assertEquals(
            Plan.Skip(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY)),
            plan(dump(retroArchTop, firefoxBottom), bottom = null),
        )
        assertEquals(
            Plan.Skip(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY)),
            plan(dump(retroArchTop, firefoxBottom), bottom = 0),
        )
        assertEquals(
            Plan.Skip(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_TASKS_UNREADABLE)),
            plan("Can't find service: activity"),
        )
    }

    @Test
    fun `an empty bottom display has nothing to give back`() {
        assertEquals(355 to null, moved(plan(dump(retroArchTop, ""))))
    }

    @Test
    fun `activities dump keeps each task's windowing mode`() {
        val tasks = ClearTasksPolicy.parseActivitiesDump(dump(retroArchTop, firefoxBottom))!!
        assertEquals("fullscreen", tasks.first { it.taskId == 355 }.windowingMode)
        val noMode = ClearTasksPolicy.parseActivitiesDump(
            "Display #0 (activities from top to bottom):\n  * Task{1 #9 type=standard U=0 visible=true sz=1}"
        )!!
        assertNull(noMode.single().windowingMode)
    }

    @Test
    fun `a two-screen home's deck stays on the bottom when an app covers its stage`() {
        // Jarngreipr on the Thor: stage (display 0) and deck (display 4) are standard tasks of the home app, uid 10215.
        // Settings covers the stage, so the stage isn't visible and the companion rule can't see the pair; the home
        // package is what keeps the deck in place.
        val dump = """
Display #4 (activities from top to bottom):
  * Task{181c103 #1920 type=standard A=10215:jr.brian.home.jarnfe.deck U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{4a5b6c7 u0 jr.brian.home/.jarnfe.DeckActivity} t1920}
  * Task{35532ca #1901 type=home U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{5b6c7d8 u0 jr.brian.home/.HomeRouterActivity} t1901}
Display #0 (activities from top to bottom):
  * Task{9c8d7e6 #1930 type=standard A=1000:com.android.settings U=0 visible=true visibleRequested=true mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{6c7d8e9 u0 com.android.settings/.Settings} t1930}
  * Task{753835c #1904 type=standard A=10215:jr.brian.home.jarnfe.stage U=0 visible=false visibleRequested=false mode=fullscreen translucent=false sz=1}
    * Hist  #0: ActivityRecord{7d8e9f0 u0 jr.brian.home/.jarnfe.StageActivity} t1904}
""".trimIndent()
        assertEquals(1930 to null, moved(plan(dump)))
    }

    @Test
    fun `brief home resolve output yields the home package`() {
        val out = "priority=0 preferredOrder=0 match=0x108000 specificIndex=-1 isDefault=true\njr.brian.home/.HomeRouterActivity"
        assertEquals(setOf("jr.brian.home"), ClearTasksPolicy.parseHomeResolve(out))
        assertEquals(emptySet<String>(), ClearTasksPolicy.parseHomeResolve("No activity found"))
    }

    @Test
    fun `home resolve output yields the home package without the chooser`() {
        assertEquals(setOf("jr.brian.home"), ClearTasksPolicy.parseHomeResolve("priority=0 preferredOrder=0\n  name=jr.brian.home/.MainActivity"))
        assertEquals(emptySet<String>(), ClearTasksPolicy.parseHomeResolve("name=android/com.android.internal.app.ResolverActivity"))
    }

    @Test
    fun `log line names the result, the moved root tasks and the path`() {
        val helper = PrivilegedAccess.SwapVia.HELPER
        assertEquals(
            "result=Swapped top=355 bottom=351 via=helper",
            ScreenSwap.logLine(ScreenSwapResult.Swapped(355, 351), 355, 351, helper),
        )
        assertEquals(
            "result=MovedOne top=- bottom=351 via=shell",
            ScreenSwap.logLine(ScreenSwapResult.MovedOne(351, 4, 0), null, 351, PrivilegedAccess.SwapVia.SHELL),
        )
        assertEquals(
            "result=Excluded app=com.retroarch top=- bottom=- via=helper",
            ScreenSwap.logLine(ScreenSwapResult.Excluded("com.retroarch"), null, null, helper),
        )
        assertEquals(
            "result=Unavailable reason=move_failed top=- bottom=- via=shell",
            ScreenSwap.logLine(
                ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_MOVE_FAILED), null, null, PrivilegedAccess.SwapVia.SHELL,
            ),
        )
        assertEquals("result=NothingToSwap top=- bottom=- via=helper", ScreenSwap.logLine(ScreenSwapResult.NothingToSwap, null, null, helper))
    }
}
