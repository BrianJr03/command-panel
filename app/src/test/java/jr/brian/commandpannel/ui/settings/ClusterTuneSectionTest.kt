package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract.PROFILE_STOCK as CLUSTER_TUNE_STOCK_ID
import jr.brian.commandpannel.system.ClusterTuneContract.REASON_HOST_UNAVAILABLE
import jr.brian.commandpannel.system.ClusterTuneContract.REASON_NO_CPU_POLICIES
import jr.brian.commandpannel.system.ClusterTuneContract.REASON_NO_EXECUTION_METHOD
import jr.brian.commandpannel.system.ClusterTuneContract.SOURCE_BUNDLED
import jr.brian.commandpannel.system.ClusterTuneContract.SOURCE_USER
import jr.brian.commandpannel.system.ClusterTuneContract.SOURCE_VIRTUAL
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtProfile
import jr.brian.commandpannel.system.CtProfiles
import jr.brian.commandpannel.system.CtState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Covers the ClusterTune section's cycle list and the restore-on-disable decision (#95). */
class ClusterTuneSectionTest {

    private val profiles = listOf(
        ClusterTuneProfileItem("user_cool", "Cool", SOURCE_USER),
        ClusterTuneProfileItem(CLUSTER_TUNE_STOCK_ID, "Stock", SOURCE_VIRTUAL),
        ClusterTuneProfileItem("bundled_sm8550_small", "Small", SOURCE_BUNDLED),
        ClusterTuneProfileItem("bundled_sm8550_medium", "Medium", SOURCE_BUNDLED),
        ClusterTuneProfileItem("user_hot", "Hot", SOURCE_USER),
        ClusterTuneProfileItem("bundled_sm8550_large", "Large", SOURCE_BUNDLED),
    )
    private val defaults = listOf(CLUSTER_TUNE_STOCK_ID, "bundled_sm8550_small", "bundled_sm8550_medium", "bundled_sm8550_large")

    // ---- cycle list ----

    @Test
    fun `the default is Stock plus every bundled profile, in ClusterTune's order`() {
        assertEquals(defaults, ClusterTuneCycle.default(profiles))
    }

    @Test
    fun `the default leaves out Stock when ClusterTune doesn't list it`() {
        assertEquals(listOf("bundled_sm8550_small"), ClusterTuneCycle.default(profiles.filter { it.id in setOf("user_cool", "bundled_sm8550_small") }))
    }

    @Test
    fun `nothing saved reads as the default`() {
        assertEquals(defaults, ClusterTuneCycle.read(null, profiles))
        assertEquals(defaults, ClusterTuneCycle.read("", profiles))
    }

    @Test
    fun `a saved cycle follows ClusterTune's order and drops profiles that are gone`() {
        assertEquals(
            listOf("user_cool", "bundled_sm8550_medium", "user_hot"),
            ClusterTuneCycle.read("user_hot, deleted_one,user_cool,bundled_sm8550_medium,user_cool", profiles),
        )
    }

    @Test
    fun `a saved cycle with none of its profiles left falls back to the default`() {
        assertEquals(defaults, ClusterTuneCycle.read("deleted_one,deleted_two", profiles))
    }

    @Test
    fun `with no profiles known yet, the saved IDs stay as they are`() {
        assertEquals(listOf("b", "a"), ClusterTuneCycle.read("b,a", emptyList()))
    }

    @Test
    fun `checking a profile puts it in ClusterTune's order`() {
        assertEquals(
            listOf("user_cool", CLUSTER_TUNE_STOCK_ID, "bundled_sm8550_large"),
            ClusterTuneCycle.toggle(listOf(CLUSTER_TUNE_STOCK_ID, "bundled_sm8550_large"), "user_cool", true, profiles),
        )
    }

    @Test
    fun `unchecking removes it, but never the last one`() {
        assertEquals(listOf(CLUSTER_TUNE_STOCK_ID), ClusterTuneCycle.toggle(listOf(CLUSTER_TUNE_STOCK_ID, "user_hot"), "user_hot", false, profiles))
        assertEquals(listOf("user_hot"), ClusterTuneCycle.toggle(listOf("user_hot"), "user_hot", false, profiles))
    }

    @Test
    fun `an unknown profile is ignored`() {
        val current = listOf(CLUSTER_TUNE_STOCK_ID)
        assertEquals(current, ClusterTuneCycle.toggle(current, "nope", true, profiles))
    }

    @Test
    fun `the cycle round-trips through its pref`() {
        val csv = ClusterTuneCycle.encode(defaults)
        assertEquals(defaults, ClusterTuneCycle.read(csv, profiles))
    }

    // ---- restore on disable ----

    private val ids = profiles.map { it.id }.toSet()

    @Test
    fun `no snapshot means nothing to restore`() {
        assertEquals(ClusterTuneRestoreAction.ClearOnly, ClusterTuneRestore.decide(null, ready = true, ids, "user_hot"))
        assertEquals(ClusterTuneRestoreAction.ClearOnly, ClusterTuneRestore.decide(null, ready = false, null, null))
    }

    @Test
    fun `a saved profile goes back through profile apply`() {
        assertEquals(
            ClusterTuneRestoreAction.ApplyProfile(CLUSTER_TUNE_STOCK_ID),
            ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile(CLUSTER_TUNE_STOCK_ID), ready = true, ids, "bundled_sm8550_large"),
        )
    }

    @Test
    fun `a saved profile is tried when the list isn't known`() {
        assertEquals(
            ClusterTuneRestoreAction.ApplyProfile("user_cool"),
            ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile("user_cool"), ready = true, null, null),
        )
    }

    @Test
    fun `a saved profile that's already live only clears the snapshot`() {
        assertEquals(
            ClusterTuneRestoreAction.ClearOnly,
            ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile("user_cool"), ready = true, ids, "user_cool"),
        )
    }

    @Test
    fun `a saved profile that's gone shows a message and clears the snapshot`() {
        val missing = ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_missing, clearSnapshot = true)
        assertEquals(missing, ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile("deleted_one"), ready = true, ids, null))
        assertEquals(missing, ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile(" "), ready = true, null, null))
    }

    @Test
    fun `a custom tuning goes back through tuning set`() {
        val json = """{"cpu":[{"id":6,"max_khz":2246400,"min_khz":null,"governor":null}],"gpu":{"max_hz":680000000,"governor":null}}"""
        assertEquals(
            ClusterTuneRestoreAction.SetTuning(json),
            ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Custom(" $json\n"), ready = true, ids, null),
        )
    }

    @Test
    fun `an empty or broken custom tuning shows a message and clears the snapshot`() {
        val missing = ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_missing, clearSnapshot = true)
        for (bad in listOf("", "{}", "cpu6.max=2.4GHz", "[1,2]")) {
            assertEquals(bad, missing, ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Custom(bad), ready = true, ids, null))
        }
    }

    @Test
    fun `while ClusterTune can't be reached, the snapshot is kept for later`() {
        val later = ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_unavailable, clearSnapshot = false)
        assertEquals(later, ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Profile("user_cool"), ready = false, ids, null))
        assertEquals(later, ClusterTuneRestore.decide(ClusterTuneRestoreSnapshot.Custom("{\"cpu\":[]}"), ready = false, null, null))
    }

    // ---- repository adapter ----

    @Test
    fun `the repository's status maps to the section's`() {
        fun map(status: ClusterTuneStatus) = ClusterTuneSourceState.from(ClusterTuneUi(status)).status
        assertEquals(ClusterTuneSectionStatus.Checking, map(ClusterTuneStatus.Unknown))
        assertEquals(ClusterTuneSectionStatus.NotInstalled, map(ClusterTuneStatus.NotInstalled))
        assertEquals(ClusterTuneSectionStatus.AccessPending, map(ClusterTuneStatus.AccessPending))
        assertEquals(ClusterTuneSectionStatus.AccessDenied, map(ClusterTuneStatus.AccessDenied))
        assertEquals(ClusterTuneSectionStatus.NoExecutionMethod, map(ClusterTuneStatus.Unavailable(REASON_NO_EXECUTION_METHOD)))
        assertEquals(ClusterTuneSectionStatus.HostUnavailable, map(ClusterTuneStatus.Unavailable(REASON_HOST_UNAVAILABLE)))
        assertEquals(
            ClusterTuneSectionStatus.Unavailable(REASON_NO_CPU_POLICIES),
            map(ClusterTuneStatus.Unavailable(REASON_NO_CPU_POLICIES)),
        )
        assertEquals(ClusterTuneSectionStatus.Failed("superseded"), map(ClusterTuneStatus.Failed("superseded")))
        assertEquals(ClusterTuneSectionStatus.Ready(null), map(ClusterTuneStatus.Ready))
    }

    @Test
    fun `a stalled repository shows not answering, and pending shows the access hint (#106)`() {
        fun map(status: ClusterTuneStatus, stalled: Boolean) = ClusterTuneSourceState.from(ClusterTuneUi(status), stalled).status
        assertEquals(ClusterTuneSectionStatus.NotAnswering, map(ClusterTuneStatus.Unknown, true))
        assertEquals(ClusterTuneSectionStatus.AccessStalled, map(ClusterTuneStatus.AccessPending, true))
        assertEquals(ClusterTuneSectionStatus.Checking, map(ClusterTuneStatus.Unknown, false))
        assertEquals(ClusterTuneSectionStatus.AccessPending, map(ClusterTuneStatus.AccessPending, false))
        // An answer wins over a stale flag.
        assertEquals(ClusterTuneSectionStatus.Ready(null), map(ClusterTuneStatus.Ready, true))
        assertEquals(ClusterTuneSectionStatus.AccessDenied, map(ClusterTuneStatus.AccessDenied, true))
    }

    @Test
    fun `ready carries the execution method and the profiles in order`() {
        val ui = ClusterTuneUi(
            status = ClusterTuneStatus.Ready,
            state = CtState(null, "root", emptyList(), null, null, null, null),
            profiles = CtProfiles(
                true, null, "pserver",
                listOf(CtProfile("user_cool", "Cool", SOURCE_USER, emptyList(), null), CtProfile(CLUSTER_TUNE_STOCK_ID, "Stock", SOURCE_VIRTUAL, emptyList(), null)),
            ),
        )
        val s = ClusterTuneSourceState.from(ui)
        assertEquals(ClusterTuneSectionStatus.Ready("pserver"), s.status)
        assertEquals(listOf(profiles[0], profiles[1]), s.profiles)
        assertEquals(ClusterTuneSectionStatus.Ready("root"), ClusterTuneSourceState.from(ui.copy(profiles = null)).status)
    }
}
