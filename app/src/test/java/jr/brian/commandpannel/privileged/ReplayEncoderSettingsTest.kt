package jr.brian.commandpannel.privileged

import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecInfo.EncoderCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Replay Buffer encoder's rate mode and H.264 level choices (#150), at the frame sizes the Thor's
 * layouts give (see [ReplayLayoutTest]): Top 1280x720, Bottom 1248x1088, Both 1280x1440.
 */
class ReplayEncoderSettingsTest {

    private fun level(w: Int, h: Int, fps: Int, mbps: Int) = ReplayEncoderSettings.avcHighLevelFor(w, h, fps, mbps * 1_000_000)?.name

    @Test
    fun bothScreensAt30FitsLevel4() {
        assertEquals("4.0", level(1280, 1440, 30, 14))
        assertEquals("4.0", level(1280, 1440, 30, 7))
    }

    @Test
    fun bothScreensAt60NeedsLevel42() {
        assertEquals("4.2", level(1280, 1440, 60, 24))
    }

    @Test
    fun singleScreens() {
        assertEquals("3.1", level(1280, 720, 30, 10))
        assertEquals("3.2", level(1280, 720, 60, 16))
        // 78 x 68 macroblocks is over level 3.2's 5120 per frame.
        assertEquals("4.0", level(1248, 1088, 30, 8))
        assertEquals("4.2", level(1248, 1088, 60, 14))
    }

    @Test
    fun bitrateCanRaiseTheLevel() {
        // Level 4.0 allows 25 Mbps on High; 30 Mbps needs 4.1.
        assertEquals("4.1", level(1280, 1440, 30, 30))
    }

    @Test
    fun nothingFitsAHugeStream() {
        assertNull(level(8192, 8192, 120, 400))
    }

    @Test
    fun highIsOnlyAskedForWhenAdvertisedAtThatLevel() {
        val high52 = listOf(CodecProfileLevel.AVCProfileBaseline to CodecProfileLevel.AVCLevel52, CodecProfileLevel.AVCProfileHigh to CodecProfileLevel.AVCLevel52)
        assertEquals("4.2", ReplayEncoderSettings.pickAvcHighLevel(high52, 1280, 1440, 60, 24_000_000)?.name)

        val high41 = listOf(CodecProfileLevel.AVCProfileHigh to CodecProfileLevel.AVCLevel41)
        assertEquals("4.0", ReplayEncoderSettings.pickAvcHighLevel(high41, 1280, 1440, 30, 14_000_000)?.name)
        assertNull(ReplayEncoderSettings.pickAvcHighLevel(high41, 1280, 1440, 60, 24_000_000))

        val mainOnly = listOf(CodecProfileLevel.AVCProfileMain to CodecProfileLevel.AVCLevel52)
        assertNull(ReplayEncoderSettings.pickAvcHighLevel(mainOnly, 1280, 1440, 30, 14_000_000))
        assertNull(ReplayEncoderSettings.pickAvcHighLevel(emptyList(), 1280, 1440, 30, 14_000_000))
    }

    @Test
    fun prefersCbrThenVbr() {
        assertEquals(EncoderCapabilities.BITRATE_MODE_CBR, ReplayEncoderSettings.pickBitrateMode(cbrSupported = true, vbrSupported = true))
        assertEquals(EncoderCapabilities.BITRATE_MODE_VBR, ReplayEncoderSettings.pickBitrateMode(cbrSupported = false, vbrSupported = true))
        assertNull(ReplayEncoderSettings.pickBitrateMode(cbrSupported = false, vbrSupported = false))
        assertEquals("CBR", ReplayEncoderSettings.bitrateModeName(EncoderCapabilities.BITRATE_MODE_CBR))
        assertEquals("default", ReplayEncoderSettings.bitrateModeName(null))
    }
}
