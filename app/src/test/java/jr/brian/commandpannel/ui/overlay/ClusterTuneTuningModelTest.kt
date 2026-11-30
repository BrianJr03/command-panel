package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtAdjusted
import jr.brian.commandpannel.system.CtChange
import jr.brian.commandpannel.system.CtCpuEdit
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.system.CtCpuTuning
import jr.brian.commandpannel.system.CtDevice
import jr.brian.commandpannel.system.CtEffective
import jr.brian.commandpannel.system.CtGpuEdit
import jr.brian.commandpannel.system.CtGpuInfo
import jr.brian.commandpannel.system.CtGpuTuning
import jr.brian.commandpannel.system.CtState
import jr.brian.commandpannel.system.CtTuning
import jr.brian.commandpannel.system.CtWriteOutcome
import jr.brian.commandpannel.system.CtWriteResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import jr.brian.commandpannel.ui.overlay.ClusterTuneTuningModel as M

class ClusterTuneTuningModelTest {

    private val little = CtCpuPolicy(
        id = 0, cores = listOf(0, 1, 2),
        minKhzSteps = listOf(307_200L, 499_200L, 691_200L, 940_800L),
        maxKhzSteps = listOf(691_200L, 940_800L, 1_190_400L, 1_516_800L, 1_843_200L, 2_016_000L),
        stockMinKhz = 307_200L, stockMaxKhz = 2_016_000L, governors = listOf("schedutil", "performance"),
    )
    private val big = CtCpuPolicy(
        id = 3, cores = listOf(3, 4, 5, 6, 7),
        minKhzSteps = listOf(499_200L, 1_190_400L, 1_516_800L),
        maxKhzSteps = listOf(1_190_400L, 1_516_800L, 2_246_400L, 2_726_400L),
        stockMinKhz = 499_200L, stockMaxKhz = 2_726_400L, governors = emptyList(),
    )
    private val device = CtDevice(
        available = true, unavailableReason = null, executionMethod = "pserver", cpu = listOf(little, big),
        gpu = CtGpuInfo(listOf(220_000_000L, 400_000_000L, 600_000_000L, 900_000_000L), 900_000_000L, listOf("msm-adreno-tz")),
    )
    private val tuning = CtTuning(
        revision = "r1", profile = null,
        cpu = listOf(CtCpuTuning(0, null, 1_843_200L, null)), // policy 3 not listed: all Stock
        gpu = null,
    )

    private fun fresh(t: CtTuning? = tuning) = M.draftOf(t, device).let { CtDraftState(it, it) }

    // ---- snapping ----

    @Test
    fun `snap picks the nearest step, the higher one on a tie`() {
        val steps = listOf(100L, 200L, 400L)
        assertEquals(200L, M.snap(240, steps))
        assertEquals(400L, M.snap(310, steps))
        assertEquals(200L, M.snap(150, steps)) // tie
        assertEquals(100L, M.snap(-5, steps))
        assertEquals(400L, M.snap(9_999, steps))
        assertNull(M.snap(5, emptyList()))
    }

    @Test
    fun `slider positions map to step indexes`() {
        assertEquals(0, M.indexAt(0f, 5))
        assertEquals(4, M.indexAt(1f, 5))
        assertEquals(2, M.indexAt(0.5f, 5))
        assertEquals(1, M.indexAt(0.3f, 5))
        assertEquals(0, M.indexAt(0.7f, 1))
        assertEquals(4, M.indexAt(1.4f, 5))
        assertEquals(0.5f, M.fractionOf(2, 5))
        assertEquals(1f, M.fractionOf(0, 1))
    }

    // ---- drafts ----

    @Test
    fun `the draft has every device policy, missing ones as Stock, and the GPU when it can be tuned`() {
        val d = M.draftOf(tuning, device)
        assertEquals(listOf(CtCpuTuning(0, null, 1_843_200L, null), CtCpuTuning(3, null, null, null)), d.cpu)
        assertEquals(CtGpuTuning(null, null), d.gpu)
        assertNull(M.draftOf(tuning, device.copy(gpu = null)).gpu)
    }

    @Test
    fun `an untouched draft sends nothing`() {
        assertTrue(M.edit(fresh()).cpu.isEmpty())
        assertNull(M.edit(fresh()).gpu)
        assertNull(M.applyJson(fresh()))
        assertFalse(M.isDirty(fresh()))
    }

    @Test
    fun `only the changed fields go into the edit`() {
        var s = fresh()
        s = M.setCpuMax(s, big, 2_246_400L)
        s = M.setGpuGovernor(s, "msm-adreno-tz")
        val edit = M.edit(s)
        assertEquals(listOf(CtCpuEdit(3, maxKhz = CtChange.To(2_246_400L))), edit.cpu)
        assertEquals(CtGpuEdit(governor = CtChange.To("msm-adreno-tz")), edit.gpu)
        assertTrue(M.isDirty(s))
    }

    @Test
    fun `moving a max to the stock step sends Stock, unless stock was saved as a value`() {
        // Saved 1.84 GHz, moved to stock (2.016 GHz): Stock.
        val s = M.setCpuMax(fresh(), little, 2_016_000L)
        assertEquals(listOf(CtCpuEdit(0, maxKhz = CtChange.Reset)), M.edit(s).cpu)
        // Saved explicitly at the stock frequency: moving off and back changes nothing.
        val explicit = fresh(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 2_016_000L, null))))
        val back = M.setCpuMax(M.setCpuMax(explicit, little, 940_800L), little, 2_016_000L)
        assertTrue(M.edit(back).cpu.isEmpty())
        assertEquals(2_016_000L, M.pickMax(2_016_000L, 2_016_000L, 2_016_000L))
        assertNull(M.pickMax(2_016_000L, 2_016_000L, null))
    }

    @Test
    fun `reset goes back to the saved values`() {
        val s = M.setCpuMax(fresh(), big, 1_516_800L)
        val r = M.reset(s)
        assertEquals(r.saved, r.draft)
        assertFalse(r.touched)
    }

    // ---- min ----

    @Test
    fun `min stops are Stock, then min steps up to the max`() {
        assertEquals(listOf(null, 307_200L, 499_200L, 691_200L), M.minStops(little, 691_200L))
        // Max is Stock: up to stock max.
        assertEquals(listOf(null, 307_200L, 499_200L, 691_200L, 940_800L), M.minStops(little, null))
    }

    @Test
    fun `min is clamped to the max`() {
        assertEquals(691_200L, M.clampMin(940_800L, 691_200L, little))
        assertEquals(499_200L, M.clampMin(499_200L, 691_200L, little))
        assertNull(M.clampMin(null, 691_200L, little)) // stock min 307 MHz fits
        // Stock min itself above the max: the highest step that fits.
        assertEquals(691_200L, M.clampMin(null, 691_200L, little.copy(stockMinKhz = 940_800L)))
    }

    @Test
    fun `lowering a max pulls the min down with it`() {
        var s = M.setCpuMin(fresh(), little, 940_800L)
        assertEquals(940_800L, s.draft.cpu[0].minKhz)
        s = M.setCpuMax(s, little, 691_200L)
        assertEquals(691_200L, s.draft.cpu[0].minKhz)
        // And the min slider itself can't go above the max.
        assertEquals(691_200L, M.setCpuMin(s, little, 940_800L).draft.cpu[0].minKhz)
    }

    // ---- floor in the draft ----

    @Test
    fun `turning allow lower off raises maxes the user lowered under the floor`() {
        var s = M.setCpuMax(fresh(), big, 1_190_400L) // floor for big is 1_516_800 (half of 2_726_400 = 1_363_200)
        s = M.setGpuMax(s, device, 220_000_000L)       // floor for GPU is 600 MHz (half of 900 = 450)
        val raised = M.enforceFloor(s, device, lifted = false)
        assertEquals(1_516_800L, raised.draft.cpu[1].maxKhz)
        assertEquals(600_000_000L, raised.draft.gpu?.maxHz)
        assertEquals(s, M.enforceFloor(s, device, lifted = true))
    }

    @Test
    fun `turning allow lower off drops a low governor picked here, but not a saved one`() {
        val picked = M.setCpuGovernor(fresh(), 0, "powersave")
        assertNull(M.enforceFloor(picked, device, lifted = false).draft.cpu[0].governor)
        val saved = fresh(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 1_843_200L, "powersave"))))
        assertEquals(saved, M.enforceFloor(saved, device, lifted = false))
    }

    @Test
    fun `a saved value under the floor isn't forced up`() {
        val low = fresh(tuning.copy(cpu = listOf(CtCpuTuning(3, null, 1_190_400L, null))))
        assertEquals(low, M.enforceFloor(low, device, lifted = false))
    }

    // ---- following the saved tuning ----

    @Test
    fun `an untouched draft follows a new saved tuning`() {
        val newSaved = M.draftOf(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 940_800L, null))), device)
        val r = M.rebase(fresh(), newSaved)
        assertEquals(newSaved, r.draft)
        assertEquals(newSaved, r.saved)
    }

    @Test
    fun `a touched draft keeps its changes but diffs against the new saved tuning`() {
        val s = M.setCpuMax(fresh(), big, 2_246_400L)
        val newSaved = M.draftOf(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 940_800L, null))), device)
        val r = M.rebase(s, newSaved)
        assertEquals(2_246_400L, r.draft.cpu[1].maxKhz)
        assertEquals(newSaved, r.saved)
        // Policy 0 is back at the old saved 1.84 GHz in the draft, which now differs from the new saved value.
        assertEquals(
            listOf(CtCpuEdit(0, maxKhz = CtChange.To(1_843_200L)), CtCpuEdit(3, maxKhz = CtChange.To(2_246_400L))),
            M.edit(r).cpu,
        )
    }

    @Test
    fun `after apply, the next saved tuning replaces the draft, conflict reload included`() {
        val sent = M.submitted(M.setCpuMax(fresh(), big, 2_246_400L))
        val reloaded = M.draftOf(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 691_200L, null))), device)
        val r = M.rebase(sent, reloaded)
        assertEquals(reloaded, r.draft)
        assertFalse(r.submitted)
        assertSame(sent, M.rebase(sent, sent.saved))
    }

    private fun assertSame(a: Any, b: Any) = assertTrue(a === b)

    @Test
    fun `apply then revert lands on the restored values, not the applied draft`() {
        val before = fresh()
        val sent = M.submitted(M.setCpuMax(before, big, 1_516_800L))
        val applied = M.draftOf(tuning.copy(cpu = listOf(CtCpuTuning(0, null, 1_843_200L, null), CtCpuTuning(3, null, 1_516_800L, null))), device)
        // Stored after each step (the page keeps what rebase returns), so the revert sees the applied state.
        val afterApply = M.rebase(sent, applied)
        val afterRevert = M.rebase(afterApply, before.saved)
        assertEquals(before.saved, afterRevert.draft)
        assertFalse(M.isDirty(afterRevert))
    }

    @Test
    fun `a countdown or revert that ends puts the draft back to saved, a failed apply doesn't`() {
        val dirty = M.setCpuMax(fresh(), big, 1_516_800L)
        val counting = jr.brian.commandpannel.system.CtKeepState.Counting(11_000)
        val idle = jr.brian.commandpannel.system.CtKeepState.Idle
        val reverting = jr.brian.commandpannel.system.CtKeepState.Reverting()
        assertFalse(M.isDirty(M.afterKeepChange(dirty, counting, idle)))       // Keep
        assertFalse(M.isDirty(M.afterKeepChange(dirty, reverting, idle)))      // reverted
        assertFalse(M.isDirty(M.afterKeepChange(dirty, reverting, jr.brian.commandpannel.system.CtKeepState.Stuck)))
        assertTrue(M.isDirty(M.afterKeepChange(dirty, jr.brian.commandpannel.system.CtKeepState.Applying(true, false), idle)))
        assertTrue(M.isDirty(M.afterKeepChange(dirty, counting, reverting)))   // still going
    }

    // ---- Apply's outcome ----

    @Test
    fun `conflict is reported as changed elsewhere and doesn't start the countdown`() {
        assertEquals(CtApplyFeedback.Conflict, M.feedback(CtWriteOutcome.Conflict))
        assertFalse(M.wrote(CtWriteOutcome.Conflict))
    }

    @Test
    fun `a write passes on adjusted values, an error its status`() {
        val adj = listOf(CtAdjusted("cpu3.max", "2.3GHz", 2_246_400L, null))
        val done = CtWriteOutcome.Done(CtWriteResult(true, null, "r2", adj, null, null))
        assertEquals(CtApplyFeedback.Applied(adj), M.feedback(done))
        assertTrue(M.wrote(done))
        val err = CtWriteOutcome.Error(ClusterTuneStatus.Failed(Ct.CODE_OPERATION_FAILED), null)
        assertEquals(CtApplyFeedback.Failed(ClusterTuneStatus.Failed(Ct.CODE_OPERATION_FAILED)), M.feedback(err))
        assertFalse(M.wrote(err))
    }

    @Test
    fun `adjusted summary formats GHz and MHz`() {
        val text = M.adjustedSummary(
            listOf(CtAdjusted("cpu3.max", "2.3GHz", 2_246_400L, null), CtAdjusted("gpu.max", "610", null, 600_000_000L)),
            "GHz", "MHz",
        )
        assertEquals("cpu3.max 2.25 GHz, gpu.max 600 MHz", text)
    }

    // ---- labels and live values ----

    @Test
    fun `cores label a cluster`() {
        assertEquals("0-2", M.coresLabel(little))
        assertEquals("3-7", M.coresLabel(big))
        assertEquals("0, 3", M.coresLabel(little.copy(cores = listOf(3, 0))))
        assertEquals("7", M.coresLabel(little.copy(cores = listOf(7))))
        assertEquals("0", M.coresLabel(little.copy(cores = emptyList())))
    }

    @Test
    fun `live limits are called out only for app, sleep and combined`() {
        fun ui(source: String) = ClusterTuneUi(
            status = ClusterTuneStatus.Ready,
            state = CtState(null, null, emptyList(), null, CtEffective(source, null, null, emptyList()), null, null),
        )
        assertTrue(M.liveOverridden(ui("app")))
        assertTrue(M.liveOverridden(ui("sleep")))
        assertTrue(M.liveOverridden(ui("combined")))
        assertFalse(M.liveOverridden(ui("normal")))
        assertFalse(M.liveOverridden(ui("manual")))
        assertFalse(M.liveOverridden(ClusterTuneUi()))
    }
}
