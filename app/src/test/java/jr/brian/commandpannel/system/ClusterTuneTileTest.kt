package jr.brian.commandpannel.system

import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.settings.ClusterTuneRestore
import jr.brian.commandpannel.ui.settings.ClusterTuneRestoreAction
import jr.brian.commandpannel.ui.settings.ClusterTuneRestoreSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterTuneTileTest {

    private fun profile(id: String, source: String) = CtProfile(id, id, source, emptyList(), null)

    private val profiles = listOf(
        profile("bundled_cq8725s_small", Ct.SOURCE_BUNDLED),
        profile("bundled_cq8725s_medium", Ct.SOURCE_BUNDLED),
        profile("my_quiet", Ct.SOURCE_USER),
        profile(Ct.PROFILE_STOCK, Ct.SOURCE_VIRTUAL),
    )

    // ---- cycle ----

    @Test
    fun `next wraps around and starts at the first when the live one is elsewhere`() {
        val cycle = listOf("a", "b", "c")
        assertEquals("b", ClusterTuneTile.next(cycle, "a"))
        assertEquals("a", ClusterTuneTile.next(cycle, "c"))
        assertEquals("a", ClusterTuneTile.next(cycle, null))
        assertEquals("a", ClusterTuneTile.next(cycle, "x"))
        assertEquals("a", ClusterTuneTile.next(listOf("a"), "a"))
        assertNull(ClusterTuneTile.next(emptyList(), "a"))
    }

    @Test
    fun `the tile cycles the companion's list, or Stock and the bundled profiles by default`() {
        assertEquals(
            listOf("bundled_cq8725s_small", "bundled_cq8725s_medium", Ct.PROFILE_STOCK),
            ClusterTuneTile.cycle(null, profiles),
        )
        assertEquals(listOf("my_quiet", Ct.PROFILE_STOCK), ClusterTuneTile.cycle("virtual_stock, gone ,my_quiet", profiles))
        assertEquals(listOf("my_quiet", "gone"), ClusterTuneTile.cycle("my_quiet,gone", null))
        assertEquals(emptyList<String>(), ClusterTuneTile.cycle(null, null))
    }

    // ---- icons ----

    @Test
    fun `icons follow the profile`() {
        assertEquals(CtIconKind.STOCK, ClusterTuneTile.kindFor(Ct.PROFILE_STOCK, Ct.SOURCE_VIRTUAL))
        assertEquals(CtIconKind.LIGHT, ClusterTuneTile.kindFor("bundled_cq8725s_small", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.HEAVY, ClusterTuneTile.kindFor("bundled_x_powersave", null))
        assertEquals(CtIconKind.MEDIUM, ClusterTuneTile.kindFor("bundled_cq8725s_medium", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.HEAVY, ClusterTuneTile.kindFor("bundled_cq8725s_large", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.LIGHT, ClusterTuneTile.kindFor("bundled_x_performance", null))
        // User profiles keep Tune whatever they're called; so do custom values and unknown ids.
        assertEquals(CtIconKind.TUNE, ClusterTuneTile.kindFor("low_power", Ct.SOURCE_USER))
        assertEquals(CtIconKind.TUNE, ClusterTuneTile.kindFor(null, null))
        assertEquals(CtIconKind.TUNE, ClusterTuneTile.kindFor("bundled_x_turbo", Ct.SOURCE_BUNDLED))
        // "smaller" isn't the word "small".
        assertEquals(CtIconKind.TUNE, ClusterTuneTile.kindFor("bundled_smaller", Ct.SOURCE_BUNDLED))
    }

    @Test
    fun `the Thor's bundled profiles get their icons`() {
        assertEquals(CtIconKind.LIGHT, ClusterTuneTile.kindFor("bundled_qcs8550_small", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.MEDIUM, ClusterTuneTile.kindFor("bundled_qcs8550_moderate", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.HEAVY, ClusterTuneTile.kindFor("bundled_qcs8550_aggressive", Ct.SOURCE_BUNDLED))
        assertEquals(CtIconKind.STOCK, ClusterTuneTile.kindFor("virtual_stock", Ct.SOURCE_VIRTUAL))
    }

    // ---- access re-check ----

    @Test
    fun `access is re-checked every few seconds for about a minute`() {
        assertEquals(CtAccessRecheck.INTERVAL_MS, CtAccessRecheck.nextDelay(1_000, 1_000))
        assertEquals(CtAccessRecheck.INTERVAL_MS, CtAccessRecheck.nextDelay(1_000, 1_000 + 57_000))
        assertNull(CtAccessRecheck.nextDelay(1_000, 1_000 + 57_001))
        assertNull(CtAccessRecheck.nextDelay(1_000, 500))
        // About 20 checks fit the window.
        var t = 0L
        var checks = 0
        while (true) {
            t += CtAccessRecheck.nextDelay(0, t) ?: break
            checks++
        }
        assertEquals(20, checks)
    }

    @Test
    fun `the live icon uses the profile's source and Tune when not ready`() {
        val ready = readyUi(CtProfileRef("bundled_cq8725s_small", "Small Underclock"))
        assertEquals(CtIconKind.LIGHT, ClusterTuneTile.kindFor(ready))
        assertEquals(CtIconKind.TUNE, ClusterTuneTile.kindFor(ready.copy(status = ClusterTuneStatus.AccessDenied)))
    }

    // ---- titles ----

    @Test
    fun `titles follow the live profile and the status`() {
        assertEquals(CtTileTitle.Name("Small Underclock"), ClusterTuneTile.title(readyUi(CtProfileRef("s", "Small Underclock"))))
        assertEquals(CtTileTitle.Res(R.string.tile_clustertune_custom), ClusterTuneTile.title(readyUi(null)))
        assertEquals(CtTileTitle.Res(R.string.tile_clustertune_name), ClusterTuneTile.title(ClusterTuneUi()))
        assertEquals(
            CtTileTitle.Res(R.string.tile_clustertune_not_installed),
            ClusterTuneTile.title(ClusterTuneUi(ClusterTuneStatus.NotInstalled)),
        )
        listOf(ClusterTuneStatus.AccessPending, ClusterTuneStatus.AccessDenied).forEach {
            assertEquals(CtTileTitle.Res(R.string.tile_clustertune_no_access), ClusterTuneTile.title(ClusterTuneUi(it)))
        }
        assertEquals(
            CtTileTitle.Res(R.string.tile_clustertune_setup),
            ClusterTuneTile.title(ClusterTuneUi(ClusterTuneStatus.Unavailable(Ct.REASON_NO_EXECUTION_METHOD))),
        )
        assertEquals(
            CtTileTitle.Res(R.string.tile_clustertune_unavailable),
            ClusterTuneTile.title(ClusterTuneUi(ClusterTuneStatus.Unavailable(Ct.REASON_HOST_UNAVAILABLE))),
        )
        assertEquals(
            CtTileTitle.Res(R.string.tile_clustertune_unavailable),
            ClusterTuneTile.title(ClusterTuneUi(ClusterTuneStatus.Failed("x"))),
        )
    }

    @Test
    fun `the tile is lit unless Stock is live`() {
        assertTrue(ClusterTuneTile.active(readyUi(CtProfileRef("bundled_cq8725s_small", "Small"))))
        assertTrue(ClusterTuneTile.active(readyUi(null)))
        assertFalse(ClusterTuneTile.active(readyUi(CtProfileRef(Ct.PROFILE_STOCK, "Stock"))))
        assertFalse(ClusterTuneTile.active(ClusterTuneUi(ClusterTuneStatus.NotInstalled)))
    }

    @Test
    fun `every status has a tap message`() {
        assertEquals(R.string.msg_clustertune_access_pending, ClusterTuneTile.messageFor(ClusterTuneStatus.AccessPending))
        assertEquals(R.string.msg_clustertune_not_installed, ClusterTuneTile.messageFor(ClusterTuneStatus.NotInstalled))
        assertEquals(
            R.string.msg_clustertune_host_unavailable,
            ClusterTuneTile.messageFor(ClusterTuneStatus.Unavailable(Ct.REASON_HOST_UNAVAILABLE)),
        )
        assertEquals(R.string.msg_clustertune_unavailable, ClusterTuneTile.messageFor(ClusterTuneStatus.Unavailable(null)))
        assertEquals(R.string.msg_clustertune_failed, ClusterTuneTile.messageFor(ClusterTuneStatus.Failed("superseded")))
    }

    // ---- restore snapshot ----

    private val tuning = CtTuning(
        revision = "7e5f24cdc5c80ef4",
        profile = CtProfileRef("bundled_cq8725s_medium", "Medium Underclock"),
        cpu = listOf(CtCpuTuning(0, null, 2227200, null), CtCpuTuning(6, 1017600, 2246400, "schedutil")),
        gpu = CtGpuTuning(1100000000, null),
    )

    @Test
    fun `a snapshot round-trips without the revision`() {
        val json = ClusterTuneSnapshot.encode(ClusterTuneSnapshot.of(tuning))
        assertFalse(json.contains("revision"))
        assertEquals(CtSnapshot(tuning.profile, tuning.cpu, tuning.gpu), ClusterTuneSnapshot.decode(json))
        val custom = ClusterTuneSnapshot.of(tuning.copy(profile = null, gpu = null))
        assertEquals(custom, ClusterTuneSnapshot.decode(ClusterTuneSnapshot.encode(custom)))
        assertNull(ClusterTuneSnapshot.decode(null))
        assertNull(ClusterTuneSnapshot.decode("nope"))
    }

    @Test
    fun `restore uses the saved profile while it exists, else every saved value`() {
        val snap = ClusterTuneSnapshot.of(tuning)
        val profile = ClusterTuneRestoreSnapshot.Profile("bundled_cq8725s_medium")
        assertEquals(profile, ClusterTuneSnapshot.toRestore(snap, setOf("bundled_cq8725s_medium")))
        assertEquals(profile, ClusterTuneSnapshot.toRestore(snap, null))
        val custom = ClusterTuneSnapshot.toRestore(snap, setOf(Ct.PROFILE_STOCK))
            as ClusterTuneRestoreSnapshot.Custom
        val o = JSONObject(custom.tuningJson)
        val cpu0 = o.getJSONArray("cpu").getJSONObject(0)
        assertEquals(2227200L, cpu0.getLong("max_khz"))
        assertTrue(cpu0.isNull("min_khz"))
        assertTrue(cpu0.isNull("governor"))
        assertEquals("schedutil", o.getJSONArray("cpu").getJSONObject(1).getString("governor"))
        assertEquals(1100000000L, o.getJSONObject("gpu").getLong("max_hz"))
        // Nothing saved: an empty custom tuning, which the decision reports as missing.
        assertNull(ClusterTuneSnapshot.valuesJson(CtSnapshot(null, emptyList(), null)))
        assertEquals(
            ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_missing, clearSnapshot = true),
            ClusterTuneRestore.decide(
                ClusterTuneSnapshot.toRestore(CtSnapshot(null, emptyList(), null), null), ready = true, null, null,
            ),
        )
    }

    @Test
    fun `restore writes skip if_revision`() {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        val c = ClusterTuneClient { m, a, r ->
            calls += Triple(m, a, r)
            if (m == Ct.METHOD_TUNING_GET) {
                Reply(true, Ct.CODE_OK, null, """{"revision":"r1","profile":null,"cpu":[],"gpu":null}""")
            } else {
                Reply(true, Ct.CODE_OK, null, """{"applied":true,"revision":"r2"}""")
            }
        }
        c.refresh(setOf(CtRead.TUNING))
        c.applyProfile("x", conditional = false)
        assertNull(calls.last().third)
        c.setTuning("{}", conditional = false)
        assertNull(calls.last().third)
        c.setTuning("{}")
        assertEquals("r2", calls.last().third)
    }

    private fun readyUi(profile: CtProfileRef?) = ClusterTuneUi(
        status = ClusterTuneStatus.Ready,
        state = CtState(profile, "pserver", emptyList(), null, null, null, null),
        profiles = CtProfiles(true, null, "pserver", profiles),
    )

    // ---- letter icon ----

    private fun live(id: String?, name: String = "x", status: ClusterTuneStatus = ClusterTuneStatus.Ready) = ClusterTuneUi(
        status = status,
        state = CtState(
            profile = id?.let { CtProfileRef(it, name) }, executionMethod = "pserver", cpu = emptyList(), gpu = null,
            effective = null, autoTune = null, appDetection = null,
        ),
    )

    @Test
    fun `the tile shows the live profile's first letter or digit, uppercased`() {
        assertEquals("S", ClusterTuneTile.letterFor(live("bundled_small", "Small Underclock")))
        assertEquals("M", ClusterTuneTile.letterFor(live("bundled_medium", "medium underclock")))
        assertEquals("L", ClusterTuneTile.letterFor(live("mine", "  (Low power)")))
        assertEquals("2", ClusterTuneTile.letterFor(live("mine", "2 GHz cap")))
        assertEquals("É", ClusterTuneTile.letterFor(live("mine", "économie")))
    }

    @Test
    fun `Stock, custom values, a nameless profile and a ClusterTune that isn't ready keep an icon`() {
        assertNull(ClusterTuneTile.letterFor(live(Ct.PROFILE_STOCK, "Stock")))
        assertNull(ClusterTuneTile.letterFor(live(null)))
        assertNull(ClusterTuneTile.letterFor(live("mine", " - ")))
        assertNull(ClusterTuneTile.letterFor(live("bundled_small", "Small", ClusterTuneStatus.AccessDenied)))
        assertEquals(
            TileIcon.Letter("S"),
            ClusterTuneTile.tileIcon(live("bundled_small", "Small Underclock")),
        )
    }
}
