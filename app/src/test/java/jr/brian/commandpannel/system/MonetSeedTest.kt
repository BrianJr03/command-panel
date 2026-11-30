package jr.brian.commandpannel.system

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MonetSeedTest {

    private val stock = """{"_applied_timestamp":1,"android.theme.customization.color_index":"7",""" +
        """"android.theme.customization.system_palette":"F5ACFB","android.theme.customization.accent_color":"F5ACFB",""" +
        """"android.theme.customization.color_source":"preset","android.theme.customization.theme_style":"RAINBOW"}"""

    @Test
    fun hexIsSixUppercaseDigitsWithoutAlpha() {
        assertEquals("00BAF8", MonetSeed.hex(0xFF00BAF8.toInt()))
        assertEquals("ABCDEF", MonetSeed.hex(0x00ABCDEF))
    }

    @Test
    fun offOrNearBlackLedIsNotUsable() {
        assertFalse(MonetSeed.usable(0))
        assertFalse(MonetSeed.usable(0xFF101010.toInt()))
        assertTrue(MonetSeed.usable(0xFF00BAF8.toInt()))
    }

    @Test
    fun seedKeepsTheStyleAndDropsTheSwatchIndex() {
        val o = JSONObject(MonetSeed.seedJson(stock, 0xFF00BAF8.toInt(), 42L))
        assertEquals("00BAF8", o.getString(MonetSeed.KEY_PALETTE))
        assertEquals("00BAF8", o.getString(MonetSeed.KEY_ACCENT))
        assertEquals("preset", o.getString(MonetSeed.KEY_SOURCE))
        assertEquals("RAINBOW", o.getString(MonetSeed.KEY_STYLE))
        assertEquals(42L, o.getLong(MonetSeed.KEY_TIMESTAMP))
        assertFalse(o.has(MonetSeed.KEY_INDEX))
    }

    @Test
    fun seedWithoutStockDefaultsToTonalSpot() {
        for (raw in listOf(null, "", "null", "not json")) {
            val o = JSONObject(MonetSeed.seedJson(raw, 0xFF112233.toInt(), 1L))
            assertEquals("TONAL_SPOT", o.getString(MonetSeed.KEY_STYLE))
            assertEquals("112233", o.getString(MonetSeed.KEY_PALETTE))
        }
    }

    @Test
    fun restorePutsTheSavedSettingBackWithANewTimestamp() {
        val o = JSONObject(MonetSeed.restoreJson(stock, 99L))
        assertEquals("F5ACFB", o.getString(MonetSeed.KEY_PALETTE))
        assertEquals("7", o.getString(MonetSeed.KEY_INDEX))
        assertEquals(99L, o.getLong(MonetSeed.KEY_TIMESTAMP))
    }

    @Test
    fun restoreWithoutSavedSettingGoesBackToWallpaperColors() {
        val o = JSONObject(MonetSeed.restoreJson(null, 5L))
        assertEquals("home_wallpaper", o.getString(MonetSeed.KEY_SOURCE))
        assertFalse(o.has(MonetSeed.KEY_PALETTE))
    }

    @Test
    fun seedOfReadsThePalette() {
        assertEquals("F5ACFB", MonetSeed.seedOf(stock))
        assertNull(MonetSeed.seedOf(null))
        assertNull(MonetSeed.seedOf("{}"))
    }
}
