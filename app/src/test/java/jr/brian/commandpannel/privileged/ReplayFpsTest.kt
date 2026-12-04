package jr.brian.commandpannel.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Replay Buffer's frame rate setting (#93): the pref's fallback, the bitrate at 30 and 60 FPS, and buffer sizing. */
class ReplayFpsTest {

    @Test
    fun onlyThirtyAndSixtyAreKept() {
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(30))
        assertEquals(60, ScreenRecorderEngine.normalizeReplayFps(60))
        // A missing pref reads as the default; anything else unknown falls back to it.
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(ScreenRecorderEngine.DEFAULT_REPLAY_FPS))
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(0))
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(45))
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(120))
        assertEquals(30, ScreenRecorderEngine.normalizeReplayFps(-60))
        assertEquals(listOf(30, 60), ScreenRecorderEngine.REPLAY_FPS_OPTIONS)
    }

    @Test
    fun bitrateForEveryScreenFrameRateAndQuality() {
        // Mbps on High; Balanced is half and Low a quarter.
        val high = mapOf(
            ReplayTarget.TOP to mapOf(30 to 10_000_000, 60 to 16_000_000),
            ReplayTarget.BOTTOM to mapOf(30 to 8_000_000, 60 to 14_000_000),
            ReplayTarget.BOTH to mapOf(30 to 14_000_000, 60 to 24_000_000),
        )
        for ((target, byFps) in high) for ((fps, bps) in byFps) {
            fun rate(preset: ReplayBitratePreset) = ScreenRecorderEngine.replayVideoBitRate(target.mode, fps, preset)
            assertEquals("$target $fps high", bps, rate(ReplayBitratePreset.HIGH))
            assertEquals("$target $fps balanced", bps / 2, rate(ReplayBitratePreset.BALANCED))
            assertEquals("$target $fps low", bps / 4, rate(ReplayBitratePreset.LOW))
        }
    }

    @Test
    fun sixtyFpsNeedsABiggerBufferThatStillFitsTheWindow() {
        for (target in ReplayTarget.entries) for (preset in ReplayBitratePreset.entries) {
            val at30 = ScreenRecorderEngine.estimateReplayBufferBytes(target.mode, 30, preset, 90, withAudio = true)
            val at60 = ScreenRecorderEngine.estimateReplayBufferBytes(target.mode, 60, preset, 90, withAudio = true)
            assertTrue("$target $preset", at60 > at30)
            assertEquals("$target $preset", 90, ScreenRecorderEngine.effectiveReplayWindowSeconds(target.mode, 60, preset, 90, true))
        }
    }
}
