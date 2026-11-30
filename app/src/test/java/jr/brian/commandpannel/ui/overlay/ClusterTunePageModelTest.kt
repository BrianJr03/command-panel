package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtAppDetection
import jr.brian.commandpannel.system.CtApps
import jr.brian.commandpannel.system.CtAutoTune
import jr.brian.commandpannel.system.CtEffective
import jr.brian.commandpannel.system.CtProfile
import jr.brian.commandpannel.system.CtProfileRef
import jr.brian.commandpannel.system.CtProfiles
import jr.brian.commandpannel.system.CtState
import jr.brian.commandpannel.ui.overlay.ClusterTunePageModel.OpenTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterTunePageModelTest {

    private fun state(profileId: String?, effective: CtEffective? = null) = CtState(
        profile = profileId?.let { CtProfileRef(it, "Name of $it") },
        executionMethod = "pserver", cpu = emptyList(), gpu = null, effective = effective, autoTune = null,
        appDetection = null,
    )

    private fun profile(id: String, name: String = id, source: String = Ct.SOURCE_BUNDLED) =
        CtProfile(id, name, source, emptyList(), null)

    private val profiles = CtProfiles(
        available = true, unavailableReason = null, executionMethod = "pserver",
        profiles = listOf(
            profile(Ct.PROFILE_STOCK, "Stock", Ct.SOURCE_VIRTUAL),
            profile("bundled_small", "Small Underclock"),
            profile("bundled_large", "Large Underclock"),
            profile("mine", "Mine", Ct.SOURCE_USER),
        ),
    )

    private fun ready(liveId: String?, effective: CtEffective? = null) =
        ClusterTuneUi(status = ClusterTuneStatus.Ready, state = state(liveId, effective), profiles = profiles)

    // ---- when the pager is on ----

    @Test
    fun `the pager needs the pref and the tile, in the real panel, outside onboarding`() {
        assertTrue(ClusterTunePageModel.pagerOn(swipePref = true, tileInUse = true, onboarding = false, panelWindow = true))
        assertFalse(ClusterTunePageModel.pagerOn(swipePref = false, tileInUse = true, onboarding = false, panelWindow = true))
        assertFalse(ClusterTunePageModel.pagerOn(swipePref = true, tileInUse = false, onboarding = false, panelWindow = true))
        assertFalse(ClusterTunePageModel.pagerOn(swipePref = true, tileInUse = true, onboarding = true, panelWindow = true))
        assertFalse(ClusterTunePageModel.pagerOn(swipePref = true, tileInUse = true, onboarding = false, panelWindow = false))
    }

    @Test
    fun `open screen goes to the pager page, else the page on its own, else nowhere`() {
        assertEquals(OpenTarget.PAGER_PAGE, ClusterTunePageModel.openTarget(pagerOn = true, tileInUse = true))
        assertEquals(OpenTarget.STANDALONE, ClusterTunePageModel.openTarget(pagerOn = false, tileInUse = true))
        assertEquals(OpenTarget.NONE, ClusterTunePageModel.openTarget(pagerOn = false, tileInUse = false))
    }

    // ---- page reset ----

    @Test
    fun `a panel opens on the page it was left on, or ClusterTune when just asked for`() {
        assertEquals(0, ClusterTunePageModel.initialPage(pagerOn = true, openRequested = false))
        assertEquals(1, ClusterTunePageModel.initialPage(pagerOn = true, openRequested = false, lastPage = 1))
        assertEquals(1, ClusterTunePageModel.initialPage(pagerOn = true, openRequested = true))
        assertEquals(1, ClusterTunePageModel.initialPage(pagerOn = true, openRequested = true, lastPage = 0))
        // With the pager off there's only the main page, whatever was saved.
        assertEquals(0, ClusterTunePageModel.initialPage(pagerOn = false, openRequested = true))
        assertEquals(0, ClusterTunePageModel.initialPage(pagerOn = false, openRequested = false, lastPage = 1))
        // A saved page the pager doesn't have falls back to the main page.
        assertEquals(0, ClusterTunePageModel.initialPage(pagerOn = true, openRequested = false, lastPage = 5))
    }

    @Test
    fun `a saved page is restored only when the pager still has it`() {
        assertEquals(2, PanelPages.restore(2, pageCount = 3))
        assertEquals(0, PanelPages.restore(3, pageCount = 3)) // tiles removed since: back to the first page
        assertEquals(0, PanelPages.restore(-1, pageCount = 3))
        assertEquals(0, PanelPages.restore(1, pageCount = 0))
    }

    @Test
    fun `a stale open request is dropped`() {
        assertTrue(ClusterTunePageModel.requestFresh(1_000, 1_000))
        assertTrue(ClusterTunePageModel.requestFresh(1_000, 1_000 + ClusterTunePageModel.REQUEST_TTL_MS))
        assertFalse(ClusterTunePageModel.requestFresh(1_000, 1_001 + ClusterTunePageModel.REQUEST_TTL_MS))
        assertFalse(ClusterTunePageModel.requestFresh(null, 1_000))
        assertFalse(ClusterTunePageModel.requestFresh(2_000, 1_000)) // clock went backwards: a reboot, not fresh
    }

    @Test
    fun `arrange mode only from the settled main page`() {
        assertTrue(ClusterTunePageModel.arrangeAllowed(pagerOn = false, settledPage = 0, standalone = false))
        assertTrue(ClusterTunePageModel.arrangeAllowed(pagerOn = true, settledPage = 0, standalone = false))
        assertFalse(ClusterTunePageModel.arrangeAllowed(pagerOn = true, settledPage = 1, standalone = false))
        assertFalse(ClusterTunePageModel.arrangeAllowed(pagerOn = false, settledPage = 0, standalone = true))
    }

    @Test
    fun `the nav bar hides only while the ClusterTune page shows`() {
        assertFalse(ClusterTunePageModel.navHidden(standalone = false, pagerOn = false, currentPage = 0))
        assertFalse(ClusterTunePageModel.navHidden(standalone = false, pagerOn = true, currentPage = 0))
        assertTrue(ClusterTunePageModel.navHidden(standalone = false, pagerOn = true, currentPage = 1))
        assertTrue(ClusterTunePageModel.navHidden(standalone = true, pagerOn = false, currentPage = 0))
        // The pager turned off while on page 1 drops back to the main page; the stale page number doesn't hide the bar.
        assertFalse(ClusterTunePageModel.navHidden(standalone = false, pagerOn = false, currentPage = 1))
    }

    // ---- header source ----

    @Test
    fun `the header names the app behind an app assignment, by label or package`() {
        val app = CtEffective("app", "bundled_large", "Large Underclock", listOf("com.mihoyo.genshin"))
        assertEquals(CtSourceLine.App("Genshin Impact"), ClusterTunePageModel.sourceLine(app) { "Genshin Impact" })
        assertEquals(CtSourceLine.App("com.mihoyo.genshin"), ClusterTunePageModel.sourceLine(app) { null })
        assertEquals(CtSourceLine.App("com.mihoyo.genshin"), ClusterTunePageModel.sourceLine(app) { " " })
        // An app source without a package says nothing rather than a bare "app:".
        assertNull(ClusterTunePageModel.sourceLine(app.copy(packages = emptyList())) { "x" })
    }

    @Test
    fun `sleep and combined sources show, the user's own picks don't`() {
        assertEquals(CtSourceLine.Sleep, ClusterTunePageModel.sourceLine(CtEffective("sleep", null, null, emptyList())) { null })
        assertEquals(
            CtSourceLine.Combined("Game"),
            ClusterTunePageModel.sourceLine(CtEffective("combined", null, null, listOf("a.b"))) { "Game" },
        )
        assertEquals(CtSourceLine.Combined(null), ClusterTunePageModel.sourceLine(CtEffective("combined", null, null, emptyList())) { null })
        for (source in listOf("normal", "manual", "stock", "")) {
            assertNull(source, ClusterTunePageModel.sourceLine(CtEffective(source, null, null, listOf("a.b"))) { "Game" })
        }
        assertNull(ClusterTunePageModel.sourceLine(null) { "Game" })
    }

    @Test
    fun `the live name is the profile's, or null for custom values`() {
        assertEquals("Name of bundled_large", ClusterTunePageModel.liveProfileName(ready("bundled_large")))
        assertNull(ClusterTunePageModel.liveProfileName(ready(null)))
        assertNull(ClusterTunePageModel.liveProfileName(ClusterTuneUi()))
    }

    @Test
    fun `the header falls back to the applying setting's name, then Custom`() {
        val gameCustom = CtEffective("app", "app:com.game", "Genshin settings", listOf("com.game"))
        assertEquals("Name of mine", ClusterTunePageModel.liveName(ready("mine", gameCustom)))
        assertEquals("Genshin settings", ClusterTunePageModel.liveName(ready(null, gameCustom)))
        assertNull(ClusterTunePageModel.liveName(ready(null, gameCustom.copy(name = " "))))
        assertNull(ClusterTunePageModel.liveName(ready(null)))
    }

    // ---- Auto Tune and app detection ----

    private fun auto(active: Boolean = true, target: Int? = 60, measured: Double? = 57.6, status: String? = "optimizing") =
        CtAutoTune(enabled = true, active = active, targetFps = target, packageName = "com.game", status = status,
            reason = null, measuredFps = measured, frameBackend = null, message = null)

    @Test
    fun `the Auto Tune line shows only while it runs, with measured and target FPS and the status`() {
        assertNull(ClusterTunePageModel.autoTuneLine(null))
        assertNull(ClusterTunePageModel.autoTuneLine(auto(active = false)))
        assertEquals(CtAutoTuneLine(60, 58, CtAutoTuneStatus.OPTIMIZING), ClusterTunePageModel.autoTuneLine(auto()))
        assertEquals(CtAutoTuneLine(60, 58, CtAutoTuneStatus.MONITORING), ClusterTunePageModel.autoTuneLine(auto(status = "monitoring")))
        // Still waiting for frames: any measured value is stale, so it isn't shown.
        assertEquals(CtAutoTuneLine(60, null, CtAutoTuneStatus.WAITING), ClusterTunePageModel.autoTuneLine(auto(status = "waiting_for_frames")))
        // Statuses we don't know (like "stopped") and missing numbers are left out, not guessed.
        assertEquals(CtAutoTuneLine(null, null, null), ClusterTunePageModel.autoTuneLine(auto(target = null, measured = null, status = "stopped")))
    }

    @Test
    fun `app detection being down is said only when per-app settings or Auto Tune need it`() {
        val down = CtAppDetection(connected = false, error = "x")
        val base = ready("mine")
        fun withDetection(d: CtAppDetection?, apps: CtApps? = null, autoOn: Boolean = false) =
            base.copy(state = base.state!!.copy(appDetection = d, autoTune = if (autoOn) auto(active = false) else null), apps = apps)
        assertFalse(ClusterTunePageModel.detectionDown(withDetection(down)))
        assertTrue(ClusterTunePageModel.detectionDown(withDetection(down, autoOn = true)))
        assertTrue(ClusterTunePageModel.detectionDown(withDetection(down, apps = CtApps(true, down, emptyList()))))
        assertFalse(ClusterTunePageModel.detectionDown(withDetection(CtAppDetection(true, null), autoOn = true)))
        assertFalse(ClusterTunePageModel.detectionDown(withDetection(null, autoOn = true)))
    }

    // ---- live chip ----

    @Test
    fun `only the live profile's chip is lit, and only once ClusterTune is ready`() {
        val ui = ready("bundled_small")
        assertTrue(ClusterTunePageModel.isLive(ui, "bundled_small"))
        assertFalse(ClusterTunePageModel.isLive(ui, "bundled_large"))
        assertFalse(ClusterTunePageModel.isLive(ui, Ct.PROFILE_STOCK))
        assertFalse(ClusterTunePageModel.isLive(ready(null), "bundled_small"))
        assertFalse(ClusterTunePageModel.isLive(ui.copy(status = ClusterTuneStatus.AccessDenied), "bundled_small"))
        assertTrue(ClusterTunePageModel.isLive(ready(Ct.PROFILE_STOCK), Ct.PROFILE_STOCK))
    }

    @Test
    fun `the strip keeps ClusterTune's order without Stock, which has its own button`() {
        assertEquals(
            listOf("bundled_small", "bundled_large", "mine"),
            ClusterTunePageModel.stripProfiles(ready(null)).map { it.id },
        )
        assertEquals("Stock", ClusterTunePageModel.stockName(ready(null)))
        assertNull(ClusterTunePageModel.stockName(ClusterTuneUi()))
        assertTrue(ClusterTunePageModel.stripProfiles(ClusterTuneUi()).isEmpty())
    }

    @Test
    fun `a tap applies only when ready, not live and nothing is in flight`() {
        val ui = ready("bundled_small")
        assertTrue(ClusterTunePageModel.shouldApply(ui, "bundled_large", busy = false))
        assertFalse(ClusterTunePageModel.shouldApply(ui, "bundled_large", busy = true))
        assertFalse(ClusterTunePageModel.shouldApply(ui, "bundled_small", busy = false))
        assertFalse(ClusterTunePageModel.shouldApply(ui.copy(status = ClusterTuneStatus.Unknown), "bundled_large", busy = false))
    }
}
