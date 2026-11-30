package jr.brian.commandpannel.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.SharedPreferences
import jr.brian.commandpannel.system.AppDock
import jr.brian.commandpannel.system.QuickLaunch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Panel → Nav Bar → App dock (#104): the "Swipe to app dock" switch and its slots. Slots are kept as flattened
 * ComponentName keys, so the edits in [AppDockSlots] stay pure and unit-tested; the model turns them into
 * ComponentNames only to save and to draw icons.
 */

/** An installed app the dock picker offers. [key] is its `ComponentName.flattenToString()`. */
data class DockPickerApp(val key: String, val packageName: String, val label: String)

/** One set slot. [label] is null when the app is no longer installed. */
data class AppDockSlot(val key: String, val label: String?)

/** Pure slot edits. The list is always just the set apps, in order (no gaps), without duplicates, at most [AppDock.MAX]. */
object AppDockSlots {
    /** Blank and duplicate keys dropped, capped at [AppDock.MAX]. */
    fun normalize(keys: List<String>): List<String> =
        keys.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(AppDock.MAX)

    /**
     * Puts [key] in slot [index]: replaces a set slot, or adds to the end for an empty one (gaps collapse). An app
     * already in another slot isn't added twice, and a full dock takes nothing new.
     */
    fun set(keys: List<String>, index: Int, key: String): List<String> {
        val k = key.trim()
        if (k.isEmpty() || index < 0) return keys
        val existing = keys.indexOf(k)
        if (existing >= 0) return keys
        return if (index < keys.size) keys.toMutableList().also { it[index] = k }
        else if (keys.size < AppDock.MAX) keys + k
        else keys
    }

    fun clear(keys: List<String>, index: Int): List<String> =
        if (index in keys.indices) keys.toMutableList().also { it.removeAt(index) } else keys

    /** Moves the app at [from] to [to]; the others keep their order. Unchanged when either is out of range. */
    fun moveTo(keys: List<String>, from: Int, to: Int): List<String> {
        if (from !in keys.indices || to !in keys.indices || from == to) return normalize(keys)
        return normalize(keys.toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    /**
     * The order a drag dropped ([order], from the order list), applied to [current]: only apps already in the dock,
     * any it left out kept at the end, no duplicates, capped at [AppDock.MAX].
     */
    fun reorder(current: List<String>, order: List<String>): List<String> {
        val inDock = current.toSet()
        val kept = order.filter { it in inDock }.distinct()
        return normalize(kept + current.filter { it !in kept })
    }

    /** Where slot [index]'s app sits after a pick: the slot itself, or the end of the list for an empty slot. */
    fun pickedIndex(keysAfter: List<String>, index: Int): Int = index.coerceAtMost((keysAfter.size - 1).coerceAtLeast(0))

    /**
     * The picker's list: one entry per app, without apps already in the dock, matching [query] (label or package,
     * any case), by label.
     */
    fun pickable(installed: List<DockPickerApp>, dock: List<String>, query: String): List<DockPickerApp> {
        val q = query.trim().lowercase()
        val inDock = dock.toSet()
        return installed.asSequence()
            .filter { it.key !in inDock }
            .distinctBy { it.key }
            .filter { q.isEmpty() || q in it.label.lowercase() || q in it.packageName.lowercase() }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    /** The "add at least one app" hint shows while the dock is on with nothing in it. */
    fun showEmptyHint(enabled: Boolean, keys: List<String>): Boolean = enabled && keys.isEmpty()

    /** "Hide app names" shows once the dock is on with at least one app (#115). */
    fun showHideLabels(enabled: Boolean, keys: List<String>): Boolean = enabled && keys.isNotEmpty()

    /**
     * Quick Launch's "Open on" and "After launching" show while Quick Launch has an app, or the dock is on with at
     * least one app, since dock apps open with those settings too (#115).
     */
    fun showLaunchOptions(quickLaunchSet: Boolean, dockEnabled: Boolean, dockKeys: List<String>): Boolean =
        quickLaunchSet || (dockEnabled && dockKeys.isNotEmpty())
}

/**
 * The dock's two prefs. They're separate on purpose: [setEnabled] never touches the apps, so turning the dock off and
 * on again brings back the same dock.
 */
class AppDockStore(private val prefs: SharedPreferences) {
    fun enabled(): Boolean = prefs.getBoolean(AppDock.PREF_ENABLED, false)

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(AppDock.PREF_ENABLED, on).apply()
    }

    fun hideLabels(): Boolean = prefs.getBoolean(AppDock.PREF_HIDE_LABELS, false)

    fun setHideLabels(on: Boolean) {
        prefs.edit().putBoolean(AppDock.PREF_HIDE_LABELS, on).apply()
    }

    fun apps(): List<ComponentName> = AppDock.parse(prefs.getString(AppDock.PREF_APPS, null))

    fun saveApps(apps: List<ComponentName>) {
        prefs.edit().putString(AppDock.PREF_APPS, AppDock.serialize(apps)).apply()
    }
}

/** Everything the App dock card and its picker draw. */
data class AppDockUi(
    val enabled: Boolean = false,
    /** The dock shows icons only (#108). */
    val hideLabels: Boolean = false,
    val slots: List<AppDockSlot> = emptyList(),
    /** The slot the picker fills, or null while it's closed. */
    val pickerSlot: Int? = null,
    val query: String = "",
    /** The picker's list, or null while the installed apps load. */
    val pickerApps: List<DockPickerApp>? = null,
) {
    val keys: List<String> get() = slots.map { it.key }
    val pickerOpen: Boolean get() = pickerSlot != null
}

/** The App dock card's state and actions, owned by [SettingsViewModel]. Main thread. */
class AppDockModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val store: AppDockStore,
) {
    private val _state = MutableStateFlow(AppDockUi(enabled = store.enabled(), hideLabels = store.hideLabels()))
    val state: StateFlow<AppDockUi> = _state.asStateFlow()

    private var installed: List<DockPickerApp>? = null

    /** Re-reads the prefs and the apps' labels (an app may have been uninstalled since). */
    fun refresh() {
        val keys = store.apps().map { it.flattenToString() }
        val known = _state.value.slots.associate { it.key to it.label }
        _state.value = _state.value.copy(
            enabled = store.enabled(), hideLabels = store.hideLabels(), slots = keys.map { AppDockSlot(it, known[it]) },
        )
        scope.launch {
            val labels = withContext(Dispatchers.IO) { keys.associateWith { labelOf(it) } }
            // Only if the slots didn't change meanwhile.
            if (_state.value.keys == keys) {
                _state.value = _state.value.copy(slots = keys.map { AppDockSlot(it, labels[it]) })
            }
        }
    }

    /** Turns the swipe on or off. The apps stay saved either way. */
    fun setEnabled(on: Boolean) {
        store.setEnabled(on)
        _state.value = _state.value.copy(enabled = on)
    }

    /** Icons only on the dock page (#108). */
    fun setHideLabels(on: Boolean) {
        store.setHideLabels(on)
        _state.value = _state.value.copy(hideLabels = on)
    }

    fun openPicker(slot: Int) {
        if (slot !in 0 until AppDock.MAX) return
        _state.value = _state.value.copy(pickerSlot = slot, query = "", pickerApps = filtered(installed, ""))
        scope.launch {
            val apps = runCatching {
                withContext(Dispatchers.IO) {
                    QuickLaunch.listApps(context).map {
                        DockPickerApp(it.component.flattenToString(), it.component.packageName, it.label)
                    }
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
        _state.value = _state.value.copy(pickerSlot = null, query = "", pickerApps = null)
    }

    /** Fills the picker's slot with [app]; returns the index it landed on, or null when nothing changed. */
    fun pick(app: DockPickerApp): Int? {
        val slot = _state.value.pickerSlot ?: return null
        val before = _state.value.keys
        val after = AppDockSlots.set(before, slot, app.key)
        closePicker()
        if (after == before) return null
        val labels = _state.value.slots.associate { it.key to it.label } + (app.key to app.label)
        save(after.map { AppDockSlot(it, labels[it]) })
        return AppDockSlots.pickedIndex(after, slot)
    }

    fun clear(index: Int) = edit { AppDockSlots.clear(it, index) }

    /** A drag or controller move dropped: saves the new order. */
    fun reorder(order: List<String>) = edit { AppDockSlots.reorder(it, order) }

    private fun edit(transform: (List<String>) -> List<String>) {
        val before = _state.value.slots
        val after = transform(before.map { it.key })
        if (after == before.map { it.key }) return
        val labels = before.associate { it.key to it.label }
        save(after.map { AppDockSlot(it, labels[it]) })
    }

    private fun save(slots: List<AppDockSlot>) {
        store.saveApps(slots.mapNotNull { ComponentName.unflattenFromString(it.key) })
        _state.value = _state.value.copy(slots = slots)
    }

    private fun filtered(apps: List<DockPickerApp>?, query: String): List<DockPickerApp>? =
        apps?.let { AppDockSlots.pickable(it, _state.value.keys, query) }

    private fun labelOf(key: String): String? {
        val cn = ComponentName.unflattenFromString(key) ?: return null
        val pm = context.packageManager
        return runCatching { pm.getActivityInfo(cn, 0).loadLabel(pm).toString() }.getOrNull()
    }
}
