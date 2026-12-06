package jr.brian.commandpannel.ui.settings

import android.content.Context
import android.content.SharedPreferences
import jr.brian.commandpannel.system.FocusedApps
import jr.brian.commandpannel.system.ImeRulesPrefs
import jr.brian.commandpannel.system.ImeSwitcher
import jr.brian.commandpannel.system.QuickLaunch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Extras → Keyboard → Per-app keyboard (#157): the rules the service's PerAppKeyboard follows. Each rule is an app and
 * the keyboard to switch to while it has focus. Only enabled keyboards can be picked; a rule whose keyboard was
 * turned off or uninstalled stays in the list, marked, and is skipped. The pure parts are in [PerAppKeyboardRules].
 */

/** One rule. [appLabel] is null while it loads or when the app isn't installed; [imeLabel] null when the keyboard isn't enabled. */
data class PerAppKeyboardRow(val packageName: String, val appLabel: String?, val imeId: String, val imeLabel: String?)

/** Pure helpers for the card, unit tested. */
object PerAppKeyboardRules {
    /** The rows, by app label (any case), apps without a label last by package name. */
    fun rows(rules: Map<String, String>, appLabels: Map<String, String?>, imes: List<ImeSwitcher.Ime>): List<PerAppKeyboardRow> {
        val imeLabels = imes.associate { it.id to it.label }
        val all = rules.map { (pkg, ime) -> PerAppKeyboardRow(pkg, appLabels[pkg], ime, imeLabels[ime]) }
        val (named, unnamed) = all.partition { it.appLabel != null }
        return named.sortedBy { it.appLabel!!.lowercase() } + unnamed.sortedBy { it.packageName }
    }

    /** Sets [pkg]'s keyboard; blank values change nothing. */
    fun set(rules: Map<String, String>, pkg: String, imeId: String): Map<String, String> {
        val p = pkg.trim()
        val i = imeId.trim()
        if (p.isEmpty() || i.isEmpty()) return rules
        return (rules + (p to i)).toSortedMap()
    }

    fun remove(rules: Map<String, String>, pkg: String): Map<String, String> = (rules - pkg.trim()).toSortedMap()
}

/** The keyboard chooser: which app it's for, and whether that app is new (Back then returns to Add an app). */
data class PerAppKeyboardChooser(val packageName: String, val label: String, val isNew: Boolean)

/** Everything the card, its app picker and its keyboard chooser draw. */
data class PerAppKeyboardUi(
    val enabled: Boolean = false,
    val rows: List<PerAppKeyboardRow> = emptyList(),
    /** False until the labels have loaded. */
    val loaded: Boolean = false,
    /** The enabled keyboards, the only ones a rule can pick. */
    val keyboards: List<ImeSwitcher.Ime> = emptyList(),
    /** Whether Command Panel holds WRITE_SECURE_SETTINGS (it can't switch without it). */
    val canWrite: Boolean = true,
    val pickerOpen: Boolean = false,
    val query: String = "",
    /** The picker's list, or null while the installed apps load. */
    val pickerApps: List<SwapPickerApp>? = null,
    val chooser: PerAppKeyboardChooser? = null,
) {
    val packages: Set<String> get() = rows.map { it.packageName }.toSet()
}

/** The card's state and actions, owned by [SettingsViewModel]. Main thread. */
class PerAppKeyboardModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
) {
    private val _state = MutableStateFlow(PerAppKeyboardUi())
    val state: StateFlow<PerAppKeyboardUi> = _state.asStateFlow()

    private val switcher = ImeSwitcher(context)
    private var installed: List<SwapPickerApp>? = null
    private var labels: Map<String, String?> = emptyMap()

    /** Re-reads the rules, the keyboards and the labels (a keyboard or an app may have changed since). */
    fun refresh() {
        val rules = ImeRulesPrefs.rules(prefs)
        _state.value = _state.value.copy(
            enabled = ImeRulesPrefs.enabled(prefs),
            rows = PerAppKeyboardRules.rows(rules, labels, _state.value.keyboards),
        )
        scope.launch {
            val (imes, canWrite, loaded) = withContext(Dispatchers.IO) {
                Triple(switcher.list(), switcher.canWrite(), rules.keys.associateWith { labelOf(it) })
            }
            labels = labels + loaded
            val now = ImeRulesPrefs.rules(prefs)
            _state.value = _state.value.copy(
                keyboards = imes,
                canWrite = canWrite,
                rows = PerAppKeyboardRules.rows(now, labels, imes),
                loaded = now.keys.all { it in labels },
            )
        }
    }

    fun setEnabled(on: Boolean) {
        ImeRulesPrefs.setEnabled(prefs, on)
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

    /** An app was picked: the keyboard chooser opens for it. */
    fun pick(app: SwapPickerApp) {
        closePicker()
        labels = labels + (app.packageName to app.label)
        _state.value = _state.value.copy(chooser = PerAppKeyboardChooser(app.packageName, app.label, isNew = true))
    }

    /** Opens the keyboard chooser for an existing rule. */
    fun edit(row: PerAppKeyboardRow) {
        _state.value = _state.value.copy(
            chooser = PerAppKeyboardChooser(row.packageName, row.appLabel ?: row.packageName, isNew = false),
        )
    }

    fun closeChooser() {
        _state.value = _state.value.copy(chooser = null)
    }

    /** Saves the chooser's app with [imeId] and closes it. */
    fun choose(imeId: String) {
        val c = _state.value.chooser ?: return
        save(PerAppKeyboardRules.set(ImeRulesPrefs.rules(prefs), c.packageName, imeId))
        closeChooser()
    }

    fun remove(pkg: String) = save(PerAppKeyboardRules.remove(ImeRulesPrefs.rules(prefs), pkg))

    /** Closes the picker and the chooser (the tour, leaving the section). */
    fun closeSubViews() {
        closePicker()
        closeChooser()
    }

    private fun save(rules: Map<String, String>) {
        ImeRulesPrefs.saveRules(prefs, rules)
        _state.value = _state.value.copy(rows = PerAppKeyboardRules.rows(rules, labels, _state.value.keyboards))
    }

    private fun filtered(apps: List<SwapPickerApp>?, query: String): List<SwapPickerApp>? =
        // Apps that never count as focused (Command Panel, SystemUI, ThorKBM, ...) aren't offered.
        apps?.let { SwapExcludedApps.pickable(it, _state.value.packages + FocusedApps.IGNORED, query) }

    private fun labelOf(pkg: String): String? {
        val pm = context.packageManager
        return runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrNull()
    }
}
