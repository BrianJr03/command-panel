package jr.brian.commandpannel.system

import jr.brian.commandpannel.ui.settings.ClusterTuneRestoreSnapshot
import kotlin.math.ceil

// Guard rails for the ClusterTune page's own limits (#98), all pure so they can be unit-tested and reviewed in one
// place. ClusterTuneRepository runs the keep-or-revert machine; the page uses the floor and the Auto Tune check.
//
// 1. Max floor ([ClusterTuneFloor]): CPU and GPU max can't go below about half of stock unless "Allow lower limits".
// 2. Auto Tune warning ([ClusterTuneGuard.needsAutoTuneConfirm]): `tuning.set` stops Auto Tune, so ask first.
// 3. Keep or revert ([ClusterTuneKeep]): after Apply, the new limits only stay if the user presses Keep within
//    [ClusterTuneKeep.WINDOW_MS]. The limits from before are saved to a pref first, so a panel closed mid-countdown or a
//    process that died still gets them back: any snapshot still saved while nothing is in flight is reverted.
//    Screen off mid-countdown reverts at once. A revert that fails retries (service not answering), drops the snapshot
//    (ClusterTune uninstalled) or waits for the page's Retry (anything else), with at most one toast.
// 4. Governors ([ClusterTuneGuard.governorChoices]): powersave and userspace only with "Allow lower limits".
// 5. High min ([ClusterTuneGuard.highMin]): a warning, not a block.

/** The max floor: the lowest CPU or GPU max the page lets the user pick. */
object ClusterTuneFloor {

    /** The floor is this share of stock max, snapped up to the next supported step. */
    const val FRACTION = 0.5

    /**
     * The lowest max step allowed: the smallest of [steps] at or above [FRACTION] of [stockMax] (the top step when
     * stock isn't known). [lifted] ("Allow lower limits") drops it to the lowest step. Null without steps.
     */
    fun floor(steps: List<Long>, stockMax: Long?, lifted: Boolean): Long? {
        val sorted = steps.sorted()
        if (sorted.isEmpty()) return null
        if (lifted) return sorted.first()
        val reference = stockMax ?: sorted.last()
        val target = ceil(reference * FRACTION).toLong()
        return sorted.firstOrNull { it >= target } ?: sorted.last()
    }

    /**
     * The steps the max slider offers: those at or above the floor, plus [saved] when it is a step below it (set in
     * ClusterTune itself), so the slider can show it and go back to it without the page forcing a change.
     */
    fun allowedSteps(steps: List<Long>, stockMax: Long?, lifted: Boolean, saved: Long?): List<Long> {
        val floor = floor(steps, stockMax, lifted) ?: return emptyList()
        return steps.sorted().filter { it >= floor || it == saved }
    }

    /**
     * [value] raised to the floor when it's below it and isn't the [saved] value (which the user didn't pick here).
     * Null (Stock) is never below the floor.
     */
    fun raise(value: Long?, steps: List<Long>, stockMax: Long?, lifted: Boolean, saved: Long?): Long? {
        if (value == null || value == saved) return value
        val floor = floor(steps, stockMax, lifted) ?: return value
        return if (value < floor) floor else value
    }
}

object ClusterTuneGuard {
    /** `tuning.set` stops Auto Tune for the current game, so Apply asks first while it's active. */
    fun needsAutoTuneConfirm(state: CtState?): Boolean = state?.autoTune?.active == true

    /**
     * Governors that can hold a cluster at or near its lowest clock whatever the max says, which gets around the max
     * floor. Offered only with "Allow lower limits" on.
     */
    val LOW_GOVERNORS = setOf("powersave", "userspace")

    /**
     * The governors a picker offers: all of [governors] with [allowLower], else without [LOW_GOVERNORS], except the
     * [saved] one, which stays visible so the picker can show what's set.
     */
    fun governorChoices(governors: List<String>, allowLower: Boolean, saved: String?): List<String> =
        governors.filter { allowLower || it !in LOW_GOVERNORS || it == saved }

    /** A min above this share of the cluster's max gets a heat warning on the page. */
    const val HIGH_MIN_FRACTION = 0.75

    /**
     * Whether [minKhz] (null is Stock, never flagged) sits above [HIGH_MIN_FRACTION] of [maxKhz], the max the cluster
     * will actually have (the draft's, or stock).
     */
    fun highMin(minKhz: Long?, maxKhz: Long?): Boolean =
        minKhz != null && maxKhz != null && maxKhz > 0 && minKhz > maxKhz * HIGH_MIN_FRACTION
}

/** Where the keep-or-revert guard is. Only the snapshot pref outlives the process; this state starts at [Idle]. */
sealed interface CtKeepState {
    data object Idle : CtKeepState

    /**
     * Apply's `tuning.set` is in flight. [snapshotIsNew]: this Apply saved the snapshot, so a write that fails clears it
     * again. [wasCounting]: an earlier Apply was still waiting for Keep, so a failed write goes back to waiting.
     */
    data class Applying(val snapshotIsNew: Boolean, val wasCounting: Boolean) : CtKeepState

    /** "Keep these limits?" is up; at [deadlineMs] (`elapsedRealtime`) the snapshot is put back. */
    data class Counting(val deadlineMs: Long) : CtKeepState

    /**
     * The snapshot is being written back. [attempt] counts the retries after ClusterTune's service didn't answer;
     * [manual] is the page's Retry, which doesn't toast again if it fails (the page already says so).
     */
    data class Reverting(val attempt: Int = 0, val manual: Boolean = false) : CtKeepState

    /** ClusterTune's service didn't answer; the revert is tried again after [delayMs] ([CtKeepEffect.SCHEDULE_RETRY]). */
    data class RetryWait(val attempt: Int, val delayMs: Long) : CtKeepState

    /**
     * The revert failed in a way that retrying on its own won't fix (access denied, an error). The snapshot is kept and
     * the page shows "Limits weren't restored" with Retry; no more automatic tries or toasts in this process.
     */
    data object Stuck : CtKeepState
}

/** How a revert went, from [ClusterTuneKeep.revertResult]. */
enum class CtRevertResult {
    DONE,

    /** ClusterTune's service didn't answer (`host_unavailable`, a dropped call): try again shortly. */
    RETRY,

    /** ClusterTune was uninstalled: nothing left to put back, so the snapshot goes quietly. */
    GONE,

    /** Anything else (access denied, an error): the user has to act. */
    FAILED,
}

sealed interface CtKeepEvent {
    /** The user pressed Apply. [snapshotSaved]: a snapshot is already in the pref (an unconfirmed earlier Apply). */
    data class Apply(val snapshotSaved: Boolean) : CtKeepEvent

    /**
     * Apply's write came back: [ok] only for a successful write (conflicts and errors changed nothing). With the screen
     * off ([screenOn] false) nobody can press Keep, so unconfirmed limits are reverted right away.
     */
    data class Applied(val ok: Boolean, val nowMs: Long, val screenOn: Boolean = true) : CtKeepEvent

    data object Keep : CtKeepEvent

    /** The countdown's timer fired. */
    data class Timeout(val nowMs: Long) : CtKeepEvent

    /** "Revert" on the banner. */
    data object RevertNow : CtKeepEvent

    /** The revert's write came back. */
    data class Reverted(val result: CtRevertResult) : CtKeepEvent

    /** [CtKeepState.RetryWait]'s delay is over. */
    data object RetryDue : CtKeepEvent

    /** Retry on the page's "Limits weren't restored" line. */
    data object Retry : CtKeepEvent

    /**
     * The screen went off. Nobody can press Keep, and the countdown's timer stops in deep sleep, so a countdown
     * reverts now. A pending retry is dropped; the next Resume tries again.
     */
    data object ScreenOff : CtKeepEvent

    /**
     * The repository started, a companion screen opened, or the panel was shown. A snapshot still saved while nothing
     * is in flight means the countdown never finished (the process died), so it's reverted now.
     */
    data class Resume(val snapshotSaved: Boolean) : CtKeepEvent

    /** A profile was applied (page chip or tile) and took over: the user picked tested values, so nothing to revert. */
    data object Superseded : CtKeepEvent

    /** The feature was switched off; the full restore on disable takes over. */
    data object FeatureOff : CtKeepEvent
}

/** What the repository does for a step, in this order. */
enum class CtKeepEffect {
    /** Save the current `tuning.get` to the snapshot pref (before the write). */
    SAVE_SNAPSHOT,

    /** Send Apply's `tuning.set`. */
    WRITE,
    START_TIMER,
    CANCEL_TIMER,

    /**
     * Remove the snapshot pref. The repository does it on the main thread with `apply()`, so the in-memory prefs
     * change at once and a Resume right after can't see the old snapshot and revert a Keep.
     */
    CLEAR_SNAPSHOT,

    /** Put the snapshot back ([ClusterTuneKeep.revertWrite]). */
    REVERT,

    /** Wait [CtKeepState.RetryWait.delayMs], then send [CtKeepEvent.RetryDue]. */
    SCHEDULE_RETRY,
    CANCEL_RETRY,
    NOTICE_REVERTED,
    NOTICE_REVERT_FAILED,
}

/** [accepted] false: the event didn't apply in this state and nothing happens (an Apply while one is in flight). */
data class CtKeepStep(val state: CtKeepState, val effects: List<CtKeepEffect> = emptyList(), val accepted: Boolean = true)

/** How a snapshot is put back. */
sealed interface CtRevertWrite {
    /** `profile.apply`, unconditional. If the profile is gone by then, [fallbackJson] goes out with `tuning.set`. */
    data class Profile(val id: String, val fallbackJson: String?) : CtRevertWrite

    /** Unconditional `tuning.set` with every saved value. */
    data class Values(val json: String) : CtRevertWrite

    /** The snapshot holds nothing to write; just clear it. */
    data object Nothing : CtRevertWrite
}

/** The keep-or-revert state machine. Pure: the repository feeds it events and carries out the effects. */
object ClusterTuneKeep {

    const val WINDOW_MS = 10_000L

    /** Retries after ClusterTune's service didn't answer: [RETRY_BASE_MS], then twice that, then three times. */
    const val MAX_RETRIES = 3
    const val RETRY_BASE_MS = 3_000L

    fun reduce(state: CtKeepState, event: CtKeepEvent): CtKeepStep = when (event) {
        is CtKeepEvent.Apply -> when (state) {
            // A snapshot left by a revert that failed is kept: it's the last limits the user confirmed.
            CtKeepState.Idle, CtKeepState.Stuck, is CtKeepState.RetryWait -> {
                val cancel = if (state is CtKeepState.RetryWait) listOf(CtKeepEffect.CANCEL_RETRY) else emptyList()
                if (event.snapshotSaved) {
                    CtKeepStep(CtKeepState.Applying(snapshotIsNew = false, wasCounting = false), cancel + CtKeepEffect.WRITE)
                } else {
                    CtKeepStep(
                        CtKeepState.Applying(snapshotIsNew = true, wasCounting = false),
                        cancel + listOf(CtKeepEffect.SAVE_SNAPSHOT, CtKeepEffect.WRITE),
                    )
                }
            }
            // Applying again before Keep: the snapshot from before the first Apply stays the one to go back to.
            is CtKeepState.Counting ->
                CtKeepStep(CtKeepState.Applying(snapshotIsNew = false, wasCounting = true), listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.WRITE))
            is CtKeepState.Applying, is CtKeepState.Reverting -> ignored(state)
        }

        is CtKeepEvent.Applied -> when (state) {
            is CtKeepState.Applying -> when {
                // Unconfirmed limits are live (this write, or an earlier one still waiting for Keep).
                (event.ok || state.wasCounting) && !event.screenOn -> CtKeepStep(CtKeepState.Reverting(), listOf(CtKeepEffect.REVERT))
                // The window starts again either way, so the banner is up whenever unconfirmed limits are live.
                event.ok || state.wasCounting ->
                    CtKeepStep(CtKeepState.Counting(event.nowMs + WINDOW_MS), listOf(CtKeepEffect.START_TIMER))
                state.snapshotIsNew -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CLEAR_SNAPSHOT))
                // A leftover snapshot stays; the next Resume reverts it.
                else -> CtKeepStep(CtKeepState.Idle)
            }
            else -> ignored(state) // the feature went off meanwhile
        }

        CtKeepEvent.Keep -> when (state) {
            is CtKeepState.Counting -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.CLEAR_SNAPSHOT))
            else -> ignored(state)
        }

        is CtKeepEvent.Timeout -> when {
            state is CtKeepState.Counting && event.nowMs >= state.deadlineMs ->
                CtKeepStep(CtKeepState.Reverting(), listOf(CtKeepEffect.REVERT))
            else -> ignored(state)
        }

        CtKeepEvent.RevertNow -> when (state) {
            is CtKeepState.Counting -> CtKeepStep(CtKeepState.Reverting(), listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.REVERT))
            else -> ignored(state)
        }

        CtKeepEvent.ScreenOff -> when (state) {
            is CtKeepState.Counting -> CtKeepStep(CtKeepState.Reverting(), listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.REVERT))
            // The snapshot stays; the next Resume (screen on and panel shown, or a restart) tries again.
            is CtKeepState.RetryWait -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CANCEL_RETRY))
            else -> ignored(state)
        }

        is CtKeepEvent.Reverted -> when (state) {
            is CtKeepState.Reverting -> when (event.result) {
                CtRevertResult.DONE -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CLEAR_SNAPSHOT, CtKeepEffect.NOTICE_REVERTED))
                CtRevertResult.GONE -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CLEAR_SNAPSHOT))
                CtRevertResult.RETRY ->
                    if (state.attempt < MAX_RETRIES) {
                        val next = state.attempt + 1
                        CtKeepStep(CtKeepState.RetryWait(next, RETRY_BASE_MS * next), listOf(CtKeepEffect.SCHEDULE_RETRY))
                    } else {
                        stuck(state.manual)
                    }
                CtRevertResult.FAILED -> stuck(state.manual)
            }
            else -> ignored(state)
        }

        CtKeepEvent.RetryDue -> when (state) {
            is CtKeepState.RetryWait -> CtKeepStep(CtKeepState.Reverting(attempt = state.attempt), listOf(CtKeepEffect.REVERT))
            else -> ignored(state)
        }

        CtKeepEvent.Retry -> when (state) {
            CtKeepState.Stuck -> CtKeepStep(CtKeepState.Reverting(manual = true), listOf(CtKeepEffect.REVERT))
            else -> ignored(state)
        }

        // Stuck waits for the page's Retry, so showing the panel again neither retries nor toasts on its own.
        is CtKeepEvent.Resume ->
            if (state == CtKeepState.Idle && event.snapshotSaved) CtKeepStep(CtKeepState.Reverting(), listOf(CtKeepEffect.REVERT))
            else ignored(state)

        CtKeepEvent.Superseded -> when (state) {
            is CtKeepState.Counting -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.CLEAR_SNAPSHOT))
            CtKeepState.Idle, CtKeepState.Stuck -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CLEAR_SNAPSHOT))
            is CtKeepState.RetryWait -> CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CANCEL_RETRY, CtKeepEffect.CLEAR_SNAPSHOT))
            else -> ignored(state)
        }

        CtKeepEvent.FeatureOff ->
            CtKeepStep(CtKeepState.Idle, listOf(CtKeepEffect.CANCEL_TIMER, CtKeepEffect.CANCEL_RETRY, CtKeepEffect.CLEAR_SNAPSHOT))
    }

    /**
     * How a revert went. [outcome] is the write's, or null when it never ran; then [status] (ClusterTune's after the
     * re-read) says why.
     */
    fun revertResult(status: ClusterTuneStatus, outcome: CtWriteOutcome?): CtRevertResult {
        val cause = when (outcome) {
            is CtWriteOutcome.Done -> return CtRevertResult.DONE
            CtWriteOutcome.Conflict -> return CtRevertResult.FAILED // unconditional writes don't conflict
            is CtWriteOutcome.Error -> outcome.status
            null -> status
        }
        return when {
            cause == ClusterTuneStatus.NotInstalled -> CtRevertResult.GONE
            cause is ClusterTuneStatus.Unavailable && cause.reason == ClusterTuneContract.REASON_HOST_UNAVAILABLE -> CtRevertResult.RETRY
            cause == ClusterTuneStatus.Failed(Reply.CODE_TRANSPORT_FAILED) -> CtRevertResult.RETRY
            else -> CtRevertResult.FAILED
        }
    }

    /** Whole seconds left on the banner, never below 0. */
    fun secondsLeft(deadlineMs: Long, nowMs: Long): Int =
        ceil((deadlineMs - nowMs).coerceAtLeast(0L) / 1000.0).toInt()

    /**
     * How to put [snapshot] back: its profile while ClusterTune still has it ([profileIds] null means unknown, so try
     * it, with the values as a fallback), else every saved value as custom tuning.
     */
    fun revertWrite(snapshot: CtSnapshot?, profileIds: Set<String>?): CtRevertWrite {
        if (snapshot == null) return CtRevertWrite.Nothing
        return when (val r = ClusterTuneSnapshot.toRestore(snapshot, profileIds)) {
            is ClusterTuneRestoreSnapshot.Profile -> CtRevertWrite.Profile(r.id, ClusterTuneSnapshot.valuesJson(snapshot))
            is ClusterTuneRestoreSnapshot.Custom ->
                r.tuningJson.takeIf { it.isNotBlank() }?.let { CtRevertWrite.Values(it) } ?: CtRevertWrite.Nothing
        }
    }

    /** At most one toast: an automatic revert that fails says so once; the page's line and Retry take it from there. */
    private fun stuck(manual: Boolean) =
        CtKeepStep(CtKeepState.Stuck, if (manual) emptyList() else listOf(CtKeepEffect.NOTICE_REVERT_FAILED))

    private fun ignored(state: CtKeepState) = CtKeepStep(state, accepted = false)
}
