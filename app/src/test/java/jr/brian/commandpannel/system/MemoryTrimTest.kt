package jr.brian.commandpannel.system

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@Suppress("DEPRECATION")
class MemoryTrimTest {
    private val releasing = listOf(
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
        ComponentCallbacks2.TRIM_MEMORY_MODERATE,
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
    )

    @Test
    fun `running low and every level above it release caches`() {
        val router = TrimRouter()
        releasing.forEach { assertTrue("level $it", router.releasesCaches(it)) }
    }

    @Test
    fun `running moderate and unknown low levels keep caches`() {
        val router = TrimRouter()
        assertFalse(router.releasesCaches(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE))
        assertFalse(router.releasesCaches(0))
        assertFalse(router.releasesCaches(7))
    }

    @Test
    fun `an unknown level past running low releases caches`() {
        assertTrue(TrimRouter().releasesCaches(90))
    }

    @Test
    fun `releasing levels run every registered trim, others none`() {
        val router = TrimRouter()
        var a = 0
        var b = 0
        router.register { a++ }
        router.register { b++ }
        router.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE)
        assertEquals(0, a)
        releasing.forEach { router.onTrimMemory(it) }
        assertEquals(releasing.size, a)
        assertEquals(releasing.size, b)
    }

    @Test
    fun `a failing trim doesn't stop the others`() {
        val router = TrimRouter()
        var ran = false
        router.register { error("boom") }
        router.register { ran = true }
        router.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
        assertTrue(ran)
    }
}
