package jr.brian.commandpannel.system

import android.content.Context
import android.content.SharedPreferences
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Per-app keyboards (#157): switches the keyboard by the user's rules ([ImeRules]) as the focused app changes, through
 * [ImeSwitcher]. A [FocusedAppWatcher] subscriber, active while the feature is on with at least one rule. Runs in
 * AssistantService's scope, on the watcher's thread ([FocusedAppWatcher.serial]), so a focus report, a keyboard
 * change and a pref change never interleave. Switches only when the focused app changes, never while the user types.
 *
 * Logs (tag `ImeRules`) `fg: <pkg>`, `switch: <id>`, `restore: <id>`, `manual: <id>` and `skip: missing <id>` for
 * scripts.
 */
class PerAppKeyboard(
    private val context: Context,
    private val watcher: FocusedAppWatcher,
    private val scope: CoroutineScope,
) : FocusedAppWatcher.Subscriber {
    private val prefs = Prefs.of(context)
    private val switcher = ImeSwitcher(context)
    private val serial = watcher.serial
    private var started = false

    private val imeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scope.launch(serial) { onImeChanged() }
        }
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == ImeRulesPrefs.ENABLED || key == ImeRulesPrefs.RULES) scope.launch(serial) { onRulesChanged() }
    }

    /** Puts back anything a rule left (crash, kill, reboot), then subscribes to the watcher. */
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
            watcher.subscribe(this@PerAppKeyboard)
        }
    }

    fun stop() {
        if (!started) return
        started = false
        context.contentResolver.unregisterContentObserver(imeObserver)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        watcher.unsubscribe(this)
    }

    override fun isActive(): Boolean = ImeRulesPrefs.enabled(prefs) && ImeRulesPrefs.rules(prefs).isNotEmpty()

    override fun onFocusedApp(pkg: String) {
        Log.i(TAG, "fg: $pkg")
        val enabled = enabledIds()
        apply(ImeRules.onForeground(pkg, ImeRulesPrefs.rules(prefs), enabled, switcher.current(), ImeRulesPrefs.state(prefs)), "fg")
    }

    private fun onImeChanged() {
        val current = switcher.current()
        val cleared = ImeRules.onImeChanged(current, ImeRulesPrefs.state(prefs)) ?: return
        Log.i(TAG, "manual: $current")
        ImeRulesPrefs.saveState(prefs, cleared)
    }

    private fun onRulesChanged() {
        if (!isActive()) {
            val state = ImeRulesPrefs.state(prefs)
            if (state.inEffect) apply(ImeRules.leave(state, enabledIds(), switcher.current()), "off")
        } else {
            // A new or changed rule applies to the app focused now.
            watcher.rereport(this)
        }
        watcher.sync()
    }

    private fun enabledIds(): Set<String> = switcher.list().mapTo(HashSet()) { it.id }

    /** Saves the new state first (commit), then switches, so the observer sees the keyboard a rule set as ours. */
    private fun apply(d: PerAppSwitch.Decision, why: String) {
        ImeRulesPrefs.saveState(prefs, d.state)
        d.missing?.let { Log.i(TAG, "skip: missing $it") }
        d.manual?.let { Log.i(TAG, "manual: $it") }
        when (val a = d.action) {
            is PerAppSwitch.Action.Switch -> if (switcher.canWrite()) {
                Log.i(TAG, "switch: ${a.value} ($why)")
                switcher.set(a.value)
            } else Log.i(TAG, "skip: no permission")
            is PerAppSwitch.Action.Restore -> if (switcher.canWrite()) {
                Log.i(TAG, "restore: ${a.value} ($why)")
                switcher.set(a.value)
            } else Log.i(TAG, "skip: no permission")
            PerAppSwitch.Action.None -> Unit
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
                    "restore=${s.restorePoint} lastSet=${s.lastSet} polling=${watcher.polling} " +
                    "helper=${watcher.helperAvailable()}",
            )
        }
    }

    companion object {
        const val TAG = "ImeRules"
    }
}
