package jr.brian.commandpannel.privileged

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import jr.brian.commandpannel.service.ShadeListenerService
import jr.brian.commandpannel.system.Prefs
import jr.brian.commandpannel.system.ShadeAccess
import jr.brian.commandpannel.system.SystemShadePrefs

/**
 * Grants Command Panel its own privileged permissions and appops once at startup, through [VendorRootShell].
 *
 * Each item is checked first and only granted when actually missing, so a normal launch issues no shell commands.
 * The set mirrors what the stock assistant holds by virtue of its system uid; Command Panel, as a user app, asks
 * for them explicitly.
 */
object PermissionGranter {

    private val RUNTIME_PERMISSIONS = listOf(
        "android.permission.WRITE_SECURE_SETTINGS",
        "android.permission.PACKAGE_USAGE_STATS",
    )
    private val APPOPS = listOf("SYSTEM_ALERT_WINDOW", "WRITE_SETTINGS", "GET_USAGE_STATS")

    data class Result(val granted: List<String>, val failed: List<String>, val alreadyHeld: Int)

    fun ensureGranted(context: Context): Result {
        val pkg = context.packageName
        val granted = mutableListOf<String>()
        val failed = mutableListOf<String>()
        var held = 0

        for (perm in RUNTIME_PERMISSIONS) {
            if (context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) {
                held++; continue
            }
            if (VendorRootShell.exec(RootShell.command("pm", "grant", pkg, perm)) != null &&
                context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED
            ) granted.add(perm) else failed.add(perm)
        }

        if (canWriteSystemSettings(context)) {
            held++
        } else {
            VendorRootShell.exec(RootShell.command("appops", "set", pkg, "WRITE_SETTINGS", "allow"))
            if (canWriteSystemSettings(context)) granted.add("appop:WRITE_SETTINGS") else failed.add("appop:WRITE_SETTINGS")
        }
        for (op in APPOPS.filter { it != "WRITE_SETTINGS" }) {
            VendorRootShell.exec(RootShell.command("appops", "set", pkg, op, "allow"))
            granted.add("appop:$op")
        }

        // Keep the app process off the Doze idle list so the overlay service is not frozen. The whitelist only lets the
        // service run; it doesn't keep the device awake. That is safe because the service goes quiet with the screen
        // off: the Replay Buffer pauses for sleep (#91), and the panel's status, telemetry and battery pollers stop
        // until screen on (#92). Anything new that runs while the screen is off must do the same.
        VendorRootShell.exec(RootShell.command("dumpsys", "deviceidle", "whitelist", "+$pkg"))

        // System Shade (#117): notification access, only while the shade is on. Off, the access granted earlier is
        // taken back (a no-op unless Command Panel granted it).
        if (Prefs.of(context).getBoolean(SystemShadePrefs.ENABLED, false)) {
            when (ensureNotificationListener(context)) {
                ShadeAccess.GRANTED -> held++
                else -> failed.add("listener:${shadeListener(context).className}")
            }
        } else {
            revokeNotificationListener(context)
        }

        return Result(granted, failed, held)
    }

    /** The System Shade's listener component. */
    fun shadeListener(context: Context): ComponentName = ComponentName(context, ShadeListenerService::class.java)

    /** Whether the shade's listener is allowed now. */
    fun notificationListenerGranted(context: Context): Boolean = runCatching {
        context.getSystemService(NotificationManager::class.java).isNotificationListenerAccessGranted(shadeListener(context))
    }.getOrDefault(false)

    /**
     * Allows the shade's listener through root (`cmd notification allow_listener`) when it isn't allowed yet, and says
     * where that leaves it. Blocking: call it off the main thread.
     *
     * After Command Panel allowed it once ([PREF_LISTENER_GRANTED]), a missing grant means someone turned it off in
     * Android's settings: that is [ShadeAccess.REVOKED] and is left alone unless [force] (the user asked again).
     */
    fun ensureNotificationListener(
        context: Context,
        force: Boolean = false,
        exec: (String) -> String? = { VendorRootShell.exec(it) },
        rootAvailable: () -> Boolean = { VendorRootShell.isAvailable() || RootHelper.isConnected },
    ): ShadeAccess {
        val prefs = Prefs.of(context)
        if (notificationListenerGranted(context)) return ShadeAccess.GRANTED
        if (prefs.getBoolean(PREF_LISTENER_GRANTED, false) && !force) return ShadeAccess.REVOKED
        if (!rootAvailable()) return ShadeAccess.NO_ROOT
        exec(RootShell.command("cmd", "notification", "allow_listener", shadeListener(context).flattenToString()))
        // The grant lands in NotificationManagerService right away, but give it a moment before calling it missing.
        repeat(GRANT_CHECKS) {
            if (notificationListenerGranted(context)) {
                prefs.edit().putBoolean(PREF_LISTENER_GRANTED, true).apply()
                return ShadeAccess.GRANTED
            }
            Thread.sleep(GRANT_CHECK_MS)
        }
        return ShadeAccess.MISSING
    }

    /**
     * Takes back the access [ensureNotificationListener] gave, when the shade is turned off. Access the user gave by
     * hand is theirs and stays (the repository unbinds the listener instead). Blocking.
     */
    fun revokeNotificationListener(context: Context, exec: (String) -> String? = { VendorRootShell.exec(it) }) {
        val prefs = Prefs.of(context)
        if (!prefs.getBoolean(PREF_LISTENER_GRANTED, false)) return
        if (notificationListenerGranted(context)) {
            exec(RootShell.command("cmd", "notification", "disallow_listener", shadeListener(context).flattenToString()))
        }
        prefs.edit().remove(PREF_LISTENER_GRANTED).apply()
    }

    /** Set while the shade's notification access is one Command Panel gave through root. */
    const val PREF_LISTENER_GRANTED = "system_shade_listener_granted"
    private const val GRANT_CHECKS = 5
    private const val GRANT_CHECK_MS = 100L

    fun canWriteSystemSettings(context: Context): Boolean =
        Settings.System.canWrite(context)
}
