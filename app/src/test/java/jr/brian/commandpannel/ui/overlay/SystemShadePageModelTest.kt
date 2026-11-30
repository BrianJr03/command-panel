package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ShadeAccess
import jr.brian.commandpannel.system.ShadeMedia
import jr.brian.commandpannel.system.ShadeNotification
import jr.brian.commandpannel.system.SystemShadeUiState
import jr.brian.commandpannel.ui.overlay.SystemShadePageModel.VISIBILITY_PRIVATE
import jr.brian.commandpannel.ui.overlay.SystemShadePageModel.VISIBILITY_PUBLIC
import jr.brian.commandpannel.ui.overlay.SystemShadePageModel.VISIBILITY_SECRET
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemShadePageModelTest {

    private fun note(key: String, visibility: Int = VISIBILITY_PUBLIC, clearable: Boolean = true) = ShadeNotification(
        key = key, packageName = "pkg.$key", appLabel = key, title = "Title $key", text = "Text $key",
        postTime = 0L, ongoing = !clearable, clearable = clearable, visibility = visibility,
    )

    private val media = ShadeMedia("music", "Music", "Song", "Artist")

    private fun shade(
        notificationsOn: Boolean = true,
        mediaOn: Boolean = true,
        access: ShadeAccess = ShadeAccess.GRANTED,
        notifications: List<ShadeNotification> = emptyList(),
        media: ShadeMedia? = null,
    ) = SystemShadeUiState(
        enabled = true, notificationsOn = notificationsOn, mediaOn = mediaOn, access = access,
        notifications = notifications, media = media,
    )

    private fun body(s: SystemShadeUiState, locked: Boolean = false) =
        SystemShadePageModel.body(s, SystemShadePageModel.rows(s.notifications, locked))

    // ---- sections ----

    @Test
    fun `media shows only while its switch is on and something plays`() {
        assertTrue(SystemShadePageModel.showMedia(shade(media = media)))
        assertFalse(SystemShadePageModel.showMedia(shade(media = null)))
        assertFalse(SystemShadePageModel.showMedia(shade(mediaOn = false, media = media)))
    }

    @Test
    fun `notifications list while there are rows`() {
        assertEquals(ShadeBody.LIST, body(shade(notifications = listOf(note("a")))))
    }

    @Test
    fun `no rows is the empty state`() {
        assertEquals(ShadeBody.EMPTY, body(shade()))
    }

    @Test
    fun `notifications off shows no list, even with access missing only when media is off too`() {
        assertEquals(ShadeBody.NONE, body(shade(notificationsOn = false, notifications = listOf(note("a")))))
        assertEquals(ShadeBody.BOTH_OFF, body(shade(notificationsOn = false, mediaOn = false)))
        assertEquals(ShadeBody.BOTH_OFF, body(shade(notificationsOn = false, mediaOn = false, access = ShadeAccess.MISSING)))
    }

    @Test
    fun `missing access points to the settings whichever switch is on`() {
        for (access in listOf(ShadeAccess.MISSING, ShadeAccess.REVOKED, ShadeAccess.NO_ROOT)) {
            assertEquals(ShadeBody.ACCESS, body(shade(access = access)))
            assertEquals(ShadeBody.ACCESS, body(shade(notificationsOn = false, access = access)))
        }
    }

    @Test
    fun `unknown access shows nothing yet`() {
        assertEquals(ShadeBody.NONE, body(shade(access = ShadeAccess.UNKNOWN)))
    }

    // ---- private content ----

    @Test
    fun `unlocked shows everything`() {
        val all = listOf(note("a"), note("p", VISIBILITY_PRIVATE), note("s", VISIBILITY_SECRET))
        val rows = SystemShadePageModel.rows(all, locked = false)
        assertEquals(listOf("a", "p", "s"), rows.map { it.notification.key })
        assertTrue(rows.none { it.hidden })
    }

    @Test
    fun `locked hides private contents and leaves out secret ones`() {
        val all = listOf(note("a"), note("p", VISIBILITY_PRIVATE), note("s", VISIBILITY_SECRET))
        val rows = SystemShadePageModel.rows(all, locked = true)
        assertEquals(listOf("a", "p"), rows.map { it.notification.key })
        assertEquals(listOf(false, true), rows.map { it.hidden })
    }

    @Test
    fun `only secret notifications while locked is the empty state`() {
        assertEquals(ShadeBody.EMPTY, body(shade(notifications = listOf(note("s", VISIBILITY_SECRET))), locked = true))
    }

    // ---- Clear all ----

    @Test
    fun `clear all shows while a listed row can be cleared`() {
        val s = shade(notifications = listOf(note("a", clearable = false), note("b")))
        val rows = SystemShadePageModel.rows(s.notifications, false)
        assertTrue(SystemShadePageModel.showClearAll(SystemShadePageModel.body(s, rows), rows))
    }

    @Test
    fun `clear all hides with only ongoing rows or no list`() {
        val ongoing = SystemShadePageModel.rows(listOf(note("a", clearable = false)), false)
        assertFalse(SystemShadePageModel.showClearAll(ShadeBody.LIST, ongoing))
        assertFalse(SystemShadePageModel.showClearAll(ShadeBody.EMPTY, emptyList()))
    }

    // ---- the "Ongoing" accordion (#124) ----

    @Test
    fun `rows that can't be dismissed fold under the header, each half keeping its order`() {
        val all = listOf(note("a"), note("o1", clearable = false), note("b"), note("o2", clearable = false))
        val s = SystemShadePageModel.sections(SystemShadePageModel.rows(all, false), expanded = false)
        assertEquals(listOf("a", "b"), s.clearable.map { it.notification.key })
        assertEquals(listOf("o1", "o2"), s.ongoing.map { it.notification.key })
        assertTrue(s.showOngoingHeader)
    }

    @Test
    fun `collapsed shows no folded rows, expanded shows them all`() {
        val rows = SystemShadePageModel.rows(listOf(note("a"), note("o", clearable = false)), false)
        assertTrue(SystemShadePageModel.sections(rows, expanded = false).ongoingShown.isEmpty())
        assertEquals(listOf("o"), SystemShadePageModel.sections(rows, expanded = true).ongoingShown.map { it.notification.key })
    }

    @Test
    fun `no header without rows that can't be dismissed`() {
        val rows = SystemShadePageModel.rows(listOf(note("a"), note("b")), false)
        val s = SystemShadePageModel.sections(rows, expanded = true)
        assertFalse(s.showOngoingHeader)
        assertTrue(s.ongoingShown.isEmpty())
    }

    @Test
    fun `only rows that can't be dismissed, the list shows the collapsed header, no empty state or Clear all`() {
        val st = shade(notifications = listOf(note("o1", clearable = false), note("o2", clearable = false)))
        val rows = SystemShadePageModel.rows(st.notifications, false)
        val body = SystemShadePageModel.body(st, rows)
        assertEquals(ShadeBody.LIST, body)
        assertFalse(SystemShadePageModel.showClearAll(body, rows))
        val s = SystemShadePageModel.sections(rows, expanded = false)
        assertTrue(s.clearable.isEmpty())
        assertTrue(s.showOngoingHeader)
        assertTrue(s.ongoingShown.isEmpty())
    }

    @Test
    fun `the lock rules still apply inside the accordion`() {
        val all = listOf(
            note("p", VISIBILITY_PRIVATE, clearable = false),
            note("s", VISIBILITY_SECRET, clearable = false),
            note("a", clearable = false),
        )
        val s = SystemShadePageModel.sections(SystemShadePageModel.rows(all, locked = true), expanded = true)
        assertEquals(listOf("p", "a"), s.ongoingShown.map { it.notification.key })
        assertEquals(listOf(true, false), s.ongoingShown.map { it.hidden })
    }

    // ---- time labels ----

    @Test
    fun `age buckets`() {
        val m = 60_000L
        assertEquals(ShadeAge.Now, SystemShadePageModel.age(0, 59_999))
        assertEquals(ShadeAge.Minutes(1), SystemShadePageModel.age(0, m))
        assertEquals(ShadeAge.Minutes(59), SystemShadePageModel.age(0, 60 * m - 1))
        assertEquals(ShadeAge.Hours(1), SystemShadePageModel.age(0, 60 * m))
        assertEquals(ShadeAge.Hours(23), SystemShadePageModel.age(0, 24 * 60 * m - 1))
        assertEquals(ShadeAge.Days(2), SystemShadePageModel.age(0, 2 * 24 * 60 * m))
    }

    @Test
    fun `a post time in the future reads as now`() {
        assertEquals(ShadeAge.Now, SystemShadePageModel.age(10_000, 0))
    }
}
