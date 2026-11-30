package jr.brian.commandpannel.system

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import jr.brian.commandpannel.privileged.ThorRgbController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * "System colors from Ambient LED" (#101): while on, Android's Material You colors are seeded from the ambient light
 * color ([MonetSeed]). Turning it on saves the user's own setting; turning it off puts that back.
 *
 * The service runs [start] for as long as it lives: it follows LED color changes (debounced, so dragging the color
 * picker doesn't restyle the system on every step), and when something else rewrites the setting (a wallpaper change,
 * a color picked in Android's settings) it keeps that as the new saved setting and seeds it again. Writing needs
 * `WRITE_SECURE_SETTINGS`, which [jr.brian.commandpannel.privileged.PermissionGranter] grants at startup.
 */
class MonetSeedSync(context: Context, private val scope: CoroutineScope) {

    companion object {
        private const val TAG = "MonetSeedSync"
        const val KEY = "os_monet_from_led"
        private const val KEY_SAVED = "os_monet_saved_json"
        private const val KEY_LAST = "os_monet_last_json"
        private const val DEBOUNCE_MS = 650L
        /** Re-seeds after someone else's rewrite, at most this many per [HEAL_WINDOW_MS], so two writers can't loop. */
        private const val HEAL_MAX = 5
        private const val HEAL_WINDOW_MS = 60_000L

        fun isEnabled(context: Context): Boolean = Prefs.of(context).getBoolean(KEY, false)

        /** The companion's switch. Blocks on a settings write, so call it off the main thread. */
        fun setEnabled(context: Context, enable: Boolean) {
            val prefs = Prefs.of(context)
            if (prefs.getBoolean(KEY, false) == enable) return
            prefs.edit().putBoolean(KEY, enable).apply()
            if (enable) apply(context, force = true) else restore(context)
        }

        /**
         * Seeds the system colors from the LED, saving the user's setting first if it isn't saved yet. Skips an LED
         * that's off and, unless [force], a seed that's already applied.
         */
        @Synchronized
        fun apply(context: Context, force: Boolean = false) {
            val prefs = Prefs.of(context)
            val current = read(context)
            val last = prefs.getString(KEY_LAST, null)
            if (current != null && current != last && prefs.getString(KEY_SAVED, null) == null) {
                prefs.edit().putString(KEY_SAVED, current).apply()
            }
            val argb = ThorRgbController.readSystemSnapshot(context).leftArgb
            if (!MonetSeed.usable(argb)) return
            if (!force && current == last && MonetSeed.seedOf(current) == MonetSeed.hex(argb)) return
            val json = MonetSeed.seedJson(prefs.getString(KEY_SAVED, null), argb, System.currentTimeMillis())
            if (write(context, json)) prefs.edit().putString(KEY_LAST, json).apply()
        }

        /** Puts the user's own setting back (wallpaper colors if none was saved). */
        @Synchronized
        fun restore(context: Context) {
            val prefs = Prefs.of(context)
            write(context, MonetSeed.restoreJson(prefs.getString(KEY_SAVED, null), System.currentTimeMillis()))
            prefs.edit().remove(KEY_SAVED).remove(KEY_LAST).apply()
        }

        /** Someone else rewrote the setting while on: that's the user's setting now, seeded again. */
        @Synchronized
        private fun adoptForeign(context: Context): Boolean {
            val prefs = Prefs.of(context)
            val current = read(context) ?: return false
            if (current == prefs.getString(KEY_LAST, null)) return false
            prefs.edit().putString(KEY_SAVED, current).apply()
            return true
        }

        private fun read(context: Context): String? =
            runCatching { Settings.Secure.getString(context.contentResolver, MonetSeed.SETTING) }.getOrNull()

        private fun write(context: Context, json: String): Boolean =
            runCatching { Settings.Secure.putString(context.contentResolver, MonetSeed.SETTING, json) }
                .onFailure { Log.w(TAG, "writing ${MonetSeed.SETTING} failed", it) }
                .getOrDefault(false)
    }

    private val app = context.applicationContext
    private val handler = Handler(Looper.getMainLooper())
    private var pending: Job? = null
    private val heals = ArrayDeque<Long>()

    private val ledObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) = schedule(force = false)
    }

    private val settingObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (!isEnabled(app)) return
            scope.launch(Dispatchers.IO) {
                if (!adoptForeign(app)) return@launch
                val now = SystemClock.elapsedRealtime()
                val allowed = synchronized(heals) {
                    while (heals.isNotEmpty() && now - heals.first() > HEAL_WINDOW_MS) heals.removeFirst()
                    (heals.size < HEAL_MAX).also { if (it) heals.addLast(now) }
                }
                if (allowed) schedule(force = true)
                else Log.w(TAG, "the system colors keep being rewritten; not seeding them again for now")
            }
        }
    }

    fun start() {
        val cr = app.contentResolver
        cr.registerContentObserver(Settings.System.getUriFor(ThorRgbController.PICKER_COLOR_KEY), false, ledObserver)
        cr.registerContentObserver(Settings.Secure.getUriFor(MonetSeed.SETTING), false, settingObserver)
        schedule(force = false, delayMs = 0)
    }

    fun stop() {
        pending?.cancel()
        runCatching { app.contentResolver.unregisterContentObserver(ledObserver) }
        runCatching { app.contentResolver.unregisterContentObserver(settingObserver) }
    }

    @Synchronized
    private fun schedule(force: Boolean, delayMs: Long = DEBOUNCE_MS) {
        pending?.cancel()
        pending = scope.launch(Dispatchers.IO) {
            delay(delayMs)
            if (isEnabled(app)) apply(app, force)
        }
    }
}
