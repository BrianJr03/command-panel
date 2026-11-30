package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImePinKeeperTest {

    private class FakePin(var mode: Int) : ImePinKeeper.Pin {
        val writes = mutableListOf<Int>()
        override fun get() = mode
        override fun set(mode: Int): Boolean {
            if (this.mode < 0) return false
            this.mode = mode
            writes += mode
            return true
        }
    }

    private class FakeStore : ImePinKeeper.Store {
        override var expected = -1
        override var pending = false
    }

    private val pin = FakePin(2)
    private val store = FakeStore()
    private val keeper = ImePinKeeper(pin, store)

    @Test
    fun lockClearsAndUnlockRestores() {
        keeper.adopt(locked = false)
        assertEquals(0, keeper.reassert(locked = true))
        assertTrue(store.pending)
        assertEquals(2, keeper.reassert(locked = false))
        assertFalse(store.pending)
        assertEquals(listOf(0, 2), pin.writes)
    }

    @Test
    fun stockResetIsUndoneAfterTheFreeze() {
        keeper.adopt(locked = false)
        pin.mode = 0 // stock cleared it during its unfreeze window
        assertEquals(2, keeper.reassert(locked = false))
    }

    @Test
    fun rebootKeepsTheSavedChoice() {
        keeper.adopt(locked = false)
        keeper.remember(locked = false) // shutdown
        pin.mode = 0 // stock clears it as it starts
        keeper.remember(locked = false) // startup reads the cleared value but doesn't take it
        assertEquals(2, store.expected)
        assertNull(keeper.reassert(locked = true)) // boots to the lock screen: already cleared, now owed
        assertTrue(store.pending)
        assertEquals(2, keeper.reassert(locked = false))
    }

    @Test
    fun rememberSkipsWhileLockedOrOwed() {
        keeper.adopt(locked = false)
        pin.mode = 1
        keeper.remember(locked = true)
        assertEquals(2, store.expected)
        store.pending = true
        keeper.remember(locked = false)
        assertEquals(2, store.expected)
        store.pending = false
        keeper.remember(locked = false)
        assertEquals(1, store.expected)
    }

    @Test
    fun adoptTakesNotPinned() {
        pin.mode = 0
        keeper.adopt(locked = false)
        assertEquals(0, store.expected)
        assertNull(keeper.reassert(locked = true))
        assertNull(keeper.reassert(locked = false))
        assertTrue(pin.writes.isEmpty())
    }

    @Test
    fun unknownChoiceWritesNothing() {
        assertNull(keeper.reassert(locked = true))
        assertNull(keeper.reassert(locked = false))
        assertTrue(pin.writes.isEmpty())
    }

    @Test
    fun unsupportedFirmwareIsANoOp() {
        val none = FakePin(-1)
        val k = ImePinKeeper(none, store)
        k.adopt(locked = false)
        k.remember(locked = false)
        assertEquals(-1, store.expected)
        store.expected = 2
        assertNull(k.reassert(locked = false))
        assertTrue(none.writes.isEmpty())
    }
}
