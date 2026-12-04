package jr.brian.commandpannel.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplayStatsTest {

    private fun clip(buffer: Long, at: Long = 1L) =
        ReplayClipStats(bufferBytes = buffer, peakBytes = buffer + 4, fileBytes = 1000, lengthUs = 30_000_000, saveMs = 250, atMs = at)

    private val keyA = ReplayStats.configKey(ReplayBitratePreset.fromKey(null), 30, ReplayTarget.DEFAULT, 30)
    private val keyB = ReplayStats.configKey(ReplayBitratePreset.fromKey(null), 60, ReplayTarget.DEFAULT, 30)

    @Test
    fun emptyHasNoLastClipOrAverage() {
        assertNull(ReplayStats.EMPTY.last)
        assertNull(ReplayStats.EMPTY.averageBufferBytes)
        assertEquals(0, ReplayStats.EMPTY.sampleCount)
    }

    @Test
    fun recordKeepsTheLastClip() {
        val stats = ReplayStats.EMPTY.record(keyA, clip(100, at = 1)).record(keyA, clip(300, at = 2))
        assertEquals(clip(300, at = 2), stats.last)
        assertEquals(200L, stats.averageBufferBytes)
        assertEquals(2, stats.sampleCount)
        assertEquals(keyA, stats.configKey)
    }

    @Test
    fun averageCoversOnlyTheLastTenClips() {
        var stats = ReplayStats.EMPTY
        for (i in 1..15) stats = stats.record(keyA, clip(i * 10L))
        assertEquals(ReplayStats.MAX_SAMPLES, stats.sampleCount)
        // Clips 6..15: (60 + ... + 150) / 10 = 105.
        assertEquals(105L, stats.averageBufferBytes)
        assertEquals(listOf(60L, 70L, 80L, 90L, 100L, 110L, 120L, 130L, 140L, 150L), stats.samples)
    }

    @Test
    fun configChangeStartsTheAverageOver() {
        val stats = ReplayStats.EMPTY.record(keyA, clip(100)).record(keyA, clip(200)).record(keyB, clip(900))
        assertEquals(1, stats.sampleCount)
        assertEquals(900L, stats.averageBufferBytes)
        assertEquals(keyB, stats.configKey)
        assertEquals(900L, stats.last?.bufferBytes)
    }

    @Test
    fun configKeyNamesQualityWindowScreenAndFrameRate() {
        val key = ReplayStats.configKey(ReplayBitratePreset.fromKey(null), 45, ReplayTarget.DEFAULT, 60)
        assertEquals("${ReplayBitratePreset.fromKey(null).key}/45/${ReplayTarget.DEFAULT.key}/60", key)
    }

    @Test
    fun frameRateChangeStartsTheAverageOver() {
        val at30 = ReplayStats.configKey(ReplayBitratePreset.HIGH, 30, ReplayTarget.BOTH, 30)
        val at60 = ReplayStats.configKey(ReplayBitratePreset.HIGH, 30, ReplayTarget.BOTH, 60)
        val stats = ReplayStats.EMPTY.record(at30, clip(100)).record(at30, clip(200)).record(at60, clip(900))
        assertEquals(1, stats.sampleCount)
        assertEquals(900L, stats.averageBufferBytes)
    }

    @Test
    fun storeResetClearsEverything() {
        ReplayStatsStore.record(keyA, clip(100))
        assertEquals(100L, ReplayStatsStore.stats.value.last?.bufferBytes)
        ReplayStatsStore.reset()
        assertEquals(ReplayStats.EMPTY, ReplayStatsStore.stats.value)
    }

    @Test
    fun liveBufferBytesFollowsTheAttachedReader() {
        val reader: () -> Long = { 42L }
        val other: () -> Long = { 7L }
        assertEquals(0L, ReplayStatsStore.liveBufferBytes())
        ReplayStatsStore.attachLive(reader)
        assertEquals(42L, ReplayStatsStore.liveBufferBytes())
        ReplayStatsStore.detachLive(other)
        assertEquals(42L, ReplayStatsStore.liveBufferBytes())
        ReplayStatsStore.detachLive(reader)
        assertEquals(0L, ReplayStatsStore.liveBufferBytes())
    }

    @Test
    fun encodeDecodeRoundTrips() {
        var stats = ReplayStats.EMPTY
        for (i in 1..12) stats = stats.record(keyA, clip(i * 1_000_000L, at = 1_700_000_000_000L + i))
        assertEquals(stats, ReplayStats.decode(stats.encode()))
    }

    @Test
    fun emptyRoundTrips() {
        assertEquals(ReplayStats.EMPTY, ReplayStats.decode(ReplayStats.EMPTY.encode()))
        assertEquals(ReplayStats.EMPTY, ReplayStats.decode(null))
        assertEquals(ReplayStats.EMPTY, ReplayStats.decode(""))
    }

    @Test
    fun corruptInputDecodesToEmpty() {
        listOf(
            "garbage",
            "v2;a/30/top;1,2,3,4,5,6;1",
            "v1;a/30/top;1,2,3;1",
            "v1;a/30/top;1,2,x,4,5,6;1",
            "v1;a/30/top;1,2,3,4,5,6;1,oops",
            "v1;a/30/top;1,2,3,4,5,6",
            "v1;a;b;c;d",
        ).forEach { assertEquals(it, ReplayStats.EMPTY, ReplayStats.decode(it)) }
    }
}
