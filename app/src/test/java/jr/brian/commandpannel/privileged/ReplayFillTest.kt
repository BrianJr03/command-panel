package jr.brian.commandpannel.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ReplayFillTest {

    private fun ReplayRingBuffer.video(ptsUs: Long, key: Boolean) =
        append(true, ByteBuffer.allocate(100), 0, 100, ptsUs, if (key) 1 else 0, key)

    /** 30 fps video with a keyframe every second, from [fromUs] for [seconds]. */
    private fun ReplayRingBuffer.fill(seconds: Int, fromUs: Long = 0L) {
        for (f in 0 until seconds * 30) video(fromUs + f * 33_333L, key = f % 30 == 0)
    }

    @Test
    fun `empty span reads 0 of the window`() {
        assertEquals(ReplayFill(0, 90), ReplayFill.of(0L, 90_000_000L))
        assertFalse(ReplayFill.of(0L, 90_000_000L).isFull)
    }

    @Test
    fun `partial span rounds down`() {
        assertEquals(ReplayFill(25, 90), ReplayFill.of(25_900_000L, 90_000_000L))
        assertEquals(ReplayFill(89, 90), ReplayFill.of(89_400_000L, 90_000_000L))
    }

    @Test
    fun `within half a second of the window counts as full`() {
        val fill = ReplayFill.of(89_966_667L, 90_000_000L)
        assertEquals(ReplayFill(90, 90), fill)
        assertTrue(fill.isFull)
    }

    @Test
    fun `span past the window is capped at the window`() {
        assertEquals(ReplayFill(90, 90), ReplayFill.of(92_000_000L, 90_000_000L))
    }

    @Test
    fun `negative inputs read as empty`() {
        assertEquals(ReplayFill(0, 15), ReplayFill.of(-5L, 15_000_000L))
        assertEquals(ReplayFill(0, 0), ReplayFill.of(10L, -1L))
    }

    @Test
    fun `empty ring is 0 of the window`() {
        val ring = ReplayRingBuffer(capacityBytes = 1024 * 1024, windowUs = 15_000_000L)
        assertEquals(ReplayFill(0, 15), ring.fill())
    }

    @Test
    fun `ring fills up then stays full after evictions`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 15_000_000L, slackUs = 2_000_000L)
        ring.fill(seconds = 6)
        assertEquals(ReplayFill(5, 15), ring.fill())
        ring.fill(seconds = 30, fromUs = 6 * 1_000_000L)
        // Old packets were evicted (span is window plus slack), and the fill stays capped at the window.
        assertTrue(ring.bufferedDurationUs() < 20_000_000L)
        assertEquals(ReplayFill(15, 15), ring.fill())
        assertTrue(ring.fill().isFull)
    }

    @Test
    fun `byte cap keeps the fill honest below the window`() {
        // About 3 KB/s of video in a 16 KB arena: only ~5 s fit, so a 15 s window never fills.
        val ring = ReplayRingBuffer(capacityBytes = 16 * 1024, windowUs = 15_000_000L, chunkBytes = 4 * 1024)
        ring.fill(seconds = 30)
        val fill = ring.fill()
        assertFalse(fill.isFull)
        assertTrue("fill=$fill", fill.readySeconds in 4..5)
    }

    @Test
    fun `cleared ring starts over`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 15_000_000L)
        ring.fill(seconds = 20)
        ring.clear()
        assertEquals(ReplayFill(0, 15), ring.fill())
    }

    @Test
    fun `a save with the buffer full reads as before`() {
        assertNull(ReplayEarlySave.of(ReplayFill(90, 90), 90_000_000L))
        assertNull(ReplayEarlySave.of(null, 25_000_000L))
    }

    @Test
    fun `an early save says the clip length and the wait until full`() {
        assertEquals(ReplayEarlySave(25, 90, 65), ReplayEarlySave.of(ReplayFill(25, 90), 25_300_000L))
        // Rounded to the nearest second.
        assertEquals(ReplayEarlySave(26, 90, 64), ReplayEarlySave.of(ReplayFill(25, 90), 25_600_000L))
    }

    @Test
    fun `early save lengths stay inside the window`() {
        // A clip cut right after arming is at least 1 s, and the wait is at least 1 s.
        assertEquals(ReplayEarlySave(1, 15, 14), ReplayEarlySave.of(ReplayFill(0, 15), 0L))
        assertEquals(ReplayEarlySave(14, 15, 1), ReplayEarlySave.of(ReplayFill(14, 15), 14_800_000L))
        assertNull(ReplayEarlySave.of(ReplayFill(0, 1), 0L))
    }

    @Test
    fun `early save from a filling ring`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 90_000_000L)
        ring.fill(seconds = 25)
        val clip = ring.slice() as ReplayRingBuffer.Slice.Clip
        val early = ReplayEarlySave.of(ring.fill(), clip.durationUs)
        clip.release()
        assertEquals(ReplayEarlySave(25, 90, 65), early)
    }

    @Test
    fun `status reads the attached reader and detaches only its own`() {
        val mine: () -> ReplayFill? = { ReplayFill(3, 15) }
        val other: () -> ReplayFill? = { ReplayFill(9, 15) }
        ReplayFillStatus.attach(mine)
        assertEquals(ReplayFill(3, 15), ReplayFillStatus.current())
        ReplayFillStatus.attach(other)
        ReplayFillStatus.detach(mine)
        assertEquals(ReplayFill(9, 15), ReplayFillStatus.current())
        ReplayFillStatus.detach(other)
        assertNull(ReplayFillStatus.current())
    }
}
