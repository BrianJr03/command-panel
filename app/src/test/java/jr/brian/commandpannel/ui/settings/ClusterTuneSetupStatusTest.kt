package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.ui.overlay.ClusterTunePageModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #113: ClusterTune setup when it isn't installed or ready. */
class ClusterTuneSetupStatusTest {

    private val s = ClusterTuneSetupStatus
    private val ready = ClusterTuneSectionStatus.Ready("pserver")

    @Test
    fun `tile off and not installed shows isn't installed`() {
        // The repository is idle with the tile off, so its status is still Checking.
        assertEquals(
            ClusterTuneSectionStatus.NotInstalled,
            s.shown(tileOn = false, status = ClusterTuneSectionStatus.Checking, installed = false),
        )
    }

    @Test
    fun `tile off and installed shows nothing`() {
        assertNull(s.shown(tileOn = false, status = ClusterTuneSectionStatus.Checking, installed = true))
        assertNull(s.shown(tileOn = false, status = ready, installed = true))
    }

    @Test
    fun `tile on shows what ClusterTune says`() {
        assertEquals(ready, s.shown(tileOn = true, status = ready, installed = true))
        assertEquals(
            ClusterTuneSectionStatus.AccessPending,
            s.shown(tileOn = true, status = ClusterTuneSectionStatus.AccessPending, installed = true),
        )
        assertEquals(
            ClusterTuneSectionStatus.Checking,
            s.shown(tileOn = true, status = ClusterTuneSectionStatus.Checking, installed = true),
        )
    }

    @Test
    fun `tile on, not installed, still asking shows isn't installed at once`() {
        assertEquals(
            ClusterTuneSectionStatus.NotInstalled,
            s.shown(tileOn = true, status = ClusterTuneSectionStatus.Checking, installed = false),
        )
        assertEquals(
            ClusterTuneSectionStatus.NotInstalled,
            s.shown(tileOn = true, status = ClusterTuneSectionStatus.NotAnswering, installed = false),
        )
        // An answer from ClusterTune wins over the package manager.
        assertEquals(ready, s.shown(tileOn = true, status = ready, installed = false))
    }

    @Test
    fun `the panel page points to the companion once ClusterTune answered with something other than ready`() {
        assertFalse(ClusterTunePageModel.showSetup(ClusterTuneStatus.Unknown))
        assertFalse(ClusterTunePageModel.showSetup(ClusterTuneStatus.Ready))
        assertTrue(ClusterTunePageModel.showSetup(ClusterTuneStatus.NotInstalled))
        assertTrue(ClusterTunePageModel.showSetup(ClusterTuneStatus.AccessPending))
        assertTrue(ClusterTunePageModel.showSetup(ClusterTuneStatus.AccessDenied))
        assertTrue(ClusterTunePageModel.showSetup(ClusterTuneStatus.Unavailable("no_execution_method")))
        assertTrue(ClusterTunePageModel.showSetup(ClusterTuneStatus.Failed("boom")))
    }

    @Test
    fun `the companion link opens the ClusterTune section`() {
        assertEquals("clustertune", SettingsCategory.CLUSTERTUNE.key)
    }
}
