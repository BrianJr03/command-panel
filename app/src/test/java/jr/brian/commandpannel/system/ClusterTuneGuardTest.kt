package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.CtKeepEffect.CANCEL_TIMER
import jr.brian.commandpannel.system.CtKeepEffect.CLEAR_SNAPSHOT
import jr.brian.commandpannel.system.CtKeepEffect.NOTICE_REVERTED
import jr.brian.commandpannel.system.CtKeepEffect.NOTICE_REVERT_FAILED
import jr.brian.commandpannel.system.CtKeepEffect.REVERT
import jr.brian.commandpannel.system.CtKeepEffect.SAVE_SNAPSHOT
import jr.brian.commandpannel.system.CtKeepEffect.START_TIMER
import jr.brian.commandpannel.system.CtKeepEffect.WRITE
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusterTuneGuardTest {

    // ---- max floor ----

    private val steps = listOf(691_200L, 940_800L, 1_190_400L, 1_516_800L, 1_843_200L, 2_246_400L, 2_726_400L)

    @Test
    fun `floor is the first step at or above half of stock`() {
        // Half of 2_726_400 is 1_363_200, so the next step up.
        assertEquals(1_516_800L, ClusterTuneFloor.floor(steps, 2_726_400L, lifted = false))
        // Exactly half lands on that step.
        assertEquals(1_190_400L, ClusterTuneFloor.floor(steps, 2_380_800L, lifted = false))
    }

    @Test
    fun `floor uses the top step when stock is unknown, and the lowest step when lifted`() {
        assertEquals(1_516_800L, ClusterTuneFloor.floor(steps, null, lifted = false))
        assertEquals(691_200L, ClusterTuneFloor.floor(steps, 2_726_400L, lifted = true))
        assertNull(ClusterTuneFloor.floor(emptyList(), 2_726_400L, lifted = false))
    }

    @Test
    fun `floor handles unsorted steps and a stock above every step`() {
        assertEquals(1_516_800L, ClusterTuneFloor.floor(steps.reversed(), 2_726_400L, lifted = false))
        assertEquals(2_726_400L, ClusterTuneFloor.floor(steps, 10_000_000L, lifted = false))
    }

    @Test
    fun `allowed steps start at the floor but keep a lower saved value reachable`() {
        assertEquals(steps.drop(3), ClusterTuneFloor.allowedSteps(steps, 2_726_400L, lifted = false, saved = null))
        assertEquals(listOf(940_800L) + steps.drop(3), ClusterTuneFloor.allowedSteps(steps, 2_726_400L, false, saved = 940_800L))
        assertEquals(steps, ClusterTuneFloor.allowedSteps(steps, 2_726_400L, lifted = true, saved = null))
    }

    @Test
    fun `raise lifts a value picked under the floor, but not stock or the saved value`() {
        assertEquals(1_516_800L, ClusterTuneFloor.raise(940_800L, steps, 2_726_400L, lifted = false, saved = null))
        assertEquals(940_800L, ClusterTuneFloor.raise(940_800L, steps, 2_726_400L, lifted = false, saved = 940_800L))
        assertEquals(940_800L, ClusterTuneFloor.raise(940_800L, steps, 2_726_400L, lifted = true, saved = null))
        assertNull(ClusterTuneFloor.raise(null, steps, 2_726_400L, lifted = false, saved = null))
        assertEquals(2_246_400L, ClusterTuneFloor.raise(2_246_400L, steps, 2_726_400L, lifted = false, saved = null))
    }

    // ---- Auto Tune ----

    private fun state(autoTuneActive: Boolean?) = CtState(
        profile = null, executionMethod = null, cpu = emptyList(), gpu = null, effective = null,
        autoTune = autoTuneActive?.let { CtAutoTune(true, it, 60, "a.b", null, null, null, null, null) },
        appDetection = null,
    )

    @Test
    fun `apply asks first only while Auto Tune is active`() {
        assertTrue(ClusterTuneGuard.needsAutoTuneConfirm(state(true)))
        assertFalse(ClusterTuneGuard.needsAutoTuneConfirm(state(false)))
        assertFalse(ClusterTuneGuard.needsAutoTuneConfirm(state(null)))
        assertFalse(ClusterTuneGuard.needsAutoTuneConfirm(null))
    }

    // ---- keep or revert ----

    private fun run(state: CtKeepState, vararg events: CtKeepEvent): CtKeepStep {
        var step = CtKeepStep(state)
        events.forEach { step = ClusterTuneKeep.reduce(step.state, it) }
        return step
    }

    @Test
    fun `apply saves the snapshot first, then writes`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.Apply(snapshotSaved = false))
        assertEquals(CtKeepState.Applying(snapshotIsNew = true, wasCounting = false), step.state)
        assertEquals(listOf(SAVE_SNAPSHOT, WRITE), step.effects)
    }

    @Test
    fun `a successful write starts the 10 second countdown`() {
        val step = run(CtKeepState.Idle, CtKeepEvent.Apply(false), CtKeepEvent.Applied(ok = true, nowMs = 1_000))
        assertEquals(CtKeepState.Counting(11_000), step.state)
        assertEquals(listOf(START_TIMER), step.effects)
    }

    @Test
    fun `keep clears the snapshot and stops the timer`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.Keep)
        assertEquals(CtKeepState.Idle, step.state)
        assertEquals(listOf(CANCEL_TIMER, CLEAR_SNAPSHOT), step.effects)
    }

    @Test
    fun `no keep before the deadline reverts, and a successful revert clears the snapshot`() {
        val early = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.Timeout(10_999))
        assertFalse(early.accepted)
        assertEquals(CtKeepState.Counting(11_000), early.state)

        val timeout = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.Timeout(11_000))
        assertEquals(CtKeepState.Reverting(), timeout.state)
        assertEquals(listOf(REVERT), timeout.effects)

        val done = ClusterTuneKeep.reduce(timeout.state, CtKeepEvent.Reverted(CtRevertResult.DONE))
        assertEquals(CtKeepState.Idle, done.state)
        assertEquals(listOf(CLEAR_SNAPSHOT, NOTICE_REVERTED), done.effects)
    }

    @Test
    fun `a failed revert waits for Retry, toasts once, and showing the panel again does nothing`() {
        val failed = ClusterTuneKeep.reduce(CtKeepState.Reverting(), CtKeepEvent.Reverted(CtRevertResult.FAILED))
        assertEquals(CtKeepState.Stuck, failed.state)
        assertEquals(listOf(NOTICE_REVERT_FAILED), failed.effects) // the snapshot stays
        assertFalse(ClusterTuneKeep.reduce(failed.state, CtKeepEvent.Resume(snapshotSaved = true)).accepted)
        val retry = ClusterTuneKeep.reduce(failed.state, CtKeepEvent.Retry)
        assertEquals(CtKeepState.Reverting(manual = true), retry.state)
        assertEquals(listOf(REVERT), retry.effects)
        // Retry fails again: still stuck, no second toast.
        val again = ClusterTuneKeep.reduce(retry.state, CtKeepEvent.Reverted(CtRevertResult.FAILED))
        assertEquals(CtKeepState.Stuck, again.state)
        assertTrue(again.effects.isEmpty())
        assertEquals(CtKeepState.Idle, ClusterTuneKeep.reduce(retry.state, CtKeepEvent.Reverted(CtRevertResult.DONE)).state)
    }

    @Test
    fun `a service that doesn't answer is retried a few times with a growing wait, then stuck`() {
        var state: CtKeepState = CtKeepState.Reverting()
        for (attempt in 1..ClusterTuneKeep.MAX_RETRIES) {
            val wait = ClusterTuneKeep.reduce(state, CtKeepEvent.Reverted(CtRevertResult.RETRY))
            assertEquals(CtKeepState.RetryWait(attempt, ClusterTuneKeep.RETRY_BASE_MS * attempt), wait.state)
            assertEquals(listOf(CtKeepEffect.SCHEDULE_RETRY), wait.effects)
            val due = ClusterTuneKeep.reduce(wait.state, CtKeepEvent.RetryDue)
            assertEquals(CtKeepState.Reverting(attempt = attempt), due.state)
            assertEquals(listOf(REVERT), due.effects)
            state = due.state
        }
        val last = ClusterTuneKeep.reduce(state, CtKeepEvent.Reverted(CtRevertResult.RETRY))
        assertEquals(CtKeepState.Stuck, last.state)
        assertEquals(listOf(NOTICE_REVERT_FAILED), last.effects)
    }

    @Test
    fun `screen off cancels a pending retry and leaves the snapshot for the next resume`() {
        val off = ClusterTuneKeep.reduce(CtKeepState.RetryWait(1, 3_000), CtKeepEvent.ScreenOff)
        assertEquals(CtKeepState.Idle, off.state)
        assertEquals(listOf(CtKeepEffect.CANCEL_RETRY), off.effects)
        assertEquals(CtKeepState.Reverting(), ClusterTuneKeep.reduce(off.state, CtKeepEvent.Resume(true)).state)
    }

    @Test
    fun `ClusterTune uninstalled drops the snapshot quietly`() {
        val gone = ClusterTuneKeep.reduce(CtKeepState.Reverting(), CtKeepEvent.Reverted(CtRevertResult.GONE))
        assertEquals(CtKeepState.Idle, gone.state)
        assertEquals(listOf(CLEAR_SNAPSHOT), gone.effects)
    }

    @Test
    fun `revert results by cause`() {
        val done = CtWriteOutcome.Done(CtWriteResult(true, null, "r", emptyList(), null, null))
        assertEquals(CtRevertResult.DONE, ClusterTuneKeep.revertResult(ClusterTuneStatus.Ready, done))
        assertEquals(CtRevertResult.GONE, ClusterTuneKeep.revertResult(ClusterTuneStatus.NotInstalled, null))
        val host = ClusterTuneStatus.Unavailable(ClusterTuneContract.REASON_HOST_UNAVAILABLE)
        assertEquals(CtRevertResult.RETRY, ClusterTuneKeep.revertResult(host, null))
        assertEquals(CtRevertResult.RETRY, ClusterTuneKeep.revertResult(ClusterTuneStatus.Ready, CtWriteOutcome.Error(host, null)))
        assertEquals(
            CtRevertResult.RETRY,
            ClusterTuneKeep.revertResult(ClusterTuneStatus.Ready, CtWriteOutcome.Error(ClusterTuneStatus.Failed(Reply.CODE_TRANSPORT_FAILED), null)),
        )
        assertEquals(CtRevertResult.FAILED, ClusterTuneKeep.revertResult(ClusterTuneStatus.AccessDenied, null))
        assertEquals(CtRevertResult.FAILED, ClusterTuneKeep.revertResult(ClusterTuneStatus.Ready, CtWriteOutcome.Conflict))
        assertEquals(
            CtRevertResult.FAILED,
            ClusterTuneKeep.revertResult(ClusterTuneStatus.Ready, CtWriteOutcome.Error(ClusterTuneStatus.Failed("operation_failed"), null)),
        )
    }

    @Test
    fun `screen off mid countdown reverts now`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.ScreenOff)
        assertEquals(CtKeepState.Reverting(), step.state)
        assertEquals(listOf(CANCEL_TIMER, REVERT), step.effects)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.ScreenOff).accepted)
    }

    @Test
    fun `a write that lands with the screen off is reverted instead of counting down`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Applying(true, false), CtKeepEvent.Applied(ok = true, nowMs = 1, screenOn = false))
        assertEquals(CtKeepState.Reverting(), step.state)
        assertEquals(listOf(REVERT), step.effects)
        // A failed first write with the screen off changed nothing.
        assertEquals(
            listOf(CLEAR_SNAPSHOT),
            ClusterTuneKeep.reduce(CtKeepState.Applying(true, false), CtKeepEvent.Applied(false, 1, screenOn = false)).effects,
        )
    }

    @Test
    fun `every way out of the countdown that keeps the limits clears the snapshot, so a resume right after can't revert`() {
        // The repository clears in memory at once; with the snapshot gone, Resume sees nothing to revert.
        listOf(CtKeepEvent.Keep, CtKeepEvent.Superseded).forEach { e ->
            val step = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), e)
            assertEquals(CtKeepState.Idle, step.state)
            assertTrue(CLEAR_SNAPSHOT in step.effects)
            assertFalse(ClusterTuneKeep.reduce(step.state, CtKeepEvent.Resume(snapshotSaved = false)).accepted)
        }
    }

    // ---- governors and high min ----

    @Test
    fun `powersave and userspace need allow lower, unless already saved`() {
        val govs = listOf("schedutil", "powersave", "performance", "userspace")
        assertEquals(listOf("schedutil", "performance"), ClusterTuneGuard.governorChoices(govs, allowLower = false, saved = null))
        assertEquals(govs, ClusterTuneGuard.governorChoices(govs, allowLower = true, saved = null))
        assertEquals(listOf("schedutil", "powersave", "performance"), ClusterTuneGuard.governorChoices(govs, false, saved = "powersave"))
    }

    @Test
    fun `a min above three quarters of the max is flagged`() {
        assertTrue(ClusterTuneGuard.highMin(1_600_000L, 2_000_000L))
        assertFalse(ClusterTuneGuard.highMin(1_500_000L, 2_000_000L)) // exactly 75%
        assertFalse(ClusterTuneGuard.highMin(null, 2_000_000L))
        assertFalse(ClusterTuneGuard.highMin(1_600_000L, null))
    }

    @Test
    fun `revert now skips the rest of the countdown`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.RevertNow)
        assertEquals(CtKeepState.Reverting(), step.state)
        assertEquals(listOf(CANCEL_TIMER, REVERT), step.effects)
    }

    @Test
    fun `process death mid countdown reverts on the next start`() {
        // A new process starts at Idle; only the pref survived.
        val step = ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.Resume(snapshotSaved = true))
        assertEquals(CtKeepState.Reverting(), step.state)
        assertEquals(listOf(REVERT), step.effects)
    }

    @Test
    fun `resume without a snapshot, or while something is in flight, does nothing`() {
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.Resume(false)).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Counting(5), CtKeepEvent.Resume(true)).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Applying(true, false), CtKeepEvent.Resume(true)).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Reverting(), CtKeepEvent.Resume(true)).accepted)
    }

    @Test
    fun `a conflict or error on a first apply clears the snapshot, nothing was written`() {
        val step = run(CtKeepState.Idle, CtKeepEvent.Apply(false), CtKeepEvent.Applied(ok = false, nowMs = 1))
        assertEquals(CtKeepState.Idle, step.state)
        assertEquals(listOf(CLEAR_SNAPSHOT), step.effects)
    }

    @Test
    fun `applying again before keep keeps the first snapshot`() {
        val again = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.Apply(snapshotSaved = true))
        assertEquals(CtKeepState.Applying(snapshotIsNew = false, wasCounting = true), again.state)
        assertEquals(listOf(CANCEL_TIMER, WRITE), again.effects)
        // Succeeds: a fresh window.
        assertEquals(CtKeepState.Counting(25_000), ClusterTuneKeep.reduce(again.state, CtKeepEvent.Applied(true, 15_000)).state)
        // Fails: the first Apply is still unconfirmed, so the countdown comes back rather than dropping the snapshot.
        val failed = ClusterTuneKeep.reduce(again.state, CtKeepEvent.Applied(false, 15_000))
        assertEquals(CtKeepState.Counting(25_000), failed.state)
        assertEquals(listOf(START_TIMER), failed.effects)
    }

    @Test
    fun `apply with a leftover snapshot keeps it, and a failed write leaves it for resume`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.Apply(snapshotSaved = true))
        assertEquals(CtKeepState.Applying(snapshotIsNew = false, wasCounting = false), step.state)
        assertEquals(listOf(WRITE), step.effects)
        val failed = ClusterTuneKeep.reduce(step.state, CtKeepEvent.Applied(false, 1))
        assertEquals(CtKeepState.Idle, failed.state)
        assertTrue(failed.effects.isEmpty())
    }

    @Test
    fun `a second apply or revert while one is in flight is ignored`() {
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Applying(true, false), CtKeepEvent.Apply(true)).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Reverting(), CtKeepEvent.Apply(true)).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.Keep).accepted)
        assertFalse(ClusterTuneKeep.reduce(CtKeepState.Idle, CtKeepEvent.RevertNow).accepted)
    }

    @Test
    fun `a profile picked during the countdown takes over`() {
        val step = ClusterTuneKeep.reduce(CtKeepState.Counting(11_000), CtKeepEvent.Superseded)
        assertEquals(CtKeepState.Idle, step.state)
        assertEquals(listOf(CANCEL_TIMER, CLEAR_SNAPSHOT), step.effects)
    }

    @Test
    fun `turning the feature off ends the guard, and late results are ignored`() {
        val off = ClusterTuneKeep.reduce(CtKeepState.Applying(true, false), CtKeepEvent.FeatureOff)
        assertEquals(CtKeepState.Idle, off.state)
        assertEquals(listOf(CANCEL_TIMER, CtKeepEffect.CANCEL_RETRY, CLEAR_SNAPSHOT), off.effects)
        assertFalse(ClusterTuneKeep.reduce(off.state, CtKeepEvent.Applied(true, 1)).accepted)
        assertFalse(ClusterTuneKeep.reduce(off.state, CtKeepEvent.Reverted(CtRevertResult.DONE)).accepted)
    }

    @Test
    fun `seconds left rounds up and stops at zero`() {
        assertEquals(10, ClusterTuneKeep.secondsLeft(11_000, 1_000))
        assertEquals(10, ClusterTuneKeep.secondsLeft(11_000, 1_001))
        assertEquals(1, ClusterTuneKeep.secondsLeft(11_000, 10_999))
        assertEquals(0, ClusterTuneKeep.secondsLeft(11_000, 12_000))
    }

    // ---- how a snapshot goes back ----

    private val cpu = listOf(CtCpuTuning(0, null, 1_843_200L, null), CtCpuTuning(6, 940_800L, null, "schedutil"))

    @Test
    fun `a snapshot with a profile goes back with profile apply, values as the fallback`() {
        val snap = CtSnapshot(CtProfileRef("bundled_x_large", "Large"), cpu, CtGpuTuning(600_000_000L, null))
        val w = ClusterTuneKeep.revertWrite(snap, setOf("bundled_x_large")) as CtRevertWrite.Profile
        assertEquals("bundled_x_large", w.id)
        val fallback = JSONObject(w.fallbackJson!!)
        assertEquals(1_843_200L, fallback.getJSONArray("cpu").getJSONObject(0).getLong("max_khz"))
    }

    @Test
    fun `custom values, or a profile that's gone, go back as an unconditional tuning set of every value`() {
        val custom = ClusterTuneKeep.revertWrite(CtSnapshot(null, cpu, null), null) as CtRevertWrite.Values
        val o = JSONObject(custom.json)
        val c0 = o.getJSONArray("cpu").getJSONObject(0)
        assertTrue(c0.isNull("min_khz")) // Stock goes back as Stock
        assertEquals(1_843_200L, c0.getLong("max_khz"))
        val gone = ClusterTuneKeep.revertWrite(CtSnapshot(CtProfileRef("deleted", "Old"), cpu, null), setOf("other"))
        assertTrue(gone is CtRevertWrite.Values)
    }

    @Test
    fun `an empty or missing snapshot writes nothing`() {
        assertEquals(CtRevertWrite.Nothing, ClusterTuneKeep.revertWrite(null, null))
        assertEquals(CtRevertWrite.Nothing, ClusterTuneKeep.revertWrite(CtSnapshot(null, emptyList(), null), null))
    }
}
