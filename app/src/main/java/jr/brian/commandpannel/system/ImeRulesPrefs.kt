package jr.brian.commandpannel.system

import android.content.SharedPreferences
import org.json.JSONObject

/** Per-app keyboards' prefs (#157). [ENABLED] and [RULES] are backed up; the restore state is this device's own. */
object ImeRulesPrefs {
    /** The master switch, off by default. */
    const val ENABLED = "per_app_keyboard_enabled"

    /** The rules: a JSON object of package name to keyboard id (`package/class`). */
    const val RULES = "per_app_keyboard_rules"

    /** [PerAppSwitch.State.restorePoint]. */
    const val RESTORE_POINT = "per_app_keyboard_restore"

    /** [PerAppSwitch.State.lastSet]. */
    const val LAST_SET = "per_app_keyboard_last_set"

    /** Parses [RULES]; a broken or missing value is no rules. Pure, so it's unit tested. */
    fun decodeRules(json: String?): Map<String, String> {
        if (json.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val out = sortedMapOf<String, String>()
        for (key in obj.keys()) {
            val pkg = key.trim()
            val ime = obj.optString(key).trim()
            if (pkg.isNotEmpty() && ime.isNotEmpty()) out[pkg] = ime
        }
        return out
    }

    fun encodeRules(rules: Map<String, String>): String {
        val obj = JSONObject()
        rules.toSortedMap().forEach { (pkg, ime) -> obj.put(pkg, ime) }
        return obj.toString()
    }

    fun enabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(ENABLED, false)

    fun rules(prefs: SharedPreferences): Map<String, String> = decodeRules(prefs.getString(RULES, null))

    fun saveRules(prefs: SharedPreferences, rules: Map<String, String>) {
        prefs.edit().putString(RULES, encodeRules(rules)).commit()
    }

    fun setEnabled(prefs: SharedPreferences, on: Boolean) {
        prefs.edit().putBoolean(ENABLED, on).commit()
    }

    fun state(prefs: SharedPreferences): PerAppSwitch.State =
        PerAppSwitch.State(prefs.getString(RESTORE_POINT, null), prefs.getString(LAST_SET, null))

    /** Written with `commit`, so a crash right after a switch still knows what to put back. */
    fun saveState(prefs: SharedPreferences, state: PerAppSwitch.State) {
        if (state == state(prefs)) return
        prefs.edit().apply {
            if (state.restorePoint != null) putString(RESTORE_POINT, state.restorePoint) else remove(RESTORE_POINT)
            if (state.lastSet != null) putString(LAST_SET, state.lastSet) else remove(LAST_SET)
        }.commit()
    }
}
