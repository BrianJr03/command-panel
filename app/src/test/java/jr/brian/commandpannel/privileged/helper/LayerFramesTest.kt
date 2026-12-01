package jr.brian.commandpannel.privileged.helper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LayerFramesTest {

    /** The Thor's top panel at 120 Hz: 117.85 Hz real (8.485 ms) against a nominal 8.333 ms. */
    private val real120 = 1e9 / 117.85
    private val nominal120 = 8_333_333L

    /** [count] presents every [everyVsyncs] real vsyncs, the last at [lastNs]. */
    private fun presents(count: Int, everyVsyncs: Int, lastNs: Long, periodNs: Double = real120): List<Long> =
        (0 until count).map { lastNs - Math.round((count - 1 - it) * everyVsyncs * periodNs) }

    @Test
    fun parsesLatencyKeepingSetPresentsOnly() {
        val out = """
            8333333
            342633197164554	342633232954397	342633198377731
            342633219469606	342633249762002	342633220796533
            0	0	0
            342633240000000	9223372036854775807	342633241000000
        """.trimIndent()
        val l = LayerFrames.parseLatency(out)!!
        assertEquals(8_333_333L, l.nominalPeriodNs)
        assertEquals(listOf(342633232954397L, 342633249762002L), l.presentsNs)
    }

    @Test
    fun unknownLayerHasAPeriodButNoPresents() {
        assertEquals(emptyList<Long>(), LayerFrames.parseLatency("16666666\n")!!.presentsNs)
        assertNull(LayerFrames.parseLatency(""))
        assertNull(LayerFrames.parseLatency("garbage\n1 2 3"))
    }

    @Test
    fun layerCandidatesPreferSurfaceViewBlastAndSkipContainers() {
        val list = """
            Task=4538#75433
            b3a38b3 ActivityRecordInputSink com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity#75441
            ActivityRecord{838b26e u0 com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity}#75434
            7798dde com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity#75443
            com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity#75450
            Background for SurfaceView[com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity]#75452
            SurfaceView[com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity]#75451
            SurfaceView[com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity](BLAST)#75453
            Bounds for - com.srylain.CloneHero#75454
            com.srylain.CloneHeroExtra/x.Main#9
        """.trimIndent()
        assertEquals(
            listOf(
                "SurfaceView[com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity](BLAST)#75453",
                "com.srylain.CloneHero/com.unity3d.player.UnityPlayerActivity#75450",
            ),
            LayerFrames.layerCandidates(list, "com.srylain.CloneHero"),
        )
        assertEquals(emptyList<String>(), LayerFrames.layerCandidates(list, ""))
        assertEquals(emptyList<String>(), LayerFrames.layerCandidates(list, "org.other"))
    }

    @Test
    fun lockedGameReadsTheRealPanelRate() {
        val now = 500_000_000_000L
        val p = presents(127, 1, lastNs = now - 3_000_000) // the dump lands 3 ms after the last present
        val r = LayerFrames.rate(p, now)
        assertEquals(117.85f, r.fps, 0.01f)
        assertEquals(118, r.frames) // the last second of the 127-frame buffer
    }

    @Test
    fun everySecondRefreshReadsHalf() {
        val now = 500_000_000_000L
        assertEquals(117.85f / 2, LayerFrames.rate(presents(64, 2, now - 5_000_000), now).fps, 0.01f)
    }

    @Test
    fun wallClockSixtyCapReadsSixty() {
        // A game presenting on its own 60 FPS clock: each frame lands on the first real vsync after its deadline.
        val now = 500_000_000_000L
        val start = now - 1_200_000_000L
        val p = (0 until 72).map { i ->
            val want = start + Math.round(i * 1e9 / 60)
            start + Math.round(Math.ceil((want - start) / real120) * real120)
        }
        assertEquals(60f, LayerFrames.rate(p, now).fps, 0.6f)
    }

    @Test
    fun stoppedGameReadsZeroAndAStoppingOneReadsLower() {
        val now = 500_000_000_000L
        assertEquals(0f, LayerFrames.rate(presents(127, 1, now - 2_000_000_000), now).fps, 0f) // paused 2 s ago
        assertEquals(0f, LayerFrames.rate(emptyList(), now).fps, 0f)
        assertEquals(0f, LayerFrames.rate(listOf(now - 10_000_000), now).fps, 0f) // one frame is no rate
        val stopping = LayerFrames.rate(presents(127, 1, now - 400_000_000), now).fps // stopped 400 ms ago
        assertTrue("stopping reads $stopping", stopping in 50f..80f)
    }

    @Test
    fun periodAccumulatesTheRealRateAcrossSamples() {
        val acc = LayerFrames.PeriodAccumulator()
        assertEquals(-1f, acc.realHz())
        val t = 500_000_000_000L
        val first = presents(127, 1, t)
        acc.add(nominal120, first, display = 0)
        assertEquals(117.85f, acc.realHz(), 0.01f)
        assertEquals(120f, acc.nominalHz(), 0.01f)
        // The next dump overlaps the first: its old presents aren't counted twice, the gap across polls is skipped.
        acc.add(nominal120, first.takeLast(20) + presents(127, 1, t + 1_500_000_000L), display = 0)
        assertEquals(117.85f, acc.realHz(), 0.01f)
        // Half-rate and mixed intervals are on the grid too.
        acc.add(nominal120, presents(60, 2, t + 3_000_000_000L), display = 0)
        assertEquals(117.85f, acc.realHz(), 0.01f)
    }

    @Test
    fun periodStartsOverOnAModeOrDisplayChange() {
        val acc = LayerFrames.PeriodAccumulator()
        val t = 500_000_000_000L
        acc.add(nominal120, presents(127, 1, t), display = 0)
        acc.add(16_666_666L, presents(10, 1, t + 2_000_000_000L, periodNs = 1e9 / 59.49), display = 0)
        assertEquals(-1f, acc.realHz()) // 9 vsyncs in 60 Hz mode: not enough yet
        acc.add(16_666_666L, presents(60, 1, t + 4_000_000_000L, periodNs = 1e9 / 59.49), display = 0)
        assertEquals(59.49f, acc.realHz(), 0.01f)
        acc.add(16_666_666L, presents(60, 1, t + 6_000_000_000L, periodNs = 1e9 / 60.0), display = 4)
        assertEquals(60f, acc.realHz(), 0.01f)
    }

    @Test
    fun offGridIntervalsAreIgnored() {
        val acc = LayerFrames.PeriodAccumulator()
        // A 13 ms interval is 1.56 nominal vsyncs at 120: not on the grid, so it doesn't skew the period.
        val t = 500_000_000_000L
        val p = presents(60, 1, t) + listOf(t + 13_000_000L)
        acc.add(nominal120, p, display = 0)
        assertEquals(117.85f, acc.realHz(), 0.01f)
    }
}
