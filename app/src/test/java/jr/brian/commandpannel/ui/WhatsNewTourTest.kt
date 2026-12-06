package jr.brian.commandpannel.ui

import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.update.UpdateChecker
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.ui.settings.TOUR_STEPS
import jr.brian.commandpannel.ui.settings.TourSpot
import jr.brian.commandpannel.ui.settings.WHATS_NEW_TOURS
import jr.brian.commandpannel.ui.settings.WHATS_NEW_TOUR_VERSION
import jr.brian.commandpannel.ui.settings.tourBackStep
import jr.brian.commandpannel.ui.settings.tourNextStep
import jr.brian.commandpannel.ui.settings.tourStepsFor
import jr.brian.commandpannel.ui.settings.whatsNewTourFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the what's-new tours (#62) and running the tour over any list of steps. */
class WhatsNewTourTest {

    @Test
    fun `the pinned version has a what's new tour`() {
        assertNotNull(whatsNewTourFor(WHATS_NEW_TOUR_VERSION))
    }

    @Test
    fun `a version without steps gets no tour, so the dialog shows no Tour button`() {
        assertNull(whatsNewTourFor("0.0.1"))
        assertNull(whatsNewTourFor(""))
    }

    @Test
    fun `every what's new tour opens with its version and ends with the done step`() {
        for ((version, steps) in WHATS_NEW_TOURS) {
            assertTrue(steps.size >= 3)
            val first = steps.first()
            assertEquals(R.string.whats_new_title, first.titleRes)
            assertEquals(version, first.titleArg)
            assertNull(first.spot)
            assertEquals(R.string.tour_whats_new_done_title, steps.last().titleRes)
            assertNull(steps.last().spot)
        }
    }

    @Test
    fun `the pinned version is the newest tour`() {
        // "Ship it" pins the newest list to the shipped version; older releases keep their own keys.
        for (version in WHATS_NEW_TOURS.keys - WHATS_NEW_TOUR_VERSION) {
            assertTrue("$WHATS_NEW_TOUR_VERSION after $version", UpdateChecker.isNewer(WHATS_NEW_TOUR_VERSION, version))
        }
    }

    @Test
    fun `the pinned tour covers its notes`() {
        val steps = whatsNewTourFor(WHATS_NEW_TOUR_VERSION)!!
        // Intro, Per-app keyboard and refresh rate, the tile gear, the Keyboard Switcher tile (text only), done.
        assertEquals(6, steps.size)
        val perApp = steps.filter { it.section == SettingsCategory.PER_APP }
        assertEquals(listOf(TourSpot.PER_APP_KEYBOARD, TourSpot.PER_APP_REFRESH), perApp.map { it.spot })
        val gear = steps.single { it.spot == TourSpot.TILE_PICKER }
        assertEquals(SettingsCategory.QUICK_TOGGLES, gear.section)
        val switcher = steps.single { it.titleRes == R.string.tile_name_keyboard_switcher }
        assertNull(switcher.spot)
    }

    @Test
    fun `the 0_17_1 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.17.1")!!
        // Intro, Replay Buffer's sharper clips, frame rate and fill status, fixes, done.
        assertEquals(6, steps.size)
        val replay = steps.filter { it.spot == TourSpot.REPLAY }
        assertEquals(3, replay.size)
        assertTrue(replay.all { it.section == SettingsCategory.REPLAY })
        assertEquals(R.string.settings_replay_fps_title, replay[1].titleRes)
    }

    @Test
    fun `the 0_17_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.17.0")!!
        // Intro, the Swap Screens tile, button and apps that stay put, General's headings, fixes, done.
        assertEquals(7, steps.size)
        val tile = steps.single { it.spot == TourSpot.SWAP_SCREENS_TILE }
        assertEquals(SettingsCategory.QUICK_TOGGLES, tile.section)
        val button = steps.single { it.spot == TourSpot.SWAP_SCREENS_NAV_BUTTON }
        assertEquals(SettingsCategory.NAV_BAR, button.section)
        val excluded = steps.single { it.spot == TourSpot.SWAP_SCREENS_EXCLUDED }
        assertEquals(SettingsCategory.GENERAL, excluded.section)
    }

    @Test
    fun `the 0_16_3 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.16.3")!!
        // Intro, the Crash reports card at the bottom of General, done.
        assertEquals(3, steps.size)
        val crash = steps.single { it.titleRes == R.string.settings_crash_title }
        assertEquals(SettingsCategory.GENERAL, crash.section)
        assertEquals(TourSpot.CRASH_REPORTS, crash.spot)
    }

    @Test
    fun `the 0_16_2 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.16.2")!!
        // Intro, the In-game FPS switch in General, done.
        assertEquals(3, steps.size)
        val fps = steps.single { it.titleRes == R.string.settings_task_fps }
        assertEquals(SettingsCategory.GENERAL, fps.section)
        assertEquals(TourSpot.OVERLAY_EXTRAS, fps.spot)
    }

    @Test
    fun `the 0_16_1 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.16.1")!!
        // Intro, the memory work (a text step), the Replay Buffer Performance card, the Diagnostics report, done.
        assertEquals(5, steps.size)
        assertEquals(SettingsCategory.DIAGNOSTICS, steps.single { it.spot == TourSpot.PRIVILEGED }.section)
        assertNull(steps.single { it.titleRes == R.string.tour_new_memory_v0161_title }.spot)
        assertEquals(SettingsCategory.REPLAY, steps.single { it.spot == TourSpot.REPLAY }.section)
    }

    @Test
    fun `the 0_16_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.16.0")!!
        // Intro, System Shade section and panel page, ClusterTune setup, page, limits, per-app, app dock, system colors,
        // fixes, done.
        assertEquals(11, steps.size)
        assertEquals(SettingsCategory.SYSTEM_SHADE, steps.single { it.spot == TourSpot.SYSTEM_SHADE_SECTION }.section)
        val clusterTune = steps.filter { it.spot == TourSpot.CLUSTERTUNE_SECTION }
        assertEquals(2, clusterTune.size)
        assertTrue(clusterTune.all { it.section == SettingsCategory.CLUSTERTUNE })
        assertEquals(SettingsCategory.NAV_BAR, steps.single { it.spot == TourSpot.APP_DOCK_CARD }.section)
        assertEquals(SettingsCategory.APPEARANCE, steps.single { it.spot == TourSpot.SYSTEM_COLORS }.section)
        // The panel page, its limits and the fixes happen on the panel (or in the background): text steps.
        for (title in listOf(
            R.string.tour_new_system_shade_panel_title,
            R.string.tour_new_clustertune_page_title,
            R.string.tour_new_clustertune_limits_title,
            R.string.tour_new_fixes_v016_title,
        )) {
            assertNull(steps.single { it.titleRes == title }.spot)
        }
    }

    @Test
    fun `the 0_15_1 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.15.1")!!
        // Both sleep fixes are automatic, with nothing to spotlight, so they're text steps.
        assertTrue(steps.any { it.titleRes == R.string.tour_new_replay_sleep_title && it.spot == null })
        assertTrue(steps.any { it.titleRes == R.string.tour_new_panel_sleep_title && it.spot == null })
    }

    @Test
    fun `the 0_15_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.15.0")!!
        // The Jarn fonts change is in Jarn and the shared theme, so it's a text step.
        assertTrue(steps.any { it.titleRes == R.string.tour_new_jarn_fonts_title && it.spot == null })
    }

    @Test
    fun `the 0_14_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.14.0")!!
        // Media Controls in General, then text steps for the Jarn colors and the panel fixes.
        assertEquals(SettingsCategory.GENERAL, steps.single { it.spot == TourSpot.OVERLAY_EXTRAS }.section)
        assertTrue(steps.any { it.titleRes == R.string.tour_new_jarn_colors_title && it.spot == null })
        assertTrue(steps.any { it.titleRes == R.string.tour_new_fixes_v014_title && it.spot == null })
    }

    @Test
    fun `the 0_13_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.13.0")!!
        // Gradients and Gradient Studio, Performance, SD card clips, then two text steps for the panel and fixes.
        assertEquals(2, steps.count { it.spot == TourSpot.GRADIENTS && it.section == SettingsCategory.APPEARANCE })
        assertEquals(SettingsCategory.EXPERIMENTAL, steps.single { it.spot == TourSpot.ANIMATED_BACKGROUNDS }.section)
        assertEquals(SettingsCategory.REPLAY, steps.single { it.spot == TourSpot.REPLAY }.section)
        assertTrue(steps.any { it.titleRes == R.string.tour_new_background_tile_title && it.spot == null })
        assertTrue(steps.any { it.titleRes == R.string.tour_new_fixes_title && it.spot == null })
    }

    @Test
    fun `the 0_12_0 tour still covers its notes`() {
        val steps = whatsNewTourFor("0.12.0")!!
        // Fan slider (panel only, text step), background image, animated backgrounds, the tile.
        assertTrue(steps.any { it.titleRes == R.string.tour_new_fan_speed_title && it.spot == null })
        assertEquals(SettingsCategory.APPEARANCE, steps.single { it.spot == TourSpot.BACKGROUND_IMAGE }.section)
        assertEquals(SettingsCategory.EXPERIMENTAL, steps.single { it.spot == TourSpot.ANIMATED_BACKGROUNDS }.section)
        assertEquals(SettingsCategory.QUICK_TOGGLES, steps.single { it.spot == TourSpot.TILE_PICKER }.section)
    }

    @Test
    fun `pane spots in a what's new tour name their section`() {
        for (steps in WHATS_NEW_TOURS.values) for (s in steps) {
            if (s.spot?.inPane == true) assertNotNull(s.section)
        }
    }

    @Test
    fun `the full tour runs when no what's new tour is active`() {
        assertSame(TOUR_STEPS, tourStepsFor(null))
        assertSame(TOUR_STEPS, tourStepsFor("0.0.1"))
        assertSame(WHATS_NEW_TOURS.getValue(WHATS_NEW_TOUR_VERSION), tourStepsFor(WHATS_NEW_TOUR_VERSION))
    }

    @Test
    fun `next walks a given list to its end`() {
        for (steps in listOf(TOUR_STEPS, tourStepsFor(WHATS_NEW_TOUR_VERSION))) {
            var step: Int? = 0
            var visited = 0
            while (step != null) {
                visited++
                step = tourNextStep(step, steps.size)
            }
            assertEquals(steps.size, visited)
        }
    }

    @Test
    fun `back leaves the tour from its first step`() {
        assertNull(tourBackStep(0))
        assertEquals(0, tourBackStep(1))
        assertEquals(4, tourBackStep(5))
    }

    @Test
    fun `the full tour is unchanged by the what's new tours`() {
        assertTrue(TOUR_STEPS.none { it.spot == TourSpot.BACKGROUND_IMAGE })
        assertEquals(R.string.tour_welcome_title, TOUR_STEPS.first().titleRes)
        assertEquals(TourSpot.TOUR_REPLAY, TOUR_STEPS.last().spot)
    }
}
