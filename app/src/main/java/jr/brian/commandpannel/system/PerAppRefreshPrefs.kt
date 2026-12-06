package jr.brian.commandpannel.system

import android.content.SharedPreferences
import org.json.JSONObject

/** Per-app refresh rate's prefs (#162). [ENABLED] and [RULES] are backed up; the restore state is this device's own. */
object PerAppRefreshPrefs {
    /** The master switch, off by default. */
    const val ENABLED = "per_app_refresh_enabled"

    /** The rules: a JSON object of package name to a rate in Hz, one of [RefreshRates.RATES] as a string. */
    const val RULES = "per_app_refresh_rules"

    /** [PerAppSwitch.State.restorePoint], a [RefreshRates] value (`min:peak`). */
    const val RESTORE_POINT = "per_app_refresh_restore"

    /** [PerAppSwitch.State.lastSet], a [RefreshRates] value. */
    const val LAST_SET = "per_app_refresh_last_set"

    /** Parses [RULES]; a broken or missing value is no rules, and a rate other than 60 or 120 is dropped. Pure. */
    fun decodeRules(json: String?): Map<String, Int> {
        if (json.isNullOrBlank()) return emptyMap()
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return emptyMap()
        val out = sortedMapOf<String, Int>()
        for (key in obj.keys()) {
            val pkg = key.trim()
            val hz = obj.optString(key).trim().toIntOrNull()
            if (pkg.isNotEmpty() && hz in RefreshRates.RATES) out[pkg] = hz!!
        }
        return out
    }

    fun encodeRules(rules: Map<String, Int>): String {
        val obj = JSONObject()
        rules.toSortedMap().forEach { (pkg, hz) -> obj.put(pkg, hz.toString()) }
        return obj.toString()
    }

    fun enabled(prefs: SharedPreferences): Boolean = prefs.getBoolean(ENABLED, false)

    fun rules(prefs: SharedPreferences): Map<String, Int> = decodeRules(prefs.getString(RULES, null))

    fun saveRules(prefs: SharedPreferences, rules: Map<String, Int>) {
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

/**
 * Refresh rates as [PerAppSwitch] values (#162): `min:peak`, the two `Settings.System` keys the panel's Frame Rate
 * card writes (`min_refresh_rate`, `peak_refresh_rate`), so an adaptive 60-120 setup is put back exactly. Pure.
 */
object RefreshRates {
    /** The rates a rule can pick: the Thor's two displays only have 60 and 120 Hz modes. */
    val RATES = listOf(60, 120)

    /** A rule's value: [hz] for both min and peak, as the Frame Rate card writes it. */
    fun forRule(hz: Int): String = encode(hz.toFloat(), hz.toFloat())

    /** `min:peak`, whole numbers without a decimal point (`60:120`), others as they are (`0:90.5`). */
    fun encode(min: Float, peak: Float): String = "${format(min)}:${format(peak)}"

    /** (min, peak) from [encode]'s form, or null if it isn't one. */
    fun decode(value: String): Pair<Float, Float>? {
        val parts = value.split(':')
        if (parts.size != 2) return null
        val min = parts[0].toFloatOrNull() ?: return null
        val peak = parts[1].toFloatOrNull() ?: return null
        if (min < 0f || peak < 0f) return null
        return min to peak
    }

    private fun format(v: Float): String = if (v == v.toLong().toFloat()) v.toLong().toString() else v.toString()
}
