package jr.brian.commandpannel.ui

import jr.brian.commandpannel.ui.settings.NewBadgeState
import jr.brian.commandpannel.ui.settings.NewItem
import jr.brian.commandpannel.ui.settings.NewItems
import jr.brian.commandpannel.ui.settings.NewPlace
import jr.brian.commandpannel.ui.settings.RailGroup
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.ui.settings.SettingsCategory.KEYBOARD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers which "new" bubbles show: baseline, seen, and the roll-up from card to section to group. */
class NewBadgesTest {

    private val card = NewItem("card:thorkbm", 15, NewPlace.Card(KEYBOARD, NewItems.CARD_THORKBM))
    private val section = NewItem("section:keyboard", 15, NewPlace.Section(KEYBOARD))
    private val group = NewItem("group:extras", 15, NewPlace.Group(RailGroup.EXTRAS))
    private val items = listOf(card, section, group)

    private fun state(baseline: Int, seen: Set<String> = emptySet()) = NewBadgeState(baseline, seen, items)

    @Test
    fun `an upgrade from 14 shows this release's items, a fresh install shows none`() {
        assertEquals(14, NewBadgeState.firstBaseline(versionCode = 15, upgraded = true, items = items))
        assertEquals(15, NewBadgeState.firstBaseline(versionCode = 15, upgraded = false, items = items))
        // A dev build still on 14 doesn't show this release's items to a fresh install either.
        assertEquals(15, NewBadgeState.firstBaseline(versionCode = 14, upgraded = false, items = items))
        // A later fresh install (17) hides everything up to 17.
        assertEquals(17, NewBadgeState.firstBaseline(versionCode = 17, upgraded = false, items = items))
        assertTrue(state(14).isNew(card))
        assertFalse(state(15).isNew(card))
        assertFalse(NewBadgeState().groupNew(RailGroup.EXTRAS)) // not loaded yet: nothing shows
    }

    @Test
    fun `parents roll up and clear bottom-up`() {
        var s = state(14)
        assertTrue(s.cardNew(KEYBOARD, NewItems.CARD_THORKBM))
        assertTrue(s.sectionNew(KEYBOARD))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        assertFalse(s.groupNew(RailGroup.PANEL))

        // Focusing the section clears only its own item: the card in it is still new, so the section still shows.
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(KEYBOARD)))
        assertTrue(s.sectionNew(KEYBOARD))
        // Seeing the card clears the section.
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Card(KEYBOARD, NewItems.CARD_THORKBM)))
        assertFalse(s.sectionNew(KEYBOARD))
        // The group still has its own item until its header is focused.
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Group(RailGroup.EXTRAS)))
        assertFalse(s.groupNew(RailGroup.EXTRAS))
    }

    @Test
    fun `a parent whose children are all seen clears even if its header wasn't focused`() {
        val s = NewBadgeState(14, setOf("card:thorkbm", "section:keyboard"), listOf(card, section))
        assertFalse(s.groupNew(RailGroup.EXTRAS))
    }

    @Test
    fun `keysAt only returns unseen items at that exact place`() {
        val s = state(14, seen = setOf("section:keyboard"))
        assertEquals(emptySet<String>(), s.keysAt(NewPlace.Section(KEYBOARD)))
        assertEquals(setOf("card:thorkbm"), s.keysAt(NewPlace.Card(KEYBOARD, NewItems.CARD_THORKBM)))
        assertEquals(emptySet<String>(), state(15).keysAt(NewPlace.Group(RailGroup.EXTRAS)))
    }

    @Test
    fun `seen set round-trips`() {
        val seen = setOf("group:look", "card:thorkbm")
        assertEquals(seen, NewBadgeState.parseSeen(NewBadgeState.encodeSeen(seen)))
        assertEquals(emptySet<String>(), NewBadgeState.parseSeen(null))
        assertEquals(setOf("a"), NewBadgeState.parseSeen(" a, ,"))
    }

    @Test
    fun `every registry item points at a real group, section or card`() {
        val keys = NewItems.ALL.map { it.key }
        assertEquals("keys are unique", keys.distinct(), keys)
        for (item in NewItems.ALL) {
            when (val place = item.place) {
                is NewPlace.Group -> assertTrue(place.group in RailGroup.entries)
                // General is pinned outside groups; every other section must sit in a group to roll up.
                is NewPlace.Section -> assertTrue(place.section == SettingsCategory.GENERAL || RailGroup.of(place.section) != null)
                is NewPlace.Card -> assertTrue("${item.key} has no tagged card", place.card in NewItems.CARDS[place.section].orEmpty())
            }
            assertTrue("${item.key} must ship after 0.9.1 (14)", item.since > NewBadgeState.LEGACY_BASELINE)
        }
    }

    @Test
    fun `this release marks the grouped rail, Keyboard and the ThorKBM card`() {
        val s = NewBadgeState(baseline = 14)
        RailGroup.entries.forEach { assertTrue(it.name, s.groupNew(it)) }
        assertTrue(s.sectionNew(KEYBOARD))
        assertTrue(s.cardNew(KEYBOARD, NewItems.CARD_THORKBM))
        assertFalse(s.sectionNew(SettingsCategory.GENERAL))
    }

    @Test
    fun `the Keyboard tile row bubbles up through Tiles to Panel and clears bottom-up`() {
        var s = NewBadgeState(baseline = 14)
        val tile = NewPlace.Card(SettingsCategory.QUICK_TOGGLES, NewItems.CARD_KEYBOARD_TILE)
        assertEquals(NewItems.CARD_KEYBOARD_TILE, NewItems.TILE_CARDS["keyboard"])
        assertTrue(s.cardNew(SettingsCategory.QUICK_TOGGLES, NewItems.CARD_KEYBOARD_TILE))
        assertTrue(s.sectionNew(SettingsCategory.QUICK_TOGGLES))
        // Panel's own header item seen: still new while Tiles holds a new tile.
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Group(RailGroup.PANEL)))
        assertTrue(s.groupNew(RailGroup.PANEL))
        s = s.copy(seen = s.seen + s.keysAt(tile))
        assertFalse(s.sectionNew(SettingsCategory.QUICK_TOGGLES))
        // Nav Bar's only new item is the later app dock card: Panel clears once it's seen too.
        assertTrue(s.sectionNew(SettingsCategory.NAV_BAR))
        assertTrue(s.groupNew(RailGroup.PANEL))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Card(SettingsCategory.NAV_BAR, NewItems.CARD_APP_DOCK)))
        assertFalse(s.sectionNew(SettingsCategory.NAV_BAR))
        assertFalse(s.groupNew(RailGroup.PANEL))
    }

    @Test
    fun `0_10_0 users see only the Keyboard section's new toggles, which roll up to Keyboard and Extras`() {
        var s = NewBadgeState(baseline = 15)
        assertTrue(s.cardNew(KEYBOARD, NewItems.CARD_THORKBM_NAV))
        assertTrue(s.cardNew(KEYBOARD, NewItems.CARD_THORKBM_TILE))
        assertFalse(s.cardNew(KEYBOARD, NewItems.CARD_THORKBM)) // shipped in 15
        assertTrue(s.sectionNew(KEYBOARD))
        RailGroup.of(KEYBOARD)?.let { assertTrue(s.groupNew(it)) }
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Card(KEYBOARD, NewItems.CARD_THORKBM_NAV)) +
            s.keysAt(NewPlace.Card(KEYBOARD, NewItems.CARD_THORKBM_TILE)))
        assertFalse(s.sectionNew(KEYBOARD))
        // A fresh install of 16 shows neither.
        assertFalse(NewBadgeState(baseline = 16).sectionNew(KEYBOARD))
    }

    @Test
    fun `0_10_1 users see the Replay Studio card, which rolls up to Replay Buffer and Extras and clears bottom-up`() {
        val replay = SettingsCategory.REPLAY
        val studio = NewPlace.Card(replay, NewItems.CARD_REPLAY_STUDIO)
        assertEquals(17, NewItems.ALL.single { it.place == studio }.since)
        var s = NewBadgeState(baseline = 16)
        assertTrue(s.cardNew(replay, NewItems.CARD_REPLAY_STUDIO))
        assertTrue(s.sectionNew(replay))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        // Nothing older shows to someone on 0.10.1.
        assertFalse(s.sectionNew(KEYBOARD))
        s = s.copy(seen = s.seen + s.keysAt(studio))
        // "Play on the recorded screen" (#47) is new in the same release; the section clears once both are seen.
        val sourceScreen = NewPlace.Card(replay, NewItems.CARD_REPLAY_SOURCE_SCREEN)
        assertTrue(s.cardNew(replay, NewItems.CARD_REPLAY_SOURCE_SCREEN))
        assertTrue(s.sectionNew(replay))
        s = s.copy(seen = s.seen + s.keysAt(sourceScreen))
        // Clip auto-delete (#50) is new in the same release too; the section clears once it is seen as well.
        val autoDelete = NewPlace.Card(replay, NewItems.CARD_REPLAY_AUTO_DELETE)
        assertEquals(17, NewItems.ALL.single { it.place == autoDelete }.since)
        assertTrue(s.cardNew(replay, NewItems.CARD_REPLAY_AUTO_DELETE))
        assertTrue(s.sectionNew(replay))
        s = s.copy(seen = s.seen + s.keysAt(autoDelete))
        assertFalse(s.sectionNew(replay))
        // Extras still holds the later ClusterTune, System Shade and Per-app sections until they are seen.
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(SettingsCategory.CLUSTERTUNE)))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(SettingsCategory.SYSTEM_SHADE)))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(SettingsCategory.PER_APP)))
        assertFalse(s.groupNew(RailGroup.EXTRAS))
        // A fresh install of the Replay Studio release shows nothing from it.
        val upToStudio = NewItems.ALL.filter { it.since <= 17 }
        assertEquals(17, NewBadgeState.firstBaseline(versionCode = 16, upgraded = false, items = upToStudio))
        assertFalse(NewBadgeState(baseline = 17).sectionNew(replay))
    }

    @Test
    fun `0_15_1 users see the ClusterTune section and the app dock card, which roll up and clear bottom-up`() {
        val clusterTune = SettingsCategory.CLUSTERTUNE
        val navBar = SettingsCategory.NAV_BAR
        val dock = NewPlace.Card(navBar, NewItems.CARD_APP_DOCK)
        assertEquals(24, NewItems.ALL.single { it.place == NewPlace.Section(clusterTune) }.since)
        assertEquals(24, NewItems.ALL.single { it.place == dock }.since)
        var s = NewBadgeState(baseline = 23)
        // Nothing older shows to someone on 0.15.1.
        assertFalse(s.sectionNew(SettingsCategory.REPLAY))
        assertFalse(s.sectionNew(KEYBOARD))
        assertTrue(s.sectionNew(clusterTune))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        assertTrue(s.cardNew(navBar, NewItems.CARD_APP_DOCK))
        assertTrue(s.sectionNew(navBar))
        assertTrue(s.groupNew(RailGroup.PANEL))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(clusterTune)))
        assertFalse(s.sectionNew(clusterTune))
        // System Shade (#121) is new in the same release, so Extras clears once both are seen.
        val shade = SettingsCategory.SYSTEM_SHADE
        assertEquals(24, NewItems.ALL.single { it.place == NewPlace.Section(shade) }.since)
        assertTrue(s.sectionNew(shade))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(shade)))
        assertFalse(s.sectionNew(shade))
        // The later Per-app section (#160) keeps Extras new until it is seen too.
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(SettingsCategory.PER_APP)))
        assertFalse(s.groupNew(RailGroup.EXTRAS))
        // Focusing Nav Bar on the rail doesn't clear the card inside it.
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(navBar)))
        assertTrue(s.sectionNew(navBar))
        s = s.copy(seen = s.seen + s.keysAt(dock))
        assertFalse(s.sectionNew(navBar))
        assertFalse(s.groupNew(RailGroup.PANEL))
        // A fresh install of this release shows neither.
        val upToClusterTune = NewItems.ALL.filter { it.since <= 24 }
        assertEquals(24, NewBadgeState.firstBaseline(versionCode = 23, upgraded = false, items = upToClusterTune))
        assertFalse(NewBadgeState(baseline = 24).sectionNew(clusterTune))
        assertFalse(NewBadgeState(baseline = 24).sectionNew(navBar))
        assertFalse(NewBadgeState(baseline = 24).sectionNew(SettingsCategory.SYSTEM_SHADE))
    }

    @Test
    fun `0_17_1 users see the Per-app section, which rolls up to Extras and clears once seen`() {
        val perApp = SettingsCategory.PER_APP
        assertEquals(30, NewItems.ALL.single { it.place == NewPlace.Section(perApp) }.since)
        var s = NewBadgeState(baseline = 29)
        // Nothing older shows to someone on 0.17.1.
        assertFalse(s.sectionNew(KEYBOARD))
        assertFalse(s.sectionNew(SettingsCategory.CLUSTERTUNE))
        assertTrue(s.sectionNew(perApp))
        assertTrue(s.groupNew(RailGroup.EXTRAS))
        s = s.copy(seen = s.seen + s.keysAt(NewPlace.Section(perApp)))
        assertFalse(s.sectionNew(perApp))
        assertFalse(s.groupNew(RailGroup.EXTRAS))
        // A fresh install of this release doesn't show it.
        assertEquals(30, NewBadgeState.firstBaseline(versionCode = 29, upgraded = false))
        assertFalse(NewBadgeState(baseline = 30).sectionNew(perApp))
    }

    @Test
    fun `with Show New Dots off nothing is new anywhere, and nothing gets marked seen`() {
        val on = NewBadgeState(baseline = 14, seen = setOf("card:thorkbm"))
        val off = on.shown(showDots = false)
        for (item in NewItems.ALL) {
            assertFalse(item.key, off.isNew(item))
            assertEquals(item.key, emptySet<String>(), off.keysAt(item.place))
            when (val place = item.place) {
                is NewPlace.Group -> assertFalse(off.groupNew(place.group))
                is NewPlace.Section -> assertFalse(off.sectionNew(place.section))
                is NewPlace.Card -> {
                    assertFalse(off.cardNew(place.section, place.card))
                    assertFalse(off.sectionNew(place.section))
                }
            }
        }
        RailGroup.entries.forEach { assertFalse(it.name, off.groupNew(it)) }
        // The seen set is kept, so turning the dots back on shows only what's still unseen.
        assertEquals(on.seen, off.seen)
    }

    @Test
    fun `with Show New Dots on the state is unchanged`() {
        val on = NewBadgeState(baseline = 14, seen = setOf("card:thorkbm"))
        assertEquals(on, on.shown(showDots = true))
        assertFalse(on.shown(true).cardNew(KEYBOARD, NewItems.CARD_THORKBM))
        assertTrue(on.shown(true).sectionNew(KEYBOARD))
    }
}
