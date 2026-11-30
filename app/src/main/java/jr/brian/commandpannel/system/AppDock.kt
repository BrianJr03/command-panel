package jr.brian.commandpannel.system

import android.content.ComponentName

/**
 * An app on the nav bar's dock page (#103): [label] from the package manager, or null when the app no longer resolves
 * (uninstalled or disabled). A missing app keeps its slot, shows the stock glyph, and toasts on a tap.
 */
data class DockApp(val component: ComponentName, val label: String?)

/**
 * The app dock (#103): the nav bar pages sideways to up to [MAX] apps the user picked in the companion's Nav Bar
 * section. Dock apps open like Quick Launch (its screen and after-launch setting).
 *
 * Prefs contract (the companion writes these, the panel reads them):
 *  - [PREF_ENABLED]: Boolean, default false. Turning it off leaves [PREF_APPS] as it is.
 *  - [PREF_APPS]: ordered CSV of `ComponentName.flattenToString()`, at most [MAX] entries.
 *  - [PREF_HIDE_LABELS]: Boolean, default false. The dock shows icons only (#108).
 *
 * The `*Keys` functions are pure string work, so they are unit-tested without Android.
 */
object AppDock {
    const val PREF_ENABLED = "app_dock_enabled"
    const val PREF_APPS = "app_dock_apps"
    const val PREF_HIDE_LABELS = "app_dock_hide_labels"
    const val MAX = 5

    /** The saved apps in order: blank, unparseable and duplicate entries dropped, capped at [MAX]. */
    fun parse(csv: String?): List<ComponentName> = parseKeys(csv).mapNotNull { ComponentName.unflattenFromString(it) }

    /** The CSV for [apps], cleaned the same way [parse] cleans it. */
    fun serialize(apps: List<ComponentName>): String = serializeKeys(apps.map { it.flattenToString() })

    /** [parse] on the flattened strings. */
    fun parseKeys(csv: String?): List<String> = clean(csv.orEmpty().split(','))

    /** [serialize] on the flattened strings. */
    fun serializeKeys(keys: List<String>): String = clean(keys).joinToString(",")

    /**
     * Whether the nav bar is a two-page pager: the dock is on, at least one app is set, and the first-run onboarding
     * isn't pointing at the nav bar. Otherwise the nav bar is exactly the plain row, with no pager and no dots.
     */
    fun pagerOn(enabled: Boolean, appCount: Int, onboarding: Boolean): Boolean = enabled && appCount > 0 && !onboarding

    private fun clean(entries: List<String>): List<String> {
        val seen = HashSet<String>()
        return entries.asSequence()
            .map { it.trim() }
            .filter { valid(it) && seen.add(canonical(it)) }
            .take(MAX)
            .toList()
    }

    /** Matches what `ComponentName.unflattenFromString` accepts: `package/class`, both parts non-empty. */
    private fun valid(key: String): Boolean {
        val slash = key.indexOf('/')
        if (slash <= 0 || slash == key.length - 1) return false
        val cls = key.substring(slash + 1)
        return cls != "." && !key.contains(',')
    }

    /** `pkg/.Cls` and `pkg/pkg.Cls` are the same activity. */
    private fun canonical(key: String): String {
        val slash = key.indexOf('/')
        val pkg = key.substring(0, slash)
        val cls = key.substring(slash + 1)
        return if (cls.startsWith('.')) "$pkg/$pkg$cls" else key
    }
}
