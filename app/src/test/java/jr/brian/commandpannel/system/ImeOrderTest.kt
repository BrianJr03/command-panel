package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.ImeSwitcher.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class ImeOrderTest {
    private val gboard = "com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME"
    private val aosp = "com.android.inputmethod.latin/.LatinIME"
    private val thorkbm = "jr.brian.thorkbm/.ime.ThorImeService"

    @Test
    fun `next goes to the keyboard after the current one`() {
        assertEquals(aosp, ImeOrder.next(listOf(gboard, aosp, thorkbm), gboard))
        assertEquals(thorkbm, ImeOrder.next(listOf(gboard, aosp, thorkbm), aosp))
    }

    @Test
    fun `next wraps around from the last keyboard to the first`() {
        assertEquals(gboard, ImeOrder.next(listOf(gboard, aosp, thorkbm), thorkbm))
        assertEquals(gboard, ImeOrder.next(listOf(gboard, aosp), aosp))
    }

    @Test
    fun `a current keyboard that isn't enabled goes to the first one`() {
        assertEquals(gboard, ImeOrder.next(listOf(gboard, aosp), thorkbm))
        assertEquals(gboard, ImeOrder.next(listOf(gboard, aosp), null))
        assertEquals(gboard, ImeOrder.next(listOf(gboard), aosp))
    }

    @Test
    fun `a single keyboard has nothing to switch to`() {
        assertNull(ImeOrder.next(listOf(gboard), gboard))
        assertNull(ImeOrder.next(emptyList(), gboard))
        assertNull(ImeOrder.next(emptyList(), null))
    }

    @Test
    fun `order follows the setting, with subtypes dropped`() {
        val setting = "$aosp;1891618174:$gboard;-921088104;529847764:$thorkbm"
        assertEquals(listOf(aosp, gboard, thorkbm), ImeOrder.order(setting, listOf(gboard, aosp, thorkbm)))
    }

    @Test
    fun `order skips keyboards that are gone`() {
        val setting = "$aosp:$gboard:$thorkbm"
        assertEquals(listOf(aosp, thorkbm), ImeOrder.order(setting, listOf(thorkbm, aosp)))
        // Gone keyboards are skipped when cycling too: from aosp, gboard (uninstalled) is passed over.
        assertEquals(thorkbm, ImeOrder.next(ImeOrder.order(setting, listOf(thorkbm, aosp)), aosp))
    }

    @Test
    fun `order puts enabled keyboards the setting misses at the end`() {
        assertEquals(listOf(aosp, gboard), ImeOrder.order(aosp, listOf(gboard, aosp)))
        assertEquals(listOf(gboard, aosp), ImeOrder.order(null, listOf(gboard, aosp)))
        assertEquals(listOf(gboard, aosp), ImeOrder.order("", listOf(gboard, aosp, gboard)))
    }

    @Test
    fun `refusal checks the permission first, then the keyboard count`() {
        assertEquals(Refusal.NO_PERMISSION, ImeOrder.refusal(canWrite = false, enabledCount = 1))
        assertEquals(Refusal.NO_PERMISSION, ImeOrder.refusal(canWrite = false, enabledCount = 3))
        assertEquals(Refusal.ONE_KEYBOARD, ImeOrder.refusal(canWrite = true, enabledCount = 1))
        assertEquals(Refusal.ONE_KEYBOARD, ImeOrder.refusal(canWrite = true, enabledCount = 0))
        assertNull(ImeOrder.refusal(canWrite = true, enabledCount = 2))
    }

    @Test
    fun `the tile is a Tools tile, off by default, and a saved order gets it at the end`() {
        val id = QuickSettingTileId.fromKey("keyboard_switcher")!!
        assertEquals(QuickSettingTileId.KEYBOARD_SWITCHER, id)
        assertEquals(TileCategory.TOOLS, id.category)
        assertFalse("keyboard_switcher" in QuickSettingTileId.defaultEnabledKeys)
        assertEquals("keyboard_switcher", QuickSettingTileId.orderedKeys("wifi,bluetooth").last())
        // It doesn't replace the ThorKBM Keyboard tile.
        assertEquals(QuickSettingTileId.KEYBOARD, QuickSettingTileId.fromKey("keyboard"))
    }
}
