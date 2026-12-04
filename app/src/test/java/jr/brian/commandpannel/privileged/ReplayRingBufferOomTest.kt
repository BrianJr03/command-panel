package jr.brian.commandpannel.privileged

import jr.brian.commandpannel.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.ByteBuffer

/**
 * The ring running out of memory (#154): an append whose chunk can't be allocated throws [OutOfMemoryError] without
 * storing the packet or holding on to the chunks it took, so the capture can stop cleanly; a save that runs out while
 * cutting its clip pins nothing.
 */
class ReplayRingBufferOomTest {

    /** Hands out real buffers until [failing] is set, then throws like a full heap. */
    private class Allocator {
        var failing = false
        var allocations = 0
        fun allocate(size: Int): ByteBuffer {
            if (failing) throw OutOfMemoryError("test")
            allocations++
            return ByteBuffer.allocate(size)
        }
    }

    private fun packet(size: Int, seed: Int) = ByteBuffer.allocate(size).apply {
        for (i in 0 until size) put(i, (i + seed).toByte())
    }

    private fun ReplayRingBuffer.video(ptsUs: Long, size: Int, key: Boolean = false) =
        append(true, packet(size, ptsUs.toInt()), 0, size, ptsUs, if (key) 1 else 0, key)

    private fun assertOom(block: () -> Unit) {
        try {
            block()
            fail("expected OutOfMemoryError")
        } catch (_: OutOfMemoryError) {
        }
    }

    @Test
    fun `an append that can't get a chunk stores nothing and the ring keeps working`() {
        val alloc = Allocator()
        val ring = ReplayRingBuffer(1024, 10_000_000L, chunkBytes = 64, allocate = alloc::allocate)
        ring.video(0, 40, key = true)
        ring.video(33_333, 40)
        val packets = ring.packetCount()
        val used = ring.usedBytes()
        val allocated = ring.allocatedBytes()

        alloc.failing = true
        // 40 more bytes don't fit in the second chunk's free 24, so this needs a new chunk.
        assertOom { ring.video(66_666, 40) }
        assertEquals(packets, ring.packetCount())
        assertEquals(used, ring.usedBytes())
        assertEquals(allocated, ring.allocatedBytes())

        alloc.failing = false
        assertTrue(ring.video(66_666, 40))
        assertEquals(packets + 1, ring.packetCount())
        val clip = ring.slice() as ReplayRingBuffer.Slice.Clip
        assertEquals(3, clip.packets.size)
        clip.release()
    }

    @Test
    fun `a packet spanning chunks gives back the chunks it took before running out`() {
        // A 200-byte packet starts on a chunk boundary and spans four chunks; the third allocation (its second chunk)
        // fails.
        var calls = 0
        val failing = ReplayRingBuffer(1024, 10_000_000L, chunkBytes = 64, allocate = { size ->
            if (++calls == 3) throw OutOfMemoryError("test")
            ByteBuffer.allocate(size)
        })
        failing.video(0, 10, key = true)
        val before = failing.allocatedBytes()
        assertOom { failing.video(33_333, 200) }
        assertEquals(1, failing.packetCount())
        // The chunk it took is free again: it's kept as the spare, not held for a packet that isn't there.
        assertTrue("allocated=${failing.allocatedBytes()}", failing.allocatedBytes() <= before + 64)
        assertTrue(failing.video(33_333, 200))
        assertEquals(2, failing.packetCount())
        val clip = failing.slice() as ReplayRingBuffer.Slice.Clip
        val big = clip.packets.last()
        assertEquals(200, big.size)
        for (i in 0 until 200) assertEquals((i + 33_333).toByte(), big.buffer.get(big.offset + i))
        clip.release()
    }

    @Test
    fun `a save that runs out copying a big packet pins nothing`() {
        val alloc = Allocator()
        val ring = ReplayRingBuffer(1024, 10_000_000L, chunkBytes = 64, allocate = alloc::allocate)
        ring.video(0, 10, key = true)
        ring.video(33_333, 200)
        alloc.failing = true
        assertOom { ring.slice() }
        assertEquals(0, ring.pinnedChunkCount())
        assertEquals(0L, ring.sliceHeldBytes())
        alloc.failing = false
        val clip = ring.slice() as ReplayRingBuffer.Slice.Clip
        assertEquals(2, clip.packets.size)
        clip.release()
    }

    @Test
    fun `clearing after running out lets the memory go`() {
        val alloc = Allocator()
        val ring = ReplayRingBuffer(1024, 10_000_000L, chunkBytes = 64, allocate = alloc::allocate)
        for (i in 0 until 10) ring.video(i * 33_333L, 40, key = i == 0)
        alloc.failing = true
        assertOom { for (i in 10 until 30) ring.video(i * 33_333L, 40) }
        ring.clear()
        assertEquals(0L, ring.allocatedBytes())
        assertEquals(0, ring.packetCount())
    }

    @Test
    fun `out of memory has its own save message`() {
        assertEquals(
            R.string.msg_replay_save_out_of_memory,
            jr.brian.commandpannel.system.ReplayBufferController.saveFailedMessageRes(ScreenRecorderEngine.REPLAY_ERR_OUT_OF_MEMORY),
        )
        assertNull(jr.brian.commandpannel.system.ReplayBufferController.saveFailedMessageRes(ScreenRecorderEngine.REPLAY_ERR_EMPTY))
        assertNull(jr.brian.commandpannel.system.ReplayBufferController.saveFailedMessageRes("write_failed"))
    }
}
