package jr.brian.commandpannel.system

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.util.Log
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.system.SystemSettings.Keys
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * Per-app refresh rate (#162): sets 60 or 120 Hz by the user's rules ([PerAppSwitch] over [RefreshRates] values) as
 * the focused app changes. One Android setting covers both screens. A [FocusedAppWatcher] subscriber, active while
 * the feature is on with at least one rule, running on the watcher's thread ([FocusedAppWatcher.serial]).
 *
 * Writes `min_refresh_rate` and `peak_refresh_rate` through [SystemSettings] (the root shell), like the panel's Frame
 * Rate card. The writes block the watcher's thread until both are done, so the observer never sees half a switch
 * (min written, peak not yet) and takes it for the user's. A change from anywhere else while a rule is in effect (the
 * Frame Rate card) wins: nothing is restored.
 *
 * Logs (tag `RefreshRules`) `fg: <pkg>`, `switch: <min:peak>`, `restore: <min:peak>`, `manual: <min:peak>` and
 * `skip: missing <value>` for scripts, like [PerAppKeyboard].
 */
class PerAppRefresh(
    private val context: Context,
    private val privileged: PrivilegedAccess,
    private val watcher: FocusedAppWatcher,
    private val scope: CoroutineScope,
) : FocusedAppWatcher.Subscriber {
    private val prefs = Prefs.of(context)
    private val settings = SystemSettings(context.contentResolver, privileged)
    private val serial = watcher.serial
    private var started = false

    private val rateObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scope.launch(serial) { onRateChanged() }
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PerAppRefreshPrefs.ENABLED || key == PerAppRefreshPrefs.RULES) scope.launch(serial) { onRulesChanged() }
    }

    /** Puts back anything a rule left (crash, kill, reboot), then subscribes to the watcher. */
    fun start() {
        if (started) return
        started = true
        listOf(Keys.MIN_REFRESH, Keys.PEAK_REFRESH).forEach {
            context.contentResolver.registerContentObserver(settings.uriFor(it), false, rateObserver)
        }
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        scope.launch(serial) {
            val state = PerAppRefreshPrefs.state(prefs)
            if (state.inEffect) apply(PerAppSwitch.onStartup(state, ::available, current()), "startup")
            watcher.subscribe(this@PerAppRefresh)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        context.contentResolver.unregisterContentObserver(rateObserver)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        watcher.unsubscribe(this)
    }

    override fun isActive(): Boolean = PerAppRefreshPrefs.enabled(prefs) && PerAppRefreshPrefs.rules(prefs).isNotEmpty()

    override fun onFocusedApp(pkg: String) {
        Log.i(TAG, "fg: $pkg")
        apply(PerAppSwitch.onForeground(pkg, rules(), ::available, current(), PerAppRefreshPrefs.state(prefs)), "fg")
    }

    /** The rules as [PerAppSwitch] values. */
    private fun rules(): Map<String, String> = PerAppRefreshPrefs.rules(prefs).mapValues { RefreshRates.forRule(it.value) }

    /** The rate in use now, as `min:peak`. */
    private fun current(): String =
        RefreshRates.encode(settings.getFloat(Keys.MIN_REFRESH, 0f), settings.getFloat(Keys.PEAK_REFRESH, 60f))

    private fun available(value: String): Boolean = RefreshRates.decode(value) != null

    private fun onRateChanged() {
        val current = current()
        val cleared = PerAppSwitch.onValueChanged(current, PerAppRefreshPrefs.state(prefs)) ?: return
        Log.i(TAG, "manual: $current")
        PerAppRefreshPrefs.saveState(prefs, cleared)
    }

    private fun onRulesChanged() {
        if (!isActive()) {
            val state = PerAppRefreshPrefs.state(prefs)
            if (state.inEffect) apply(PerAppSwitch.leave(state, ::available, current()), "off")
        } else {
            // A new or changed rule applies to the app focused now.
            watcher.rereport(this)
        }
        watcher.sync()
    }

    /** Saves the new state first (commit), then writes, so the observer sees the rate a rule set as ours. */
    private fun apply(d: PerAppSwitch.Decision, why: String) {
        PerAppRefreshPrefs.saveState(prefs, d.state)
        d.missing?.let { Log.i(TAG, "skip: missing $it") }
        d.manual?.let { Log.i(TAG, "manual: $it") }
        val (verb, value) = when (val a = d.action) {
            is PerAppSwitch.Action.Switch -> "switch" to a.value
            is PerAppSwitch.Action.Restore -> "restore" to a.value
            PerAppSwitch.Action.None -> return
        }
        if (!privileged.isRootAvailable) {
            Log.i(TAG, "skip: no root")
            return
        }
        val (min, peak) = RefreshRates.decode(value) ?: return
        Log.i(TAG, "$verb: $value ($why)")
        // Blocking on purpose (see the class doc): both keys are written before the observer's turn on this thread.
        runBlocking {
            settings.putFloat(Keys.MIN_REFRESH, min)
            settings.putFloat(Keys.PEAK_REFRESH, peak)
        }
    }

    /** Debug builds only: the script's rule setup and state dump (#162). [hz] null or blank removes [rulePackage]'s rule. */
    fun debug(rulePackage: String?, hz: String?, enabled: Boolean?, clear: Boolean) {
        scope.launch(serial) {
            if (clear) PerAppRefreshPrefs.saveRules(prefs, emptyMap())
            if (rulePackage != null) {
                val rules = PerAppRefreshPrefs.rules(prefs).toMutableMap()
                val rate = hz?.trim()?.toIntOrNull()?.takeIf { it in RefreshRates.RATES }
                if (rate == null) rules.remove(rulePackage) else rules[rulePackage] = rate
                PerAppRefreshPrefs.saveRules(prefs, rules)
            }
            enabled?.let { PerAppRefreshPrefs.setEnabled(prefs, it) }
            val s = PerAppRefreshPrefs.state(prefs)
            Log.i(
                TAG,
                "debug: enabled=${PerAppRefreshPrefs.enabled(prefs)} rules=${PerAppRefreshPrefs.rules(prefs)} " +
                    "current=${current()} restore=${s.restorePoint} lastSet=${s.lastSet} polling=${watcher.polling} " +
                    "helper=${watcher.helperAvailable()}",
            )
        }
    }

    companion object {
        const val TAG = "RefreshRules"
    }
}
