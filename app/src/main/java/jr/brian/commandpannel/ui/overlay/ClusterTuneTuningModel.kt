package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ClusterTuneFloor
import jr.brian.commandpannel.system.ClusterTuneGuard
import jr.brian.commandpannel.system.ClusterTuneJson
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtAdjusted
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.system.CtCpuTuning
import jr.brian.commandpannel.system.CtDevice
import jr.brian.commandpannel.system.CtGpuTuning
import jr.brian.commandpannel.system.CtKeepState
import jr.brian.commandpannel.system.CtTuning
import jr.brian.commandpannel.system.CtTuningEdit
import jr.brian.commandpannel.system.CtWriteOutcome
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The page's unsent limits: one entry per `device.get` CPU policy, plus the GPU when it can be tuned. Same meaning as
 * `tuning.get`: a null max or min is Stock, a null governor is the default.
 */
data class CtDraft(val cpu: List<CtCpuTuning>, val gpu: CtGpuTuning?)

/**
 * The sliders' draft. [touched]: the user moved something since it was last built from the saved tuning. [submitted]:
 * Apply was pressed since, so the next saved tuning that comes in (the write, or a reload after a conflict) replaces it.
 */
data class CtDraftState(val draft: CtDraft, val saved: CtDraft, val touched: Boolean = false, val submitted: Boolean = false)

/** What to tell the user after Apply. */
sealed interface CtApplyFeedback {
    /** Written. [adjusted] lists values ClusterTune snapped to a supported step (toast when not empty). */
    data class Applied(val adjusted: List<CtAdjusted>) : CtApplyFeedback

    /** The tuning changed elsewhere first: nothing was written and the client already reloaded it. Not retried. */
    data object Conflict : CtApplyFeedback

    data class Failed(val status: ClusterTuneStatus) : CtApplyFeedback
}

/** The ClusterTune page's tuning sliders (#98), the pure parts: steps, drafts, the edit Apply sends. Unit-tested. */
object ClusterTuneTuningModel {

    // ---- steps ----

    /** The index of the step nearest [value] (the higher one on a tie), or -1 without steps. */
    fun nearestIndex(value: Long, steps: List<Long>): Int {
        if (steps.isEmpty()) return -1
        var best = 0
        steps.forEachIndexed { i, s -> if (abs(s - value) <= abs(steps[best] - value)) best = i }
        return best
    }

    /** [value] snapped to the nearest of [steps], or null without steps. */
    fun snap(value: Long, steps: List<Long>): Long? = nearestIndex(value, steps).takeIf { it >= 0 }?.let { steps[it] }

    /** The slider position (0..count-1) for a touch at [fraction] of its width. */
    fun indexAt(fraction: Float, count: Int): Int =
        if (count <= 1) 0 else (fraction.coerceIn(0f, 1f) * (count - 1)).roundToInt()

    /** Where position [index] of [count] sits along the slider, 0..1. */
    fun fractionOf(index: Int, count: Int): Float = if (count <= 1) 1f else index.coerceIn(0, count - 1) / (count - 1).toFloat()

    // ---- drafts ----

    /** The draft for [saved] (`tuning.get`), shaped by [device]: a policy the tuning doesn't list is all Stock. */
    fun draftOf(saved: CtTuning?, device: CtDevice): CtDraft {
        val byId = saved?.cpu.orEmpty().associateBy { it.id }
        return CtDraft(
            cpu = device.cpu.map { p -> byId[p.id] ?: CtCpuTuning(p.id, null, null, null) },
            gpu = device.gpu?.let { saved?.gpu ?: CtGpuTuning(null, null) },
        )
    }

    /**
     * Follows a newly read saved tuning: the draft is rebuilt from it unless the user has unsent changes (then only the
     * comparison base moves, so Apply still sends just what differs). After Apply ([CtDraftState.submitted]) it is
     * always rebuilt, so the sliders show what ClusterTune kept, snapped values included.
     */
    fun rebase(state: CtDraftState, newSaved: CtDraft): CtDraftState = when {
        newSaved == state.saved -> state
        !state.touched || state.submitted -> CtDraftState(newSaved, newSaved)
        else -> state.copy(saved = newSaved)
    }

    /**
     * The keep-or-revert guard moved from [from] to [to]. When a countdown or a revert ends (Keep, a revert done or
     * stuck), the draft goes back to the saved values so the sliders match what's set, and any saved tuning read after
     * this replaces it too. A failed Apply (Applying to Idle) keeps the draft so the user can try again.
     */
    fun afterKeepChange(state: CtDraftState, from: CtKeepState, to: CtKeepState): CtDraftState {
        val ended = (from is CtKeepState.Counting || from is CtKeepState.Reverting || from is CtKeepState.RetryWait) &&
            (to == CtKeepState.Idle || to == CtKeepState.Stuck)
        return if (ended) reset(state) else state
    }

    /** Reset: back to the saved values. */
    fun reset(state: CtDraftState) = CtDraftState(state.saved, state.saved)

    fun isDirty(state: CtDraftState): Boolean = state.draft != state.saved

    /** The value a max slider shows: the draft's, or stock for Stock (the top step when stock isn't known). */
    fun shownMax(value: Long?, stock: Long?, steps: List<Long>): Long? = value ?: stock ?: steps.maxOrNull()

    /**
     * The draft value for a max slider moved to [value]: Stock (null) on the stock step, unless the saved value is that
     * same frequency set explicitly, which is kept as it is so nothing changes.
     */
    fun pickMax(value: Long, stock: Long?, saved: Long?): Long? = if (value == stock && saved != stock) null else value

    /** The min slider's stops: Stock first, then each min step at or below the policy's max. */
    fun minStops(policy: CtCpuPolicy, max: Long?): List<Long?> {
        val top = shownMax(max, policy.stockMaxKhz, policy.maxKhzSteps)
        return listOf<Long?>(null) + policy.minKhzSteps.sorted().filter { top == null || it <= top }
    }

    /**
     * [min] kept at or below [max] (both as the draft has them). A min above it drops to the highest min step that
     * fits; Stock stays Stock unless stock min itself is above the max.
     */
    fun clampMin(min: Long?, max: Long?, policy: CtCpuPolicy): Long? {
        val top = shownMax(max, policy.stockMaxKhz, policy.maxKhzSteps) ?: return min
        val effective = min ?: policy.stockMinKhz ?: return null
        if (effective <= top) return min
        val steps = policy.minKhzSteps.sorted()
        return steps.lastOrNull { it <= top } ?: steps.firstOrNull()
    }

    /** Moves CPU policy [id]'s max to [value], clamping its min under it. */
    fun setCpuMax(state: CtDraftState, policy: CtCpuPolicy, value: Long): CtDraftState {
        val saved = state.saved.cpu.firstOrNull { it.id == policy.id }?.maxKhz
        return editCpu(state, policy.id) { c ->
            val max = pickMax(value, policy.stockMaxKhz, saved)
            c.copy(maxKhz = max, minKhz = clampMin(c.minKhz, max, policy))
        }
    }

    fun setCpuMin(state: CtDraftState, policy: CtCpuPolicy, value: Long?): CtDraftState =
        editCpu(state, policy.id) { c -> c.copy(minKhz = clampMin(value, c.maxKhz, policy)) }

    fun setCpuGovernor(state: CtDraftState, id: Int, governor: String?): CtDraftState =
        editCpu(state, id) { it.copy(governor = governor) }

    fun setGpuMax(state: CtDraftState, device: CtDevice, value: Long): CtDraftState {
        val gpu = state.draft.gpu ?: return state
        val stock = device.gpu?.stockMaxHz
        return touched(state, state.draft.copy(gpu = gpu.copy(maxHz = pickMax(value, stock, state.saved.gpu?.maxHz))))
    }

    fun setGpuGovernor(state: CtDraftState, governor: String?): CtDraftState {
        val gpu = state.draft.gpu ?: return state
        return touched(state, state.draft.copy(gpu = gpu.copy(governor = governor)))
    }

    /**
     * "Allow lower limits" turned off: every max the user lowered under the floor goes back up to it (with its min
     * clamped). Values that were already saved that low are left alone; the user didn't pick them here.
     */
    fun enforceFloor(state: CtDraftState, device: CtDevice, lifted: Boolean): CtDraftState {
        if (lifted) return state
        var next = state
        device.cpu.forEach { p ->
            val c = next.draft.cpu.firstOrNull { it.id == p.id } ?: return@forEach
            val saved = next.saved.cpu.firstOrNull { it.id == p.id }?.maxKhz
            val raised = ClusterTuneFloor.raise(c.maxKhz, p.maxKhzSteps, p.stockMaxKhz, false, saved)
            if (raised != c.maxKhz && raised != null) next = setCpuMax(next, p, raised)
            // A powersave or userspace governor picked here goes back to the saved one, like a max under the floor.
            val gov = next.draft.cpu.firstOrNull { it.id == p.id }?.governor
            val savedGov = next.saved.cpu.firstOrNull { it.id == p.id }?.governor
            if (gov != savedGov && gov in ClusterTuneGuard.LOW_GOVERNORS) next = setCpuGovernor(next, p.id, savedGov)
        }
        val g = next.draft.gpu
        val info = device.gpu
        if (g != null && info != null) {
            val raised = ClusterTuneFloor.raise(g.maxHz, info.maxHzSteps, info.stockMaxHz, false, next.saved.gpu?.maxHz)
            if (raised != g.maxHz && raised != null) next = setGpuMax(next, device, raised)
            val gov = next.draft.gpu?.governor
            val savedGov = next.saved.gpu?.governor
            if (gov != savedGov && gov in ClusterTuneGuard.LOW_GOVERNORS) next = setGpuGovernor(next, savedGov)
        }
        return next
    }

    /** What Apply sends: only the fields that differ from the saved tuning. Empty when nothing changed. */
    fun edit(state: CtDraftState): CtTuningEdit = ClusterTuneJson.diff(asTuning(state.saved), asTuning(state.draft))

    /** The `tuning.set` JSON for [state], or null when nothing changed. */
    fun applyJson(state: CtDraftState): String? = ClusterTuneJson.tuningSet(edit(state))

    /** Marks the draft as sent ([CtDraftState.submitted]). */
    fun submitted(state: CtDraftState) = state.copy(submitted = true)

    private fun asTuning(d: CtDraft) = CtTuning(revision = "", profile = null, cpu = d.cpu, gpu = d.gpu)

    private fun editCpu(state: CtDraftState, id: Int, change: (CtCpuTuning) -> CtCpuTuning): CtDraftState =
        touched(state, state.draft.copy(cpu = state.draft.cpu.map { if (it.id == id) change(it) else it }))

    private fun touched(state: CtDraftState, draft: CtDraft) = state.copy(draft = draft, touched = true, submitted = false)

    // ---- live values ----

    /**
     * Whether the live limits come from somewhere other than the saved tuning (a per-app assignment, the sleep profile,
     * or both), so the page says the sliders edit the saved values, not the live ones.
     */
    fun liveOverridden(ui: ClusterTuneUi): Boolean = ui.state?.effective?.source in OVERRIDE_SOURCES

    /** CPU policy [id]'s live max from `state.get`, or null. */
    fun liveCpuMax(ui: ClusterTuneUi, id: Int): Long? = ui.state?.cpu?.firstOrNull { it.id == id }?.maxKhz

    fun liveGpuMax(ui: ClusterTuneUi): Long? = ui.state?.gpu?.maxHz

    private val OVERRIDE_SOURCES = setOf(
        ClusterTunePageModel.SOURCE_APP, ClusterTunePageModel.SOURCE_SLEEP, ClusterTunePageModel.SOURCE_COMBINED,
    )

    // ---- labels ----

    /** A policy's cores, like `0-2` for a contiguous run or `0, 3, 5` otherwise. Its id when the list is empty. */
    fun coresLabel(policy: CtCpuPolicy): String {
        val c = policy.cores.sorted()
        if (c.isEmpty()) return policy.id.toString()
        if (c.size == 1) return c[0].toString()
        val contiguous = c.zipWithNext().all { (a, b) -> b == a + 1 }
        return if (contiguous) "${c.first()}-${c.last()}" else c.joinToString(", ")
    }

    /** kHz as GHz with two decimals (`2.42`); the unit comes from strings. */
    fun ghz(khz: Long): String = String.format(Locale.US, "%.2f", khz / 1_000_000.0)

    /** Hz as whole MHz (`600`). */
    fun mhz(hz: Long): String = (hz / 1_000_000.0).roundToInt().toString()

    /**
     * One line per snapped value for the toast, like `cpu6.max 2.42 GHz`. ClusterTune's setting name is shown as it
     * sends it (it's short, and stable for the API).
     */
    fun adjustedSummary(adjusted: List<CtAdjusted>, ghzUnit: String, mhzUnit: String): String =
        adjusted.joinToString(", ") { a ->
            val value = a.appliedKhz?.let { "${ghz(it)} $ghzUnit" } ?: a.appliedHz?.let { "${mhz(it)} $mhzUnit" }
            if (value == null) a.setting else "${a.setting} $value"
        }

    // ---- Apply's outcome ----

    fun feedback(outcome: CtWriteOutcome): CtApplyFeedback = when (outcome) {
        is CtWriteOutcome.Done -> CtApplyFeedback.Applied(outcome.result.adjusted)
        CtWriteOutcome.Conflict -> CtApplyFeedback.Conflict
        is CtWriteOutcome.Error -> CtApplyFeedback.Failed(outcome.status)
    }

    /** Whether the keep-or-revert countdown starts: only when something was written. */
    fun wrote(outcome: CtWriteOutcome): Boolean = outcome is CtWriteOutcome.Done
}
