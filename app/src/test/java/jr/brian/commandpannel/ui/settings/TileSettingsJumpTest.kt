package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.system.TileCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the Tiles rows' gear (#158): which tiles get one, where it jumps, and when it shows. */
class TileSettingsJumpTest {

    private val expected = mapOf(
        QuickSettingTileId.KEYBOARD to PaneJump(SettingsCategory.KEYBOARD, TourSpot.THORKBM),
        QuickSettingTileId.KEYBOARD_SWITCHER to PaneJump(SettingsCategory.KEYBOARD, TourSpot.PER_APP_KEYBOARD),
        QuickSettingTileId.REPLAY_BUFFER to PaneJump(SettingsCategory.REPLAY, TourSpot.REPLAY_BUFFER_SWITCH),
        QuickSettingTileId.REPLAY_STUDIO to PaneJump(SettingsCategory.REPLAY, TourSpot.REPLAY_STUDIO),
        QuickSettingTileId.CLUSTER_TUNE to PaneJump(SettingsCategory.CLUSTERTUNE, TourSpot.CLUSTERTUNE_SECTION),
        QuickSettingTileId.SWAP_SCREENS to PaneJump(SettingsCategory.GENERAL, TourSpot.SWAP_SCREENS_EXCLUDED),
        QuickSettingTileId.BACKGROUND_IMAGE to PaneJump(SettingsCategory.APPEARANCE, TourSpot.BACKGROUND_IMAGE),
    )

    @Test
    fun `tiles with their own settings jump there`() {
        for ((tile, jump) in expected) assertEquals("$tile", jump, tileSettingsJump(tile))
    }

    @Test
    fun `every other tile has no gear`() {
        for (tile in QuickSettingTileId.entries - expected.keys) assertNull("$tile", tileSettingsJump(tile))
    }

    @Test
    fun `stock, Android and LED tiles have no gear`() {
        val none = QuickSettingTileId.entries.filter { it.category == TileCategory.STOCK || it.category == TileCategory.ANDROID } +
            listOf(QuickSettingTileId.AMBIENT_LED, QuickSettingTileId.STICK_LED)
        for (tile in none) assertNull("$tile", tileSettingsJump(tile))
    }

    @Test
    fun `jumps land in the pane of another section`() {
        for (jump in expected.values) {
            assertTrue("${jump.spot}", jump.spot.inPane)
            assertNotEquals(SettingsCategory.QUICK_TOGGLES, jump.section)
        }
    }

    @Test
    fun `a spot the tour shows is shown in the section the gear opens`() {
        val steps = TOUR_STEPS + WHATS_NEW_TOURS.values.flatten()
        for (jump in expected.values) {
            for (step in steps.filter { it.spot == jump.spot }) assertEquals("${jump.spot}", jump.section, step.section)
        }
    }

    @Test
    fun `the gear shows only while its row or the gear has focus`() {
        assertFalse(tileGearVisible(rowFocused = false, gearFocused = false))
        assertTrue(tileGearVisible(rowFocused = true, gearFocused = false))
        assertTrue(tileGearVisible(rowFocused = false, gearFocused = true))
        assertTrue(tileGearVisible(rowFocused = true, gearFocused = true))
    }
}
