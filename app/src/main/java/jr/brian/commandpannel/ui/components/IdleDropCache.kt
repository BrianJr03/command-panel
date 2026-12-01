package jr.brian.commandpannel.ui.components

/** Runs an action after a delay (the main looper in the app, a fake clock in tests). */
fun interface DelayScheduler {
    fun schedule(delayMs: Long, action: () -> Unit)
}

/**
 * A small LRU cache of [capacity] entries that gives its memory back (#130): [trim] empties it at once, and it empties
 * itself [idleDropMs] after its last user lets go ([acquire] / [release], e.g. the panel showing and hiding), so a big
 * decoded image isn't held all day for an instant reopen.
 *
 * Dropping an entry only drops the cache's reference: a screen still drawing it keeps its own, and the next load decodes
 * it again. [onDropped] runs after a drop that let something go (the app asks for a GC there, so a bitmap's native or GPU
 * memory goes back now instead of whenever the next GC happens). After a [trim] while in use, the memory only frees
 * once the users let go, so that drop comes [afterTrimDropMs] after the release instead of [idleDropMs].
 *
 * Thread-safe: [get] and [put] may run on any thread, the rest on one thread (the main thread in the app). An entry
 * [put] after a drop (a load that was decoding while it ran) is never kept for good: with no users it starts the idle
 * countdown again.
 */
class IdleDropCache<V : Any>(
    private val capacity: Int,
    private val idleDropMs: Long,
    private val afterTrimDropMs: Long,
    private val scheduler: DelayScheduler,
    private val onDropped: (reason: String, count: Int) -> Unit,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, V>(capacity, 0.75f, true)
    private var users = 0
    /** Bumped by every [acquire] and every new countdown, so an older countdown that fires does nothing. */
    private var generation = 0L
    private var countdown = false
    /** A [trim] dropped entries while someone was using the cache: their memory frees only after the release. */
    private var trimmedInUse = false

    val size: Int get() = synchronized(lock) { entries.size }

    fun get(key: String): V? = synchronized(lock) { entries[key] }

    fun put(key: String, value: V) {
        synchronized(lock) {
            entries[key] = value
            while (entries.size > capacity) entries.remove(entries.keys.first())
            if (users == 0 && !countdown) startCountdown(idleDropMs)
        }
    }

    /** Someone started drawing from the cache (the panel showed): no idle drop until they [release]. */
    fun acquire() {
        synchronized(lock) {
            users++
            generation++
            countdown = false
        }
    }

    fun release() {
        synchronized(lock) {
            if (users == 0) return
            users--
            if (users > 0) return
            if (trimmedInUse) startCountdown(afterTrimDropMs)
            else if (entries.isNotEmpty()) startCountdown(idleDropMs)
        }
    }

    /** Android asked for memory: drops every entry now. */
    fun trim() {
        val dropped = synchronized(lock) {
            val n = entries.size
            entries.clear()
            if (users > 0 && n > 0) trimmedInUse = true
            n
        }
        if (dropped > 0) onDropped("trim", dropped)
    }

    private fun startCountdown(delayMs: Long) {
        val gen = ++generation
        countdown = true
        scheduler.schedule(delayMs) { onCountdown(gen) }
    }

    private fun onCountdown(gen: Long) {
        val dropped = synchronized(lock) {
            if (gen != generation || users > 0) return
            countdown = false
            val n = entries.size
            entries.clear()
            val any = n > 0 || trimmedInUse
            trimmedInUse = false
            if (any) n else -1
        }
        if (dropped >= 0) onDropped("idle", dropped)
    }
}
