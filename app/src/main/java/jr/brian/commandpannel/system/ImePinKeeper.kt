package jr.brian.commandpannel.system

import android.content.SharedPreferences

/**
 * Keeps AYN's "pin keyboard to a screen" choice while Command Panel replaces the stock assistant (#102).
 *
 * Stock clears the pin at the lock screen (so the PIN pad shows on the top screen) and when its process starts, and
 * puts it back in its own unlock handler. A suppressed stock process only runs for a moment after each screen on/off
 * ([StockCoexistence]), so it clears the pin and is frozen again before the unlock that would restore it. This class
 * takes over that half: it remembers the user's choice and puts it back on unlock, after each freeze and after stock
 * restarts. Like stock, it clears the pin while the lock screen is up.
 *
 * The mode lives in the vendor `IWindowManager` (via the root helper). [Pin.get] returns -1 when the helper is down
 * or the firmware lacks the API, and then nothing here does anything. Pure apart from [Pin] and [Store], so it's
 * unit-tested.
 */
class ImePinKeeper(private val pin: Pin, private val store: Store) {

    interface Pin {
        /** The current mode, -1 when unknown. */
        fun get(): Int
        fun set(mode: Int): Boolean
    }

    interface Store {
        /** The user's choice, -1 until one is known. */
        var expected: Int
        /** True while the pin is cleared for the lock screen and owed back on unlock. */
        var pending: Boolean
    }

    /**
     * Stock was in charge until now (the replacement is being turned on), so its live value is the user's choice,
     * not pinned included.
     */
    fun adopt(locked: Boolean) {
        if (locked) return
        val live = pin.get()
        if (live < 0) return
        store.expected = live
        store.pending = false
    }

    /**
     * Remembers a pin the user still has (screen off, shutdown, startup). A 0 isn't taken: with stock frozen, the
     * only thing that clears the pin is a reset, and the user changes it in stock's own settings, which [adopt] sees.
     */
    fun remember(locked: Boolean) {
        if (locked || store.pending) return
        val live = pin.get()
        if (live > 0) store.expected = live
    }

    /**
     * Puts the pin where it belongs right now: cleared while [locked] (and owed back), the user's choice otherwise.
     * Returns the mode it wrote, or null if nothing changed.
     */
    fun reassert(locked: Boolean): Int? {
        val want = store.expected
        if (want <= 0) {
            store.pending = false
            return null
        }
        val live = pin.get()
        if (live < 0) return null
        val target = if (locked) 0 else want
        store.pending = locked
        if (live == target) return null
        return target.takeIf { pin.set(it) }
    }

    /** [Store] over the app prefs, written with `commit` since the last write can come right before a shutdown. */
    class PrefsStore(private val prefs: SharedPreferences) : Store {
        override var expected: Int
            get() = prefs.getInt(KEY_EXPECTED, -1)
            set(value) { if (value != expected) prefs.edit().putInt(KEY_EXPECTED, value).commit() }
        override var pending: Boolean
            get() = prefs.getBoolean(KEY_PENDING, false)
            set(value) { if (value != pending) prefs.edit().putBoolean(KEY_PENDING, value).commit() }
    }

    companion object {
        const val KEY_EXPECTED = "ime_pin_expected"
        const val KEY_PENDING = "ime_pin_pending"
    }
}
