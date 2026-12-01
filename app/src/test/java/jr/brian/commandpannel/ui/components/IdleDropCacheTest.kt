package jr.brian.commandpannel.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class IdleDropCacheTest {
    /** A fake clock: scheduled actions run when [advance] passes their time. */
    private class FakeScheduler : DelayScheduler {
        var now = 0L
        private val pending = mutableListOf<Pair<Long, () -> Unit>>()

        override fun schedule(delayMs: Long, action: () -> Unit) {
            pending += (now + delayMs) to action
        }

        fun advance(ms: Long) {
            val until = now + ms
            while (true) {
                val next = pending.filter { it.first <= until }.minByOrNull { it.first } ?: break
                pending.remove(next)
                now = next.first
                next.second()
            }
            now = until
        }
    }

    private val clock = FakeScheduler()
    private val drops = mutableListOf<Pair<String, Int>>()
    private val cache = IdleDropCache<Any>(
        capacity = 2, idleDropMs = 60_000, afterTrimDropMs = 2_000, scheduler = clock,
        onDropped = { reason, n -> drops += reason to n },
    )

    @Test
    fun `keeps the two newest entries`() {
        cache.acquire()
        val a = Any(); val b = Any(); val c = Any()
        cache.put("a", a); cache.put("b", b)
        cache.get("a") // a is now the newest
        cache.put("c", c)
        assertSame(a, cache.get("a"))
        assertNull(cache.get("b"))
        assertSame(c, cache.get("c"))
    }

    @Test
    fun `trim drops everything at once and reports it`() {
        cache.put("a", Any()); cache.put("b", Any())
        cache.trim()
        assertEquals(0, cache.size)
        assertEquals(listOf("trim" to 2), drops)
    }

    @Test
    fun `trim on an empty cache reports nothing`() {
        cache.trim()
        assertEquals(emptyList<Pair<String, Int>>(), drops)
    }

    @Test
    fun `nothing is dropped while in use, however long`() {
        cache.acquire()
        cache.put("a", Any())
        clock.advance(10 * 60_000)
        assertEquals(1, cache.size)
        assertEquals(emptyList<Pair<String, Int>>(), drops)
    }

    @Test
    fun `drops a minute after the last user lets go`() {
        cache.acquire()
        cache.put("a", Any())
        cache.release()
        clock.advance(59_999)
        assertEquals(1, cache.size)
        clock.advance(1)
        assertEquals(0, cache.size)
        assertEquals(listOf("idle" to 1), drops)
    }

    @Test
    fun `reopening within the minute keeps the entry and restarts the countdown`() {
        val a = Any()
        cache.acquire(); cache.put("a", a); cache.release()
        clock.advance(50_000)
        cache.acquire()
        assertSame(a, cache.get("a"))
        clock.advance(30_000) // the old countdown's time passes while in use
        cache.release()
        clock.advance(59_000)
        assertSame(a, cache.get("a"))
        clock.advance(1_000)
        assertNull(cache.get("a"))
        assertEquals(listOf("idle" to 1), drops)
    }

    @Test
    fun `waits for every user`() {
        cache.acquire(); cache.acquire()
        cache.put("a", Any())
        cache.release()
        clock.advance(120_000)
        assertEquals(1, cache.size)
        cache.release()
        clock.advance(60_000)
        assertEquals(0, cache.size)
    }

    @Test
    fun `an entry put with no users (a load finishing after a drop) is not kept for good`() {
        cache.acquire(); cache.put("a", Any()); cache.release()
        clock.advance(60_000)
        assertEquals(listOf("idle" to 1), drops)
        cache.put("late", Any()) // decoding while the drop ran
        clock.advance(60_000)
        assertEquals(0, cache.size)
        assertEquals(listOf("idle" to 1, "idle" to 1), drops)
    }

    @Test
    fun `a trim while in use frees soon after the release`() {
        cache.acquire(); cache.put("a", Any())
        cache.trim()
        assertEquals(listOf("trim" to 1), drops)
        cache.release()
        clock.advance(2_000)
        // Nothing left to drop, but the on-screen image is now unused: report so its memory is collected.
        assertEquals(listOf("trim" to 1, "idle" to 0), drops)
        clock.advance(120_000)
        assertEquals(2, drops.size)
    }

    @Test
    fun `an idle release with nothing cached schedules nothing`() {
        cache.acquire(); cache.release()
        clock.advance(120_000)
        assertEquals(emptyList<Pair<String, Int>>(), drops)
    }

    @Test
    fun `an extra release is ignored`() {
        cache.release()
        cache.acquire(); cache.put("a", Any())
        cache.release(); cache.release()
        clock.advance(30_000)
        cache.acquire()
        clock.advance(60_000)
        assertEquals(1, cache.size)
    }
}
