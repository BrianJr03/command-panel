package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TelemetryReaderTest {

    @Test
    fun tempDividesByThousandWhenOutOfRange() {
        assertEquals(49, TelemetryReader.parseTempC("49700"))   // millidegrees
        assertEquals(49, TelemetryReader.parseTempC("49"))       // already °C
    }

    @Test
    fun cpuGhzAndGpuMhz() {
        assertEquals(1.84f, TelemetryReader.kHzToGhz("1843200")!!, 0.01f)
        assertEquals(401, TelemetryReader.hzToMhz("401000000"))
    }

    @Test
    fun cpuFallsBackToScalingFreqWhenCpuinfoIsUnreadable() {
        assertEquals("1843200", TelemetryReader.firstReading("", "1843200"))            // cpuinfo root-only (#87)
        assertEquals("2400000\n", TelemetryReader.firstReading("2400000\n", "1843200")) // cpuinfo still wins
        assertEquals("1843200", TelemetryReader.firstReading("garbage", "1843200"))
        assertEquals("", TelemetryReader.firstReading("", ""))
    }

    @Test
    fun gpuRingFallsBackToMaxGpuclkWhenMaxFreqIsUnreadable() {
        val max = TelemetryReader.firstReading("", "680000000\n")                     // devfreq max_freq root-only (#105)
        assertEquals(0.59f, TelemetryReader.fraction("401000000", max)!!, 0.01f)
        assertNull(TelemetryReader.fraction("401000000", TelemetryReader.firstReading("", "")))
    }

    @Test
    fun powerWattsAndFraction() {
        // -1.485 A * 3.9 V ≈ -5.79 W
        val w = TelemetryReader.powerWatts("-1485022", "3900000")!!
        assertEquals(-5.79f, w, 0.1f)
    }

    @Test
    fun powerFractionIsTheMagnitudeOverZeroToTwentyFive() {
        assertEquals(0f, TelemetryReader.powerFraction(0f), 0.001f)          // idle: empty ring, not ~44%
        assertEquals(8f / 25f, TelemetryReader.powerFraction(8f), 0.001f)    // 8 W charging
        assertEquals(8f / 25f, TelemetryReader.powerFraction(-8f), 0.001f)   // 8 W draw fills the same, not less
        assertEquals(1f, TelemetryReader.powerFraction(25f), 0.001f)
        assertEquals(1f, TelemetryReader.powerFraction(-40f), 0.001f)        // clamped
    }

    @Test
    fun powerFractionGrowsWithDrawOnBattery() {
        assertTrue(TelemetryReader.powerFraction(-8f) > TelemetryReader.powerFraction(-4f))
    }

    @Test
    fun chargingIsPositivePowerAboveTheNoiseFloor() {
        assertTrue(TelemetryReader.isCharging(5f))
        assertFalse(TelemetryReader.isCharging(-5.79f))
        assertFalse(TelemetryReader.isCharging(0f))
        assertFalse(TelemetryReader.isCharging(0.05f)) // noise around idle
    }

    @Test
    fun surfaceFlingerFrameParse() {
        assertEquals(0x00024f0eL, TelemetryReader.parseSurfaceFlingerFrames("Result: Parcel(00024f0e    '.O..')"))
        assertNull(TelemetryReader.parseSurfaceFlingerFrames("Result: Parcel(Error: 0xffffffff)"))
    }

    @Test
    fun fpsIsRoundedAndCapped() {
        assertEquals(60, TelemetryReader.fps(deltaFrames = 100, deltaMs = 1000, cap = 60)) // 100fps capped to 60
        assertEquals(45, TelemetryReader.fps(deltaFrames = 68, deltaMs = 1500, cap = 120)) // 45.3 rounds down, not up
        assertEquals(30, TelemetryReader.fps(deltaFrames = 45, deltaMs = 1510, cap = 120)) // 29.8: a 30 fps game stays 30
        assertEquals(0, TelemetryReader.fps(deltaFrames = 10, deltaMs = 0, cap = 120))
    }

    @Test
    fun frameDeltaHandlesTheCounterWrapping() {
        assertEquals(45L, TelemetryReader.frameDelta(100L, 145L))
        assertEquals(20L, TelemetryReader.frameDelta(0xFFFFFFF6L, 10L)) // 32-bit wrap
        assertNull(TelemetryReader.frameDelta(null, 10L))
    }

    @Test
    fun chooseFpsPrefersAFreshTaskSample() {
        val r = TelemetryReader.chooseFps(taskFps = 29.6f, taskAgeMs = 400, globalFps = 120, cap = 120)
        assertEquals(30, r.fps)
        assertFalse(r.compositor)
        assertEquals(60, TelemetryReader.chooseFps(taskFps = 60.2f, taskAgeMs = 0, globalFps = 120, cap = 120).fps)
        assertEquals(0, TelemetryReader.chooseFps(taskFps = 0f, taskAgeMs = 400, globalFps = 120, cap = 120).fps) // paused game
    }

    @Test
    fun chooseFpsFallsBackToGlobalAndFlagsIt() {
        val cases = listOf(
            TelemetryReader.chooseFps(taskFps = null, taskAgeMs = null, globalFps = 90, cap = 120), // helper down
            TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120), // no game
            TelemetryReader.chooseFps(taskFps = 30f, taskAgeMs = 5_000, globalFps = 90, cap = 120), // stale
            TelemetryReader.chooseFps(taskFps = 30f, taskAgeMs = -1, globalFps = 90, cap = 120), // no report yet
        )
        cases.forEach {
            assertEquals(90, it.fps)
            assertTrue(it.compositor)
        }
    }

    // #134: the Thor's top panel refreshes under nominal: 117.85 Hz measured at 120, 59.49 / 59.21 Hz at 60.
    private val thor120 = TelemetryReader.THOR_TOP_PANEL_CLOCK_RATIO_120
    private val thor60 = TelemetryReader.THOR_TOP_PANEL_CLOCK_RATIO_60

    @Test
    fun lockedToTheRefreshShowsTheNominalRate() {
        assertEquals(120, TelemetryReader.correctTaskFps(117.85f, cap = 120, clockRatio = thor120)) // measured unit
        assertEquals(120, TelemetryReader.correctTaskFps(117.83f, cap = 120, clockRatio = thor120)) // its FpsReporter
        assertEquals(120, TelemetryReader.correctTaskFps(118.4f, cap = 120, clockRatio = thor120)) // a faster unit
        assertEquals(120, TelemetryReader.correctTaskFps(120f, cap = 120, clockRatio = thor120))
    }

    @Test
    fun everySecondRefreshAt120ShowsSixty() {
        assertEquals(60, TelemetryReader.correctTaskFps(58.93f, cap = 120, clockRatio = thor120)) // half of 117.85
        assertEquals(60, TelemetryReader.correctTaskFps(59.48f, cap = 120, clockRatio = thor120)) // panel in 60 Hz mode
        assertEquals(60, TelemetryReader.correctTaskFps(59.21f, cap = 120, clockRatio = thor120))
        assertEquals(40, TelemetryReader.correctTaskFps(39.28f, cap = 120, clockRatio = thor120)) // every third
    }

    @Test
    fun aGamesOwnSixtyCapStaysSixty() {
        assertEquals(60, TelemetryReader.correctTaskFps(60.0f, cap = 120, clockRatio = thor120))
        assertEquals(60, TelemetryReader.correctTaskFps(60.3f, cap = 120, clockRatio = thor120)) // never 61
        assertEquals(60, TelemetryReader.correctTaskFps(60.0f, cap = 60, clockRatio = thor60))
    }

    @Test
    fun lockedIn60HzModeShowsSixty() {
        assertEquals(60, TelemetryReader.correctTaskFps(59.48f, cap = 60, clockRatio = thor60)) // measured unit
        assertEquals(60, TelemetryReader.correctTaskFps(59.21f, cap = 60, clockRatio = thor60)) // reported unit
    }

    @Test
    fun droppedFramesStepDownSmoothly() {
        // A 120 Hz game dropping about one frame a second.
        assertEquals(119, TelemetryReader.correctTaskFps(116.9f, cap = 120, clockRatio = thor120))
        // One frame dropped per 500 ms report: 2 FPS under the locked 117.85.
        assertEquals(117, TelemetryReader.correctTaskFps(115.85f, cap = 120, clockRatio = thor120))
        assertEquals(58, TelemetryReader.correctTaskFps(57.2f, cap = 120, clockRatio = thor120)) // half rate, one dropped
        // Well away from a target it is plain rounding: a game's own 90 cap stays 90.
        assertEquals(90, TelemetryReader.correctTaskFps(90f, cap = 120, clockRatio = thor120))
    }

    @Test
    fun correctionIsMonotonicAndReachesEveryNumber() {
        for ((cap, ratio) in listOf(60 to thor60, 120 to thor120)) {
            val shown = (0..cap * 100).map { TelemetryReader.correctTaskFps(it / 100f, cap, ratio) }
            shown.zipWithNext().forEach { (a, b) -> assertTrue("cap $cap: $a then $b", b >= a && b - a <= 1) }
            assertEquals((0..cap).toSet(), shown.toSet())
        }
    }

    @Test
    fun ratioIsPickedPerRefreshModeOnTheThorTopScreenOnly() {
        assertEquals(thor120, TelemetryReader.panelClockRatio(isThor = true, displayId = 0, cap = 120))
        assertEquals(thor60, TelemetryReader.panelClockRatio(isThor = true, displayId = 0, cap = 60))
        assertEquals(1f, TelemetryReader.panelClockRatio(isThor = false, displayId = 0, cap = 120))
        assertEquals(1f, TelemetryReader.panelClockRatio(isThor = true, displayId = 4, cap = 120)) // Thor bottom screen
    }

    @Test
    fun unknownDeviceIsPlainRounding() {
        assertEquals(118, TelemetryReader.correctTaskFps(117.85f, cap = 120, clockRatio = 1f))
        assertEquals(59, TelemetryReader.correctTaskFps(59.2f, cap = 120, clockRatio = 1f))
    }

    @Test
    fun garbageReadingsAreClamped() {
        assertEquals(0, TelemetryReader.correctTaskFps(Float.NaN, cap = 120, clockRatio = thor120))
        assertEquals(0, TelemetryReader.correctTaskFps(-5f, cap = 120, clockRatio = thor120))
        assertEquals(120, TelemetryReader.correctTaskFps(500f, cap = 120, clockRatio = thor120))
        assertEquals(120, TelemetryReader.correctTaskFps(Float.POSITIVE_INFINITY, cap = 120, clockRatio = thor120))
        assertEquals(0, TelemetryReader.correctTaskFps(60f, cap = 0, clockRatio = thor120))
    }

    @Test
    fun chooseFpsCorrectsOnlyTheTaskSource() {
        val task = TelemetryReader.chooseFps(taskFps = 117.85f, taskAgeMs = 300, globalFps = 118, cap = 120, clockRatio = thor120)
        assertEquals(120, task.fps)
        assertFalse(task.compositor)
        val global = TelemetryReader.chooseFps(taskFps = null, taskAgeMs = null, globalFps = 118, cap = 120, clockRatio = thor120)
        assertEquals(118, global.fps) // the global 1013 count is not corrected
    }

    // #136: the helper's own count from the game's layer presents, and the panel rate measured from them.

    @Test
    fun measuredRatioIsUsedWhenPlausible() {
        assertEquals(117.85f / 120f, TelemetryReader.measuredClockRatio(117.85f, 120f)!!, 0.0001f)
        assertEquals(59.49f / 60f, TelemetryReader.measuredClockRatio(59.49f, 60f)!!, 0.0001f)
        assertEquals(1f, TelemetryReader.measuredClockRatio(60.4f, 60f)!!, 0f) // at or above nominal: no correction
        assertNull(TelemetryReader.measuredClockRatio(-1f, 120f)) // not measured yet
        assertNull(TelemetryReader.measuredClockRatio(117.85f, -1f))
        assertNull(TelemetryReader.measuredClockRatio(59.49f, 120f)) // a mode switch mid-measurement
        assertNull(TelemetryReader.measuredClockRatio(Float.NaN, 120f))
    }

    @Test
    fun measuredRatioMapsTheCountedRateOntoTheNominalNumber() {
        val r120 = TelemetryReader.measuredClockRatio(117.85f, 120f)!!
        assertEquals(120, TelemetryReader.correctTaskFps(117.85f, cap = 120, clockRatio = r120))
        assertEquals(60, TelemetryReader.correctTaskFps(58.93f, cap = 120, clockRatio = r120))
        assertEquals(60, TelemetryReader.correctTaskFps(59.43f, cap = 120, clockRatio = r120)) // own 60 cap, counted
        assertEquals(119, TelemetryReader.correctTaskFps(116.9f, cap = 120, clockRatio = r120))
        val r60 = TelemetryReader.measuredClockRatio(59.49f, 60f)!!
        assertEquals(60, TelemetryReader.correctTaskFps(59.49f, cap = 60, clockRatio = r60))
        assertEquals(60, TelemetryReader.correctTaskFps(60.0f, cap = 60, clockRatio = r60))
        val bottom = TelemetryReader.measuredClockRatio(60f, 60f)!! // an exact panel: plain rounding
        assertEquals(59, TelemetryReader.correctTaskFps(59.2f, cap = 60, clockRatio = bottom))
    }

    @Test
    fun layerCountBeatsAFalseZeroFromTheReporter() {
        val r = TelemetryReader.chooseFps(
            taskFps = 0f, taskAgeMs = 300, globalFps = 118, cap = 120,
            taskId = 42, trackedMs = 9_000, clockRatio = thor120, layerFps = 117.85f,
        )
        assertEquals(120, r.fps)
        assertFalse(r.compositor)
    }

    @Test
    fun reporterCoversALayerTheHelperDidNotPick() {
        val r = TelemetryReader.chooseFps(
            taskFps = 117.8f, taskAgeMs = 300, globalFps = 118, cap = 120,
            taskId = 42, trackedMs = 9_000, clockRatio = thor120, layerFps = 0f,
        )
        assertEquals(120, r.fps)
    }

    @Test
    fun layerCountShowsAStoppedGameAsZero() {
        // Stale reporter, layer count 0: not drawing, even inside the first-report grace.
        for (tracked in listOf(500L, 9_000L)) {
            val r = TelemetryReader.chooseFps(
                taskFps = -1f, taskAgeMs = -1, globalFps = 118, cap = 120,
                taskId = 42, trackedMs = tracked, clockRatio = thor120, layerFps = 0f,
            )
            assertEquals(0, r.fps)
            assertFalse(r.compositor)
        }
    }

    @Test
    fun withoutALayerReadingTheReporterRulesStillApply() {
        // An older helper or no layer found: layerFps -1 falls back to #135's behavior.
        val stale = TelemetryReader.chooseFps(taskFps = 60f, taskAgeMs = 5_000, globalFps = 90, cap = 120, taskId = 42, trackedMs = 9_000, layerFps = -1f)
        assertEquals(0, stale.fps)
        val untracked = TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120, layerFps = -1f)
        assertEquals(90, untracked.fps)
        assertTrue(untracked.compositor)
    }

    // #135: a tracked game that stopped drawing shows 0, not the screen-wide count.

    @Test
    fun trackedAndFreshShowsTheTask() {
        val r = TelemetryReader.chooseFps(taskFps = 45f, taskAgeMs = 400, globalFps = 120, cap = 120, taskId = 42, trackedMs = 5_000)
        assertEquals(45, r.fps)
        assertFalse(r.compositor)
    }

    @Test
    fun trackedAndStaleShowsZero() {
        val r = TelemetryReader.chooseFps(taskFps = 60f, taskAgeMs = 5_000, globalFps = 90, cap = 120, taskId = 42, trackedMs = 9_000)
        assertEquals(0, r.fps)
        assertFalse(r.compositor)
        // Registered long ago and never reported: a game that isn't drawing at all.
        val never = TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120, taskId = 42, trackedMs = 3_000)
        assertEquals(0, never.fps)
        assertFalse(never.compositor)
    }

    @Test
    fun trackedWithNoReportYetWaitsOutTheGrace() {
        for (tracked in listOf(0L, 1_500L, TelemetryReader.TASK_FPS_FIRST_REPORT_GRACE_MS)) {
            val r = TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120, taskId = 42, trackedMs = tracked)
            assertEquals(90, r.fps)
            assertTrue(r.compositor)
        }
    }

    @Test
    fun untrackedFallsBackToGlobalWithTheCompositorFlag() {
        val cases = listOf(
            TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120, taskId = -1, trackedMs = -1), // no game
            TelemetryReader.chooseFps(taskFps = -1f, taskAgeMs = -1, globalFps = 90, cap = 120, taskId = 42, trackedMs = -1), // registration failed
            TelemetryReader.chooseFps(taskFps = 30f, taskAgeMs = 5_000, globalFps = 90, cap = 120, taskId = 42, trackedMs = -1), // old helper, no key
        )
        cases.forEach {
            assertEquals(90, it.fps)
            assertTrue(it.compositor)
        }
    }

    @Test
    fun chooseFpsIsCapped() {
        assertEquals(60, TelemetryReader.chooseFps(taskFps = 75f, taskAgeMs = 100, globalFps = 0, cap = 60).fps)
        assertEquals(60, TelemetryReader.chooseFps(taskFps = null, taskAgeMs = null, globalFps = 120, cap = 60).fps)
    }
}
