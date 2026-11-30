package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ShadeMedia
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShadeMediaCardModelTest {

    private fun media(
        title: String = "Song",
        artist: String = "Band",
        appLabel: String = "Player",
        isPlaying: Boolean = false,
        canPrevious: Boolean = true,
        canNext: Boolean = true,
        openable: Boolean = false,
    ) = ShadeMedia("com.example.player", appLabel, title, artist, null, isPlaying, canPrevious, canNext, openable)

    @Test
    fun `full track shows title, artist and app`() {
        val ui = ShadeMediaCardModel.from(media())
        assertEquals("Song", ui.title)
        assertEquals("Band", ui.artist)
        assertEquals("Player", ui.app)
    }

    @Test
    fun `no title falls back to the app name, shown once`() {
        val ui = ShadeMediaCardModel.from(media(title = "  "))
        assertEquals("Player", ui.title)
        assertNull(ui.app)
    }

    @Test
    fun `blank artist leaves the line out`() {
        assertNull(ShadeMediaCardModel.from(media(artist = " ")).artist)
    }

    @Test
    fun `play pause label says what a tap does`() {
        assertEquals(R.string.overlay_media_pause, ShadeMediaCardModel.from(media(isPlaying = true)).playPauseLabel)
        assertEquals(R.string.overlay_media_play, ShadeMediaCardModel.from(media(isPlaying = false)).playPauseLabel)
        assertTrue(ShadeMediaCardModel.from(media(isPlaying = true)).playing)
    }

    @Test
    fun `skip buttons follow the session's actions`() {
        val ui = ShadeMediaCardModel.from(media(canPrevious = false, canNext = true))
        assertFalse(ui.previousEnabled)
        assertTrue(ui.nextEnabled)
        assertEquals(ShadeMediaCardModel.DISABLED_ALPHA, ShadeMediaCardModel.buttonAlpha(false), 0f)
        assertEquals(1f, ShadeMediaCardModel.buttonAlpha(true), 0f)
    }

    @Test
    fun `openable follows the session`() {
        assertTrue(ShadeMediaCardModel.from(media(openable = true)).openable)
        assertFalse(ShadeMediaCardModel.from(media(openable = false)).openable)
    }
}
