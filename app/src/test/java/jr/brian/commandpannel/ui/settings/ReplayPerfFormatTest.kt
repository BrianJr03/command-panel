package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.ui.settings.ReplayPerfFormat.Size
import jr.brian.commandpannel.ui.settings.ReplayPerfFormat.SizeUnit
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplayPerfFormatTest {
    private val mib = 1024L * 1024L
    private val gib = 1024L * mib

    @Test fun zeroReadsAsZeroKb() = assertEquals(Size(SizeUnit.KB, 0.0), ReplayPerfFormat.size(0))

    @Test fun negativeReadsAsZeroKb() = assertEquals(Size(SizeUnit.KB, 0.0), ReplayPerfFormat.size(-5))

    @Test fun underOneMbIsWholeKb() {
        assertEquals(Size(SizeUnit.KB, 512.0), ReplayPerfFormat.size(512L * 1024))
        assertEquals(Size(SizeUnit.KB, 2.0), ReplayPerfFormat.size(1536))
    }

    @Test fun justUnderOneMbMovesUpInsteadOf1024Kb() {
        val s = ReplayPerfFormat.size(mib - 100)
        assertEquals(SizeUnit.MB, s.unit)
    }

    @Test fun megabytesKeepTheFraction() {
        val s = ReplayPerfFormat.size(150L * mib + mib / 2)
        assertEquals(SizeUnit.MB, s.unit)
        assertEquals(150.5, s.value, 1e-9)
    }

    @Test fun justUnderOneGbMovesUpInsteadOf1024Mb() {
        assertEquals(SizeUnit.GB, ReplayPerfFormat.size(gib - mib / 50).unit)
        assertEquals(SizeUnit.MB, ReplayPerfFormat.size(gib - mib).unit)
    }

    @Test fun gigabytes() {
        val s = ReplayPerfFormat.size(gib + gib / 4)
        assertEquals(SizeUnit.GB, s.unit)
        assertEquals(1.25, s.value, 1e-9)
    }

    @Test fun seconds() {
        assertEquals(0.0, ReplayPerfFormat.seconds(-1), 0.0)
        assertEquals(1.234, ReplayPerfFormat.seconds(1234), 1e-9)
    }
}
