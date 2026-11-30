package jr.brian.commandpannel.system

import org.json.JSONObject

/**
 * The JSON SystemUI reads its Material You colors from (`Settings.Secure theme_customization_overlay_packages`), built
 * for "System colors from Ambient LED" (#101). A `preset` color source with a `system_palette` makes SystemUI build the
 * whole palette from that one seed, the same as picking a basic color in Android's wallpaper settings. Pure, so it's
 * unit-tested.
 */
object MonetSeed {
    const val SETTING = "theme_customization_overlay_packages"

    private const val P = "android.theme.customization."
    const val KEY_PALETTE = "${P}system_palette"
    const val KEY_ACCENT = "${P}accent_color"
    const val KEY_SOURCE = "${P}color_source"
    const val KEY_STYLE = "${P}theme_style"
    const val KEY_INDEX = "${P}color_index"
    const val KEY_BOTH = "${P}color_both"
    const val KEY_TIMESTAMP = "_applied_timestamp"

    /** Below this brightest channel the LED is off or near black, which would make a gray palette: keep the last seed. */
    private const val MIN_CHANNEL = 0x18

    /** The seed as SystemUI writes it: six uppercase hex digits, no `#`. */
    fun hex(argb: Int): String = "%06X".format(argb and 0xFFFFFF)

    fun usable(argb: Int): Boolean =
        maxOf((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF) >= MIN_CHANNEL

    /**
     * [stock] (the user's own setting, kept so its style carries over) seeded with [argb]. The preset swatch index goes,
     * since the seed isn't one of Android's swatches. A new timestamp makes SystemUI apply it.
     */
    fun seedJson(stock: String?, argb: Int, now: Long): String {
        val o = parse(stock) ?: JSONObject()
        o.remove(KEY_INDEX)
        o.remove(KEY_BOTH)
        val seed = hex(argb)
        o.put(KEY_PALETTE, seed)
        o.put(KEY_ACCENT, seed)
        o.put(KEY_SOURCE, "preset")
        if (o.optString(KEY_STYLE).isEmpty()) o.put(KEY_STYLE, "TONAL_SPOT")
        o.put(KEY_TIMESTAMP, now)
        return o.toString()
    }

    /** [saved] (the setting from before the LED took over) with a new timestamp, or wallpaper colors if none was saved. */
    fun restoreJson(saved: String?, now: Long): String {
        val o = parse(saved) ?: JSONObject().put(KEY_SOURCE, "home_wallpaper").put(KEY_STYLE, "TONAL_SPOT")
        o.put(KEY_TIMESTAMP, now)
        return o.toString()
    }

    /** The seed in [json], null if it has none. */
    fun seedOf(json: String?): String? = parse(json)?.optString(KEY_PALETTE)?.takeIf { it.isNotEmpty() }

    private fun parse(json: String?): JSONObject? =
        json?.takeIf { it.isNotBlank() && it != "null" }?.let { runCatching { JSONObject(it) }.getOrNull() }
}
