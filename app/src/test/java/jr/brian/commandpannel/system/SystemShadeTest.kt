package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemShadeTest {

    private val own = "jr.brian.commandpannel"

    private fun row(
        key: String,
        pkg: String = "com.app",
        time: Long = 0,
        title: String = "t",
        text: String = "",
        clearable: Boolean = true,
        group: String = key,
        summary: Boolean = false,
        media: Boolean = false,
        icon: String? = null,
    ) = ShadeNotification(
        key = key, packageName = pkg, appLabel = pkg, title = title, text = text, postTime = time,
        ongoing = !clearable, clearable = clearable, visibility = 0, smallIconId = icon,
        groupKey = group, isGroupSummary = summary, isMedia = media,
    )

    @Test fun sortsNewestFirstWithStableTies() {
        val out = ShadeNotifications.build(listOf(row("b", time = 5), row("a", time = 9), row("c", time = 5)), own)
        assertEquals(listOf("a", "b", "c"), out.map { it.key })
    }

    @Test fun dropsOwnPackageAndBlankRows() {
        val out = ShadeNotifications.build(
            listOf(row("mine", pkg = own), row("blank", title = " ", text = ""), row("textOnly", title = "", text = "hi")),
            own,
        )
        assertEquals(listOf("textOnly"), out.map { it.key })
    }

    @Test fun collapsesSummaryWithChildrenButKeepsLoneSummary() {
        val out = ShadeNotifications.build(
            listOf(
                row("sum", group = "g", summary = true, time = 10),
                row("c1", group = "g", time = 3),
                row("c2", group = "g", time = 4),
                row("lone", group = "h", summary = true, time = 1),
            ),
            own,
        )
        assertEquals(listOf("c2", "c1", "lone"), out.map { it.key })
    }

    @Test fun mediaNotificationHiddenOnlyForTheMediaCardsApp() {
        val rows = listOf(row("m1", pkg = "music", media = true), row("m2", pkg = "video", media = true), row("n", pkg = "music"))
        assertEquals(setOf("m2", "n"), ShadeNotifications.build(rows, own, mediaPackage = "music").map { it.key }.toSet())
        assertEquals(3, ShadeNotifications.build(rows, own, mediaPackage = null).size)
    }

    @Test fun capsTheListAndDropsDuplicates() {
        val rows = (1..80).map { row("k$it", time = it.toLong()) } + row("k80", time = 80)
        val out = ShadeNotifications.build(rows, own, max = 50)
        assertEquals(50, out.size)
        assertEquals("k80", out.first().key)
        assertEquals("k31", out.last().key)
    }

    @Test fun clearableKeysAndImageIds() {
        val shown = listOf(row("a", icon = "s:a@1"), row("b", clearable = false, icon = "s:b@1"))
        assertEquals(listOf("a"), ShadeNotifications.clearableKeys(shown))
        assertEquals(setOf("s:a@1", "s:b@1"), ShadeNotifications.imageIds(shown))
        assertTrue(SystemShadeUiState(notifications = shown).anyClearable)
        assertFalse(SystemShadeUiState(notifications = shown.drop(1)).anyClearable)
    }

    @Test fun iconIdChangesWithEachPost() {
        assertNotEquals(ShadeNotifications.iconId("s", "k", 1), ShadeNotifications.iconId("s", "k", 2))
    }

    @Test fun mediaPickPrefersPlaying() {
        val c = listOf(
            ShadeMediaPick.Candidate("paused", ShadeMediaPick.STATE_PAUSED, true),
            ShadeMediaPick.Candidate("playing", ShadeMediaPick.STATE_PLAYING, true),
        )
        assertEquals(1, ShadeMediaPick.pick(c, own))
    }

    @Test fun mediaPickFallsBackToPausedWithTrack() {
        val c = listOf(
            ShadeMediaPick.Candidate("stopped", ShadeMediaPick.STATE_STOPPED, true),
            ShadeMediaPick.Candidate("noTrack", ShadeMediaPick.STATE_PAUSED, false),
            ShadeMediaPick.Candidate("paused", ShadeMediaPick.STATE_PAUSED, true),
        )
        assertEquals(2, ShadeMediaPick.pick(c, own))
    }

    @Test fun mediaPickSkipsOwnAndEmpty() {
        assertNull(ShadeMediaPick.pick(emptyList(), own))
        assertNull(ShadeMediaPick.pick(listOf(ShadeMediaPick.Candidate(own, ShadeMediaPick.STATE_PLAYING, true)), own))
        assertNull(ShadeMediaPick.pick(listOf(ShadeMediaPick.Candidate("x", ShadeMediaPick.STATE_ERROR, true)), own))
    }

    @Test fun playingStatesAndTransportActions() {
        assertTrue(ShadeMediaPick.isPlaying(ShadeMediaPick.STATE_BUFFERING))
        assertFalse(ShadeMediaPick.isPlaying(ShadeMediaPick.STATE_PAUSED))
        assertFalse(ShadeMediaPick.isPlaying(null))
        assertTrue(ShadeMediaPick.canPrevious(null))
        assertTrue(ShadeMediaPick.canNext(32L))
        assertFalse(ShadeMediaPick.canPrevious(32L))
        assertTrue(ShadeMediaPick.canPrevious(16L))
    }

    @Test fun rebindsOnlyWhenOnAllowedAndUnbound() {
        val g = ShadeAccess.GRANTED
        assertTrue(ShadeRebind.shouldRebind(true, g, connected = false, snoozed = false, now = 0, lastRequestAt = null))
        assertFalse(ShadeRebind.shouldRebind(false, g, connected = false, snoozed = true, now = 0, lastRequestAt = null))
        assertFalse(ShadeRebind.shouldRebind(true, g, connected = true, snoozed = false, now = 0, lastRequestAt = null))
        for (a in listOf(ShadeAccess.UNKNOWN, ShadeAccess.MISSING, ShadeAccess.REVOKED, ShadeAccess.NO_ROOT)) {
            assertFalse(ShadeRebind.shouldRebind(true, a, connected = false, snoozed = true, now = 0, lastRequestAt = null))
        }
    }

    @Test fun rebindsAConnectedListenerThatWasSnoozed() {
        val g = ShadeAccess.GRANTED
        assertTrue(ShadeRebind.shouldRebind(true, g, connected = true, snoozed = true, now = 0, lastRequestAt = null))
    }

    @Test fun rebindIsThrottledWhileStillUnbound() {
        val g = ShadeAccess.GRANTED
        val gap = ShadeRebind.MIN_INTERVAL_MS
        assertFalse(ShadeRebind.shouldRebind(true, g, false, false, now = 1_000 + gap - 1, lastRequestAt = 1_000))
        assertTrue(ShadeRebind.shouldRebind(true, g, false, false, now = 1_000 + gap, lastRequestAt = 1_000))
    }

    @Test fun artIdFollowsTrackAndSize() {
        val a = ShadeMediaPick.artId("p", "song", "band", 100, 100)
        assertNotEquals(a, ShadeMediaPick.artId("p", "song", "band", 512, 512))
        assertNotEquals(a, ShadeMediaPick.artId("p", "other", "band", 100, 100))
    }
}
