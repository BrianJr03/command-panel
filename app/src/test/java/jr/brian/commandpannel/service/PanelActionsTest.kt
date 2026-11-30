package jr.brian.commandpannel.service

import jr.brian.commandpannel.system.SettingsRepository
import jr.brian.commandpannel.ui.overlay.OverlayActions
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * #125: the panel's actions must reach the repository. [OverlayActions] gives most methods a no-op body, so a delegate
 * that misses one compiles and runs, and the panel control silently does nothing (the Ongoing header never opened:
 * an incremental build left the service's delegate without `setShadeOngoingExpanded`). These read the compiled classes,
 * so a stale delegate fails here.
 */
class PanelActionsTest {

    private fun Method.signature() = name + parameterTypes.joinToString(",", "(", ")") { it.name }

    private val actionMethods: List<Method> = OverlayActions::class.java.declaredMethods
        .filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }

    private fun missingIn(cls: Class<*>): List<String> {
        val declared = cls.declaredMethods.filter { !it.isSynthetic }.map { it.signature() }.toSet()
        return actionMethods.map { it.signature() }.filter { it !in declared }
    }

    @Test
    fun `the interface has methods to check`() {
        assertTrue(actionMethods.any { it.name == "setShadeOngoingExpanded" })
    }

    @Test
    fun `the panel's actions forward every OverlayActions method`() {
        val missing = missingIn(PanelActions::class.java)
        assertTrue("PanelActions doesn't forward: $missing (rebuild clean)", missing.isEmpty())
    }

    @Test
    fun `the repository implements every System Shade action`() {
        val shade = missingIn(SettingsRepository::class.java).filter { it.contains("Shade", ignoreCase = true) }
        assertTrue("SettingsRepository leaves these as no-ops: $shade", shade.isEmpty())
    }
}
