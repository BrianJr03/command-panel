package jr.brian.commandpannel.ui.settings

import android.app.ActivityOptions
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.provider.Settings
import android.view.Display
import androidx.annotation.StringRes
import jr.brian.commandpannel.CompanionPresence
import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.PermissionGranter
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.privileged.RootHelper
import jr.brian.commandpannel.privileged.VendorRootShell
import jr.brian.commandpannel.system.ShadeAccess
import jr.brian.commandpannel.system.SystemShadePrefs
import jr.brian.commandpannel.system.SystemShadeRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * Extras → System Shade (#118). The main switch turns the whole feature on or off (the panel page to the left of main,
 * #116, and the listener's tracking, #117); Notifications and Media pick what the page shows and are dimmed while the
 * main switch is off. The access card is built against [SystemShadeAccessSource], so #117's listener can plug its own
 * state in without this section depending on its classes.
 */

/** Whether Command Panel can read notifications and media sessions (notification listener access). */
enum class SystemShadeAccess {
    /** Not read yet. */
    CHECKING,
    GRANTED,

    /** Not granted, and root (PServer) can grant it: offer "Allow with root" plus the system screen. */
    MISSING,

    /** Not granted and no root: only the system's notification access screen. */
    NO_ROOT,
}

/**
 * The access card's view of notification listener access. [systemShadeAccessSource] is the default, from the system's
 * own check; #117 can pass its own (its listener's live connection state, its root grant) to [SystemShadeSectionModel].
 */
interface SystemShadeAccessSource {
    /** The current state. Called off the main thread (it may ask the root shell whether it's there). */
    suspend fun read(): SystemShadeAccess

    /** Grants access with root. True when it worked. Called off the main thread. */
    suspend fun grant(): Boolean

    /**
     * Live changes to access, such as the root grant #117 makes in the background once the shade is turned on. The
     * section follows them; [read] stays the truth when the section opens and when the companion comes back.
     */
    val updates: Flow<SystemShadeAccess> get() = emptyFlow()
}

/** The listener (#117), by class name so the section doesn't depend on it. */
internal const val SHADE_LISTENER_CLASS = "jr.brian.commandpannel.service.ShadeListenerService"

internal fun shadeListenerComponent(context: Context) = ComponentName(context, SHADE_LISTENER_CLASS)

/** The default source: [NotificationManager.isNotificationListenerAccessGranted], and `cmd notification allow_listener` as root. */
private class SystemShadeSystemAccess(
    private val context: Context,
    private val privileged: PrivilegedAccess,
) : SystemShadeAccessSource {
    override suspend fun read(): SystemShadeAccess {
        val granted = runCatching {
            context.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(shadeListenerComponent(context))
        }.getOrDefault(false)
        // Keep the panel's copy of the access state (#117) in step with what the card shows.
        SystemShadeRepository.get(context).refreshAccess()
        val rootAvailable = runCatching { VendorRootShell.isAvailable() || RootHelper.isConnected }.getOrDefault(false)
        return SystemShadeAccessState.of(granted, rootAvailable)
    }

    /** The panel's live access state (#117), as the card shows it. */
    override val updates: Flow<SystemShadeAccess> =
        SystemShadeRepository.get(context).state.map { SystemShadeAccessState.from(it.access) }.distinctUntilChanged()

    /** Grants through [PermissionGranter] so it records the grant, and turning the shade off can take it back (#117). */
    override suspend fun grant(): Boolean {
        val access = withContext(Dispatchers.IO) { PermissionGranter.ensureNotificationListener(context, force = true) }
        SystemShadeRepository.get(context).refreshAccess()
        return access == ShadeAccess.GRANTED
    }
}

internal fun systemShadeAccessSource(context: Context, privileged: PrivilegedAccess): SystemShadeAccessSource =
    SystemShadeSystemAccess(context.applicationContext, privileged)

/** The access state from its two inputs. Pure, so it is unit-tested. */
object SystemShadeAccessState {
    fun of(granted: Boolean, rootAvailable: Boolean): SystemShadeAccess = when {
        granted -> SystemShadeAccess.GRANTED
        rootAvailable -> SystemShadeAccess.MISSING
        else -> SystemShadeAccess.NO_ROOT
    }

    /** The panel's access state (#117) as the card shows it: taken back by hand reads as missing (root can allow it again). */
    fun from(access: ShadeAccess): SystemShadeAccess = when (access) {
        ShadeAccess.UNKNOWN -> SystemShadeAccess.CHECKING
        ShadeAccess.GRANTED -> SystemShadeAccess.GRANTED
        ShadeAccess.MISSING, ShadeAccess.REVOKED -> SystemShadeAccess.MISSING
        ShadeAccess.NO_ROOT -> SystemShadeAccess.NO_ROOT
    }
}

/** Everything the section draws. */
data class SystemShadeSectionUi(
    /** The main switch ([SystemShadePrefs.ENABLED]). */
    val enabled: Boolean = false,
    val notifications: Boolean = true,
    val media: Boolean = true,
    val access: SystemShadeAccess = SystemShadeAccess.CHECKING,
    /** A root grant is running. */
    val granting: Boolean = false,
    /** The last action's outcome (a grant that failed, a screen that wouldn't open), or null. */
    @StringRes val messageRes: Int? = null,
) {
    /** Notifications and Media only act while the main switch is on; otherwise they show dimmed. */
    val subSwitchesActive: Boolean get() = enabled

    /** The access card shows only while the shade is on: nothing to set up otherwise. */
    val accessCardShown: Boolean get() = enabled

    /** "Allow with root" shows only when access is missing and root can grant it. */
    val canGrantWithRoot: Boolean get() = access == SystemShadeAccess.MISSING

    /** The system's notification access screen is the fallback whenever access isn't granted. */
    val canOpenSystemScreen: Boolean get() = access == SystemShadeAccess.MISSING || access == SystemShadeAccess.NO_ROOT
}

/** The section's switches as saved. Pure over a getter, so it is unit-tested. */
object SystemShadeSwitches {
    data class Values(val enabled: Boolean, val notifications: Boolean, val media: Boolean)

    fun read(get: (key: String, default: Boolean) -> Boolean) = Values(
        enabled = get(SystemShadePrefs.ENABLED, false),
        notifications = get(SystemShadePrefs.NOTIFICATIONS, true),
        media = get(SystemShadePrefs.MEDIA, true),
    )
}

/** The section's state and actions, owned by [SettingsViewModel]. */
class SystemShadeSectionModel(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val access: SystemShadeAccessSource,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    /** Coming back to the companion re-reads access (it may have been allowed in system settings meanwhile). */
    resumed: Flow<Boolean> = CompanionPresence.resumed,
    /** Opens the system's notification access screen ([openNotificationAccessScreen]); false when it couldn't. */
    private val openSystemScreen: () -> Boolean,
) {
    private val _state = MutableStateFlow(readSwitches())
    val state: StateFlow<SystemShadeSectionUi> = _state.asStateFlow()

    private fun readSwitches(): SystemShadeSectionUi {
        val v = SystemShadeSwitches.read { key, default -> prefs.getBoolean(key, default) }
        return SystemShadeSectionUi(enabled = v.enabled, notifications = v.notifications, media = v.media)
    }

    init {
        scope.launch { resumed.filter { it }.collect { refreshAccess() } }
        // Follow live changes (the background root grant lands after the switch turns on). "Not checked yet" never
        // replaces a state already read.
        scope.launch {
            access.updates.filter { it != SystemShadeAccess.CHECKING }.collect { now ->
                _state.value = _state.value.copy(access = now)
            }
        }
    }

    /** Reads access again (the section opening, the companion coming back, after a grant). */
    fun refreshAccess() {
        scope.launch {
            val now = withContext(io) { runCatching { access.read() }.getOrDefault(SystemShadeAccess.NO_ROOT) }
            _state.value = _state.value.copy(access = now)
        }
    }

    /** The main switch: the whole feature on or off. */
    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(SystemShadePrefs.ENABLED, on).apply()
        _state.value = _state.value.copy(enabled = on, messageRes = null)
        if (on) refreshAccess()
    }

    /** Ignored while the main switch is off (the row is dimmed). */
    fun setNotifications(on: Boolean) {
        if (!_state.value.subSwitchesActive) return
        prefs.edit().putBoolean(SystemShadePrefs.NOTIFICATIONS, on).apply()
        _state.value = _state.value.copy(notifications = on)
    }

    /** Ignored while the main switch is off (the row is dimmed). */
    fun setMedia(on: Boolean) {
        if (!_state.value.subSwitchesActive) return
        prefs.edit().putBoolean(SystemShadePrefs.MEDIA, on).apply()
        _state.value = _state.value.copy(media = on)
    }

    /** "Allow with root". */
    fun grantWithRoot() {
        val s = _state.value
        if (s.granting || !s.canGrantWithRoot) return
        _state.value = s.copy(granting = true, messageRes = null)
        scope.launch {
            val ok = withContext(io) { runCatching { access.grant() }.getOrDefault(false) }
            val now = withContext(io) { runCatching { access.read() }.getOrDefault(SystemShadeAccess.NO_ROOT) }
            _state.value = _state.value.copy(
                granting = false,
                access = now,
                messageRes = if (ok && now == SystemShadeAccess.GRANTED) null else R.string.msg_system_shade_grant_failed,
            )
        }
    }

    /** "Open notification access": the system screen, on the top display. */
    fun openAccessSettings() {
        if (!openSystemScreen()) _state.value = _state.value.copy(messageRes = R.string.msg_system_shade_open_failed)
    }
}

/** The system's notification access screen, on the top display. False when it couldn't open. */
internal fun openNotificationAccessScreen(context: Context): Boolean {
    val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
    return runCatching { context.startActivity(intent, opts) }.isSuccess
}
