package jr.brian.commandpannel.system

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import android.view.Display
import jr.brian.commandpannel.BuildConfig
import jr.brian.commandpannel.privileged.PermissionGranter
import jr.brian.commandpannel.privileged.RootHelper
import jr.brian.commandpannel.privileged.VendorRootShell
import jr.brian.commandpannel.service.ShadeListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * System Shade data (#117): the active notifications and the media session the panel's shade page shows, plus its
 * actions. One per process ([get]), so the service's panel and the companion's settings card share it.
 *
 * - Off unless [SystemShadePrefs.ENABLED]: then there is no notification read and no media callback, the access
 *   Command Panel granted is taken back, and a listener the user allowed by hand is unbound.
 *   [SystemShadePrefs.NOTIFICATIONS] and [SystemShadePrefs.MEDIA] turn their own half off the same way.
 * - Reads only while the panel is on screen ([setVisible]) and the screen is on ([setScreenInteractive], which also
 *   covers the lid). Notifications that change meanwhile are only noted and read once on show; media callbacks are
 *   unregistered and the sessions read again on show.
 * - Bursts are coalesced: one read per [THROTTLE_MS] at most. Icons and art live in an id-keyed cache ([image]),
 *   never in [state].
 * - All state changes happen on the main thread; reads and bitmap work run on [work].
 */
class SystemShadeRepository private constructor(private val context: Context) {

    private val prefs: SharedPreferences = Prefs.of(context)
    private val ownPackage = context.packageName
    private val listenerComponent = PermissionGranter.shadeListener(context)
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val work = Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow(withSwitches(SystemShadeUiState()))

    /** Everything the shade page shows, and the access state for the companion's card. */
    val state: StateFlow<SystemShadeUiState> = _state.asStateFlow()

    private val images = ConcurrentHashMap<String, Bitmap>()
    private val labels = ConcurrentHashMap<String, String>()

    /** The bitmap behind an icon or art id from [state], or null when it's gone (or never had one). */
    fun image(id: String): Bitmap? = images[id]

    @Volatile private var listener: ShadeListenerService? = null

    // Main thread only.
    private var started = false
    private var visible = false
    private var screenOn = true
    private var changeGen = 1L
    private var readGen = 0L
    private var notificationsJob: Job? = null
    private var mediaJob: Job? = null
    private var mediaRegistered = false
    private var controller: MediaController? = null
    /** When [rebindIfNeeded] last asked for a rebind (elapsed realtime), or null since the listener last connected. */
    private var lastRebindAt: Long? = null
    /** This process asked the system to unbind the listener (the shade was off) and hasn't asked to rebind since. */
    private var snoozed = false

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == SystemShadePrefs.ENABLED || key == SystemShadePrefs.NOTIFICATIONS || key == SystemShadePrefs.MEDIA) {
            main.post { onSwitchesChanged() }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        refreshAccess()
        if (BuildConfig.DEBUG) registerDebugReceiver()
    }

    /**
     * Debug builds only (scripts/verify-system-shade-data.sh): `am broadcast -a <pkg prefix>.action.DEBUG_SHADE
     * --es op <previous|playpause|next|clear|shade_on|shade_off|dump>` drives the actions and logs the state. Like the service's debug
     * actions it needs DUMP, which only adb and root have.
     */
    private fun registerDebugReceiver() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                when (intent.getStringExtra("op")) {
                    "previous" -> mediaPrevious()
                    "playpause" -> mediaPlayPause()
                    "next" -> mediaNext()
                    "clear" -> clearAll()
                    // The companion switch's path: the pref listener reacts, with the app running (#122).
                    "shade_on", "shade_off" ->
                        prefs.edit().putBoolean(SystemShadePrefs.ENABLED, intent.getStringExtra("op") == "shade_on").apply()
                }
                val s = _state.value
                Log.i(
                    TAG,
                    "dump enabled=${s.enabled} access=${s.access} live=${live()} listener=${listener != null} " +
                        "notifications n=${s.notifications.size} media pkg=${s.media?.packageName} playing=${s.media?.isPlaying}",
                )
            }
        }
        context.registerReceiver(
            receiver, IntentFilter(ACTION_DEBUG_SHADE), android.Manifest.permission.DUMP, main,
            Context.RECEIVER_EXPORTED,
        )
    }

    // ---- lifecycle, from SettingsRepository / AssistantService (main thread) ----

    /** The panel's service started: the shade may read once the panel shows. Grants access if it's due. */
    fun start() {
        if (started) return
        started = true
        if (_state.value.enabled) grant(force = false)
        sync()
    }

    fun stop() {
        if (!started) return
        started = false
        sync()
    }

    /** The panel was shown or hidden. */
    fun setVisible(on: Boolean) {
        if (visible == on) return
        visible = on
        sync()
    }

    /** The screen went off (or the lid closed) or came back on. */
    fun setScreenInteractive(on: Boolean) {
        if (screenOn == on) return
        screenOn = on
        sync()
    }

    /** Checks the access again without granting (the companion's card, on resume). */
    fun refreshAccess() {
        scope.launch {
            val access = withContext(work) { currentAccess() }
            _state.update { it.copy(access = access) }
            sync()
        }
    }

    /** "Allow" on the companion's card: grants through root even after the user turned access off. */
    fun retryAccess() = grant(force = true)

    // ---- the listener service (main thread) ----

    internal fun onListenerConnected(service: ShadeListenerService) {
        listener = service
        lastRebindAt = null
        if (!_state.value.enabled) {
            // Allowed by hand while the shade is off: nothing should arrive.
            val ok = runCatching { service.requestUnbind() }.onFailure { Log.w(TAG, "requestUnbind failed", it) }.isSuccess
            if (ok) snoozed = true
            if (BuildConfig.DEBUG) Log.i(TAG, "listener connected while off: requestUnbind ok=$ok")
            return
        }
        changeGen++
        refreshAccess()
    }

    internal fun onListenerDisconnected(service: ShadeListenerService) {
        if (listener !== service) return
        listener = null
        // Access may have been turned off in Android's settings.
        refreshAccess()
    }

    internal fun onNotificationsChanged() {
        main.post {
            changeGen++
            if (notificationsLive()) scheduleNotifications(THROTTLE_MS)
        }
    }

    // ---- actions (main thread) ----

    /**
     * Opens the notification's content on the top screen. False when there was nothing to open, or it couldn't be
     * sent (the app canceled it meanwhile).
     */
    fun open(key: String): Boolean {
        val service = listener ?: return false
        val sbn = runCatching { service.getActiveNotifications(arrayOf(key)) }.getOrNull()?.firstOrNull() ?: return false
        val intent = sbn.notification.contentIntent ?: return false
        if (!sendOnTop(intent)) return false
        if (sbn.notification.flags and Notification.FLAG_AUTO_CANCEL != 0 && sbn.isClearable) dismiss(key)
        return true
    }

    /** Swipes one notification away (only a clearable one; the system ignores the rest). */
    fun dismiss(key: String) {
        val service = listener ?: return
        runCatching { service.cancelNotification(key) }
        _state.update { s -> s.copy(notifications = s.notifications.filterNot { it.key == key && it.clearable }) }
    }

    /** Clears every listed notification that can be cleared. */
    fun clearAll() {
        val service = listener ?: return
        val keys = ShadeNotifications.clearableKeys(_state.value.notifications)
        if (keys.isEmpty()) return
        runCatching { service.cancelNotifications(keys.toTypedArray()) }
        _state.update { s -> s.copy(notifications = s.notifications.filterNot { it.clearable }) }
    }

    /** Opens or closes the page's "Ongoing" accordion (#124) and remembers it. */
    fun setOngoingExpanded(expanded: Boolean) {
        prefs.edit().putBoolean(SystemShadePrefs.ONGOING_EXPANDED, expanded).apply()
        _state.update { it.copy(ongoingExpanded = expanded) }
    }

    fun mediaPrevious() {
        controller?.transportControls?.skipToPrevious()
    }

    fun mediaNext() {
        controller?.transportControls?.skipToNext()
    }

    fun mediaPlayPause() {
        val c = controller ?: return
        val playing = ShadeMediaPick.isPlaying(c.playbackState?.state)
        if (playing) c.transportControls.pause() else c.transportControls.play()
        // Flip now; the session's own callback confirms (or corrects) it in a moment.
        _state.update { s -> s.copy(media = s.media?.copy(isPlaying = !playing)) }
    }

    /** Opens the media app's player (the session's activity) on the top screen. False when it has none. */
    fun openMedia(): Boolean = controller?.sessionActivity?.let(::sendOnTop) ?: false

    // ---- internals ----

    private fun withSwitches(s: SystemShadeUiState) = s.copy(
        enabled = prefs.getBoolean(SystemShadePrefs.ENABLED, false),
        notificationsOn = prefs.getBoolean(SystemShadePrefs.NOTIFICATIONS, true),
        mediaOn = prefs.getBoolean(SystemShadePrefs.MEDIA, true),
        ongoingExpanded = prefs.getBoolean(SystemShadePrefs.ONGOING_EXPANDED, false),
    )

    private fun onSwitchesChanged() {
        val before = _state.value
        val now = withSwitches(before)
        _state.value = now
        if (now.enabled && !before.enabled) {
            changeGen++
            // Access may already be allowed (by hand, or by the companion's card): read it, so sync() rebinds (#122).
            if (started) grant(force = false) else refreshAccess()
        } else if (!now.enabled && before.enabled) {
            val service = listener
            scope.launch {
                withContext(work) { PermissionGranter.revokeNotificationListener(context) }
                if (service != null && runCatching { service.requestUnbind() }.isSuccess) snoozed = true
                refreshAccess()
            }
        }
        if (now.notificationsOn && !before.notificationsOn) changeGen++
        sync()
    }

    private fun grant(force: Boolean) {
        scope.launch {
            val access = withContext(work) { PermissionGranter.ensureNotificationListener(context, force) }
            // sync() rebinds a listener that was unbound while the shade was off.
            _state.update { it.copy(access = access) }
            if (BuildConfig.DEBUG) Log.i(TAG, "access $access")
            sync()
        }
    }

    private fun currentAccess(): ShadeAccess = when {
        PermissionGranter.notificationListenerGranted(context) -> ShadeAccess.GRANTED
        prefs.getBoolean(PermissionGranter.PREF_LISTENER_GRANTED, false) -> ShadeAccess.REVOKED
        !(VendorRootShell.isAvailable() || RootHelper.isConnected) -> ShadeAccess.NO_ROOT
        else -> ShadeAccess.MISSING
    }

    private fun live() = started && visible && screenOn && _state.value.enabled
    private fun notificationsLive() = live() && _state.value.notificationsOn && listener != null

    /** Brings reads and callbacks in line with the switches, the panel and the screen. */
    private fun sync() {
        val s = _state.value
        rebindIfNeeded()
        if (notificationsLive()) {
            if (changeGen != readGen) scheduleNotifications(0)
        } else {
            notificationsJob?.cancel(); notificationsJob = null
        }
        if (live() && s.mediaOn && s.access == ShadeAccess.GRANTED) registerMedia() else unregisterMedia()

        if (!s.enabled || !s.notificationsOn) {
            if (s.notifications.isNotEmpty()) _state.update { it.copy(notifications = emptyList()) }
            readGen = 0L
        }
        if (!s.enabled || !s.mediaOn) {
            if (s.media != null) _state.update { it.copy(media = null) }
        }
        pruneImages()
    }

    /**
     * Asks the system to bind the listener again when the shade is on, access is allowed, and the listener isn't
     * connected or was unbound (snoozed) by this process (#122). A listener that connected while the shade was off
     * unbound itself, and Android keeps a snoozed listener unbound (from the next restart or reboot on) until someone
     * asks. Runs from every [sync] (start, the switch, access reads, the panel showing), so [ShadeRebind] keeps it to
     * one request per [ShadeRebind.MIN_INTERVAL_MS].
     */
    private fun rebindIfNeeded() {
        val s = _state.value
        val now = SystemClock.elapsedRealtime()
        if (!ShadeRebind.shouldRebind(s.enabled, s.access, listener != null, snoozed, now, lastRebindAt)) return
        lastRebindAt = now
        val ok = runCatching { NotificationListenerService.requestRebind(listenerComponent) }
            .onFailure { Log.w(TAG, "requestRebind failed", it) }.isSuccess
        if (ok) snoozed = false
        if (BuildConfig.DEBUG) Log.i(TAG, "requestRebind ok=$ok")
    }

    private fun scheduleNotifications(delayMs: Long) {
        if (notificationsJob?.isActive == true) return
        notificationsJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            val service = listener ?: return@launch
            val gen = changeGen
            val mediaPackage = _state.value.media?.packageName
            val read = withContext(work) { readNotifications(service, mediaPackage) } ?: return@launch
            if (!notificationsLive()) return@launch
            readGen = gen
            images.putAll(read.second)
            _state.update { it.copy(notifications = read.first) }
            pruneImages()
            if (BuildConfig.DEBUG) Log.i(TAG, "notifications n=${read.first.size}")
            notificationsJob = null
            if (changeGen != readGen) scheduleNotifications(THROTTLE_MS)
        }
    }

    /** One snapshot of the listed rows and the icons they need that aren't cached yet. Runs on [work]. */
    private fun readNotifications(
        service: ShadeListenerService,
        mediaPackage: String?,
    ): Pair<List<ShadeNotification>, Map<String, Bitmap>>? {
        val all = runCatching { service.activeNotifications }.getOrNull() ?: return null
        val byKey = all.associateBy { it.key }
        val shown = ShadeNotifications.build(all.map(::toRow), ownPackage, mediaPackage)
        val fresh = HashMap<String, Bitmap>()
        for (row in shown) {
            val n = byKey[row.key]?.notification ?: continue
            row.smallIconId?.let { id -> if (!images.containsKey(id)) n.smallIcon?.toBitmap(SMALL_ICON_PX)?.let { fresh[id] = it } }
            row.largeIconId?.let { id -> if (!images.containsKey(id)) n.getLargeIcon()?.toBitmap(LARGE_ICON_PX)?.let { fresh[id] = it } }
        }
        return shown.map { it.copy(appLabel = label(it.packageName)) } to fresh
    }

    private fun toRow(sbn: StatusBarNotification): ShadeNotification {
        val n = sbn.notification
        val extras = n.extras
        val title = extras.getCharSequence(Notification.EXTRA_TITLE) ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.lastOrNull()
        return ShadeNotification(
            key = sbn.key,
            packageName = sbn.packageName,
            appLabel = sbn.packageName,
            title = title?.toString().orEmpty(),
            text = text?.toString().orEmpty(),
            postTime = sbn.postTime,
            ongoing = sbn.isOngoing,
            clearable = sbn.isClearable,
            visibility = n.visibility,
            color = n.color,
            smallIconId = n.smallIcon?.let { ShadeNotifications.iconId("s", sbn.key, sbn.postTime) },
            largeIconId = n.getLargeIcon()?.let { ShadeNotifications.iconId("l", sbn.key, sbn.postTime) },
            openable = n.contentIntent != null,
            groupKey = sbn.groupKey ?: sbn.key,
            isGroupSummary = n.flags and Notification.FLAG_GROUP_SUMMARY != 0,
            isMedia = extras.containsKey(Notification.EXTRA_MEDIA_SESSION),
        )
    }

    private fun label(pkg: String): String = labels.getOrPut(pkg) {
        runCatching {
            val pm = context.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))).toString()
        }.getOrDefault(pkg)
    }

    // ---- media (main thread) ----

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        onSessions(controllers.orEmpty())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = updateMedia()
        override fun onMetadataChanged(metadata: MediaMetadata?) = updateMedia()
        override fun onSessionDestroyed() = readSessions()
    }

    private fun sessionManager() = context.getSystemService(MediaSessionManager::class.java)

    private fun registerMedia() {
        if (mediaRegistered) return
        val ok = runCatching {
            sessionManager().addOnActiveSessionsChangedListener(sessionsListener, listenerComponent, main)
        }.onFailure { Log.w(TAG, "media sessions unavailable", it) }.isSuccess
        if (!ok) return
        mediaRegistered = true
        readSessions()
    }

    private fun unregisterMedia() {
        if (!mediaRegistered) return
        mediaRegistered = false
        runCatching { sessionManager().removeOnActiveSessionsChangedListener(sessionsListener) }
        controller?.unregisterCallback(controllerCallback)
        controller = null
        mediaJob?.cancel(); mediaJob = null
    }

    private fun readSessions() {
        if (!mediaRegistered) return
        val sessions = runCatching { sessionManager().getActiveSessions(listenerComponent) }.getOrNull() ?: return
        onSessions(sessions)
    }

    private fun onSessions(sessions: List<MediaController>) {
        if (!mediaRegistered) return
        val pick = ShadeMediaPick.pick(
            sessions.map {
                ShadeMediaPick.Candidate(it.packageName, it.playbackState?.state, it.metadata.hasTrack())
            },
            ownPackage,
        )?.let { sessions[it] }
        if (pick?.sessionToken != controller?.sessionToken) {
            controller?.unregisterCallback(controllerCallback)
            controller = pick
            pick?.registerCallback(controllerCallback, main)
        }
        updateMedia()
    }

    private fun MediaMetadata?.hasTrack(): Boolean =
        this != null && !(getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank() &&
            getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank())

    private fun updateMedia() {
        if (!mediaRegistered) return
        val c = controller
        val meta = c?.metadata
        if (c == null || !meta.hasTrack()) {
            setMedia(null, null)
            return
        }
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).orEmpty()
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE).orEmpty()
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val artId = art?.let { ShadeMediaPick.artId(c.packageName, title, artist, it.width, it.height) }
        val playback = c.playbackState
        val media = ShadeMedia(
            packageName = c.packageName,
            appLabel = labels[c.packageName] ?: c.packageName,
            title = title,
            artist = artist,
            artId = artId,
            isPlaying = ShadeMediaPick.isPlaying(playback?.state),
            canPrevious = ShadeMediaPick.canPrevious(playback?.actions),
            canNext = ShadeMediaPick.canNext(playback?.actions),
            openable = c.sessionActivity != null,
        )
        if (art == null || artId == null || images.containsKey(artId)) {
            setMedia(media, null)
        } else {
            mediaJob?.cancel()
            mediaJob = scope.launch {
                val scaled = withContext(work) { art.scaledTo(ART_PX) }
                if (mediaRegistered) setMedia(media, artId to scaled)
            }
        }
        if (media.appLabel == media.packageName) {
            // First time this app plays: look its name up once, off the main thread.
            scope.launch {
                val name = withContext(work) { label(media.packageName) }
                _state.update { s ->
                    s.copy(media = s.media?.let { if (it.packageName == media.packageName) it.copy(appLabel = name) else it })
                }
            }
        }
    }

    private fun setMedia(media: ShadeMedia?, art: Pair<String, Bitmap>?) {
        if (!_state.value.enabled || !_state.value.mediaOn) return
        art?.let { images[it.first] = it.second }
        val before = _state.value.media
        // Keep a name already looked up while the lookup for this update is still on its way.
        val shown = if (media != null && media.appLabel == media.packageName && before?.packageName == media.packageName) {
            media.copy(appLabel = before.appLabel)
        } else media
        _state.update { it.copy(media = shown) }
        pruneImages()
        if (before?.packageName != shown?.packageName) {
            // The media card stands in for that app's media notification: list it again (or hide it) to match.
            changeGen++
            if (notificationsLive()) scheduleNotifications(THROTTLE_MS)
        }
        if (BuildConfig.DEBUG && before != shown) Log.i(TAG, "media pkg=${shown?.packageName} playing=${shown?.isPlaying}")
    }

    private fun pruneImages() {
        val s = _state.value
        val keep = ShadeNotifications.imageIds(s.notifications) + listOfNotNull(s.media?.artId)
        images.keys.retainAll(keep)
    }

    // ---- launching ----

    /** Sends [intent] with the top screen as its display, allowed to start an activity from the panel. */
    private fun sendOnTop(intent: PendingIntent): Boolean {
        val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            opts.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
        }
        return runCatching { intent.send(context, 0, null, null, null, null, opts.toBundle()) }
            .onFailure { Log.w(TAG, "open failed", it) }
            .isSuccess
    }

    // ---- bitmaps (on [work]) ----

    private fun Icon.toBitmap(px: Int): Bitmap? = runCatching { loadDrawable(context)?.toBitmap(px) }.getOrNull()

    private fun Drawable.toBitmap(px: Int): Bitmap {
        if (this is BitmapDrawable && bitmap != null) return bitmap.scaledTo(px)
        val w = intrinsicWidth.takeIf { it > 0 } ?: px
        val h = intrinsicHeight.takeIf { it > 0 } ?: px
        val scale = px.toFloat() / maxOf(w, h)
        val bw = (w * scale).toInt().coerceAtLeast(1)
        val bh = (h * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        setBounds(0, 0, bw, bh)
        draw(Canvas(out))
        return out
    }

    /** At most [px] on its longer side; smaller bitmaps are kept as they are. */
    private fun Bitmap.scaledTo(px: Int): Bitmap {
        val longer = maxOf(width, height)
        if (longer <= px) return this
        val scale = px.toFloat() / longer
        return Bitmap.createScaledBitmap(this, (width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), true)
    }

    companion object {
        private const val TAG = "SystemShade"

        /** At most one notification read per this, however fast they arrive. */
        const val THROTTLE_MS = 300L
        private const val SMALL_ICON_PX = 48
        private const val LARGE_ICON_PX = 96
        private const val ART_PX = 256
        const val ACTION_DEBUG_SHADE = "jr.brian.commandpannel.action.DEBUG_SHADE"

        @Volatile private var instance: SystemShadeRepository? = null

        fun get(context: Context): SystemShadeRepository = instance ?: synchronized(this) {
            instance ?: SystemShadeRepository(context.applicationContext).also { instance = it }
        }
    }
}
