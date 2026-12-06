package jr.brian.commandpannel.system

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.SystemClock
import jr.brian.commandpannel.privileged.PrivilegedAccess
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Which app has focus, for the per-app features (#157, #159). One per service, shared by its [Subscriber]s, so the
 * root helper is polled once however many features use it.
 *
 * The focused app comes from the root helper ([PrivilegedAccess.focusedTask], the focused root task on either
 * screen), polled every [POLL_MS] while the screen is on and some subscriber is active. Without the helper it falls
 * back to the last app resumed in the usage stats (PACKAGE_USAGE_STATS is self-granted), which can't see focus moving
 * between two apps already open on the two screens. Apps that don't count ([FocusedApps.counts]) are skipped, nothing
 * is reported while the keyguard is up, and an app is reported only once it has kept focus for [DEBOUNCE_MS]
 * ([FocusDebounce]), once per subscriber.
 *
 * Everything runs on [serial], one thread: polls, and the subscribers' own work (they launch on it too), so a
 * subscriber's callbacks, setting observers and pref changes never interleave.
 */
class FocusedAppWatcher(
    private val context: Context,
    private val privileged: PrivilegedAccess,
    private val scope: CoroutineScope,
) {
    /** A per-app feature. Both calls run on [serial]. */
    interface Subscriber {
        /** Whether it needs the focused app now (its feature on, with at least one rule). Checked every poll. */
        fun isActive(): Boolean

        /** [pkg] settled as the focused app (and wasn't reported to this subscriber yet). */
        fun onFocusedApp(pkg: String)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val serial: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val debounce = FocusDebounce<Subscriber>(DEBOUNCE_MS)
    private val subscribers = mutableListOf<Subscriber>()

    private var pollJob: Job? = null
    @Volatile private var screenOn = true
    private var started = false

    /** The usage-stats fallback's cursor and the last app it saw resumed. */
    private var usageSince = 0L
    private var usageLast: String? = null

    fun start() {
        scope.launch(serial) {
            started = true
            syncNow()
        }
    }

    fun stop() {
        scope.launch(serial) {
            started = false
            syncNow()
        }
    }

    fun subscribe(subscriber: Subscriber) {
        scope.launch(serial) {
            if (subscriber !in subscribers) subscribers.add(subscriber)
            syncNow()
        }
    }

    fun unsubscribe(subscriber: Subscriber) {
        scope.launch(serial) {
            subscribers.remove(subscriber)
            syncNow()
        }
    }

    /** Screen on and off (#91, #92): nothing polls while it's off. */
    fun setScreenOn(on: Boolean) {
        screenOn = on
        scope.launch(serial) { syncNow() }
    }

    /** A subscriber's [Subscriber.isActive] may have changed: start or stop polling to match. Call on [serial]. */
    fun sync() = syncNow()

    /** [subscriber]'s rules changed: the app focused now is reported to it again once settled. Call on [serial]. */
    fun rereport(subscriber: Subscriber) = debounce.reset(subscriber)

    /** Whether the poll is running, for debug dumps. */
    val polling: Boolean get() = pollJob?.isActive == true

    /** Whether the root helper answers (else the usage-stats fallback is in use), for debug dumps. Blocking. */
    fun helperAvailable(): Boolean = privileged.focusedTask() != null

    private fun syncNow() {
        val want = FocusedApps.shouldPoll(started, screenOn, subscribers.any { it.isActive() })
        if (want && pollJob?.isActive != true) {
            debounce.clear()
            usageSince = System.currentTimeMillis() - USAGE_LOOKBACK_MS
            pollJob = scope.launch(serial) {
                while (isActive) {
                    tick()
                    delay(POLL_MS)
                }
            }
        } else if (!want) {
            pollJob?.cancel(); pollJob = null
        }
    }

    private fun tick() {
        val active = subscribers.filter { it.isActive() }
        if (active.isEmpty()) {
            syncNow()
            return
        }
        if (keyguard?.isKeyguardLocked == true) return
        val pkg = focusedPackage() ?: return
        for (s in debounce.offer(pkg, SystemClock.elapsedRealtime(), active)) s.onFocusedApp(pkg)
    }

    /** The focused app if it counts ([FocusedApps.counts]), else null (no change). */
    private fun focusedPackage(): String? {
        val task = privileged.focusedTask()
        if (task != null) {
            return task.packageName.takeIf { FocusedApps.counts(it, task.activityType, task.windowingMode) }
        }
        return usageForeground()?.takeIf { FocusedApps.counts(it, -1, -1) }
    }

    /** The last app resumed per the usage stats since the previous call (sticky between events). */
    private fun usageForeground(): String? {
        val usm = context.getSystemService(UsageStatsManager::class.java) ?: return usageLast
        val now = System.currentTimeMillis()
        val events = runCatching { usm.queryEvents(usageSince, now) }.getOrNull() ?: return usageLast
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) usageLast = event.packageName
        }
        usageSince = now
        return usageLast
    }

    companion object {
        const val POLL_MS = 250L
        const val DEBOUNCE_MS = 300L
        /** The usage-stats fallback starts this far back, so the app already open is found. */
        private const val USAGE_LOOKBACK_MS = 60 * 60 * 1000L
    }
}
