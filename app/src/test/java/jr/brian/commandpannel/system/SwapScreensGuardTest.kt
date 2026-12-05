package jr.brian.commandpannel.system

import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.ScreenSwapResult
import jr.brian.commandpannel.system.SwapScreensGuard.Message
import jr.brian.commandpannel.system.SwapScreensGuard.Refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwapScreensGuardTest {
    private fun refusal(
        root: Boolean = true,
        blank: Int = ScreenModePlan.NONE,
        vendor: Int = 0,
        present: Boolean = true,
        on: Boolean = true,
    ) = SwapScreensGuard.refusal(root, blank, vendor, present, on)

    @Test
    fun `dual, both screens on, with root, the press swaps`() {
        assertNull(refusal())
    }

    @Test
    fun `each guard turns the press down with its own reason`() {
        assertEquals(Refusal.NO_ROOT, refusal(root = false))
        assertEquals(Refusal.NO_BOTTOM_SCREEN, refusal(present = false, on = false))
        assertEquals(Refusal.BOTTOM_BLANKED, refusal(blank = ScreenModePlan.BLANK_BOTTOM))
        assertEquals(Refusal.SINGLE_SCREEN, refusal(blank = ScreenModePlan.BLANK_TOP))
        assertEquals(Refusal.SINGLE_SCREEN, refusal(vendor = 1))
        assertEquals(Refusal.BOTTOM_OFF, refusal(on = false))
    }

    @Test
    fun `root is checked first, then the bottom screen, then the mode, then the lid`() {
        assertEquals(Refusal.NO_ROOT, refusal(root = false, blank = ScreenModePlan.BLANK_BOTTOM, present = false))
        assertEquals(Refusal.NO_BOTTOM_SCREEN, refusal(blank = ScreenModePlan.BLANK_BOTTOM, present = false, on = false))
        assertEquals(Refusal.BOTTOM_BLANKED, refusal(blank = ScreenModePlan.BLANK_BOTTOM, on = false))
        assertEquals(Refusal.SINGLE_SCREEN, refusal(vendor = 2, on = false))
    }

    @Test
    fun `log names are distinct, for scripts`() {
        assertEquals(Refusal.entries.size, Refusal.entries.map { it.logName }.toSet().size)
        assertEquals("bottom_blanked", Refusal.BOTTOM_BLANKED.logName)
        assertEquals("single_screen", Refusal.SINGLE_SCREEN.logName)
    }

    @Test
    fun `grayed out without root or outside dual, not for the lid`() {
        assertFalse(SwapScreensGuard.grayedOut(rootAvailable = true, blankState = ScreenModePlan.NONE, vendorMode = 0))
        assertTrue(SwapScreensGuard.grayedOut(rootAvailable = false, blankState = ScreenModePlan.NONE, vendorMode = 0))
        assertTrue(SwapScreensGuard.grayedOut(rootAvailable = true, blankState = ScreenModePlan.BLANK_BOTTOM, vendorMode = 0))
        assertTrue(SwapScreensGuard.grayedOut(rootAvailable = true, blankState = ScreenModePlan.BLANK_TOP, vendorMode = 0))
        assertTrue(SwapScreensGuard.grayedOut(rootAvailable = true, blankState = ScreenModePlan.NONE, vendorMode = 1))
    }

    @Test
    fun `a swap that moved something says nothing`() {
        assertNull(SwapScreensGuard.messageFor(ScreenSwapResult.Swapped(355, 351)))
        assertNull(SwapScreensGuard.messageFor(ScreenSwapResult.MovedOne(351, 4, 0)))
    }

    @Test
    fun `nothing to swap, an excluded app and a failure each say why`() {
        assertEquals(Message.Text(R.string.msg_swap_screens_nothing, "nothing"), SwapScreensGuard.messageFor(ScreenSwapResult.NothingToSwap))
        assertEquals(
            Message.AboutApp(R.string.msg_swap_screens_excluded, "com.retroarch", "excluded"),
            SwapScreensGuard.messageFor(ScreenSwapResult.Excluded("com.retroarch")),
        )
        assertEquals(
            Message.Text(R.string.msg_swap_screens_failed, "failed"),
            SwapScreensGuard.messageFor(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_MOVE_FAILED)),
        )
        assertEquals(
            Message.Text(R.string.msg_swap_screens_failed, "failed"),
            SwapScreensGuard.messageFor(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_TASKS_UNREADABLE)),
        )
    }

    @Test
    fun `an engine that found no root or no bottom screen says the same as the guard`() {
        assertEquals(
            Message.Text(Refusal.NO_ROOT.messageRes, "no_root"),
            SwapScreensGuard.messageFor(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_ROOT)),
        )
        assertEquals(
            Message.Text(Refusal.NO_BOTTOM_SCREEN.messageRes, "no_bottom_screen"),
            SwapScreensGuard.messageFor(ScreenSwapResult.Unavailable(ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY)),
        )
    }

    @Test
    fun `the tile is a Tools action, off by default, at the end of a saved order`() {
        val id = QuickSettingTileId.fromKey("swap_screens")!!
        assertEquals(QuickSettingTileId.SWAP_SCREENS, id)
        assertEquals(TileCategory.TOOLS, id.category)
        assertEquals(TileInteraction.ACTION, id.interaction)
        assertFalse(id.defaultEnabled)
        assertFalse("swap_screens" in QuickSettingTileId.defaultEnabledKeys)
        // After the saved tiles (newer tiles, like Keyboard Switcher, come after it).
        assertTrue(QuickSettingTileId.orderedKeys("wifi,bluetooth").indexOf("swap_screens") > 1)
    }
}
