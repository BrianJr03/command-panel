package jr.brian.commandpannel.plugin

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.util.Log

/**
 * The standby bind for auto-open (contract v2, #147): while there's a [target], keeps a bind to its service and tells
 * it to watch (`MSG_WATCH` 1), passing the Messenger its `MSG_REQUEST_SHOW` comes back on. A new target, or none, sends
 * `MSG_WATCH` 0 to the old one and unbinds it. Main thread only.
 *
 * **Two binds, one service.** This bind is separate from a session's ([PanelPluginSession]) and outlives it. Both bind
 * the same intent (the component only), so Android calls the plugin's `onBind` once and both get the same Messenger,
 * and calls its `onUnbind` only once **both** have unbound. A session's end therefore never relies on `onUnbind`: the
 * session sends `MSG_HIDE` itself whenever the plugin was shown (as in v1), and the contract tells plugins to hide on
 * `MSG_HIDE`. Keeping them apart means a session can bind, time out and unbind exactly as before, whatever the watch is
 * doing, and turning auto-open off never ends a session.
 *
 * **Reconnects.** If the plugin's process dies, Android keeps the bind and reconnects it when the service is restarted
 * (`onServiceDisconnected`, then `onServiceConnected` again), and `MSG_WATCH` 1 goes out again. If the binding itself
 * dies (the plugin was updated or force-stopped), is refused, or comes back null, it's unbound and bound again after
 * [backoffMs].
 */
class PanelPluginWatch(
    private val context: Context,
    /** The plugin sent `MSG_REQUEST_SHOW` (already checked: from the target's own, listed package). */
    private val onRequest: (PanelPlugin) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var connection: Connection? = null
    private var failures = 0
    private val retry = Runnable { target?.let(::bind) }

    /** The plugin being watched, or null. */
    var target: PanelPlugin? = null
        private set

    /**
     * Watches [plugin], or nothing when null. The same plugin again (by key) keeps the bind as it is, so a refresh of
     * the plugin list doesn't rebind.
     */
    fun setTarget(plugin: PanelPlugin?) {
        if (plugin?.key == target?.key) {
            target = plugin
            return
        }
        stop()
        target = plugin
        failures = 0
        if (plugin != null) {
            Log.i(TAG, "watch ${plugin.key}")
            bind(plugin)
        }
    }

    /** The service is stopping: stop watching. */
    fun destroy() = setTarget(null)

    private fun stop() {
        main.removeCallbacks(retry)
        val conn = connection ?: return
        connection = null
        conn.messenger?.let { send(it, watching = false, conn) }
        runCatching { context.unbindService(conn) }
        Log.i(TAG, "watch ${conn.plugin.key} stopped")
    }

    private fun bind(plugin: PanelPlugin) {
        val conn = Connection(plugin)
        connection = conn
        val bound = runCatching {
            context.bindService(Intent().setComponent(plugin.component), conn, Context.BIND_AUTO_CREATE)
        }.onFailure { Log.w(TAG, "watch bind ${plugin.key} failed", it) }.getOrDefault(false)
        Log.i(TAG, "watch bind ${plugin.key}: $bound")
        if (!bound) rebindLater(conn, "bind refused")
    }

    /** Drops [conn] and binds again after the backoff, if it's still the current one. */
    private fun rebindLater(conn: Connection, why: String) {
        if (connection !== conn) return
        connection = null
        runCatching { context.unbindService(conn) }
        val delay = backoffMs(failures++)
        Log.i(TAG, "watch ${conn.plugin.key}: $why, rebind in $delay ms")
        main.removeCallbacks(retry)
        main.postDelayed(retry, delay)
    }

    private fun send(messenger: Messenger, watching: Boolean, conn: Connection): Boolean {
        val msg = Message.obtain(null, PanelPluginContract.MSG_WATCH, if (watching) 1 else 0, 0).apply {
            replyTo = conn.requests
        }
        return runCatching { messenger.send(msg) }
            .onFailure { Log.w(TAG, "MSG_WATCH($watching) failed", it) }
            .isSuccess
            .also { Log.i(TAG, "MSG_WATCH ${if (watching) 1 else 0} sent to ${conn.plugin.key} ok=$it") }
    }

    private inner class Connection(val plugin: PanelPlugin) : ServiceConnection {
        var messenger: Messenger? = null

        /** Where the plugin's `MSG_REQUEST_SHOW` arrives. */
        val requests = Messenger(Handler(Looper.getMainLooper()) { msg -> onMessage(msg); true })

        private fun onMessage(msg: Message) {
            if (connection !== this) return
            val pkg = plugin.component.packageName
            if (!PanelPluginTrust.isAllowedSender(context.packageManager, msg.sendingUid, pkg, untrusted = false)) {
                Log.w(TAG, "watch: ignored message ${msg.what} from uid ${msg.sendingUid}")
                return
            }
            when (msg.what) {
                PanelPluginContract.MSG_REQUEST_SHOW -> {
                    Log.i(TAG, "MSG_REQUEST_SHOW from ${plugin.key}")
                    onRequest(plugin)
                }
                else -> Log.w(TAG, "watch: unknown message ${msg.what} from $pkg")
            }
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            if (connection !== this) return
            val m = Messenger(service)
            messenger = m
            Log.i(TAG, "watch connected ${name.flattenToShortString()}")
            if (send(m, watching = true, this)) failures = 0 else rebindLater(this, "MSG_WATCH failed")
        }

        // The process died; Android reconnects this bind when the service restarts, and onServiceConnected re-sends.
        override fun onServiceDisconnected(name: ComponentName) {
            if (connection !== this) return
            messenger = null
            Log.i(TAG, "watch ${plugin.key} disconnected, waiting for the restart")
        }

        override fun onBindingDied(name: ComponentName) {
            messenger = null
            rebindLater(this, "binding died")
        }

        override fun onNullBinding(name: ComponentName) = rebindLater(this, "null binding")
    }

    companion object {
        private const val TAG = "PanelPlugin"
        private const val FIRST_BACKOFF_MS = 1_000L
        const val MAX_BACKOFF_MS = 60_000L

        /** The wait before rebind number [failures] (0-based): 1 s, doubling, up to a minute. Pure, for tests. */
        fun backoffMs(failures: Int): Long =
            if (failures >= 6) MAX_BACKOFF_MS else (FIRST_BACKOFF_MS shl failures.coerceAtLeast(0)).coerceAtMost(MAX_BACKOFF_MS)
    }
}
