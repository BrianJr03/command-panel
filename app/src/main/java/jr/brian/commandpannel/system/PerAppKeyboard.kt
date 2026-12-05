package jr.brian.commandpannel.system

import android.app.KeyguardManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import jr.brian.commandpannel.privileged.PrivilegedAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Per-app keyboards (#157): watches which app has focus and switches the keyboard by the user's rules ([ImeRules]),
 * through [ImeSwitcher]. Runs in AssistantService's scope.
 *
 * The focused app comes from the root helper ([PrivilegedAccess.focusedTask], the focused root task on either
 * screen), polled every [POLL_MS] while the feature is on with at least one rule and the screen is on. Without the
 * helper it falls back to the last app resumed in the usage stats (PACKAGE_USAGE_STATS is self-granted), which can't
 * see focus moving between two apps already open on the two screens. Nothing switches while the keyguard is up, and
 * only when the focused app changes, never while the user types.
 *
 * Everything runs on one thread ([serial]) so a poll, a keyboard change and a pref change never interleave. Logs
 * (tag `ImeRules`) `fg: <pkg>`, `switch: <id>`, `restore: <id>`, `manual: <id>` and `skip: missing <id>` for scripts.
 */
class PerAppKeyboard(
    private val context: Context,
    private val privileged: PrivilegedAccess,
    private val scope: CoroutineScope,
) {
    private val prefs = Prefs.of(context)
    private val switcher = ImeSwitcher(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val debounce = FocusDebounce(DEBOUNCE_MS)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val serial = Dispatchers.IO.limitedParallelism(1)

    private var pollJob: Job? = null
    @Volatile private var screenOn = true
    private var started = false

    /** The usage-stats fallback's cursor and the last app it saw resumed. */
    private var usageSince = 0L
    private var usageLast: String? = null

    private val imeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scope.launch(serial) { onImeChanged() }
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ImeRulesPrefs.ENABLED || key == ImeRulesPrefs.RULES) scope.launch(serial) { onRulesChanged() }
    }

    /** Puts back anything a rule left (crash, kill, reboot), then starts watching if the feature is on. */
    fun start() {
        if (started) return
        started = true
        context.contentResolver.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD), false, imeObserver,
        )
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        scope.launch(serial) {
            val state = ImeRulesPrefs.state(prefs)
            if (state.inEffect) apply(ImeRules.onStartup(state, enabledIds(), switcher.current()), "startup")
            syncPolling()
        }
    }

    fun stop() {
        if (!started) return
        started = false
        context.contentResolver.unregisterContentObserver(imeObserver)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        pollJob?.cancel(); pollJob = null
    }

    /** Screen on and off (#91, #92): nothing polls while it's off. */
    fun setScreenOn(on: Boolean) {
        screenOn = on
        scope.launch(serial) { syncPolling() }
    }

    private fun active(): Boolean = ImeRulesPrefs.enabled(prefs) && ImeRulesPrefs.rules(prefs).isNotEmpty()

    private fun syncPolling() {
        val want = started && screenOn && active()
        if (want && pollJob?.isActive != true) {
            debounce.reset()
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
        if (keyguard?.isKeyguardLocked == true) return
        val pkg = focusedPackage() ?: return
        val settled = debounce.offer(pkg, SystemClock.elapsedRealtime()) ?: return
        Log.i(TAG, "fg: $settled")
        val enabled = enabledIds()
        apply(ImeRules.onForeground(settled, ImeRulesPrefs.rules(prefs), enabled, switcher.current(), ImeRulesPrefs.state(prefs)), "fg")
    }

    /** The focused app if it counts ([ImeRules.counts]), else null (no change). */
    private fun focusedPackage(): String? {
        val task = privileged.focusedTask()
        if (task != null) {
            return task.packageName.takeIf { ImeRules.counts(it, task.activityType, task.windowingMode) }
        }
        return usageForeground()?.takeIf { ImeRules.counts(it, -1, -1) }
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

    private fun onImeChanged() {
        val current = switcher.current()
        val cleared = ImeRules.onImeChanged(current, ImeRulesPrefs.state(prefs)) ?: return
        Log.i(TAG, "manual: $current")
        ImeRulesPrefs.saveState(prefs, cleared)
    }

    private fun onRulesChanged() {
        if (!active()) {
            val state = ImeRulesPrefs.state(prefs)
            if (state.inEffect) apply(ImeRules.leave(state, enabledIds(), switcher.current()), "off")
        } else {
            // A new or changed rule applies to the app focused now.
            debounce.reset()
        }
        syncPolling()
    }

    private fun enabledIds(): Set<String> = switcher.list().mapTo(HashSet()) { it.id }

    /** Saves the new state first (commit), then switches, so the observer sees the keyboard a rule set as ours. */
    private fun apply(d: ImeRules.Decision, why: String) {
        ImeRulesPrefs.saveState(prefs, d.state)
        d.missing?.let { Log.i(TAG, "skip: missing $it") }
        d.manual?.let { Log.i(TAG, "manual: $it") }
        when (val a = d.action) {
            is ImeRules.Action.Switch -> if (switcher.canWrite()) {
                Log.i(TAG, "switch: ${a.id} ($why)")
                switcher.set(a.id)
            } else Log.i(TAG, "skip: no permission")
            is ImeRules.Action.Restore -> if (switcher.canWrite()) {
                Log.i(TAG, "restore: ${a.id} ($why)")
                switcher.set(a.id)
            } else Log.i(TAG, "skip: no permission")
            ImeRules.Action.None -> Unit
        }
    }

    /** Debug builds only: the script's rule setup and state dump (#157). */
    fun debug(rulePackage: String?, ruleIme: String?, enabled: Boolean?, clear: Boolean) {
        scope.launch(serial) {
            if (clear) ImeRulesPrefs.saveRules(prefs, emptyMap())
            if (rulePackage != null) {
                val rules = ImeRulesPrefs.rules(prefs).toMutableMap()
                if (ruleIme.isNullOrBlank()) rules.remove(rulePackage) else rules[rulePackage] = ruleIme
                ImeRulesPrefs.saveRules(prefs, rules)
            }
            enabled?.let { ImeRulesPrefs.setEnabled(prefs, it) }
            val s = ImeRulesPrefs.state(prefs)
            Log.i(
                TAG,
                "debug: enabled=${ImeRulesPrefs.enabled(prefs)} rules=${ImeRulesPrefs.rules(prefs)} " +
                    "restore=${s.restorePoint} lastSet=${s.lastSet} polling=${pollJob?.isActive == true} " +
                    "helper=${privileged.focusedTask() != null}",
            )
        }
    }

    companion object {
        const val TAG = "ImeRules"
        const val POLL_MS = 250L
        const val DEBOUNCE_MS = 300L
        /** The usage-stats fallback starts this far back, so the app already open is found. */
        private const val USAGE_LOOKBACK_MS = 60 * 60 * 1000L
    }
}
