package jr.brian.commandpannel.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

class ReplayRingBufferTest {

    private val keyFlag = 1 // MediaCodec.BUFFER_FLAG_KEY_FRAME

    /** Deterministic packet bytes so slices can be checked for corruption. */
    private fun expectedByte(i: Int, size: Int, isVideo: Boolean): Byte =
        (i * 31 + size + if (isVideo) 0 else 5).toByte()

    private fun payload(@Suppress("UNUSED_PARAMETER") ptsUs: Long, isVideo: Boolean, size: Int): ByteBuffer {
        val buf = ByteBuffer.allocate(size)
        for (i in 0 until size) buf.put(i, expectedByte(i, size, isVideo))
        return buf
    }

    private fun ReplayRingBuffer.video(ptsUs: Long, key: Boolean = false, size: Int = 100) =
        append(true, payload(ptsUs, true, size), 0, size, ptsUs, if (key) keyFlag else 0, key)

    private fun ReplayRingBuffer.audio(ptsUs: Long, size: Int = 20) =
        append(false, payload(ptsUs, false, size), 0, size, ptsUs, 0, false)

    /** 30 fps video with a keyframe every second, 50 audio packets per second, for [seconds]. */
    private fun ReplayRingBuffer.fill(seconds: Int, videoSize: Int = 100) {
        val frameUs = 33_333L
        val frames = seconds * 30
        var audioPts = 0L
        for (f in 0 until frames) {
            val pts = f * frameUs
            video(pts, key = f % 30 == 0, size = videoSize)
            while (audioPts <= pts) {
                audio(audioPts)
                audioPts += 20_000L
            }
        }
    }

    private fun clip(ring: ReplayRingBuffer, windowUs: Long = ring.windowUs) =
        ring.slice(windowUs) as ReplayRingBuffer.Slice.Clip

    @Test
    fun `time eviction keeps window plus keyframe slack`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 5_000_000L, slackUs = 2_000_000L)
        ring.fill(seconds = 20)
        val buffered = ring.bufferedDurationUs()
        assertTrue("buffered=$buffered", buffered in 6_900_000L..7_000_000L)
    }

    @Test
    fun `byte cap evicts oldest packets when the arena is full`() {
        // 30 fps x 1000 B video + audio ~ 31 KB/s; a 64 KB arena holds only ~2 s
        val ring = ReplayRingBuffer(capacityBytes = 64 * 1024, windowUs = 30_000_000L)
        ring.fill(seconds = 10, videoSize = 1000)
        assertTrue(ring.usedBytes() <= 64 * 1024)
        val buffered = ring.bufferedDurationUs()
        assertTrue("buffered=$buffered", buffered in 1_000_000L..2_200_000L)
        // Newest packets survive
        assertTrue(clip(ring, 1_000_000L).packets.isNotEmpty())
    }

    @Test
    fun `slice starts at the latest keyframe at or before the window start`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 5_000_000L)
        ring.fill(seconds = 12)
        val c = clip(ring)
        val first = c.packets.first { it.isVideo }
        assertTrue(first.isKeyFrame)
        assertEquals(0L, first.ptsUs)
        // newest video ~ 11.97 s, window start ~ 6.97 s -> keyframe at 6 s -> ~5.97 s clip
        assertTrue("duration=${c.durationUs}", c.durationUs in 5_000_000L..6_100_000L)
    }

    @Test
    fun `slice falls back to the first keyframe after the window start`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 10_000_000L)
        // Only 3 s buffered, first keyframe at 0.5 s
        for (f in 0 until 90) {
            val pts = f * 33_333L
            ring.video(pts, key = f == 15 || f == 45 || f == 75)
        }
        val c = clip(ring)
        assertEquals(0L, c.packets.first().ptsUs)
        assertTrue(c.packets.first().isKeyFrame)
        assertEquals(75, c.packets.size) // frames 15..89
    }

    @Test
    fun `audio before the first keyframe is dropped and timestamps are rebased`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * 1024 * 1024, windowUs = 2_000_000L)
        ring.fill(seconds = 6)
        val c = clip(ring)
        assertTrue(c.packets.all { it.ptsUs >= 0L })
        val audio = c.packets.filter { !it.isVideo }
        assertTrue(audio.isNotEmpty())
        assertTrue(c.hasAudio)
        // first audio packet is the first one at or after the keyframe (3.0 s on the 20 ms grid)
        assertTrue(audio.first().ptsUs in 0L..20_000L)
        // per-track timestamps stay monotonic
        for (track in listOf(true, false)) {
            val pts = c.packets.filter { it.isVideo == track }.map { it.ptsUs }
            assertEquals(pts.sorted(), pts)
        }
    }

    @Test
    fun `slice copies packet bytes intact across arena wrap-around`() {
        val ring = ReplayRingBuffer(capacityBytes = 40 * 1024, windowUs = 60_000_000L)
        ring.fill(seconds = 8, videoSize = 700) // forces several wraps
        val c = clip(ring, 1_500_000L)
        assertTrue(c.packets.size > 40)
        for (p in c.packets) {
            for (i in 0 until p.size) {
                assertEquals(expectedByte(i, p.size, p.isVideo), p.buffer.get(p.offset + i))
            }
        }
    }

    /** Like [fill] but starting at [fromUs], so tests can change the bitrate mid-stream. */
    private fun ReplayRingBuffer.fillFrom(fromUs: Long, seconds: Int, videoSize: Int, audioSize: Int = 20) {
        val frameUs = 33_333L
        val frames = seconds * 30
        var audioPts = fromUs
        for (f in 0 until frames) {
            val pts = fromUs + f * frameUs
            assertTrue(video(pts, key = f % 30 == 0, size = videoSize))
            while (audioPts <= pts) {
                audio(audioPts, audioSize)
                audioPts += 20_000L
            }
        }
    }

    private fun assertClipIntactAndOrdered(c: ReplayRingBuffer.Slice.Clip) {
        val firstVideo = c.packets.first { it.isVideo }
        assertTrue(firstVideo.isKeyFrame)
        assertEquals(0L, firstVideo.ptsUs)
        for (track in listOf(true, false)) {
            val pts = c.packets.filter { it.isVideo == track }.map { it.ptsUs }
            assertEquals(pts.sorted(), pts)
        }
        for (p in c.packets) {
            for (i in 0 until p.size) {
                assertEquals(expectedByte(i, p.size, p.isVideo), p.buffer.get(p.offset + i))
            }
        }
    }

    private val mib = 1024 * 1024

    @Test
    fun `backing memory follows the live data, not the capacity`() {
        // 64 MiB ceiling, 1 MiB chunks; ~300 KB/s x (5 + 2) s ~ 2.1 MB live
        val ring = ReplayRingBuffer(capacityBytes = 64 * mib, windowUs = 5_000_000L, slackUs = 2_000_000L, chunkBytes = mib)
        assertEquals(0L, ring.allocatedBytes())
        ring.fillFrom(0L, seconds = 120, videoSize = 10_000)
        val live = ring.usedBytes()
        assertTrue("live=$live", live in 2_000_000L..2_300_000L)
        // live data + the partly filled tail chunk + the partly evicted head chunk + one spare
        val bound = live + 3L * mib
        assertTrue("peak=${ring.peakAllocatedBytes()} bound=$bound", ring.peakAllocatedBytes() <= bound)
        assertTrue("allocated=${ring.allocatedBytes()} bound=$bound", ring.allocatedBytes() <= bound)
        // ~36 MB written: the writer is deep into the arena, yet only the live chunks are backed
        assertTrue(ring.packetSpans().first().first > 30 * mib)
        assertClipIntactAndOrdered(clip(ring))
    }

    @Test
    fun `a bitrate jump keeps the full window while the capacity allows it`() {
        // 8 MiB ceiling. Quiet scene (~31 KB/s) for 30 s, then busy (~450 KB/s): 12 s of busy data
        // is ~5.4 MB, which fits, so nothing inside window + slack may be evicted by the byte cap.
        val ring = ReplayRingBuffer(capacityBytes = 8 * mib, windowUs = 10_000_000L, slackUs = 2_000_000L, chunkBytes = mib)
        ring.fillFrom(0L, seconds = 30, videoSize = 1_000)
        val quietPeak = ring.peakAllocatedBytes()
        assertTrue("quietPeak=$quietPeak", quietPeak <= 3L * mib)
        ring.fillFrom(30_000_000L, seconds = 20, videoSize = 15_000)
        val buffered = ring.bufferedDurationUs()
        assertTrue("buffered=$buffered", buffered >= 11_900_000L)
        val c = clip(ring)
        assertTrue("duration=${c.durationUs}", c.durationUs >= 10_000_000L)
        assertClipIntactAndOrdered(c)
        assertTrue(ring.allocatedBytes() <= 8L * mib)
    }

    @Test
    fun `memory shrinks back after a bitrate spike`() {
        val ring = ReplayRingBuffer(capacityBytes = 16 * mib, windowUs = 5_000_000L, slackUs = 2_000_000L, chunkBytes = mib)
        ring.fillFrom(0L, seconds = 15, videoSize = 40_000) // ~1.2 MB/s -> ~8.4 MB live
        val spike = ring.allocatedBytes()
        assertTrue("spike=$spike", spike >= 8L * mib)
        ring.fillFrom(15_000_000L, seconds = 30, videoSize = 1_000) // ~31 KB/s -> ~220 KB live
        assertTrue("after=${ring.allocatedBytes()}", ring.allocatedBytes() <= 3L * mib)
        assertClipIntactAndOrdered(clip(ring))
    }

    @Test
    fun `packets never cross a chunk boundary and wrap in order`() {
        // Capacity that is not a multiple of the chunk, odd packet sizes, many wraps
        val chunk = 4 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 10 * chunk + 1_500, windowUs = 60_000_000L, chunkBytes = chunk)
        ring.fillFrom(0L, seconds = 10, videoSize = 777, audioSize = 33)
        val spans = ring.packetSpans()
        assertTrue(spans.size > 20)
        for ((offset, size) in spans) {
            assertTrue("offset=$offset size=$size", offset / chunk == (offset + size - 1) / chunk)
            assertTrue(offset + size <= ring.capacityBytes)
        }
        assertClipIntactAndOrdered(clip(ring, 1_000_000L))
    }

    @Test
    fun `packets larger than a chunk span whole chunks and stay intact`() {
        val chunk = 1024
        val ring = ReplayRingBuffer(capacityBytes = 20 * chunk, windowUs = 60_000_000L, chunkBytes = chunk)
        // 2.5-chunk keyframes with small frames between them, enough to wrap several times
        for (f in 0 until 300) {
            val key = f % 10 == 0
            assertTrue(ring.video(f * 33_333L, key = key, size = if (key) 2_600 else 300))
        }
        for ((offset, size) in ring.packetSpans()) {
            if (size > chunk) assertEquals(0, offset % chunk)
            else assertTrue(offset / chunk == (offset + size - 1) / chunk)
        }
        assertClipIntactAndOrdered(clip(ring, 1_000_000L))
        // A packet bigger than a chunk but within the arena is still accepted; bigger than the arena is not
        assertTrue(ring.video(300 * 33_333L, key = true, size = 15 * chunk))
        assertFalse(ring.video(301 * 33_333L, key = true, size = 20 * chunk + 1))
        assertEquals(15 * chunk, ring.packetSpans().last().second)
        assertTrue(ring.allocatedBytes() <= 20L * chunk)
    }

    @Test
    fun `clear releases the backing memory`() {
        val ring = ReplayRingBuffer(capacityBytes = 8 * mib, windowUs = 5_000_000L, chunkBytes = mib)
        ring.fillFrom(0L, seconds = 5, videoSize = 10_000)
        assertTrue(ring.allocatedBytes() > 0L)
        ring.clear()
        assertEquals(0L, ring.allocatedBytes())
        assertEquals(0L, ring.peakAllocatedBytes())
        ring.fillFrom(0L, seconds = 5, videoSize = 10_000)
        assertClipIntactAndOrdered(clip(ring))
    }

    // --- zero-copy slices (#129) ---------------------------------------------------------------------------------

    /**
     * Bytes unique to each packet: its original timestamp (8 bytes, big endian) then a pattern seeded by it, so a
     * packet overwritten by a later one of the same size is caught.
     */
    private fun stampedByte(ptsUs: Long, i: Int): Byte = (ptsUs * 131 + i * 7 + (ptsUs ushr 16)).toByte()

    private fun stamped(ptsUs: Long, size: Int): ByteBuffer {
        val buf = ByteBuffer.allocate(size)
        buf.putLong(0, ptsUs)
        for (i in 8 until size) buf.put(i, stampedByte(ptsUs, i))
        return buf
    }

    /** 30 fps stamped video (keyframe every second) and 50/s stamped audio from [fromUs] for [seconds]. */
    private fun ReplayRingBuffer.stampFrom(fromUs: Long, seconds: Int, videoSize: Int, audioSize: Int = 40) {
        var audioPts = fromUs + 7 // audio timestamps never equal video ones
        for (f in 0 until seconds * 30) {
            val pts = fromUs + f * 33_333L
            val key = f % 30 == 0
            assertTrue(append(true, stamped(pts, videoSize), 0, videoSize, pts, if (key) keyFlag else 0, key))
            while (audioPts <= pts) {
                assertTrue(append(false, stamped(audioPts, audioSize), 0, audioSize, audioPts, 0, false))
                audioPts += 20_000L
            }
        }
    }

    /** Every packet still holds its own bytes, and its rebased timestamp matches the stamp. */
    private fun assertStampedIntact(c: ReplayRingBuffer.Slice.Clip) {
        val first = c.packets.first { it.isVideo }
        assertTrue(first.isKeyFrame)
        val base = first.buffer.getLong(first.offset)
        for (p in c.packets) {
            val original = p.buffer.getLong(p.offset)
            assertEquals("timestamp stamp", p.ptsUs, original - base)
            for (i in 8 until p.size) {
                if (stampedByte(original, i) != p.buffer.get(p.offset + i)) {
                    throw AssertionError("packet at ${p.ptsUs} us corrupted at byte $i")
                }
            }
        }
    }

    private fun clipBytes(c: ReplayRingBuffer.Slice.Clip): Long = c.packets.sumOf { it.size.toLong() }

    @Test
    fun `a slice stays intact while the ring wraps and evicts around it`() {
        // 8 chunks of 64 KiB, byte cap driven (~1.5 s fits), so the ring is wrapped and the tail writes into the
        // free gap in front of the head: the same chunk that holds the clip's oldest packets.
        val chunk = 64 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 8 * chunk, windowUs = 60_000_000L, chunkBytes = chunk)
        ring.stampFrom(0L, seconds = 6, videoSize = 9_000)
        val c = clip(ring) // everything buffered, so the clip starts near the head
        assertTrue(c.packets.size > 30)
        assertStampedIntact(c)
        assertTrue(ring.pinnedChunkCount() >= 2)
        // Several full wraps while the clip is "being written"
        ring.stampFrom(6_000_000L, seconds = 10, videoSize = 9_000)
        assertFalse(ring.spareIsPinned())
        assertStampedIntact(c)
        // The ring itself is still consistent
        assertStampedIntact(clip(ring, 1_000_000L))
    }

    @Test
    fun `pinned chunks are never reused as the spare`() {
        // Time-bound ring (window 1 s + 0.5 s slack, ~11 chunks live in a 64-chunk arena): the head frees whole
        // chunks behind the tail, which is where a pinned chunk could wrongly become the spare.
        val chunk = 16 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 64 * chunk, windowUs = 1_000_000L, slackUs = 500_000L, chunkBytes = chunk)
        ring.stampFrom(0L, seconds = 4, videoSize = 4_000)
        val c = clip(ring)
        // Checked after every packet: the spare is taken again within a few packets of being set
        for (f in 0 until 600) {
            val pts = 4_000_000L + f * 33_333L
            assertTrue(ring.append(true, stamped(pts, 4_000), 0, 4_000, pts, if (f % 30 == 0) keyFlag else 0, f % 30 == 0))
            assertFalse("frame $f", ring.spareIsPinned())
        }
        assertStampedIntact(c)
        c.release()
        // Once released, a detached chunk may become the spare again
        ring.stampFrom(24_000_000L, seconds = 3, videoSize = 4_000)
        assertFalse(ring.spareIsPinned())
        assertEquals(0, ring.pinnedChunkCount())
    }

    @Test
    fun `release frees the pins and a second release is harmless`() {
        val chunk = 64 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 8 * chunk, windowUs = 60_000_000L, chunkBytes = chunk)
        ring.stampFrom(0L, seconds = 4, videoSize = 9_000)
        val a = clip(ring)
        val b = clip(ring, 1_000_000L) // overlaps a's chunks
        a.release()
        a.release()
        assertTrue("b still pins its chunks", ring.pinnedChunkCount() >= 1)
        ring.stampFrom(4_000_000L, seconds = 8, videoSize = 9_000)
        assertStampedIntact(b)
        b.release()
        b.release()
        assertEquals(0, ring.pinnedChunkCount())
        assertEquals(0L, ring.sliceHeldBytes())
        assertTrue(ring.allocatedBytes() <= 8L * chunk + chunk)
    }

    @Test
    fun `a save costs a few chunks, not a copy of the clip`() {
        // ~300 KB/s for a 30 s window: the clip is ~9.4 MB; 1 MiB chunks.
        val mib = 1024 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 64 * mib, windowUs = 30_000_000L, chunkBytes = mib)
        ring.stampFrom(0L, seconds = 60, videoSize = 10_000)
        val before = ring.allocatedBytes() + ring.sliceHeldBytes()
        val c = clip(ring)
        assertTrue("clip=${clipBytes(c)}", clipBytes(c) > 8L * mib)
        assertEquals("slicing itself allocates nothing", before, ring.allocatedBytes() + ring.sliceHeldBytes())
        // Capture keeps running for 2 s while the clip is muxed
        ring.stampFrom(60_000_000L, seconds = 2, videoSize = 10_000)
        val extra = ring.allocatedBytes() + ring.sliceHeldBytes() - before
        assertTrue("extra=$extra", extra <= 3L * mib)
        assertStampedIntact(c)
        c.release()
        assertEquals(0L, ring.sliceHeldBytes())
    }

    @Test
    fun `clear with a live slice keeps the clip readable`() {
        val chunk = 64 * 1024
        val ring = ReplayRingBuffer(capacityBytes = 8 * chunk, windowUs = 60_000_000L, chunkBytes = chunk)
        ring.stampFrom(0L, seconds = 3, videoSize = 9_000)
        val c = clip(ring)
        ring.clear()
        assertEquals(0L, ring.allocatedBytes())
        assertTrue(ring.sliceHeldBytes() > 0L)
        ring.stampFrom(10_000_000L, seconds = 8, videoSize = 9_000)
        assertFalse(ring.spareIsPinned())
        assertStampedIntact(c)
        c.release()
        c.release()
        assertEquals(0, ring.pinnedChunkCount())
        assertEquals(0L, ring.sliceHeldBytes())
    }

    @Test
    fun `oversized packets in a slice get their own copies`() {
        val chunk = 1024
        val ring = ReplayRingBuffer(capacityBytes = 24 * chunk, windowUs = 60_000_000L, chunkBytes = chunk)
        for (f in 0 until 60) {
            val pts = f * 33_333L
            val key = f % 10 == 0
            val size = if (key) 2_600 else 300
            assertTrue(ring.append(true, stamped(pts, size), 0, size, pts, if (key) keyFlag else 0, key))
        }
        val c = clip(ring)
        val big = c.packets.filter { it.size > chunk }
        assertTrue(big.isNotEmpty())
        assertTrue(big.all { it.offset == 0 && it.buffer.capacity() == it.size })
        assertTrue(ring.sliceHeldBytes() >= big.sumOf { it.size.toLong() })
        for (f in 60 until 400) {
            val pts = f * 33_333L
            val key = f % 10 == 0
            val size = if (key) 2_600 else 300
            ring.append(true, stamped(pts, size), 0, size, pts, if (key) keyFlag else 0, key)
        }
        assertStampedIntact(c)
        c.release()
        assertEquals(0L, ring.sliceHeldBytes())
        assertEquals(0, ring.pinnedChunkCount())
    }

    @Test
    fun `empty buffer and missing keyframe return clear errors`() {
        val ring = ReplayRingBuffer(capacityBytes = 1024 * 1024, windowUs = 5_000_000L)
        assertEquals(
            ReplayRingBuffer.Slice.Failure(ReplayRingBuffer.SliceError.EMPTY),
            ring.slice()
        )
        ring.audio(0L)
        assertEquals(
            ReplayRingBuffer.Slice.Failure(ReplayRingBuffer.SliceError.EMPTY),
            ring.slice()
        )
        repeat(10) { ring.video(it * 33_333L, key = false) }
        assertEquals(
            ReplayRingBuffer.Slice.Failure(ReplayRingBuffer.SliceError.NO_KEYFRAME),
            ring.slice()
        )
    }

    @Test
    fun `oversized packets are rejected and clear empties the ring`() {
        val ring = ReplayRingBuffer(capacityBytes = 1024, windowUs = 5_000_000L)
        assertFalse(ring.video(0L, key = true, size = 2048))
        assertTrue(ring.video(0L, key = true, size = 512))
        assertEquals(512L, ring.usedBytes())
        ring.clear()
        assertEquals(0L, ring.usedBytes())
        assertEquals(0, ring.packetCount())
    }

    @Test
    fun `replay clip path validation only accepts Replay_ names in allowed folders`() {
        val good = ScreenRecorderEngine.buildReplayClipPath("20261114_101500", ScreenRecorderEngine.TARGET_BOTH)
        assertEquals("/storage/emulated/0/TCP Clips/Replay_20261114_101500_Both.mp4", good)
        assertTrue(ScreenRecorderEngine.isValidReplayClipOutputPath(good))
        assertTrue(ScreenRecorderEngine.isValidReplayClipOutputPath("/sdcard/game_clips/Replay_20261114_101500_Top.mp4"))
        val bad = listOf(
            "/storage/emulated/0/game_clips/ScreenRecord_20261114_101500_Top.mp4",
            "/storage/emulated/0/game_clips/Replay_evil.mp4",
            "/storage/emulated/0/game_clips/../Replay_20261114_101500_Top.mp4",
            "/storage/emulated/0/Replay_20261114_101500_Top.mp4",
            "/data/local/tmp/Replay_20261114_101500_Top.mp4",
            "/storage/emulated/0/game_clips/Replay_20261114_101500_Top.mp4.png"
        )
        for (path in bad) assertFalse(path, ScreenRecorderEngine.isValidReplayClipOutputPath(path))
    }

    @Test
    fun `user clip folders are validated and confined to internal shared storage`() {
        val norm = ScreenRecorderEngine::normalizeReplayClipsRelativeDir
        assertEquals("game_clips", norm("game_clips"))
        assertEquals("Movies/My Clips", norm("/Movies/My Clips/"))
        assertEquals("DCIM/Replays (Thor)", norm("DCIM/Replays (Thor)"))
        for (bad in listOf("", "/", "..", "Movies/../..", "Movies/./x", ".hidden", "Movies/.nomedia",
            "Android/data/com.evil", "android/obb", "a/b/c/d/e/f/g/h/i", "bad:name", "tab\tname", "x".repeat(65))) {
            assertEquals(bad, null, norm(bad))
        }

        val custom = ScreenRecorderEngine.buildReplayClipPath(
            "20261114_101500",
            ScreenRecorderEngine.TARGET_TOP,
            baseDir = "/storage/emulated/0/Movies/My Clips"
        )
        assertEquals("/storage/emulated/0/Movies/My Clips/Replay_20261114_101500_Top.mp4", custom)
        assertTrue(ScreenRecorderEngine.isValidReplayClipOutputPath(custom))
        assertTrue(ScreenRecorderEngine.isValidReplayClipOutputPath("/sdcard/DCIM/Replays/Replay_20261114_101500_Both.mp4"))
        for (bad in listOf(
            "/storage/emulated/0/Replay_20261114_101500_Top.mp4",
            "/storage/emulated/0/Android/data/x/Replay_20261114_101500_Top.mp4",
            "/storage/emulated/0/Movies//Replay_20261114_101500_Top.mp4",
            "/storage/emulated/0/.secret/Replay_20261114_101500_Top.mp4",
            "/storage/emulated/1/Movies/Replay_20261114_101500_Top.mp4"
        )) {
            assertFalse(bad, ScreenRecorderEngine.isValidReplayClipOutputPath(bad))
        }
    }

    @Test
    fun `symlinked clip folder escaping shared storage is rejected`() {
        val root = java.nio.file.Files.createTempDirectory("bdsa-replay-root").toFile()
        val outside = java.nio.file.Files.createTempDirectory("bdsa-replay-outside").toFile()
        try {
            java.nio.file.Files.createSymbolicLink(java.io.File(root, "clips").toPath(), outside.toPath())
            val path = "${root.path}/clips/Replay_20261114_101500_Top.mp4"
            assertFalse(
                PrivilegedHelperMain.isValidScopedMediaOutputPath(
                    path, listOf("clips"), ".mp4", storageRoots = listOf(root.path)
                )
            )
        } finally {
            root.deleteRecursively()
            outside.deleteRecursively()
        }
    }

    @Test
    fun `ram estimates follow presets and fit the whole window`() {
        val top = ScreenRecorderEngine.TARGET_TOP
        val both = ScreenRecorderEngine.TARGET_BOTH
        fun mb(target: Int, preset: ReplayBitratePreset, window: Int, fps: Int = 60, cbr: Boolean = true) =
            ScreenRecorderEngine.estimateReplayBufferBytes(target, fps, preset, window, withAudio = true, cbr = cbr) / (1024 * 1024)

        assertEquals(8_000_000, ScreenRecorderEngine.replayVideoBitRate(top, 60, ReplayBitratePreset.BALANCED))
        // (8 + 0.192) Mbps / 8 x (30 + 2) s x 1.25 = ~39 MiB
        assertEquals(39L, mb(top, ReplayBitratePreset.BALANCED, 30))
        assertTrue(mb(top, ReplayBitratePreset.LOW, 30) < mb(top, ReplayBitratePreset.BALANCED, 30))
        // #152: the biggest combos fit their 90 s window instead of stopping at the old 160 MB cap.
        // (14 + 0.192) Mbps / 8 x 92 s x 1.25 = ~194 MiB; at 60 fps, 24.192 Mbps = ~331 MiB.
        assertEquals(194L, mb(both, ReplayBitratePreset.HIGH, 90, fps = 30))
        assertEquals(331L, mb(both, ReplayBitratePreset.HIGH, 90))
        // Without CBR the encoder can overshoot, so it gets 1.5x instead of 1.25x: ~397 MiB.
        assertEquals(397L, mb(both, ReplayBitratePreset.HIGH, 90, cbr = false))
        assertTrue(mb(both, ReplayBitratePreset.HIGH, 90, cbr = false) * 1024 * 1024 < ScreenRecorderEngine.MAX_REPLAY_BUFFER_BYTES)
        assertEquals(
            ScreenRecorderEngine.neededReplayBufferBytes(both, 60, ReplayBitratePreset.HIGH, 90, true),
            ScreenRecorderEngine.estimateReplayBufferBytes(both, 60, ReplayBitratePreset.HIGH, 90, true)
        )
        assertEquals(
            30,
            ScreenRecorderEngine.effectiveReplayWindowSeconds(top, 60, ReplayBitratePreset.BALANCED, 30, true)
        )
        for (fps in listOf(30, 60)) for (cbr in listOf(true, false)) for (target in listOf(top, ScreenRecorderEngine.TARGET_BOTTOM, both)) {
            for (preset in ReplayBitratePreset.entries) {
                assertEquals(
                    "target=$target preset=$preset fps=$fps cbr=$cbr",
                    90,
                    ScreenRecorderEngine.effectiveReplayWindowSeconds(target, fps, preset, 90, true, cbr),
                )
            }
        }
        // A lower ceiling (a small Java heap) still cuts the window, and the estimate and window agree on it.
        val ceiling = 160L * 1024 * 1024
        assertEquals(ceiling, ScreenRecorderEngine.estimateReplayBufferBytes(both, 60, ReplayBitratePreset.HIGH, 90, true, ceilingBytes = ceiling))
        val cappedWindow = ScreenRecorderEngine.effectiveReplayWindowSeconds(both, 60, ReplayBitratePreset.HIGH, 90, true, ceilingBytes = ceiling)
        assertTrue("capped=$cappedWindow", cappedWindow in 35..45)
        // A ceiling above the safety ceiling is clamped to it.
        assertEquals(
            ScreenRecorderEngine.estimateReplayBufferBytes(both, 60, ReplayBitratePreset.HIGH, 90, true),
            ScreenRecorderEngine.estimateReplayBufferBytes(both, 60, ReplayBitratePreset.HIGH, 90, true, ceilingBytes = Long.MAX_VALUE)
        )
        assertEquals(30, ScreenRecorderEngine.normalizeReplayWindowSeconds(31))
        assertEquals(90, ScreenRecorderEngine.normalizeReplayWindowSeconds(500))
        assertEquals(15, ScreenRecorderEngine.normalizeReplayWindowSeconds(-3))
    }

    @Test
    fun `bitrate presets round trip with a safe default`() {
        for (p in ReplayBitratePreset.entries) assertEquals(p, ReplayBitratePreset.fromKey(p.key))
        assertEquals(ReplayBitratePreset.BALANCED, ReplayBitratePreset.fromKey("ultra"))
    }

    @Test
    fun `clips go in a per-screen subfolder that passes validation`() {
        val modes = mapOf(
            ScreenRecorderEngine.TARGET_TOP to "Top",
            ScreenRecorderEngine.TARGET_BOTTOM to "Bottom",
            ScreenRecorderEngine.TARGET_BOTH to "Both",
        )
        for ((mode, folder) in modes) {
            assertEquals(folder, ScreenRecorderEngine.replayTargetFolder(mode))
            for (dir in listOf(ScreenRecorderEngine.DEFAULT_REPLAY_CLIPS_RELATIVE_DIR, "a/b/c/d/e/f/g")) {
                val path = ScreenRecorderEngine.buildReplayClipPath(
                    "20261118_130500", mode, baseDir = "${ScreenRecorderEngine.REPLAY_STORAGE_ROOT}/$dir/$folder",
                )
                assertTrue(path, ScreenRecorderEngine.isValidReplayClipOutputPath(path))
            }
        }
    }
}
