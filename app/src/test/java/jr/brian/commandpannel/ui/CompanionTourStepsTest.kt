package jr.brian.commandpannel.ui

import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.components.GamepadButton
import jr.brian.commandpannel.ui.settings.RailGroup
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.ui.settings.TOUR_STEPS
import jr.brian.commandpannel.ui.settings.TourSpot
import jr.brian.commandpannel.ui.settings.WHATS_NEW_TOURS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the companion tour's step list against the grouped rail. */
class CompanionTourStepsTest {

    @Test
    fun `one step teaches the rail controls on a group header`() {
        val steps = TOUR_STEPS.filter { it.spot == TourSpot.RAIL_GROUP }
        assertEquals(1, steps.size)
        val step = steps.single()
        // Its section opens a group, so the header it spotlights is on screen.
        assertNotNull(step.section?.let(RailGroup::of))
        // A opens / closes, Y moves a group, Y moves a section.
        assertEquals(listOf(GamepadButton.A, GamepadButton.Y, GamepadButton.Y), step.controls.map { it.button })
    }

    @Test
    fun `the group step comes before the first step inside a group`() {
        val groupStep = TOUR_STEPS.indexOfFirst { it.spot == TourSpot.RAIL_GROUP }
        val firstGrouped = TOUR_STEPS.indexOfFirst { s -> s.section?.let(RailGroup::of) != null && s.spot != TourSpot.RAIL_GROUP }
        assertTrue(groupStep in 0 until firstGrouped)
    }

    @Test
    fun `every section step spotlights its own rail item`() {
        for (s in TOUR_STEPS) {
            val section = s.section ?: continue
            if (s.spot?.inPane == false && s.spot != TourSpot.RAIL && s.spot != TourSpot.RAIL_GROUP) {
                assertEquals(TourSpot.railItem(section), s.spot)
            }
        }
    }

    @Test
    fun `every section has an intro on its rail item`() {
        for (category in SettingsCategory.entries) {
            val intros = TOUR_STEPS.count { it.section == category && it.spot == TourSpot.railItem(category) }
            assertEquals("intro steps for $category", 1, intros)
        }
    }

    @Test
    fun `sections come in the rail's default order, each in one run`() {
        val railOrder = listOf(RailGroup.PINNED) + RailGroup.entries.flatMap { it.sections }
        // The rail and group steps sit on a section only to show the rail; skip them and the closing step.
        val runs = TOUR_STEPS
            .filter { it.spot != TourSpot.RAIL && it.spot != TourSpot.RAIL_GROUP && it.spot != TourSpot.TOUR_REPLAY }
            .mapNotNull { it.section }
            .fold(mutableListOf<SettingsCategory>()) { acc, c -> if (acc.lastOrNull() != c) acc += c; acc }
        assertEquals(railOrder, runs)
    }

    @Test
    fun `every pane spot is shown by some step`() {
        // BUILTIN_SELECTED is lit by the overlay onboarding's look follow, and ANIMATED_BACKGROUNDS by Appearance's
        // link to it (#61), not by a tour step; likewise the Swap Screens tile and nav button, by the Swap Screens
        // card's links, and the Replay Buffer switch, by its tile's gear (#158). A spot a what's-new tour shows (#62)
        // counts too.
        val shown = (TOUR_STEPS + WHATS_NEW_TOURS.values.flatten()).mapNotNull { it.spot }.toSet()
        val notTour = setOf(
            TourSpot.BUILTIN_SELECTED, TourSpot.ANIMATED_BACKGROUNDS,
            TourSpot.SWAP_SCREENS_TILE, TourSpot.SWAP_SCREENS_NAV_BUTTON, TourSpot.REPLAY_BUFFER_SWITCH,
        )
        val missing = TourSpot.entries.filter { it.inPane && it !in notTour && it !in shown }
        assertEquals(emptyList<TourSpot>(), missing)
    }

    @Test
    fun `Replay Studio leads the Replay part`() {
        val replay = TOUR_STEPS.filter { it.section == SettingsCategory.REPLAY && it.spot?.inPane == true }
        assertEquals(TourSpot.REPLAY_STUDIO, replay.first().spot)
    }

    @Test
    fun `new cards each have a step in their own section`() {
        val expected = mapOf(
            TourSpot.SHOW_NEW_DOTS to SettingsCategory.GENERAL,
            TourSpot.REPLAY_STUDIO to SettingsCategory.REPLAY,
            TourSpot.THORKBM to SettingsCategory.KEYBOARD,
            TourSpot.APP_DOCK_CARD to SettingsCategory.NAV_BAR,
        )
        for ((spot, section) in expected) {
            assertEquals(section, TOUR_STEPS.single { it.spot == spot }.section)
        }
    }

    @Test
    fun `the app dock step follows Quick Launch`() {
        // #109: the dock is the nav bar's second page, set up under Quick Launch in the same section.
        val quickLaunch = TOUR_STEPS.indexOfFirst { it.spot == TourSpot.QUICK_LAUNCH }
        val dock = TOUR_STEPS[quickLaunch + 1]
        assertEquals(TourSpot.APP_DOCK_CARD, dock.spot)
        assertEquals(R.string.settings_dock_header, dock.titleRes)
        assertEquals(R.string.tour_app_dock_body, dock.bodyRes)
    }

    @Test
    fun `ClusterTune steps use the main card, which shows before ClusterTune connects`() {
        // The per-app card only shows once ClusterTune connects, so no step points at it.
        val clusterTune = TOUR_STEPS.filter { it.section == SettingsCategory.CLUSTERTUNE && it.spot?.inPane == true }
        assertEquals(listOf(TourSpot.CLUSTERTUNE_SECTION), clusterTune.map { it.spot })
    }
}
