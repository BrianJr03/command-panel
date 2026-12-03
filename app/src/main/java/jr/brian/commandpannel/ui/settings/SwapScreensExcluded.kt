package jr.brian.commandpannel.ui.settings

import android.content.Context
import android.content.SharedPreferences
import jr.brian.commandpannel.system.QuickLaunch
import jr.brian.commandpannel.system.SwapScreensPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Tiles → Swap Screens → apps it leaves alone (#144). Some games and emulators restart when moved to the other screen,
 * so the user picks apps Swap Screens never moves; while one of them is on either screen, nothing moves
 * ([jr.brian.commandpannel.privileged.ScreenSwapPolicy] returns `Excluded`). Stored as a set of package names. The
 * edits in [SwapExcludedApps] are pure and unit tested; the model only loads labels and saves.
 */

/** An installed app the picker offers. */
data class SwapPickerApp(val packageName: String, val label: String)

/**
 * One excluded app. [label] is null while it loads, or when the app isn't installed ([installed] false). An uninstalled
 * app stays in the list (shown by its package name) so reinstalling it, or restoring a backup before the app is back,
 * keeps it in place; Remove drops it.
 */
data class SwapExcludedRow(val packageName: String, val label: String?, val installed: Boolean = true)

/** Pure edits on the excluded set. Package names are trimmed; blanks never get in. */
object SwapExcludedApps {
    fun normalize(packages: Collection<String>): Set<String> =
        packages.map { it.trim() }.filter { it.isNotEmpty() }.toSortedSet()

    /** Adds [pkg]; a blank one or one already there changes nothing. */
    fun add(packages: Set<String>, pkg: String): Set<String> = normalize(packages + pkg)

    fun remove(packages: Set<String>, pkg: String): Set<String> = normalize(packages - pkg.trim())

    /**
     * The card's rows: installed apps by label (any case), then uninstalled ones by package name. [labels] maps a
     * package to its label, or to null when it isn't installed; a package missing from it is still loading.
     */
    fun rows(packages: Set<String>, labels: Map<String, String?>): List<SwapExcludedRow> {
        val all = normalize(packages).map { pkg ->
            if (pkg in labels) SwapExcludedRow(pkg, labels[pkg], installed = labels[pkg] != null)
            else SwapExcludedRow(pkg, null)
        }
        val (present, gone) = all.partition { it.installed }
        return present.sortedBy { (it.label ?: it.packageName).lowercase() } + gone.sortedBy { it.packageName }
    }

    /** The picker's list: one entry per package, without apps already excluded, matching [query], by label. */
    fun pickable(installed: List<SwapPickerApp>, excluded: Set<String>, query: String): List<SwapPickerApp> {
        val q = query.trim().lowercase()
        return installed.asSequence()
            .filter { it.packageName !in excluded }
            .distinctBy { it.packageName }
            .filter { q.isEmpty() || q in it.label.lowercase() || q in it.packageName.lowercase() }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    /**
     * Where focus goes after removing [pkg] from [rowsBefore]: the next row's package, else the previous one's, else
     * null (the Add button).
     */
    fun focusAfterRemove(rowsBefore: List<String>, pkg: String): String? {
        val i = rowsBefore.indexOf(pkg)
        if (i < 0) return null
        return rowsBefore.getOrNull(i + 1) ?: rowsBefore.getOrNull(i - 1)
    }
}

/** The excluded set's pref, a String set of package names (empty by default). */
class SwapExcludedStore(private val prefs: SharedPreferences) {
    // Copied: the set SharedPreferences returns must not be changed.
    fun packages(): Set<String> = SwapExcludedApps.normalize(prefs.getStringSet(PREF_EXCLUDED, null).orEmpty())

    fun save(packages: Set<String>) {
        prefs.edit().putStringSet(PREF_EXCLUDED, HashSet(packages)).apply()
    }

    private companion object {
        // Shared with the Swap Screens tile (#143), which reads the same key.
        const val PREF_EXCLUDED = SwapScreensPrefs.EXCLUDED
    }
}

/** Everything the card and its picker draw. */
data class SwapExcludedUi(
    val rows: List<SwapExcludedRow> = emptyList(),
    /** False until the rows' labels have loaded (so an app isn't called uninstalled while it loads). */
    val loaded: Boolean = false,
    val pickerOpen: Boolean = false,
    val query: String = "",
    /** The picker's list, or null while the installed apps load. */
    val pickerApps: List<SwapPickerApp>? = null,
) {
    val packages: Set<String> get() = rows.map { it.packageName }.toSet()
}

/** The card's state and actions, owned by [SettingsViewModel]. Main thread. */
class SwapExcludedModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: SwapExcludedStore,
) {
    private val _state = MutableStateFlow(SwapExcludedUi())
    val state: StateFlow<SwapExcludedUi> = _state.asStateFlow()

    private var installed: List<SwapPickerApp>? = null
    private var labels: Map<String, String?> = emptyMap()

    /** Re-reads the pref and the apps' labels (an app may have been installed or removed since). */
    fun refresh() {
        val packages = store.packages()
        _state.value = _state.value.copy(rows = SwapExcludedApps.rows(packages, labels))
        scope.launch {
            val loaded = withContext(Dispatchers.IO) { packages.associateWith { labelOf(it) } }
            labels = labels + loaded
            // Only if the set didn't change meanwhile.
            if (_state.value.packages == packages) {
                _state.value = _state.value.copy(rows = SwapExcludedApps.rows(packages, labels), loaded = true)
            }
        }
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

    /** Adds [app] and closes the picker. */
    fun pick(app: SwapPickerApp) {
        closePicker()
        labels = labels + (app.packageName to app.label)
        save(SwapExcludedApps.add(_state.value.packages, app.packageName))
    }

    fun remove(pkg: String) = save(SwapExcludedApps.remove(_state.value.packages, pkg))

    private fun save(packages: Set<String>) {
        if (packages == _state.value.packages) return
        store.save(packages)
        _state.value = _state.value.copy(rows = SwapExcludedApps.rows(packages, labels))
    }

    private fun filtered(apps: List<SwapPickerApp>?, query: String): List<SwapPickerApp>? =
        apps?.let { SwapExcludedApps.pickable(it, _state.value.packages, query) }

    private fun labelOf(pkg: String): String? {
        val pm = context.packageManager
        return runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrNull()
    }
}
