package jr.brian.commandpannel.system

import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.util.Log
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import jr.brian.commandpannel.ui.settings.ClusterTunePrefs
import jr.brian.commandpannel.ui.settings.ClusterTuneRestore
import jr.brian.commandpannel.ui.settings.ClusterTuneRestoreAction
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The real transport: `ContentResolver.call` on ClusterTune's provider. Blocking; never call it on the main thread.
 * [presence] tells a missing ClusterTune from one too old to have the API (#140) when the provider isn't found.
 */
class ContentResolverTransport(
    private val resolver: ContentResolver,
    private val presence: () -> CtPresence = { CtPresence.MISSING },
) : ClusterTuneTransport {
    private val uri = Uri.parse(Ct.URI)

    override fun call(method: String, arg: String?, ifRevision: String?): Reply {
        val extras = Bundle().apply {
            putInt(Ct.EXTRA_API_VERSION, Ct.API_VERSION)
            if (ifRevision != null) putString(Ct.EXTRA_IF_REVISION, ifRevision)
        }
        val bundle = try {
            resolver.call(uri, method, arg, extras)
        } catch (_: IllegalArgumentException) {
            null // no provider: ClusterTune isn't installed (or <queries> lacks the authority)
        } catch (e: SecurityException) {
            return Reply(false, Ct.CODE_ACCESS_DENIED, e.message, "{}")
        } catch (e: RuntimeException) {
            Log.w(TAG, "$method failed", e)
            return Reply(false, Reply.CODE_TRANSPORT_FAILED, e.message, "{}")
        } ?: return Reply.noProvider(runCatching(presence).getOrDefault(CtPresence.MISSING))
        val ok = bundle.getBoolean(Ct.KEY_OK)
        return Reply(
            ok = ok,
            code = bundle.getString(Ct.KEY_CODE) ?: if (ok) Ct.CODE_OK else Ct.CODE_OPERATION_FAILED,
            message = bundle.getString(Ct.KEY_MESSAGE),
            dataJson = bundle.getString(Ct.KEY_DATA) ?: "{}",
        )
    }

    private companion object {
        const val TAG = "ClusterTune"
    }
}

/**
 * ClusterTune (#94): live state, tuning, profiles, device steps and per-app assignments as one [ui] flow, plus the
 * writes. One per process ([get]), so the service's panel and the companion share it.
 *
 * - Every call runs on [calls], its own single IO thread, never [SettingsRepository]'s root-write queue: the first
 *   call can block for up to 60 s on ClusterTune's access question, and brightness or fan writes must not wait on it.
 * - No polling. One `ContentObserver` on the authority (descendants included) re-reads what changed, after a
 *   [DEBOUNCE_MS] quiet spell. While the screen is off, changes are only noted and read on screen-on.
 * - Active only while the feature is in use ([isFeatureInUse]) and someone needs it: the service ([start] / [stop])
 *   or an open companion screen ([acquire] / [release]). Otherwise there is no observer and no call, so a user who
 *   never turns it on is never asked for access.
 * - Restore: before Command Panel's first tuning write, the tuning is saved to [PREF_SNAPSHOT]. When the feature goes
 *   out of use, it is put back and the snapshot cleared; if ClusterTune can't be reached, the snapshot stays and the
 *   restore is tried again on the next [start] or [acquire].
 */
class ClusterTuneRepository private constructor(
    private val context: Context,
    private val prefs: SharedPreferences,
    private val client: ClusterTuneClient =
        ClusterTuneClient(ContentResolverTransport(context.contentResolver) { ClusterTuneInstall.presence(context) }),
) {
    val ui: StateFlow<ClusterTuneUi> = client.ui

    private val _notices = MutableSharedFlow<Int>(extraBufferCapacity = 4)

    /** String ids to show the user: why a restore didn't happen. The service shows them as toasts. */
    val notices: SharedFlow<Int> = _notices.asSharedFlow()

    /**
     * The one-call-at-a-time thread and its scope. Replaced by [reconnect] (#106): a binder call that never returns
     * can't be cancelled, so the next calls go to a fresh thread instead of queuing behind it forever.
     */
    @Volatile
    private var calls = newCallDispatcher()
    @Volatile
    private var scope = CoroutineScope(SupervisorJob() + calls)

    // Main-thread state (start/stop, acquire/release, screen and pref callbacks all arrive there).
    private var serviceStarted = false
    private var holders = 0
    private var screenInteractive = true
    private var active = false
    /** The roster's answer the last time [syncActive] looked: only to spot the in-use to out-of-use edge (restore). */
    private var inUse = isFeatureInUse()
    private var debounceJob: Job? = null
    private var backoffJob: Job? = null
    private var recheckJob: Job? = null
    private var watchdogJob: Job? = null

    /** When the current wait for a first answer began ([CtWatchdog]), or null while not waiting. */
    private var watchSince: Long? = null

    private val _stalled = MutableStateFlow(false)

    /** ClusterTune hasn't answered for [CtWatchdog.STALL_MS] (#106): the companion offers [reconnect]. */
    val stalled: StateFlow<Boolean> = _stalled.asStateFlow()

    /** When the status turned `access_pending` ([CtAccessRecheck]'s window), or null while it isn't. */
    private var accessPendingSince: Long? = null

    // Written from the observer's binder thread, drained on [calls].
    private val pending = mutableSetOf<CtRead>()

    @Volatile
    private var appsWatched = false

    /** A tile or panel-page tap's write is under way; further taps are ignored until it's done. */
    private val tapInFlight = MutableStateFlow(false)

    /** True while a tap's profile change is in flight (the panel page dims its chips). */
    val busy: StateFlow<Boolean> = tapInFlight.asStateFlow()

    /** The panel page's keep-or-revert guard (#98, [ClusterTuneKeep]). Main thread only. */
    private val _keep = MutableStateFlow<CtKeepState>(CtKeepState.Idle)
    val keep: StateFlow<CtKeepState> = _keep.asStateFlow()
    private var keepTimer: Job? = null
    private var keepRetry: Job? = null

    /** A new observer per registration, so [reconnect] can drop the old one cleanly. */
    private var registeredObserver: ContentObserver? = null

    /**
     * The observer's registration (#140). While [active] but not [CtObserverLink.linked] (ClusterTune missing or too
     * old for the API), nothing is read and the status says why; [relink] tries again.
     */
    private val link = CtObserverLink(object : CtObserverRegistrar {
        override fun presence() = ClusterTuneInstall.presence(context)

        override fun register() {
            val o = newObserver()
            context.contentResolver.registerContentObserver(Uri.parse(Ct.URI), true, o)
            registeredObserver = o
        }

        override fun unregister() {
            val o = registeredObserver ?: return
            registeredObserver = null
            context.contentResolver.unregisterContentObserver(o)
        }
    })

    /** The last missing-provider status logged (#140), so a retry that fails the same way doesn't log again. */
    private var loggedMissing: ClusterTuneStatus? = null

    private fun newObserver() = object : ContentObserver(null) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            val reads = CtRead.forPath(uri?.path, appsWatched)
            if (reads.isEmpty()) return
            synchronized(pending) { pending += reads }
            scope.launch(Dispatchers.Main.immediate) { scheduleFlush() }
        }
    }

    // Held in a field: SharedPreferences only keeps a weak reference to its listeners.
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in ACTIVATION_KEYS) onUseChanged()
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
    }

    /** The service started (its panel needs the tile's state). */
    fun start() {
        serviceStarted = true
        syncScreen()
        syncActive()
        relink()
        retryRestore()
        resumeKeep()
    }

    fun stop() {
        serviceStarted = false
        syncActive()
    }

    /** A companion screen that shows ClusterTune opened; pair with [release]. */
    fun acquire() {
        holders++
        syncScreen()
        syncActive()
        relink()
        retryRestore()
        resumeKeep()
    }

    fun release() {
        if (holders > 0) holders--
        cancelRecheck()
        syncActive()
        if (active) checkWatchdog()
    }

    /** From [SettingsRepository.setScreenInteractive] (#91/#92): read what changed on screen-on, stop retrying on off. */
    fun setScreenInteractive(on: Boolean) {
        if (screenInteractive == on) return
        screenInteractive = on
        // Nobody can press Keep with the screen off, and the countdown's timer stops in deep sleep (#98).
        if (!on) dispatchKeep(CtKeepEvent.ScreenOff)
        if (!active) return
        if (on) {
            // ClusterTune may have been installed or updated while the screen was off (#140).
            if (!link.linked) {
                relink()
                return
            }
            synchronized(pending) { pending += setOf(CtRead.STATE, CtRead.TUNING) }
            scheduleFlush()
            if (CtWatchdog.waiting(client.ui.value.status)) armWatchdog()
        } else {
            debounceJob?.cancel(); debounceJob = null
            backoffJob?.cancel(); backoffJob = null
            cancelRecheck()
            cancelWatchdog()
        }
    }

    /**
     * Main thread. Takes the screen state from PowerManager (#106). The cached flag is otherwise only pushed by the
     * service's screen broadcasts, and a new service instance with the screen on never pushes it (its own flag starts
     * on, so it skips the call): a singleton that saw the screen go off would wait for a screen-on that never comes.
     */
    private fun syncScreen() {
        val on = runCatching { context.getSystemService(PowerManager::class.java)?.isInteractive }.getOrNull() ?: return
        setScreenInteractive(on)
    }

    /** Main thread. The tile roster changed. */
    private fun onUseChanged() = syncActive()

    /**
     * Main thread. Reads the roster live (#106) and makes [active] match, so a missed pref notice can't leave a stale
     * in-use value behind. When the feature just went out of use, its restore runs first.
     */
    private fun syncActive() {
        val now = isFeatureInUse()
        val wasInUse = inUse
        inUse = now
        // Queued on [calls] before the reset below, so the restore still sees what was read.
        if (wasInUse && !now) scope.launch { restoreSnapshot(notify = true) }
        // The restore above goes back further than an unconfirmed Apply (#98), so the countdown just ends.
        if (wasInUse && !now) dispatchKeep(CtKeepEvent.FeatureOff)

        val want = CtActivation.wanted(now, serviceStarted, holders)
        if (want == active) return
        active = want
        if (want) {
            if (linkObserver()) startReading()
        } else {
            link.unlink()
            loggedMissing = null
            debounceJob?.cancel(); debounceJob = null
            backoffJob?.cancel(); backoffJob = null
            cancelRecheck()
            cancelWatchdog()
            accessPendingSince = null
            synchronized(pending) { pending.clear() }
            scope.launch { client.reset() }
        }
    }

    /**
     * Main thread. Registers the observer (#140). Without ClusterTune's provider it stays unregistered, the status
     * turns NotInstalled or NeedsUpdate, and false comes back: no reads, no watchdog, so nothing spins meanwhile.
     */
    private fun linkObserver(): Boolean = when (val r = link.link()) {
        CtLinkResult.Linked -> {
            loggedMissing = null
            true
        }
        is CtLinkResult.Missing -> {
            if (loggedMissing != r.status) {
                Log.w(TAG, "no API provider (${r.status}), not reading", r.error)
                loggedMissing = r.status
            }
            val status = r.status
            scope.launch { client.markMissing(status) }
            false
        }
    }

    /** Main thread. Just registered: read everything and start the [CtWatchdog] wait. */
    private fun startReading() {
        synchronized(pending) { pending += setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES, CtRead.DEVICE) }
        if (appsWatched) synchronized(pending) { pending += CtRead.APPS }
        Log.d(TAG, "active")
        scheduleFlush(immediate = true)
        armWatchdog()
    }

    /**
     * Main thread. Active but unregistered because ClusterTune's provider was missing (#140): tries again, so
     * installing or updating ClusterTune works without a restart. Only a package manager lookup until it's there.
     */
    private fun relink() {
        if (!active || link.linked) return
        if (linkObserver()) startReading()
    }

    /**
     * Main thread. Reconnect (#106), for when ClusterTune isn't answering: drops every pending job, moves calls to a
     * fresh thread and scope (a stuck call stays stuck on the old thread, and a late reply from it is harmless),
     * registers a new observer, forgets what was read, and reads everything again.
     */
    fun reconnect() {
        Log.i(TAG, "reconnect")
        debounceJob?.cancel(); debounceJob = null
        backoffJob?.cancel(); backoffJob = null
        cancelRecheck()
        cancelWatchdog()
        accessPendingSince = null
        synchronized(pending) { pending.clear() }
        val keepTimerOn = keepTimer?.isActive == true
        val keepRetryOn = keepRetry?.isActive == true
        val oldScope = scope
        calls = newCallDispatcher()
        scope = CoroutineScope(SupervisorJob() + calls)
        oldScope.coroutineContext[Job]?.cancel()
        // The keep-or-revert guard's timers ran on the old scope: start them again on the new one.
        runKeepEffects(
            buildList {
                if (keepTimerOn) add(CtKeepEffect.START_TIMER)
                if (keepRetryOn) add(CtKeepEffect.SCHEDULE_RETRY)
            },
        )
        // A tap whose call was stuck on the old thread would otherwise block every later tap.
        tapInFlight.value = false
        if (active) {
            active = false
            link.unlink()
        }
        scope.launch { client.reset() }
        syncScreen()
        syncActive()
    }

    /** Main thread. Starts the [CtWatchdog] wait from now. */
    private fun armWatchdog() {
        cancelWatchdog()
        if (!active || !screenInteractive || !link.linked) return
        val since = android.os.SystemClock.elapsedRealtime()
        watchSince = since
        watchdogJob = scope.launch(Dispatchers.Main.immediate) {
            delay(CtWatchdog.delayUntilCheck(since, android.os.SystemClock.elapsedRealtime()))
            checkWatchdog()
        }
    }

    private fun cancelWatchdog() {
        watchdogJob?.cancel(); watchdogJob = null
        watchSince = null
        _stalled.value = false
    }

    /** Main thread. Sets [stalled] from the status now. */
    private fun checkWatchdog() {
        _stalled.value = active && CtWatchdog.stalled(
            client.ui.value.status, watchSince, android.os.SystemClock.elapsedRealtime(),
            screenOn = screenInteractive, held = serviceStarted || holders > 0,
        )
    }

    /** Whether `app.list` is kept fresh; on only while the companion's per-app list is open. */
    fun setAppsWatched(watched: Boolean) {
        if (appsWatched == watched) return
        appsWatched = watched
        if (watched && active) {
            synchronized(pending) { pending += CtRead.APPS }
            scheduleFlush(immediate = true)
        }
    }

    /** Main thread. Reads `app.list` again right away while it's watched, for example after `app.set` (#99). */
    fun refreshApps() {
        if (!active || !appsWatched) return
        synchronized(pending) { pending += CtRead.APPS }
        scheduleFlush(immediate = true)
    }

    /**
     * Main thread. Reads `state.get` again. The ClusterTune page polls this while Auto Tune runs, since ClusterTune
     * signals Auto Tune starting and stopping but not its steps (measured FPS, status).
     */
    fun refreshState() {
        if (!active) return
        synchronized(pending) { pending += CtRead.STATE }
        scheduleFlush(immediate = true)
    }

    /**
     * Main thread. Reads everything again, for example after the user answered the access question. When not active
     * though the tile is on and someone holds the repository (#106), activates instead, which reads everything.
     */
    fun refresh() {
        syncScreen()
        when (CtActivation.onRefresh(active, isFeatureInUse(), serviceStarted, holders)) {
            // Unregistered (#140): look for the provider again instead of reading.
            CtActivation.RefreshAction.READ -> if (!link.linked) relink() else {
                synchronized(pending) { pending += setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES, CtRead.DEVICE) }
                scheduleFlush(immediate = true)
            }
            // NONE goes through syncActive too, in case the feature just went out of use.
            CtActivation.RefreshAction.ACTIVATE, CtActivation.RefreshAction.NONE -> syncActive()
        }
    }

    suspend fun applyProfile(id: String): CtWriteOutcome = withContext(calls) {
        saveSnapshotIfMissing()
        client.applyProfile(id)
    }

    suspend fun setTuning(json: String): CtWriteOutcome = withContext(calls) {
        saveSnapshotIfMissing()
        client.setTuning(json)
    }

    suspend fun setApp(pkg: String, assignment: CtAppAssignment): CtWriteOutcome =
        withContext(calls) { client.setApp(pkg, assignment) }
    suspend fun clearApp(pkg: String): CtWriteOutcome = withContext(calls) { client.clearApp(pkg) }

    /**
     * The tile's tap: applies the profile after the live one in the cycle ([ClusterTuneTile.cycle]). [onResult] gets
     * the outcome on a background thread, or null when there is nothing to cycle. Returns false, doing nothing, while
     * the previous tap's call is still in flight.
     */
    fun cycleNext(onResult: (CtWriteOutcome?) -> Unit): Boolean {
        if (!tapInFlight.compareAndSet(false, true)) return false
        scope.launch {
            try {
                val ui = client.ui.value
                val cycle = ClusterTuneTile.cycle(prefs.getString(ClusterTunePrefs.CYCLE, null), ui.profiles?.profiles)
                val target = ClusterTuneTile.next(cycle, ui.state?.profile?.id)
                val outcome = target?.let {
                    saveSnapshotIfMissing()
                    client.applyProfile(it)
                }
                if (outcome is CtWriteOutcome.Done) postKeep(CtKeepEvent.Superseded)
                onResult(outcome)
            } catch (e: Exception) {
                Log.w(TAG, "cycle failed", e)
            } finally {
                tapInFlight.value = false
            }
        }
        return true
    }

    /**
     * The panel page's tap (#97): applies profile [id] on [calls]. [onResult] gets the outcome on a background thread.
     * Returns false, doing nothing, while another tap's call (page or tile) is still in flight.
     */
    fun applyFromPanel(id: String, onResult: (CtWriteOutcome) -> Unit): Boolean {
        if (!tapInFlight.compareAndSet(false, true)) return false
        scope.launch {
            try {
                saveSnapshotIfMissing()
                val outcome = client.applyProfile(id)
                if (outcome is CtWriteOutcome.Done) postKeep(CtKeepEvent.Superseded)
                onResult(outcome)
            } catch (e: Exception) {
                Log.w(TAG, "apply failed", e)
            } finally {
                tapInFlight.value = false
            }
        }
        return true
    }

    // ---- the panel page's own limits (#98): Apply, then keep or revert ----

    /**
     * Main thread. The panel page's Apply: sends [json] (`tuning.set`, with `if_revision`) on [calls], after saving
     * the tuning as it is now for the keep-or-revert guard. [onResult] gets the outcome on a background thread.
     * Returns false, doing nothing, while another write (a tap, an Apply, a revert) is under way.
     */
    fun applyTuningFromPanel(json: String, onResult: (CtWriteOutcome) -> Unit): Boolean {
        if (!inUse || tapInFlight.value) return false
        val step = ClusterTuneKeep.reduce(_keep.value, CtKeepEvent.Apply(prefs.contains(PREF_KEEP_SNAPSHOT)))
        if (!step.accepted || !tapInFlight.compareAndSet(false, true)) return false
        _keep.value = step.state
        runKeepEffects(step.effects - CtKeepEffect.SAVE_SNAPSHOT - CtKeepEffect.WRITE)
        val save = CtKeepEffect.SAVE_SNAPSHOT in step.effects
        scope.launch {
            var outcome: CtWriteOutcome = CtWriteOutcome.Error(ClusterTuneStatus.Failed(Ct.CODE_OPERATION_FAILED), null)
            try {
                // No snapshot, no write: without it a crash mid-countdown couldn't put the old limits back.
                if (save && !saveKeepSnapshot()) return@launch
                saveSnapshotIfMissing()
                outcome = client.setTuning(json)
            } catch (e: Exception) {
                Log.w(TAG, "apply failed", e)
            } finally {
                tapInFlight.value = false
                val wrote = outcome is CtWriteOutcome.Done
                scope.launch(Dispatchers.Main.immediate) {
                    dispatchKeep(CtKeepEvent.Applied(wrote, android.os.SystemClock.elapsedRealtime(), screenOn = screenInteractive))
                }
                onResult(outcome)
            }
        }
        return true
    }

    /** Main thread. "Keep" on the panel's banner. */
    fun keepTuning() = dispatchKeep(CtKeepEvent.Keep)

    /** Main thread. "Revert now" on the panel's banner. */
    fun revertTuningNow() = dispatchKeep(CtKeepEvent.RevertNow)

    /** Main thread. Retry on the page's "Limits weren't restored" line. */
    fun retryRevert() = dispatchKeep(CtKeepEvent.Retry)

    /** Main thread. The panel was shown: an unconfirmed Apply left over from a process that died is reverted now. */
    fun onPanelShown() = resumeKeep()

    /** Main thread. */
    private fun resumeKeep() {
        if (inUse) dispatchKeep(CtKeepEvent.Resume(prefs.contains(PREF_KEEP_SNAPSHOT)))
    }

    /** From any thread: [dispatchKeep] on the main thread. */
    private fun postKeep(event: CtKeepEvent) {
        scope.launch(Dispatchers.Main.immediate) { dispatchKeep(event) }
    }

    /** Main thread. Moves the guard and carries out what it says. */
    private fun dispatchKeep(event: CtKeepEvent) {
        val step = ClusterTuneKeep.reduce(_keep.value, event)
        if (!step.accepted) return
        _keep.value = step.state
        runKeepEffects(step.effects)
    }

    /** Main thread. [CtKeepEffect.SAVE_SNAPSHOT] and [CtKeepEffect.WRITE] belong to [applyTuningFromPanel]. */
    private fun runKeepEffects(effects: List<CtKeepEffect>) {
        effects.forEach { effect ->
            when (effect) {
                CtKeepEffect.SAVE_SNAPSHOT, CtKeepEffect.WRITE -> Unit
                CtKeepEffect.START_TIMER -> {
                    keepTimer?.cancel()
                    val deadline = (_keep.value as? CtKeepState.Counting)?.deadlineMs ?: return@forEach
                    keepTimer = scope.launch(Dispatchers.Main.immediate) {
                        delay((deadline - android.os.SystemClock.elapsedRealtime()).coerceAtLeast(0L))
                        dispatchKeep(CtKeepEvent.Timeout(android.os.SystemClock.elapsedRealtime()))
                    }
                }
                CtKeepEffect.CANCEL_TIMER -> { keepTimer?.cancel(); keepTimer = null }
                // Right here, with apply(): the in-memory prefs change at once, so a Resume straight after a Keep can't
                // still see the snapshot and revert it. [saveKeepSnapshot] checks the guard after its own write.
                CtKeepEffect.CLEAR_SNAPSHOT -> prefs.edit().remove(PREF_KEEP_SNAPSHOT).apply()
                CtKeepEffect.REVERT -> scope.launch {
                    val result = runCatching { revertKeepSnapshot() }
                        .onFailure { Log.w(TAG, "revert failed", it) }
                        .getOrDefault(CtRevertResult.FAILED)
                    postKeep(CtKeepEvent.Reverted(result))
                }
                CtKeepEffect.SCHEDULE_RETRY -> {
                    keepRetry?.cancel()
                    val wait = (_keep.value as? CtKeepState.RetryWait)?.delayMs ?: return@forEach
                    keepRetry = scope.launch(Dispatchers.Main.immediate) {
                        delay(wait)
                        dispatchKeep(CtKeepEvent.RetryDue)
                    }
                }
                CtKeepEffect.CANCEL_RETRY -> { keepRetry?.cancel(); keepRetry = null }
                CtKeepEffect.NOTICE_REVERTED -> _notices.tryEmit(jr.brian.commandpannel.R.string.msg_clustertune_reverted)
                CtKeepEffect.NOTICE_REVERT_FAILED -> _notices.tryEmit(jr.brian.commandpannel.R.string.msg_clustertune_revert_failed)
            }
        }
    }

    /** On [calls]. Saves the tuning as it is now for the keep-or-revert guard; false if it can't be read. */
    private fun saveKeepSnapshot(): Boolean {
        val tuning = client.ui.value.tuning ?: run {
            client.refresh(setOf(CtRead.TUNING))
            client.ui.value.tuning
        } ?: return false
        if (!prefs.edit().putString(PREF_KEEP_SNAPSHOT, ClusterTuneSnapshot.encode(ClusterTuneSnapshot.of(tuning))).commit()) return false
        // The feature went off while this waited its turn: its clear already ran, so don't leave a snapshot behind.
        if (_keep.value !is CtKeepState.Applying) {
            prefs.edit().remove(PREF_KEEP_SNAPSHOT).apply()
            return false
        }
        return true
    }

    /** On [calls]. Writes the keep snapshot back, without `if_revision` ([ClusterTuneKeep.revertResult] says how it went). */
    private fun revertKeepSnapshot(): CtRevertResult {
        val snapshot = ClusterTuneSnapshot.decode(prefs.getString(PREF_KEEP_SNAPSHOT, null)) ?: return CtRevertResult.DONE
        client.refresh(setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES))
        val ui = client.ui.value
        if (ui.status != ClusterTuneStatus.Ready) return ClusterTuneKeep.revertResult(ui.status, null)
        val ids = ui.profiles?.profiles?.map { it.id }?.toSet()
        val outcome = when (val w = ClusterTuneKeep.revertWrite(snapshot, ids)) {
            is CtRevertWrite.Profile -> client.applyProfile(w.id, conditional = false).let { out ->
                // Deleted since we last read the list: put the saved values back instead.
                val gone = out is CtWriteOutcome.Error && out.status == ClusterTuneStatus.Failed(Ct.CODE_PROFILE_NOT_FOUND)
                if (gone && w.fallbackJson != null) client.setTuning(w.fallbackJson, conditional = false) else out
            }
            is CtRevertWrite.Values -> client.setTuning(w.json, conditional = false)
            CtRevertWrite.Nothing -> return CtRevertResult.DONE
        }
        return ClusterTuneKeep.revertResult(ui.status, outcome)
    }

    /** In use while the tile is in the roster; the companion's switch adds and removes it. */
    private fun isFeatureInUse(): Boolean = CtActivation.inUse(prefs.getString(PREF_ENABLED_TILES, null), TILE_KEY)

    /** On [calls]. Saves the tuning as it is now, unless a snapshot from an earlier first write is still there. */
    private fun saveSnapshotIfMissing() {
        if (prefs.contains(PREF_SNAPSHOT)) return
        val tuning = client.ui.value.tuning ?: run {
            client.refresh(setOf(CtRead.TUNING))
            client.ui.value.tuning
        } ?: return
        prefs.edit().putString(PREF_SNAPSHOT, ClusterTuneSnapshot.encode(ClusterTuneSnapshot.of(tuning))).apply()
    }

    /** Main thread. A restore that couldn't reach ClusterTune earlier, tried again while the feature is off. */
    private fun retryRestore() {
        if (!inUse && prefs.contains(PREF_SNAPSHOT)) scope.launch { restoreSnapshot(notify = false) }
    }

    /**
     * On [calls]. Puts the snapshot back without `if_revision` (the revision has moved on by design) and clears it,
     * as [ClusterTuneRestore.decide] says. Keeps it when ClusterTune can't be reached or the write fails. Only the
     * restore the user just asked for ([notify]) says why it didn't happen; quiet retries don't toast every start.
     */
    private fun restoreSnapshot(notify: Boolean) {
        if (isFeatureInUse()) return
        val raw = prefs.getString(PREF_SNAPSHOT, null) ?: return
        val snapshot = ClusterTuneSnapshot.decode(raw)
        if (snapshot == null) {
            clearSnapshot(raw)
            return
        }
        client.refresh(setOf(CtRead.STATE, CtRead.PROFILES))
        val ui = client.ui.value
        if (ui.status.noProvider) {
            clearSnapshot(raw) // uninstalled, or too old for the API (#140): nothing left to restore
            return
        }
        val ids = ui.profiles?.profiles?.map { it.id }?.toSet()
        val action = ClusterTuneRestore.decide(
            ClusterTuneSnapshot.toRestore(snapshot, ids),
            ready = ui.status == ClusterTuneStatus.Ready,
            profileIds = ids,
            liveProfileId = ui.state?.profile?.id,
        )
        val outcome = when (action) {
            is ClusterTuneRestoreAction.ApplyProfile -> client.applyProfile(action.id, conditional = false).let { out ->
                // Deleted since we last read the list: put the saved values back instead.
                val gone = out is CtWriteOutcome.Error && out.status == ClusterTuneStatus.Failed(Ct.CODE_PROFILE_NOT_FOUND)
                val values = if (gone) ClusterTuneSnapshot.valuesJson(snapshot) else null
                if (values != null) client.setTuning(values, conditional = false) else out
            }
            is ClusterTuneRestoreAction.SetTuning -> client.setTuning(action.json, conditional = false)
            ClusterTuneRestoreAction.ClearOnly -> null
            is ClusterTuneRestoreAction.Report -> {
                if (notify) _notices.tryEmit(action.messageRes)
                if (action.clearSnapshot) clearSnapshot(raw)
                return
            }
        }
        if (outcome == null || outcome is CtWriteOutcome.Done) {
            clearSnapshot(raw)
        } else {
            Log.w(TAG, "restore failed, kept for later: $outcome")
            if (notify) _notices.tryEmit(jr.brian.commandpannel.R.string.msg_clustertune_restore_unavailable)
        }
    }

    /** Clears the snapshot only if it is still [raw], so a newer one saved meanwhile survives. */
    private fun clearSnapshot(raw: String) {
        if (prefs.getString(PREF_SNAPSHOT, null) == raw) prefs.edit().remove(PREF_SNAPSHOT).apply()
    }

    /** Main thread. Reads [pending] once changes have been quiet for [DEBOUNCE_MS] and the screen is on. */
    private fun scheduleFlush(immediate: Boolean = false) {
        // Unregistered (#140): every read would only say the provider is missing.
        if (!active || !screenInteractive || !link.linked) return
        backoffJob?.cancel(); backoffJob = null
        debounceJob?.cancel()
        debounceJob = scope.launch(Dispatchers.Main.immediate) {
            if (!immediate) delay(DEBOUNCE_MS)
            // Not a child of debounceJob, so a newer change can't cancel a read that's already under way.
            scope.launch { flush(attempt = 0) }
        }
    }

    /** On [calls]. */
    private suspend fun flush(attempt: Int) {
        val reads = synchronized(pending) { pending.toSet().also { pending.clear() } }
        if (reads.isEmpty()) return
        // Scripts count these to check nothing polls ClusterTune while the screen is off (#100).
        Log.d(TAG, "read ${reads.joinToString(",")}")
        runCatching { client.refresh(reads) }.onFailure { Log.w(TAG, "refresh failed", it) }
        val status = client.ui.value.status
        withContext(Dispatchers.Main.immediate) {
            if (status is ClusterTuneStatus.Unavailable && status.reason == Ct.REASON_HOST_UNAVAILABLE &&
                attempt < HOST_RETRIES
            ) {
                scheduleRetry(reads, attempt + 1)
            }
            syncAccessRecheck(status)
            // An answer clears the stall at once; a stall itself is only declared by the watchdog's timer.
            if (_stalled.value || (watchSince != null && !CtWatchdog.waiting(status))) checkWatchdog()
        }
    }

    /**
     * Main thread. While access is pending and the repository is active with the screen on, reads again every few
     * seconds within [CtAccessRecheck]'s window, since granting access sends no notification. Stops once the status
     * changes, on screen-off, on [release], or when the window ends.
     */
    private fun syncAccessRecheck(status: ClusterTuneStatus) {
        if (status != ClusterTuneStatus.AccessPending) {
            accessPendingSince = null
            cancelRecheck()
            return
        }
        if (!active || !screenInteractive || recheckJob?.isActive == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        val since = accessPendingSince ?: now.also { accessPendingSince = it }
        val wait = CtAccessRecheck.nextDelay(since, now) ?: return
        recheckJob = scope.launch(Dispatchers.Main.immediate) {
            delay(wait)
            synchronized(pending) { pending += setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES, CtRead.DEVICE) }
            scope.launch { flush(attempt = 0) }
        }
    }

    private fun cancelRecheck() {
        recheckJob?.cancel(); recheckJob = null
    }

    /** Main thread. A few spaced retries while the privileged host starts; screen-off or any new change cancels them. */
    private fun scheduleRetry(reads: Set<CtRead>, attempt: Int) {
        if (!active || !screenInteractive) return
        backoffJob?.cancel()
        backoffJob = scope.launch(Dispatchers.Main.immediate) {
            delay(HOST_RETRY_BASE_MS * attempt)
            synchronized(pending) { pending += reads }
            scope.launch { flush(attempt) }
        }
    }

    companion object {
        private const val TAG = "ClusterTune"

        /** The tile's key in the roster ([QuickSettingTileId.CLUSTER_TUNE]), checked in the raw csv. */
        const val TILE_KEY = "cluster_tune"
        const val PREF_ENABLED_TILES = "qs_enabled_tiles"

        /** Prefs whose change can switch the feature on or off. */
        val ACTIVATION_KEYS = setOf(PREF_ENABLED_TILES)

        /** The tuning before Command Panel's first write ([ClusterTuneSnapshot]), restored when the feature is off. */
        const val PREF_SNAPSHOT = "clustertune_restore_snapshot"

        /** The tuning before the panel page's unconfirmed Apply (#98), put back unless the user presses Keep. */
        const val PREF_KEEP_SNAPSHOT = "clustertune_keep_snapshot"

        /** "Allow lower limits" on the panel page (#98): lifts the max floor ([ClusterTuneFloor]). Off by default. */
        const val PREF_ALLOW_LOWER = "clustertune_allow_lower"

        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        private fun newCallDispatcher() = Dispatchers.IO.limitedParallelism(1)

        const val DEBOUNCE_MS = 150L
        const val HOST_RETRIES = 3
        const val HOST_RETRY_BASE_MS = 3_000L

        @Volatile
        private var instance: ClusterTuneRepository? = null

        /** The process's one instance, on the application context. */
        fun get(context: Context): ClusterTuneRepository = instance ?: synchronized(this) {
            instance ?: context.applicationContext.let { app -> ClusterTuneRepository(app, Prefs.of(app)) }
                .also { instance = it }
        }
    }
}

/** Whether ClusterTune and its API provider are on the device (#140). Package manager only, never a call to it. */
object ClusterTuneInstall {
    fun presence(context: Context): CtPresence {
        val pm = context.packageManager
        // A failing lookup counts as present, so the caller tries (and catches) rather than hiding ClusterTune.
        val provider = runCatching { pm.resolveContentProvider(Ct.AUTHORITY, 0) != null }.getOrDefault(true)
        val pkg = provider || runCatching { pm.getPackageInfo(Ct.PACKAGE, 0) }.isSuccess
        return CtPresence.of(packageInstalled = pkg, providerPresent = provider)
    }
}
