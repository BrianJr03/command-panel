package jr.brian.commandpannel.system

import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.settings.ClusterTuneSectionStatus
import jr.brian.commandpannel.ui.settings.ClusterTuneSetupStatus
import jr.brian.commandpannel.ui.settings.ClusterTuneSourceState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** #140: no ClusterTune API provider (not installed, or too old) never crashes, and registering is retried. */
class ClusterTuneProviderTest {

    /** A registrar whose provider can come and go, and whose register() can throw like the platform does. */
    private class FakeRegistrar(
        var presence: CtPresence = CtPresence.PROVIDER,
        var throwOnRegister: RuntimeException? = null,
    ) : CtObserverRegistrar {
        var registers = 0
        var unregisters = 0
        var registered = false

        override fun presence() = presence

        override fun register() {
            registers++
            throwOnRegister?.let { throw it }
            registered = true
        }

        override fun unregister() {
            unregisters++
            registered = false
        }
    }

    @Test
    fun `presence tells a missing ClusterTune from one too old for the API`() {
        assertEquals(CtPresence.PROVIDER, CtPresence.of(packageInstalled = true, providerPresent = true))
        assertEquals(CtPresence.PROVIDER, CtPresence.of(packageInstalled = false, providerPresent = true))
        assertEquals(CtPresence.NEEDS_UPDATE, CtPresence.of(packageInstalled = true, providerPresent = false))
        assertEquals(CtPresence.MISSING, CtPresence.of(packageInstalled = false, providerPresent = false))
        assertNull(CtPresence.PROVIDER.missingStatus)
        assertEquals(ClusterTuneStatus.NeedsUpdate, CtPresence.NEEDS_UPDATE.missingStatus)
        assertEquals(ClusterTuneStatus.NotInstalled, CtPresence.MISSING.missingStatus)
    }

    @Test
    fun `no provider never registers and says why`() {
        val r = FakeRegistrar(presence = CtPresence.MISSING)
        val link = CtObserverLink(r)
        assertEquals(CtLinkResult.Missing(ClusterTuneStatus.NotInstalled, null), link.link())
        r.presence = CtPresence.NEEDS_UPDATE
        assertEquals(CtLinkResult.Missing(ClusterTuneStatus.NeedsUpdate, null), link.link())
        assertEquals(0, r.registers)
        assertFalse(link.linked)
    }

    @Test
    fun `a register that throws leaves the link unregistered instead of crashing`() {
        // The platform throws SecurityException ("Failed to find provider ...") for an authority with no provider.
        val security = SecurityException("Failed to find provider com.aure.clustertune.api for user 0")
        val r = FakeRegistrar(throwOnRegister = security)
        val link = CtObserverLink(r)
        val result = link.link()
        assertEquals(CtLinkResult.Missing(ClusterTuneStatus.NotInstalled, security), result)
        assertFalse(link.linked)

        r.throwOnRegister = IllegalArgumentException("Unknown authority")
        assertTrue(link.link() is CtLinkResult.Missing)
        assertFalse(link.linked)
        // Unlinking something never registered doesn't call unregister.
        link.unlink()
        assertEquals(0, r.unregisters)
    }

    @Test
    fun `registering is retried once the provider exists`() {
        val r = FakeRegistrar(presence = CtPresence.NEEDS_UPDATE)
        val link = CtObserverLink(r)
        assertTrue(link.link() is CtLinkResult.Missing)
        // ClusterTune updated: the next try registers.
        r.presence = CtPresence.PROVIDER
        assertEquals(CtLinkResult.Linked, link.link())
        assertTrue(link.linked)
        assertTrue(r.registered)
        // Already linked: no second registration.
        assertEquals(CtLinkResult.Linked, link.link())
        assertEquals(1, r.registers)
        link.unlink()
        assertFalse(link.linked)
        assertEquals(1, r.unregisters)
    }

    @Test
    fun `a presence lookup that throws still tries, and the register's throw is caught`() {
        val r = object : CtObserverRegistrar {
            override fun presence(): CtPresence = throw IllegalStateException("package manager died")
            override fun register() = throw SecurityException("no provider")
            override fun unregister() = Unit
        }
        assertTrue(CtObserverLink(r).link() is CtLinkResult.Missing)
    }

    @Test
    fun `a missing provider blocks calls, and the client shows it without calling`() {
        assertTrue(ClusterTuneStatus.NeedsUpdate.blocksCalls)
        assertTrue(ClusterTuneStatus.NeedsUpdate.noProvider)
        assertTrue(ClusterTuneStatus.NotInstalled.noProvider)
        assertFalse(ClusterTuneStatus.AccessDenied.noProvider)

        var calls = 0
        val client = ClusterTuneClient { _, _, _ -> calls++; Reply.notInstalled() }
        client.markMissing(ClusterTuneStatus.NeedsUpdate)
        assertEquals(ClusterTuneStatus.NeedsUpdate, client.ui.value.status)
        assertEquals(0, calls)
        // The watchdog doesn't wait on it, so nothing offers Reconnect or spins.
        assertFalse(CtWatchdog.waiting(ClusterTuneStatus.NeedsUpdate))
    }

    @Test
    fun `a call without the provider reports needs update when ClusterTune is installed`() {
        assertEquals(ClusterTuneStatus.NeedsUpdate, ClusterTuneParser.status(Reply.noProvider(CtPresence.NEEDS_UPDATE)))
        assertEquals(ClusterTuneStatus.NotInstalled, ClusterTuneParser.status(Reply.noProvider(CtPresence.MISSING)))
        val client = ClusterTuneClient { _, _, _ -> Reply.needsUpdate() }
        client.refresh(CtRead.entries.toSet())
        assertEquals(ClusterTuneStatus.NeedsUpdate, client.ui.value.status)
    }

    @Test
    fun `needs update shows on the tile, the panel page and the section`() {
        val ui = ClusterTuneUi(status = ClusterTuneStatus.NeedsUpdate)
        assertEquals(CtTileTitle.Res(R.string.tile_clustertune_needs_update), ClusterTuneTile.title(ui))
        assertEquals(R.string.msg_clustertune_needs_update, ClusterTuneTile.messageFor(ClusterTuneStatus.NeedsUpdate))
        assertFalse(ClusterTuneTile.active(ui))
        assertEquals(ClusterTuneSectionStatus.NeedsUpdate, ClusterTuneSourceState.from(ui).status)

        val s = ClusterTuneSetupStatus
        // Tile off: from the package manager alone.
        assertEquals(
            ClusterTuneSectionStatus.NeedsUpdate,
            s.shown(tileOn = false, status = ClusterTuneSectionStatus.Checking, installed = false, needsUpdate = true),
        )
        assertEquals(
            ClusterTuneSectionStatus.NotInstalled,
            s.shown(tileOn = false, status = ClusterTuneSectionStatus.Checking, installed = false, needsUpdate = false),
        )
        // Tile on: the repository's own status.
        assertEquals(
            ClusterTuneSectionStatus.NeedsUpdate,
            s.shown(tileOn = true, status = ClusterTuneSectionStatus.NeedsUpdate, installed = false, needsUpdate = true),
        )
    }

    @Test
    fun `a revert or restore with no provider counts as gone`() {
        assertEquals(CtRevertResult.GONE, ClusterTuneKeep.revertResult(ClusterTuneStatus.NeedsUpdate, null))
        assertEquals(CtRevertResult.GONE, ClusterTuneKeep.revertResult(ClusterTuneStatus.NotInstalled, null))
    }
}
