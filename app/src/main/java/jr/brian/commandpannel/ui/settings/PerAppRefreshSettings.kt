package jr.brian.commandpannel.ui.settings

import android.content.Context
import android.content.SharedPreferences
import jr.brian.commandpannel.privileged.RootHelper
import jr.brian.commandpannel.privileged.VendorRootShell
import jr.brian.commandpannel.system.FocusedApps
import jr.brian.commandpannel.system.PerAppRefreshPrefs
import jr.brian.commandpannel.system.QuickLaunch
import jr.brian.commandpannel.system.RefreshRates
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Extras → Per-app → Per-app refresh rate (#162): the rules the service's PerAppRefresh follows. Each rule is an app
 * and the rate (60 or 120 Hz) to use while it has focus. One Android setting covers both screens. The pure parts are
 * in [PerAppRefreshRules].
 */

/** One rule. [appLabel] is null while it loads or when the app isn't installed. */
data class PerAppRefreshRow(val packageName: String, val appLabel: String?, val hz: Int)

/** Pure helpers for the card, unit tested. */
object PerAppRefreshRules {
    /** The rows, by app label (any case), apps without a label last by package name. */
    fun rows(rules: Map<String, Int>, appLabels: Map<String, String?>): List<PerAppRefreshRow> {
        val all = rules.map { (pkg, hz) -> PerAppRefreshRow(pkg, appLabels[pkg], hz) }
        val (named, unnamed) = all.partition { it.appLabel != null }
        return named.sortedBy { it.appLabel!!.lowercase() } + unnamed.sortedBy { it.packageName }
    }

    /** Sets [pkg]'s rate; a blank package or a rate other than [RefreshRates.RATES] changes nothing. */
    fun set(rules: Map<String, Int>, pkg: String, hz: Int): Map<String, Int> {
        val p = pkg.trim()
        if (p.isEmpty() || hz !in RefreshRates.RATES) return rules
        return (rules + (p to hz)).toSortedMap()
    }

    fun remove(rules: Map<String, Int>, pkg: String): Map<String, Int> = (rules - pkg.trim()).toSortedMap()
}

/** The rate chooser: which app it's for, and whether that app is new (Back then returns to Add an app). */
data class PerAppRefreshChooser(val packageName: String, val label: String, val isNew: Boolean)

/** Everything the card, its app picker and its rate chooser draw. */
data class PerAppRefreshUi(
    val enabled: Boolean = false,
    val rows: List<PerAppRefreshRow> = emptyList(),
    /** False until the labels have loaded. */
    val loaded: Boolean = false,
    /** Whether root is there: the rate is written through the root shell, like the panel's Frame Rate card. */
    val rootAvailable: Boolean = true,
    val pickerOpen: Boolean = false,
    val query: String = "",
    /** The picker's list, or null while the installed apps load. */
    val pickerApps: List<SwapPickerApp>? = null,
    val chooser: PerAppRefreshChooser? = null,
) {
    val packages: Set<String> get() = rows.map { it.packageName }.toSet()
}

/** The card's state and actions, owned by [SettingsViewModel]. Main thread. */
class PerAppRefreshModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
) {
    private val _state = MutableStateFlow(PerAppRefreshUi())
    val state: StateFlow<PerAppRefreshUi> = _state.asStateFlow()

    private var installed: List<SwapPickerApp>? = null
    private var labels: Map<String, String?> = emptyMap()

    /** Re-reads the rules, root and the labels (an app may have been installed or removed since). */
    fun refresh() {
        val rules = PerAppRefreshPrefs.rules(prefs)
        _state.value = _state.value.copy(
            enabled = PerAppRefreshPrefs.enabled(prefs),
            rows = PerAppRefreshRules.rows(rules, labels),
        )
        scope.launch {
            val (root, loaded) = withContext(Dispatchers.IO) {
                val root = runCatching { VendorRootShell.isAvailable() || RootHelper.isConnected }.getOrDefault(false)
                root to rules.keys.associateWith { labelOf(it) }
            }
            labels = labels + loaded
            val now = PerAppRefreshPrefs.rules(prefs)
            _state.value = _state.value.copy(
                rootAvailable = root,
                rows = PerAppRefreshRules.rows(now, labels),
                loaded = now.keys.all { it in labels },
            )
        }
    }

    fun setEnabled(on: Boolean) {
        PerAppRefreshPrefs.setEnabled(prefs, on)
        _state.value = _state.value.copy(enabled = on)
    }

    fun openPicker() {
        _state.value = _state.value.copy(pickerOpen = true, query = "", pickerApps = filtered(installed, ""))
        scope.launch {
            val apps = runCatching {
                withContext(Dispatchers.IO) {
                    QuickLaunch.listApps(context).map { SwapPickerApp(it.component.packageName, it.label) }
                }
            }.getOrDefault(emptyList())
            installed = apps
            val s = _state.value
            if (s.pickerOpen) _state.value = s.copy(pickerApps = filtered(apps, s.query))
        }
    }

    fun setQuery(q: String) {
        _state.value = _state.value.copy(query = q, pickerApps = filtered(installed, q))
    }

    fun closePicker() {
        _state.value = _state.value.copy(pickerOpen = false, query = "", pickerApps = null)
    }

    /** An app was picked: the rate chooser opens for it. */
    fun pick(app: SwapPickerApp) {
        closePicker()
        labels = labels + (app.packageName to app.label)
        _state.value = _state.value.copy(chooser = PerAppRefreshChooser(app.packageName, app.label, isNew = true))
    }

    /** Opens the rate chooser for an existing rule. */
    fun edit(row: PerAppRefreshRow) {
        _state.value = _state.value.copy(
            chooser = PerAppRefreshChooser(row.packageName, row.appLabel ?: row.packageName, isNew = false),
        )
    }

    fun closeChooser() {
        _state.value = _state.value.copy(chooser = null)
    }

    /** Saves the chooser's app with [hz] and closes it. */
    fun choose(hz: Int) {
        val c = _state.value.chooser ?: return
        save(PerAppRefreshRules.set(PerAppRefreshPrefs.rules(prefs), c.packageName, hz))
        closeChooser()
    }

    fun remove(pkg: String) = save(PerAppRefreshRules.remove(PerAppRefreshPrefs.rules(prefs), pkg))

    /** Closes the picker and the chooser (the tour, leaving the section). */
    fun closeSubViews() {
        closePicker()
        closeChooser()
    }

    private fun save(rules: Map<String, Int>) {
        PerAppRefreshPrefs.saveRules(prefs, rules)
        _state.value = _state.value.copy(rows = PerAppRefreshRules.rows(rules, labels))
    }

    private fun filtered(apps: List<SwapPickerApp>?, query: String): List<SwapPickerApp>? =
        // Apps that never count as focused (Command Panel, SystemUI, ThorKBM, ...) aren't offered.
        apps?.let { SwapExcludedApps.pickable(it, _state.value.packages + FocusedApps.IGNORED, query) }

    private fun labelOf(pkg: String): String? {
        val pm = context.packageManager
        return runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrNull()
    }
}
