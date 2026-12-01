package jr.brian.commandpannel.system

import android.content.ComponentCallbacks2
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Routes the Application's `onTrimMemory` to the caches that can give memory back (#130). A cache registers itself
 * (usually on first use), so it stays decoupled from the Application; a registered trim must only drop what can be
 * rebuilt on the next load, never something a screen is drawing right now.
 *
 * Which levels release caches: Android 13 (the Thor) still delivers the `RUNNING_*` levels to a running process, and
 * Android 14+ only delivers [ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN] and [ComponentCallbacks2.TRIM_MEMORY_BACKGROUND].
 * Every level from `RUNNING_LOW` up releases them; `RUNNING_MODERATE` (the gentlest hint) does nothing.
 */
object MemoryTrim : TrimRouter()

/** [MemoryTrim]'s routing, a class of its own so tests get a fresh one. */
open class TrimRouter {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    /** Whether [level] (a `TRIM_MEMORY_*` value) should release the registered caches. */
    @Suppress("DEPRECATION") // RUNNING_* are deprecated on API 34+, but the Thor (Android 13) still sends them.
    fun releasesCaches(level: Int): Boolean = when (level) {
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> false
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
        ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
        ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN,
        ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
        ComponentCallbacks2.TRIM_MEMORY_MODERATE,
        ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> true
        // A level added after these: anything at or past RUNNING_LOW is at least as urgent.
        else -> level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
    }

    /** Adds [onTrim], run (on the main thread) whenever a trim releases caches. */
    fun register(onTrim: () -> Unit) {
        listeners += onTrim
    }

    /** From `onTrimMemory`: runs every registered trim when [level] releases caches. */
    fun onTrimMemory(level: Int) {
        if (!releasesCaches(level)) return
        listeners.forEach { runCatching(it) }
    }
}
