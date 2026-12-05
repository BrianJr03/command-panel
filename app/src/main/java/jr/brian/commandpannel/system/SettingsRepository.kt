package jr.brian.commandpannel.system

import android.content.BroadcastReceiver
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import android.text.format.DateFormat
import android.util.Log
import android.view.Display
import androidx.annotation.StringRes
import jr.brian.commandpannel.MainActivity
import jr.brian.commandpannel.R
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import jr.brian.commandpannel.privileged.ClearTasksPolicy
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.privileged.ThorRgbController
import jr.brian.commandpannel.service.AssistantService
import jr.brian.commandpannel.system.SystemSettings.Keys
import jr.brian.commandpannel.ui.overlay.ClusterTuneTuningModel
import jr.brian.commandpannel.ui.overlay.CtApplyFeedback
import jr.brian.commandpannel.ui.overlay.OverlayActions
import jr.brian.commandpannel.ui.overlay.OverlayOnboarding
import jr.brian.commandpannel.ui.overlay.OverlayOnboardingStep
import jr.brian.commandpannel.ui.overlay.OverlayTab
import jr.brian.commandpannel.ui.overlay.OverlayUiState
import jr.brian.commandpannel.ui.overlay.PanelHints
import jr.brian.commandpannel.ui.overlay.QuickTile
import jr.brian.commandpannel.ui.settings.ClusterTunePrefs
import jr.brian.commandpannel.ui.theme.LookRef
import jr.brian.commandpannel.ui.theme.TccUiLook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Central reactive store behind the overlay. Reads the vendor `Settings.System` keys (reacting to changes through
 * `ContentObserver`s), folds in live telemetry, battery, clock, audio and network, and implements [OverlayActions].
 * Mirrors the stock `SystemSettingsRepository`, scaled to the features wired in phase 4.
 */
class SettingsRepository(
    private val context: Context,
    private val privileged: PrivilegedAccess,
) : OverlayActions {

    private val settings = SystemSettings(context.contentResolver, privileged)
    private val prefs = Prefs.of(context)
    private val screenshotter = Screenshotter(context, privileged)
    private val imeSwitcher = ImeSwitcher(context)

    /** ClusterTune's API (#94), on its own thread: never on [rootWrites], since a call can wait on an access prompt. */
    val clusterTune = ClusterTuneRepository.get(context)
    private var clusterTuneJob: Job? = null

    /** System Shade data (#117): notifications and media, read only while the shade is on and the panel shows. */
    val shade = SystemShadeRepository.get(context)
    private var shadeJob: Job? = null

    /** Set by the service: shows a toast on the top screen (the ClusterTune tile's errors). */
    var onToast: (String) -> Unit = {}

    /** Set by the service so screenshot/launch actions can dismiss the overlay first. */
    var onHideOverlay: () -> Unit = {}

    /**
     * Set by the service: runs on the main thread right before a Swap Screens press moves the apps (#143), so what
     * follows a screen's app lets go first (Quick Launch's "reopen when the app closes" watch).
     */
    var onScreensSwapping: () -> Unit = {}
    private val screenSwap = ScreenSwap(context, privileged)
    private val topology = DisplayTopology(context)
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val telemetry = TelemetryMonitor(
        context, privileged,
        refreshRateCap = { if (uiState.value.is120Hz) 120 else 60 },
        taskFpsEnabled = { prefs.getBoolean(TelemetryMonitor.PREF_TASK_FPS, TelemetryMonitor.TASK_FPS_DEFAULT) },
    )
    private val batteryEstimate = BatteryEstimateMonitor(context, settings, enabled = { prefs.getBoolean(PREF_BATTERY_ESTIMATE, false) })

    private val _uiState = MutableStateFlow(OverlayUiState())
    val uiState: StateFlow<OverlayUiState> = _uiState.asStateFlow()

    private val observed = listOf(
        Keys.DISPLAY_MODE, Keys.FOCUS_LOCK, Keys.PERFORMANCE_MODE, Keys.FAN_MODE, Keys.FAN_SPEED, Keys.CONTROLLER_STYLE,
        Keys.CHARGING_SEPARATION, Keys.VIBRATE_ON, Keys.FORCE_LANDSCAPE, Keys.JOYSTICK_LIGHT, Keys.THEME_MODE,
        Keys.SECONDARY_VOLUME, Keys.DUAL_BRIGHTNESS, Keys.PEAK_REFRESH, Keys.SCREEN_BRIGHTNESS,
        ThorRgbController.PICKER_COLOR_KEY,
    )
    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) = refreshFromSettings()
    }

    // App-private prefs the companion app changes (tile roster, quick launch, tip, theme sync, …).
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        // The estimate's loop runs only while it's turned on.
        if (key == PREF_BATTERY_ESTIMATE && pollersRunning) batteryEstimate.sync()
        refreshFromSettings()
    }

    private var fastJob: Job? = null

    /**
     * Whether the screen is on, from the service (#92). The status, telemetry and battery estimate pollers run only
     * while it is, and only between [start] and [stop]: nobody can see the panel with the screen off, and each sample
     * wakes the CPU (telemetry may even fork a root shell).
     */
    private var screenInteractive = true
    private var pollersRunning = false
    private val main = Handler(Looper.getMainLooper())

    // Bottom volume (#6): a drag only writes the setting when its 0..15 step changes, at most every
    // BOTTOM_WRITE_INTERVAL_MS, off the main thread and in order; the slider ignores its own echoes meanwhile.
    private val bottomThrottle = SteppedWriteThrottle(BOTTOM_WRITE_INTERVAL_MS)
    private val bottomGuard = VolumeEchoGuard(ECHO_HOLD_MS)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val bottomWrites = Dispatchers.IO.limitedParallelism(1)
    private var bottomWritesInFlight = 0
    private val bottomFlush = Runnable { bottomThrottle.flush(now())?.let(::writeBottomLevel) }
    private val bottomCatchUp = Runnable { refreshBottomVolume() }
    private val volumeKeys = VolumeKeyChain()

    // Top volume (#5): music volume changes (keys, other apps) reach the open panel through VOLUME_CHANGED_ACTION.
    private val topGuard = VolumeEchoGuard(ECHO_HOLD_MS)
    private val topCatchUp = Runnable { refreshTopVolume() }
    private var volumeReceiverRegistered = false
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action != ACTION_VOLUME_CHANGED) return
            if (intent.getIntExtra(EXTRA_VOLUME_STREAM_TYPE, -1) != AudioManager.STREAM_MUSIC) return
            refreshTopVolume()
        }
    }
    private var scope: CoroutineScope? = null

    /**
     * Root writes (settings, `svc`, `cmd`, `input`, …) each start a root shell, which can take 100 ms or more, so they
     * never run on the main thread: [offMain] runs them here, one at a time in the order they were asked for, so a
     * read-then-toggle can't race a second tap. Writes asked for before [start] (or after [stop]) still run.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val rootWrites = Dispatchers.IO.limitedParallelism(1)
    private val detached = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Runs [block] on [rootWrites]; with [refreshAfter], refreshes the panel on the main thread once it's done. */
    private fun offMain(refreshAfter: Boolean = false, block: suspend () -> Unit) {
        writeScope().launch(rootWrites) {
            runCatching { block() }.onFailure { Log.w("SettingsRepository", "root write failed", it) }
            if (refreshAfter) main.post { refreshFromSettings() }
        }
    }

    /** The service scope once it has started (and isn't cancelled), so writes stop with it; else [detached]. */
    private fun writeScope(): CoroutineScope = scope?.takeIf { it.isActive } ?: detached

    private var lastRxBytes = TrafficStats.getTotalRxBytes()
    private var lastRxTime = System.currentTimeMillis()

    fun start(scope: CoroutineScope) {
        this.scope = scope
        observed.forEach {
            context.contentResolver.registerContentObserver(settings.uriFor(it), false, observer)
        }
        listOf(GLOBAL_BLUETOOTH_ON, GLOBAL_ZEN_MODE).forEach {
            context.contentResolver.registerContentObserver(Settings.Global.getUriFor(it), false, observer)
        }
        // The Keyboard Switcher tile shows the current keyboard, which can change anywhere.
        listOf(Settings.Secure.DEFAULT_INPUT_METHOD, Settings.Secure.ENABLED_INPUT_METHODS).forEach {
            context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(it), false, observer)
        }
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        refreshFromSettings()
        // The custom fan slider's range comes from the vendor fan service (a binder call, so off the main thread).
        scope.launch(Dispatchers.IO) {
            FanProvider.speedRange()?.let { range -> _uiState.update { it.copy(fanSpeedRange = range) } }
        }
        scope.launch { batteryEstimate.text.collect { est -> _uiState.update { it.copy(batteryEstimate = est) } } }
        scope.launch { uiState.collect { OverlayOnboarding.activeStep.value = it.onboardingStep } }
        scope.launch {
            telemetry.state.collect { t ->
                _uiState.update {
                    it.copy(
                        tempC = t.tempC, fanPercent = t.fanPercent,
                        cpuGhz = t.cpuGhz, cpuFraction = t.cpuFraction,
                        gpuMhz = t.gpuMhz, gpuFraction = t.gpuFraction,
                        powerW = t.powerW, powerFraction = t.powerFraction, powerCharging = t.powerCharging,
                        ramGb = t.ramGb, ramFraction = t.ramFraction,
                        fps = t.fps, fpsCompositor = t.fpsCompositor,
                    )
                }
            }
        }
        clusterTune.start()
        // The ClusterTune tile's label and icon follow the live profile.
        clusterTuneJob = scope.launch {
            launch { clusterTune.ui.collect { main.post { refreshFromSettings() } } }
            // The panel page dims its chips while a profile change is in flight (#97).
            launch { clusterTune.busy.collect { busy -> _uiState.update { it.copy(clusterTuneBusy = busy) } } }
            // The page's "Keep these limits?" countdown (#98).
            launch { clusterTune.keep.collect { keep -> _uiState.update { it.copy(clusterTuneKeep = keep) } } }
            // Why a restore on disable didn't happen (#95).
            launch { clusterTune.notices.collect { onToast(str(it)) } }
        }
        shade.start()
        shadeJob = scope.launch { shade.state.collect { s -> _uiState.update { it.copy(shade = s) } } }
        syncPollers()
    }

    fun stop() {
        context.contentResolver.unregisterContentObserver(observer)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        clusterTuneJob?.cancel(); clusterTuneJob = null
        clusterTune.stop()
        shadeJob?.cancel(); shadeJob = null
        shade.stop()
        this.scope = null
        syncPollers()
        main.removeCallbacks(bottomFlush)
        main.removeCallbacks(bottomCatchUp)
        main.removeCallbacks(topCatchUp)
        unregisterVolumeReceiver()
    }

    /** Called by the service on the main thread when the screen goes off or comes on (#92), and once before [start]. */
    fun setScreenInteractive(on: Boolean) {
        if (screenInteractive == on) return
        screenInteractive = on
        clusterTune.setScreenInteractive(on)
        shade.setScreenInteractive(on)
        syncPollers()
    }

    /**
     * Starts or stops the pollers to match [screenInteractive] and the service's scope. Each starts with an immediate
     * sample, so the panel is fresh the moment the screen comes on.
     */
    private fun syncPollers() {
        val scope = scope?.takeIf { it.isActive && screenInteractive }
        if (scope == null) {
            if (!pollersRunning) return
            pollersRunning = false
            telemetry.stop()
            batteryEstimate.stop()
            fastJob?.cancel(); fastJob = null
            PollTrace.state("paused")
            return
        }
        if (pollersRunning) return
        pollersRunning = true
        // The network speed is a delta: measure it from now, not across the sleep.
        lastRxBytes = TrafficStats.getTotalRxBytes()
        lastRxTime = System.currentTimeMillis()
        telemetry.start(scope)
        batteryEstimate.start(scope)
        fastJob = scope.launch {
            while (isActive) {
                refreshFast()
                PollTrace.tick("status")
                delay(1000L)
            }
        }
        PollTrace.state("running")
    }

    private fun now() = SystemClock.uptimeMillis()

    /** Called by the service on the main thread when the overlay is shown or hidden. */
    fun onOverlayVisibilityChanged(visible: Boolean) {
        // The shade reads notifications and media only while the panel is on screen (#117).
        shade.setVisible(visible)
        if (visible) {
            // An unconfirmed ClusterTune Apply left over from a process that died is reverted now (#98).
            clusterTune.onPanelShown()
            registerVolumeReceiver()
            refreshTopVolume()
            refreshBottomVolume()
        } else {
            unregisterVolumeReceiver()
            endBottomDragIfAny()
            // A drag cut short by the hide never sends its release.
            if (topGuard.dragging) topGuard.onRelease(now())
        }
    }

    private fun registerVolumeReceiver() {
        if (volumeReceiverRegistered) return
        // A protected system broadcast, so the receiver needn't be exported.
        context.registerReceiver(volumeReceiver, IntentFilter(ACTION_VOLUME_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        volumeReceiverRegistered = true
    }

    private fun unregisterVolumeReceiver() {
        if (!volumeReceiverRegistered) return
        runCatching { context.unregisterReceiver(volumeReceiver) }
        volumeReceiverRegistered = false
    }

    /** The music volume as a 0..1 fraction, unless the top slider is ignoring its own echoes (then [current]). */
    private fun topVolumeFor(current: Float): Float =
        if (topGuard.ignoring(now())) current
        else audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() /
            audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)

    private fun refreshTopVolume() {
        val shown = uiState.value.topVolume
        val next = topVolumeFor(shown)
        if (next != shown) _uiState.update { it.copy(topVolume = next) }
    }

    /**
     * The bottom volume to show: the setting, unless the slider is ignoring its own echoes (then [current]). Reading
     * the setting also re-bases the throttle, so a level changed elsewhere is written again by the next drag.
     */
    private fun bottomVolumeFor(current: Float): Float {
        if (bottomGuard.ignoring(now())) return current
        val level = settings.getInt(Keys.SECONDARY_VOLUME, 7).coerceIn(0, BOTTOM_VOLUME_MAX)
        if (bottomWritesInFlight == 0) bottomThrottle.sync(level)
        return level / BOTTOM_VOLUME_MAX.toFloat()
    }

    private fun refreshBottomVolume() {
        val shown = uiState.value.bottomVolume
        val next = bottomVolumeFor(shown)
        if (next != shown) _uiState.update { it.copy(bottomVolume = next) }
    }

    // ---- reads ----

    /**
     * Re-reads everything, for changes nothing observes: the bottom panel's brightness has no setting behind it, so
     * the screen-mode controller calls this after restoring a panel it had blanked.
     */
    fun refresh() = refreshFromSettings()

    private fun refreshFromSettings() {
        // Our own screen-off state, not the vendor's mode (which stays 0, #35).
        val mode = ScreenModeController.blankState(prefs)
        val focus = settings.getInt(Keys.FOCUS_LOCK, 0)
        val peak = settings.getFloat(Keys.PEAK_REFRESH, 60f)
        val themeMode = settings.getInt(Keys.THEME_MODE, 4)
        val activeLook = CustomLookStore.resolve(prefs)
        val background = BackgroundSetting.read(prefs)
        val swapAvailable = !SwapScreensGuard.grayedOut(privileged.isRootAvailable, mode, settings.getInt(Keys.DISPLAY_MODE, 0))
        _uiState.update {
            it.copy(
                accentOverride = readAccentOverride(),
                displayMode = mode,
                focusLockTitle = focusTitle(focus),
                focusLock = focus,
                performanceMode = settings.getInt(Keys.PERFORMANCE_MODE, 0),
                fanMode = settings.getInt(Keys.FAN_MODE, 1),
                fanSpeed = settings.getInt(Keys.FAN_SPEED, 25000),
                controllerStyle = settings.getInt(Keys.CONTROLLER_STYLE, 1),
                triggerMode = settings.getInt("trigger_input_mode", 2),
                is120Hz = peak >= 90f,
                themeMode = themeMode,
                suppressBottomTip = prefs.getBoolean("suppress_bottom_tip", false),
                quickLaunchLabel = QuickLaunch.savedLabel(context),
                quickLaunchApp = if (prefs.getBoolean("quick_launch_show_app", true)) QuickLaunch.savedComponent(context) else null,
                navOrder = NavBarButton.ordered(prefs.getString("nav_bar_order", null)),
                dockEnabled = prefs.getBoolean(AppDock.PREF_ENABLED, false),
                navHideLabels = prefs.getBoolean("nav_bar_hide_labels", false),
                dockHideLabels = prefs.getBoolean(AppDock.PREF_HIDE_LABELS, false),
                dockApps = dockApps(),
                ctSwipeHintSeen = prefs.getBoolean(PanelHints.Hint.CLUSTER_TUNE.key, false),
                dockSwipeHintSeen = prefs.getBoolean(PanelHints.Hint.DOCK.key, false),
                shadeSwipeHintSeen = prefs.getBoolean(PanelHints.Hint.SHADE.key, false),
                bottomVolume = bottomVolumeFor(it.bottomVolume),
                dualBrightness = settings.getInt(Keys.DUAL_BRIGHTNESS, 50) / 100f,
                topBrightness = settings.getInt(Keys.SCREEN_BRIGHTNESS, 128) / 255f,
                bottomBrightness = (privileged.getDisplayBrightness(4) ?: it.bottomBrightness).coerceIn(0f, 1f),
                topVolume = topVolumeFor(it.topVolume),
                dualVolume = prefs.getFloat(PREF_DUAL_VOLUME, topVolumeFor(it.topVolume)).coerceIn(0f, 1f),
                tiles = buildTiles(mode, focus, background, swapAvailable),
                swapScreensButton = prefs.getBoolean(SwapScreensPrefs.NAV_BUTTON, false),
                swapScreensAvailable = swapAvailable,
                layout = OverlayLayout.decode(prefs.getString("overlay_layout", null)),
                look = activeLook.first,
                customLook = activeLook.second,
                background = background,
                animatedBackgrounds = BackgroundImageSetting.animationsOn(prefs),
                backgroundImageOn = prefs.getBoolean(BackgroundImageTile.PREF, true),
                navTab = readNavTab(),
                // Starts on its own until finished or skipped; keeps its step across refreshes.
                onboardingStep = if (prefs.getBoolean(OverlayOnboarding.KEY_SEEN, false)) null
                    else it.onboardingStep ?: OverlayOnboardingStep.WELCOME,
                clusterTuneSwipe = prefs.getBoolean(ClusterTunePrefs.SWIPE_PAGE, false),
                systemShade = prefs.getBoolean(SystemShadePrefs.ENABLED, false),
                clusterTuneInUse = ClusterTuneRepository.TILE_KEY in enabledTileKeys(),
                clusterTune = clusterTune.ui.value,
                clusterTuneAllowLower = prefs.getBoolean(ClusterTuneRepository.PREF_ALLOW_LOWER, false),
            )
        }
    }

    private fun readNavTab(): OverlayTab =
        if (prefs.getString("overlay_nav_tab", null) == OverlayTab.MODE.name)
            OverlayTab.MODE
        else OverlayTab.SETTINGS

    private fun refreshFast() {
        val clock = SimpleDateFormat(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm", Locale.getDefault())
            .format(Date())
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val percent = if (level >= 0) level * 100 / scale else _uiState.value.batteryPercent
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL

        val now = System.currentTimeMillis()
        val rx = TrafficStats.getTotalRxBytes()
        val dt = (now - lastRxTime).coerceAtLeast(1)
        val bps = (rx - lastRxBytes) * 1000.0 / dt
        lastRxBytes = rx; lastRxTime = now

        _uiState.update {
            it.copy(
                clock = clock,
                batteryPercent = percent,
                charging = charging,
                netSpeed = formatSpeed(bps),
                hideNetSpeed = prefs.getBoolean("hide_net_speed", false),
                mediaControls = prefs.getBoolean("header_media_controls", false),
                musicActive = musicActive(it.musicActive),
                hideTileLabels = prefs.getBoolean("qs_hide_labels", false),
                wifiLevel = wifiLevel(),
                bluetoothOn = bluetoothConnected(),
            )
        }
    }

    private fun focusTitle(v: Int) = context.getString(
        when (v) {
            1 -> R.string.key_focus_mode_lock_on_upper_screen
            2 -> R.string.key_focus_mode_lock_on_lower_screen
            else -> R.string.key_focus_mode_touch_switchable
        },
    )

    private fun enabledTileKeys(): List<String> =
        QuickSettingTileId.enabledKeys(prefs.getString("qs_enabled_tiles", null), prefs.getString("qs_tile_order", null))

    private fun buildTiles(mode: Int, focus: Int, background: PanelBackground?, swapAvailable: Boolean): List<QuickTile> {
        val perf = settings.getInt(Keys.PERFORMANCE_MODE, 0)
        val fan = settings.getInt(Keys.FAN_MODE, 1)
        val style = settings.getInt(Keys.CONTROLLER_STYLE, 1)
        val theme = settings.getInt(Keys.THEME_MODE, 4)
        val light = SystemSettings.StickLight.isOn(settings.getString(Keys.JOYSTICK_LIGHT))
        val clusterTuneUi = clusterTune.ui.value
        // Read only when the Keyboard Switcher tile is on the panel (a binder call and a label lookup per keyboard).
        val imes by lazy { imeSwitcher.list() }
        return enabledTileKeys().mapNotNull { key ->
            val id = QuickSettingTileId.fromKey(key) ?: return@mapNotNull null
            // Focus Lock is hidden outside dual mode, like stock.
            if (id == QuickSettingTileId.FOCUS_LOCK && mode != 0) return@mapNotNull null
            val (title, active) = when (id) {
                QuickSettingTileId.FOCUS_LOCK -> focusTitle(focus) to false
                QuickSettingTileId.PERFORMANCE -> perfTitle(perf) to false
                QuickSettingTileId.FAN -> fanTitle(fan) to (fan != 0)
                QuickSettingTileId.CLEAR_MEMORY -> str(R.string.tile_clean_memory) to false
                QuickSettingTileId.CONTROLLER -> styleTitle(style) to false
                QuickSettingTileId.CHARGING_SEP -> str(R.string.tile_direct_power_supply) to (settings.getInt(Keys.CHARGING_SEPARATION, 0) == 1)
                QuickSettingTileId.VIBRATION -> str(R.string.text_vibration_open_title) to (settings.getInt(Keys.VIBRATE_ON, 1) == 1)
                QuickSettingTileId.AMBIENT_LED -> str(R.string.text_led_lights_open_title) to light
                QuickSettingTileId.FORCE_LANDSCAPE -> str(R.string.tile_force_landscape) to (settings.getInt(Keys.FORCE_LANDSCAPE, 0) == 1)
                QuickSettingTileId.THEME -> themeTitle(theme) to true
                QuickSettingTileId.WIFI -> str(R.string.tile_name_wifi) to (wifiLevel() >= 0)
                QuickSettingTileId.BLUETOOTH -> str(R.string.tile_name_bluetooth) to bluetoothEnabled()
                QuickSettingTileId.DO_NOT_DISTURB -> str(R.string.tile_do_not_disturb) to doNotDisturbOn()
                QuickSettingTileId.AIRPLANE -> str(R.string.tile_airplane_mode) to (Settings.Global.getInt(context.contentResolver, "airplane_mode_on", 0) == 1)
                QuickSettingTileId.KEEP_SCREEN_ON -> str(R.string.tile_keep_screen_on) to (settings.getInt("keep_screen_on", 0) == 1)
                QuickSettingTileId.DOUBLE_TAP_HOME -> str(R.string.tile_double_tap_home) to (settings.getInt("prevent_press_home_accidentally", 0) == 1)
                QuickSettingTileId.CHARGE_LIMIT_80 -> str(R.string.tile_charge_limit_80) to (settings.getInt("percent_80_charge_limit", 0) == 1)
                QuickSettingTileId.VIRTUAL_MOUSE -> str(R.string.tile_virtual_mouse) to (settings.getInt("global_gamepad_to_mouse_mode", 0) == 1)
                QuickSettingTileId.TRIGGER_MODE -> triggerTitle(settings.getInt("trigger_input_mode", 2)) to false
                QuickSettingTileId.SCREENSHOT -> str(R.string.tile_name_screenshot) to false
                QuickSettingTileId.CLEAR_ALL_TASKS -> str(R.string.tile_clear_all_tasks) to false
                QuickSettingTileId.REPLAY_BUFFER -> str(R.string.tile_replay_buffer) to prefs.getBoolean("replay_enabled", false)
                QuickSettingTileId.REPLAY_STUDIO -> str(R.string.tile_replay_studio) to false
                QuickSettingTileId.STICK_LED -> str(R.string.text_joystick_lights) to light
                QuickSettingTileId.KEYBOARD -> str(R.string.virtual_keyboard_text) to false
                QuickSettingTileId.BACKGROUND_IMAGE ->
                    str(R.string.tile_background_image) to BackgroundImageTile.active(background, prefs.getBoolean(BackgroundImageTile.PREF, true))
                QuickSettingTileId.CLUSTER_TUNE -> {
                    val title = when (val t = ClusterTuneTile.title(clusterTuneUi)) {
                        is CtTileTitle.Name -> t.name
                        is CtTileTitle.Res -> str(t.id)
                    }
                    title to ClusterTuneTile.active(clusterTuneUi)
                }
                QuickSettingTileId.SWAP_SCREENS -> str(R.string.tile_swap_screens) to false
                QuickSettingTileId.KEYBOARD_SWITCHER -> {
                    val current = imeSwitcher.current()
                    (imes.firstOrNull { it.id == current }?.label ?: str(R.string.tile_keyboard_switcher)) to false
                }
            }
            if (id == QuickSettingTileId.SWAP_SCREENS) {
                // Grayed out without root or outside dual, but still pressable so a tap can say why.
                return@mapNotNull QuickTile(key, id.icon, title, active, unavailable = !swapAvailable, pressWhenUnavailable = true)
            }
            if (id == QuickSettingTileId.CLUSTER_TUNE) {
                // Grayed out until ClusterTune is ready, but still pressable so a tap can say why.
                val ready = clusterTuneUi.status == ClusterTuneStatus.Ready
                return@mapNotNull QuickTile(
                    key, ClusterTuneTile.tileIcon(clusterTuneUi), title, active,
                    unavailable = !ready, pressWhenUnavailable = true,
                )
            }
            if (id == QuickSettingTileId.KEYBOARD_SWITCHER) {
                // Grayed out without the permission or a second keyboard, but still pressable so a tap can say why.
                return@mapNotNull QuickTile(
                    key, id.icon, title, active, unavailable = imeSwitcher.refusal(imes) != null, pressWhenUnavailable = true,
                )
            }
            val unavailable = id == QuickSettingTileId.BACKGROUND_IMAGE && !BackgroundImageTile.available(background)
            QuickTile(key, id.icon, title, active, unavailable)
        }
    }

    private fun str(@StringRes id: Int): String = context.getString(id)

    private fun triggerTitle(v: Int) = str(
        when (v) { 0 -> R.string.tile_trigger_digital; 1 -> R.string.tile_trigger_analog; else -> R.string.tile_trigger_both },
    )

    private fun perfTitle(v: Int) = str(
        when (v) { 1 -> R.string.tile_perf_medium; 2 -> R.string.tile_perf_high; else -> R.string.tile_perf_standard },
    )
    private fun fanTitle(v: Int) = str(
        when (v) {
            0 -> R.string.text_fan_control_off; 4 -> R.string.text_fan_control_smart; 5 -> R.string.text_fan_control_medium_speed
            6 -> R.string.text_fan_control_custom; else -> R.string.text_fan_control_low_speed
        },
    )
    private fun styleTitle(v: Int) = str(
        when (v) { 0 -> R.string.fan_option_xbox_style; 2 -> R.string.fan_option_disable; else -> R.string.tile_style_standard },
    )
    private fun themeTitle(v: Int) = str(
        when (v) { 1 -> R.string.tile_theme_system; 3 -> R.string.text_light_theme; else -> R.string.text_dark_theme },
    )

    private fun formatSpeed(bps: Double): String {
        val kb = bps / 1024.0
        return if (kb >= 1024) context.getString(R.string.unit_mb_per_sec, kb / 1024.0)
        else context.getString(R.string.unit_kb_per_sec, kb.coerceAtLeast(0.0))
    }

    private fun wifiLevel(): Int {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return -1
        if (!wm.isWifiEnabled) return -1
        @Suppress("DEPRECATION") val rssi = wm.connectionInfo?.rssi ?: return -1
        return WifiManager.calculateSignalLevel(rssi, 4).coerceIn(0, 3)
    }

    private fun bluetoothConnected(): Boolean {
        // BLUETOOTH_CONNECT is granted by PermissionGranter (root); until then report "not connected".
        if (context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) return false
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter ?: return false
        return runCatching {
            adapter.isEnabled && adapter.getProfileConnectionState(BluetoothProfile.HEADSET) == BluetoothAdapter.STATE_CONNECTED
        }.getOrDefault(false)
    }

    /** Whether the radio is on, connected or not (2 is on through airplane mode). Needs no Bluetooth permission. */
    private fun bluetoothEnabled(): Boolean =
        Settings.Global.getInt(context.contentResolver, GLOBAL_BLUETOOTH_ON, 0) != 0

    /** `zen_mode` is a global setting, not one of the vendor's system keys. */
    private fun doNotDisturbOn(): Boolean =
        Settings.Global.getInt(context.contentResolver, GLOBAL_ZEN_MODE, 0) != 0

    // ---- OverlayActions (writes) ----

    /**
     * "Only top screen" / "only bottom screen" / dual: Command Panel's own screen-off state, which [ScreenModeController]
     * applies with a black cover. The vendor's display mode stays 0, since its "off" screen dims every app window (#35).
     */
    override fun selectMode(mode: Int) {
        ScreenModeController.select(prefs, mode)
    }

    override fun setTopBrightness(fraction: Float, committed: Boolean) {
        privileged.setDisplayBrightness(0, fraction.coerceIn(0f, 1f), temporary = !committed)
        if (committed) offMain { settings.putInt(Keys.SCREEN_BRIGHTNESS, (fraction * 255).toInt()) }
        _uiState.update { it.copy(topBrightness = fraction) }
    }

    override fun setBottomBrightness(fraction: Float, committed: Boolean) {
        privileged.setDisplayBrightness(4, fraction.coerceIn(0f, 1f), temporary = !committed)
        _uiState.update { it.copy(bottomBrightness = fraction) }
    }

    override fun setDualBrightness(fraction: Float, committed: Boolean) {
        setTopBrightness(fraction, committed)
        setBottomBrightness(fraction, committed)
        if (committed) offMain { settings.putInt(Keys.DUAL_BRIGHTNESS, (fraction * 100).toInt()) }
        _uiState.update { it.copy(dualBrightness = fraction) }
    }

    override fun setTopVolume(fraction: Float, committed: Boolean) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val index = topVolumeIndex(fraction, max)
        if (index != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) audio.setStreamVolume(AudioManager.STREAM_MUSIC, index, 0)
        if (committed) {
            topGuard.onRelease(now())
            main.removeCallbacks(topCatchUp)
            topGuard.holdEndsAt()?.let { main.postAtTime(topCatchUp, it + 1) }
        } else {
            topGuard.onDrag()
        }
        _uiState.update { it.copy(topVolume = fraction.coerceIn(0f, 1f)) }
    }

    override fun setBottomVolume(fraction: Float, committed: Boolean) {
        val level = bottomVolumeLevel(fraction)
        val t = now()
        if (committed) {
            main.removeCallbacks(bottomFlush)
            bottomGuard.onRelease(t)
            bottomThrottle.onCommit(level, t)?.let(::writeBottomLevel)
            // Settle on the step that was written, like the stock slider.
            _uiState.update { it.copy(bottomVolume = level / BOTTOM_VOLUME_MAX.toFloat()) }
            scheduleBottomCatchUp()
        } else {
            bottomGuard.onDrag()
            _uiState.update { it.copy(bottomVolume = fraction.coerceIn(0f, 1f)) }
            val write = bottomThrottle.onDrag(level, t)
            if (write != null) writeBottomLevel(write)
            main.removeCallbacks(bottomFlush)
            bottomThrottle.flushDelay(t)?.let { main.postDelayed(bottomFlush, it) }
        }
    }

    override fun setDualVolume(fraction: Float, committed: Boolean) {
        val f = fraction.coerceIn(0f, 1f)
        setTopVolume(f, committed)
        setBottomVolume(f, committed)
        // No system setting holds a dual volume (unlike dual brightness), so the slider's spot is kept in our prefs.
        if (committed) prefs.edit().putFloat(PREF_DUAL_VOLUME, f).apply()
        _uiState.update { it.copy(dualVolume = f) }
    }

    /** Writes the bottom level through the root shell, off the main thread and in the order requested. */
    private fun writeBottomLevel(level: Int) {
        val scope = scope ?: return
        bottomWritesInFlight++
        scope.launch {
            withContext(bottomWrites) { settings.putInt(Keys.SECONDARY_VOLUME, level) }
            bottomWritesInFlight--
            bottomGuard.onWriteDone(now())
            scheduleBottomCatchUp()
        }
    }

    /** Once the echo hold ends, reads the setting back once so a change made meanwhile (elsewhere) isn't missed. */
    private fun scheduleBottomCatchUp() {
        val at = bottomGuard.holdEndsAt() ?: return
        main.removeCallbacks(bottomCatchUp)
        main.postAtTime(bottomCatchUp, at + 1)
    }

    /**
     * A hardware volume key ([keyType] from `action.volume.key.event`) while Command Panel stands in for the stock
     * assistant (#7): past the music volume's max or min, the key moves the bottom level one step, as stock does.
     * A drag in progress wins over the key.
     */
    fun onVolumeKey(keyType: String?) {
        val t = now()
        val bottom = if (bottomWritesInFlight > 0) bottomThrottle.lastWritten else null
        val level = volumeKeys.onKey(
            keyType, t,
            music = audio.getStreamVolume(AudioManager.STREAM_MUSIC),
            musicMin = audio.getStreamMinVolume(AudioManager.STREAM_MUSIC),
            musicMax = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC),
            // A write still on its way counts, so quick presses don't read a stale setting and lose steps.
            bottom = bottom ?: settings.getInt(Keys.SECONDARY_VOLUME, 7).coerceIn(0, BOTTOM_VOLUME_MAX),
        ) ?: return
        if (bottomGuard.dragging) return
        bottomThrottle.sync(level)
        bottomGuard.onRelease(t)
        writeBottomLevel(level)
        _uiState.update { it.copy(bottomVolume = level / BOTTOM_VOLUME_MAX.toFloat()) }
    }

    /**
     * The overlay was hidden, possibly in the middle of a drag whose release never arrives: commit what the slider
     * shows so the guard doesn't keep ignoring the setting.
     */
    private fun endBottomDragIfAny() {
        if (bottomGuard.dragging) setBottomVolume(uiState.value.bottomVolume, committed = true)
    }

    override fun toggleRefreshRate() {
        val to = if (uiState.value.is120Hz) 60f else 120f
        offMain {
            settings.putFloat(Keys.MIN_REFRESH, to)
            settings.putFloat(Keys.PEAK_REFRESH, to)
        }
    }

    override fun onTileClick(id: String) {
        when (id) {
            "vibration" -> toggleIntKey(Keys.VIBRATE_ON, default = 1)
            "charging_sep" -> toggleIntKey(Keys.CHARGING_SEPARATION, default = 0)
            "force_landscape" -> toggleIntKey(Keys.FORCE_LANDSCAPE, default = 0)
            "ambient_led" -> toggleAmbientLight()
            "stick_led" -> toggleStickLight()
            "clear_memory" -> cleanMemory()
            "wifi" -> offMain(refreshAfter = true) {
                privileged.run("svc", "wifi", if (wifiLevel() >= 0) "disable" else "enable")
            }
            "bluetooth" -> offMain(refreshAfter = true) {
                privileged.run("svc", "bluetooth", if (bluetoothEnabled()) "disable" else "enable")
            }
            "do_not_disturb" -> offMain(refreshAfter = true) {
                privileged.run("cmd", "notification", "set_dnd", if (doNotDisturbOn()) "off" else "priority")
            }
            "airplane_mode" -> toggleAirplane()
            "keep_screen_on" -> toggleIntKey("keep_screen_on", 0)
            "prevent_accidental_home" -> toggleIntKey("prevent_press_home_accidentally", 0)
            "charge_limit_80" -> toggleIntKey("percent_80_charge_limit", 0)
            "gamepad_mouse_mode" -> toggleIntKey("global_gamepad_to_mouse_mode", 0)
            "clear_all_tasks" -> clearAllTasks()
            "swap_screens" -> swapScreens()
            "keyboard_switcher" -> switchKeyboard()
            // Only while a background (image or gradient) is set (the tile is grayed out otherwise).
            "background_image" -> if (BackgroundImageTile.available(BackgroundSetting.read(prefs))) {
                prefs.edit().putBoolean(BackgroundImageTile.PREF, !prefs.getBoolean(BackgroundImageTile.PREF, true)).apply()
            }
            "cluster_tune" -> clusterTuneTap()
            "replay_buffer" -> {
                val enable = !prefs.getBoolean("replay_enabled", false)
                prefs.edit().putBoolean("replay_enabled", enable).apply()
                // Let the service's replay controller arm/disarm to match the pref.
                AssistantService.control(
                    context, AssistantService.ACTION_REPLAY_SET_ENABLED,
                )
            }
            // focus_lock, performance, fan, controller, theme, trigger_mode, screenshot → modal dialogs (in the overlay)
            // keyboard → AssistantService (it owns the Panel plugin session)
            // replay_studio → AssistantService (opens the companion)
        }
        refreshFromSettings()
    }

    /**
     * ClusterTune tile (#96): applies the next profile in the cycle, on ClusterTune's own thread. Not ready: says why
     * and reads again (the user may have just allowed access). A tap while the last one is in flight is ignored.
     */
    private fun clusterTuneTap() {
        val status = clusterTune.ui.value.status
        if (status != ClusterTuneStatus.Ready) {
            onToast(str(ClusterTuneTile.messageFor(status)))
            clusterTune.refresh()
            return
        }
        clusterTune.cycleNext { outcome ->
            val message = when (outcome) {
                null -> R.string.msg_clustertune_nothing_to_cycle
                is CtWriteOutcome.Done -> return@cycleNext
                CtWriteOutcome.Conflict -> R.string.msg_clustertune_conflict
                is CtWriteOutcome.Error -> ClusterTuneTile.messageFor(outcome.status)
            }
            onToast(str(message))
        }
    }

    /** The panel's ClusterTune page (#97): applies [id] on ClusterTune's own thread; says why when it can't. */
    override fun applyClusterTuneProfile(id: String) {
        val status = clusterTune.ui.value.status
        if (status != ClusterTuneStatus.Ready) {
            onToast(str(ClusterTuneTile.messageFor(status)))
            clusterTune.refresh()
            return
        }
        clusterTune.applyFromPanel(id) { outcome ->
            val message = when (outcome) {
                is CtWriteOutcome.Done -> return@applyFromPanel
                CtWriteOutcome.Conflict -> R.string.msg_clustertune_conflict
                is CtWriteOutcome.Error -> ClusterTuneTile.messageFor(outcome.status)
            }
            onToast(str(message))
        }
    }

    override fun refreshClusterTune() = clusterTune.refresh()

    override fun pollClusterTuneState() = clusterTune.refreshState()

    /** Opens ClusterTune like a Quick Launch app (same screen and after-launch setting), or toasts when it can't. */
    override fun openClusterTune() {
        val app = context.packageManager.getLaunchIntentForPackage(ClusterTuneContract.PACKAGE)?.component
        if (app != null && QuickLaunch.launch(context, app)) onQuickLaunched(app)
        else onToast(str(R.string.msg_clustertune_open_failed))
    }

    /** The ClusterTune page's Apply (#98): writes on ClusterTune's own thread, then toasts what needs saying. */
    override fun applyClusterTuneTuning(json: String) {
        val status = clusterTune.ui.value.status
        if (status != ClusterTuneStatus.Ready) {
            onToast(str(ClusterTuneTile.messageFor(status)))
            clusterTune.refresh()
            return
        }
        clusterTune.applyTuningFromPanel(json) { outcome ->
            val text = when (val f = ClusterTuneTuningModel.feedback(outcome)) {
                is CtApplyFeedback.Applied -> f.adjusted.takeIf { it.isNotEmpty() }?.let {
                    val summary = ClusterTuneTuningModel.adjustedSummary(
                        it, str(R.string.unit_ghz), str(R.string.unit_mhz),
                    )
                    context.getString(R.string.msg_clustertune_adjusted, summary)
                }
                CtApplyFeedback.Conflict -> str(R.string.msg_clustertune_changed_elsewhere)
                is CtApplyFeedback.Failed ->
                    if (f.status is ClusterTuneStatus.Failed) str(R.string.msg_clustertune_apply_failed)
                    else str(ClusterTuneTile.messageFor(f.status))
            }
            text?.let(onToast)
        }
    }

    override fun keepClusterTuneLimits() = clusterTune.keepTuning()

    override fun revertClusterTuneLimits() = clusterTune.revertTuningNow()

    override fun retryClusterTuneRevert() = clusterTune.retryRevert()

    override fun setClusterTuneAllowLower(allow: Boolean) = offMain {
        prefs.edit().putBoolean(ClusterTuneRepository.PREF_ALLOW_LOWER, allow).apply()
    }

    override fun setTriggerMode(value: Int) = offMain { settings.putInt("trigger_input_mode", value) }

    override fun takeScreenshot(target: Int) {
        val t = Screenshotter.Target.entries.getOrElse(target) { Screenshotter.Target.BOTH }
        onHideOverlay()
        scope?.launch(Dispatchers.IO) {
            delay(350) // let the overlay exit animation finish before capturing
            screenshotter.capture(t)
        }
    }

    private fun toggleAirplane() = offMain(refreshAfter = true) {
        val on = Settings.Global.getInt(context.contentResolver, "airplane_mode_on", 0) == 1
        privileged.run("cmd", "connectivity", "airplane-mode", if (on) "disable" else "enable")
    }

    override fun setFocusLock(value: Int) = offMain { settings.putInt(Keys.FOCUS_LOCK, value) }

    override fun setPerformance(value: Int) {
        offMain { settings.putInt(Keys.PERFORMANCE_MODE, value) }
        // The firmware's FanTile resets fan_mode itself when performance_mode is written (when its "quick set
        // performance and fan" option is on). Give it a moment, then only fix a mode the new level still hides
        // (Custom below High, Off or Quiet at High), so we don't race its write.
        scope?.launch(Dispatchers.IO) {
            delay(FAN_FALLBACK_DELAY_MS)
            // Queued, so it runs after the performance write and reads any fan change the user made before it.
            offMain {
                if (settings.getInt(Keys.PERFORMANCE_MODE, 0) != value) return@offMain
                val fan = settings.getInt(Keys.FAN_MODE, 1)
                val next = FanControl.modeAfterPerformanceChange(value, fan)
                if (next != fan) settings.putInt(Keys.FAN_MODE, next)
            }
        }
    }

    override fun setFanMode(value: Int) = offMain { settings.putInt(Keys.FAN_MODE, value) }
    override fun setFanSpeed(value: Int) = offMain { settings.putInt(Keys.FAN_SPEED, value) }

    override fun setControllerStyle(value: Int) = offMain {
        settings.putInt(Keys.CONTROLLER_STYLE, value)
        when (value) {
            0 -> { settings.putInt(Keys.FLIP_BUTTON_LAYOUT, 1); settings.putInt(Keys.NO_CREATE_GAMEPAD, 0) } // Xbox
            2 -> { settings.putInt(Keys.FLIP_BUTTON_LAYOUT, 0); settings.putInt(Keys.NO_CREATE_GAMEPAD, 1) } // disable
            else -> { settings.putInt(Keys.FLIP_BUTTON_LAYOUT, 0); settings.putInt(Keys.NO_CREATE_GAMEPAD, 0) } // Odin
        }
    }

    override fun setThemeMode(value: Int) = offMain { settings.putInt(Keys.THEME_MODE, value) }

    override fun toggleAmbientLight() = offMain(refreshAfter = true) {
        val isOn = ambientLightShown() == true
        privileged.run("am", "broadcast", "-a", "com.ro.external.request.light.adj.action", "--ez", "isShow", (!isOn).toString())
    }

    /** The vendor daemon's ambient-light switch (`sys.light.curr.is.show`), or `null` if it can't be read. */
    private suspend fun ambientLightShown(): Boolean? = when (privileged.run("getprop", "sys.light.curr.is.show")?.trim()) {
        "1", "true" -> true
        "0", "false" -> false
        else -> null
    }

    /**
     * Stick LED tile (fork feature): both sticks on or off through `joystick_light_enabled`, which the vendor settings'
     * "Joystick Lights" switch uses. In case the LED daemon doesn't act on a write from outside, the SN3112 nodes are
     * then written directly: black for off; the saved color for on, unless Ambient LED is switched off.
     */
    private fun toggleStickLight() = offMain {
        val on = !SystemSettings.StickLight.isOn(settings.getString(Keys.JOYSTICK_LIGHT))
        settings.putString(Keys.JOYSTICK_LIGHT, SystemSettings.StickLight.valueFor(on))
        // The fallback waits on its own, so the next queued write isn't held up behind the delay.
        writeScope().launch(Dispatchers.IO) {
            delay(STICK_LED_FALLBACK_DELAY_MS) // let the daemon apply the key first
            if (!on || ambientLightShown() != false) {
                ThorRgbController.setSticksLit(context, on)
            }
        }
    }

    override fun cleanMemory() {
        // Full stock exclusion logic is a later refinement; the root kill is the core action.
        offMain { privileged.run("am", "kill-all") }
    }

    /**
     * Clear All Tasks (fork feature): build the recents/activities snapshots from root `dumpsys`, apply the pure
     * [jr.brian.commandpannel.privileged.ClearTasksPolicy], then remove the planned tasks via the helper. With
     * keep-on-screen (default) the on-screen apps, their companion tasks and the home app are kept.
     */
    private fun clearAllTasks() {
        onHideOverlay()
        scope?.launch(Dispatchers.IO) {
            delay(300)
            val policy = ClearTasksPolicy
            val recents = policy.parseRecentsDump(privileged.run("dumpsys", "activity", "recents").orEmpty()) ?: return@launch
            val onScreen = policy.parseActivitiesDump(privileged.run("dumpsys", "activity", "activities").orEmpty()).orEmpty()
            val home = policy.parseHomeResolve(
                privileged.run(
                    "cmd", "package", "resolve-activity", "--brief",
                    "-a", "android.intent.action.MAIN", "-c", "android.intent.category.HOME",
                ).orEmpty()
            )
            val plan = policy.selectTasksToClear(
                recents = recents,
                onScreenRootTasks = onScreen,
                keepOnScreen = prefs.getBoolean("clear_tasks_keep_on_screen", true),
                excludedPackages = setOf(
                    context.packageName, "com.odin.dualscreen.assistant",
                    "com.android.systemui", "com.android.launcher3",
                ),
                homePackages = home,
            )
            plan.remove.forEach { privileged.removeTask(it) }
        }
    }

    /** Keyboard Switcher tile (#156): switches to the next enabled keyboard, or says why it can't. */
    private fun switchKeyboard() {
        val enabled = imeSwitcher.list()
        val refusal = imeSwitcher.refusal(enabled)
        if (refusal != null) {
            Log.i(IME_TAG, "press: refused=${refusal.logName}")
            onToast(str(refusal.messageRes))
            return
        }
        val switched = imeSwitcher.next()
        Log.i(IME_TAG, "press: switched=${switched?.id ?: "none"}")
        if (switched == null) onToast(str(R.string.msg_ime_switch_failed))
    }

    /**
     * Swap Screens (#143), the one entry point for the tile and the Screen mode tab's button. A press the guards turn
     * down ([SwapScreensGuard.refusal]) only says why, with the panel left open. Otherwise the panel closes (and stays
     * closed), and once it's gone the apps swap on IO, leaving the excluded apps ([SwapScreensPrefs.EXCLUDED]) where
     * they are; a swap that moved nothing says why. Each press logs `press:` lines, tag `ScreenSwap`, for scripts.
     */
    private fun swapScreens() {
        val bottom = topology.bottomDisplay
        val refusal = SwapScreensGuard.refusal(
            rootAvailable = privileged.isRootAvailable,
            blankState = ScreenModeController.blankState(prefs),
            vendorMode = settings.getInt(Keys.DISPLAY_MODE, 0),
            bottomPresent = bottom != null,
            bottomOn = bottom?.state == Display.STATE_ON,
        )
        if (refusal != null) {
            Log.i(SWAP_TAG, "press: refused=${refusal.logName}")
            onToast(str(refusal.messageRes))
            return
        }
        Log.i(SWAP_TAG, "press: guard=ok")
        onHideOverlay()
        onScreensSwapping()
        val excluded = prefs.getStringSet(SwapScreensPrefs.EXCLUDED, emptySet()).orEmpty().toSet()
        writeScope().launch(Dispatchers.IO) {
            delay(SWAP_HIDE_DELAY_MS) // let the panel's exit animation finish before the apps move
            val message = SwapScreensGuard.messageFor(screenSwap.swap(excluded))
            Log.i(SWAP_TAG, "press: toast=${message?.logName ?: "none"}")
            val text = when (message) {
                null -> return@launch
                is SwapScreensGuard.Message.Text -> str(message.res)
                is SwapScreensGuard.Message.AboutApp -> context.getString(message.res, appLabel(message.packageName))
            }
            onToast(text)
        }
    }

    /** [packageName]'s label, or the package name when it can't be read. */
    private fun appLabel(packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    override fun markPanelHintSeen(hint: PanelHints.Hint) {
        if (prefs.getBoolean(hint.key, false)) return
        prefs.edit().putBoolean(hint.key, true).apply()
        _uiState.update {
            when (hint) {
                PanelHints.Hint.CLUSTER_TUNE -> it.copy(ctSwipeHintSeen = true)
                PanelHints.Hint.DOCK -> it.copy(dockSwipeHintSeen = true)
                PanelHints.Hint.SHADE -> it.copy(shadeSwipeHintSeen = true)
            }
        }
    }

    override fun setSuppressBottomTip(suppress: Boolean) {
        prefs.edit().putBoolean("suppress_bottom_tip", suppress).apply()
        _uiState.update { it.copy(suppressBottomTip = suppress) }
    }

    /**
     * Set by the service: what the panel does once Quick Launch opened the app (close, stay, or close and reopen
     * when the app closes; #9). Closes it by default, like Task and the stock panel's own launches.
     */
    var onQuickLaunched: (ComponentName) -> Unit = { onHideOverlay() }

    override fun quickLaunch() {
        val app = QuickLaunch.savedComponent(context) ?: return
        if (QuickLaunch.launch(context, app)) onQuickLaunched(app)
    }

    /** A dock app (#103): opens like Quick Launch, or toasts when the app is gone. */
    override fun launchDockApp(component: ComponentName) {
        if (QuickLaunch.launch(context, component)) onQuickLaunched(component)
        else onToast(str(R.string.msg_dock_app_missing))
    }

    /** The dock's apps with their current labels (null for one that no longer resolves); cheap, at most [AppDock.MAX]. */
    private fun dockApps(): List<DockApp> =
        AppDock.parse(prefs.getString(AppDock.PREF_APPS, null)).map { DockApp(it, QuickLaunch.label(context, it)) }

    /** Until this uptime, the status-bar play/pause icon keeps the state it was flipped to on a press. */
    @Volatile private var musicHoldUntil = 0L

    /**
     * The play/pause icon's state for this refresh. Right after a press, players take a moment to start or stop, so
     * `isMusicActive` still reads the old state; the pressed state is held until the player catches up or
     * [MUSIC_HOLD_MS] passes, so the icon doesn't flash back and forth.
     */
    private fun musicActive(shown: Boolean): Boolean {
        val actual = audio.isMusicActive
        if (SystemClock.uptimeMillis() < musicHoldUntil && actual != shown) return shown
        musicHoldUntil = 0L
        return actual
    }

    override fun mediaKey(keyCode: Int) {
        // Goes to the active media session, the same way a headset button does; no permission needed.
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        // Flip the icon now rather than on the next one-second refresh; the hold corrects it if the player didn't react.
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            musicHoldUntil = SystemClock.uptimeMillis() + MUSIC_HOLD_MS
            _uiState.update { it.copy(musicActive = !it.musicActive) }
        }
    }

    // ---- System Shade (#117) ----

    override fun shadeImage(id: String): Bitmap? = shade.image(id)

    override fun openShadeNotification(key: String) {
        if (shade.open(key)) onHideOverlay() else onToast(str(R.string.msg_shade_open_failed))
    }

    override fun dismissShadeNotification(key: String) = shade.dismiss(key)

    override fun clearShadeNotifications() = shade.clearAll()

    override fun setShadeOngoingExpanded(expanded: Boolean) = shade.setOngoingExpanded(expanded)

    override fun shadeMediaPrevious() = shade.mediaPrevious()

    override fun shadeMediaPlayPause() = shade.mediaPlayPause()

    override fun shadeMediaNext() = shade.mediaNext()

    override fun openShadeMedia() {
        if (shade.openMedia()) onHideOverlay() else onToast(str(R.string.msg_shade_open_failed))
    }

    override fun openRecents() {
        // Stock opens bottom-screen recents via IOverviewProxy txn 6, which a user app can't bind (SecurityException);
        // KEYCODE_APP_SWITCH through the root shell opens the system recents instead. Dismiss the panel first, as stock.
        onHideOverlay()
        offMain { privileged.run("input", "keyevent", "187") }
    }

    override fun setOverlayLayout(layout: OverlayLayout) {
        prefs.edit().putString("overlay_layout", layout.encode()).apply()
        // Reflect immediately so the overlay re-renders and the FLIP animation can run.
        _uiState.update { it.copy(layout = layout) }
    }

    override fun setNavTab(tab: OverlayTab) {
        prefs.edit().putString("overlay_nav_tab", tab.name).apply()
        _uiState.update { it.copy(navTab = tab) }
    }

    override fun setLook(look: TccUiLook) {
        // The pref listener restyles the overlay; the companion picks it up through its own listener.
        CustomLookStore.select(prefs, LookRef.BuiltIn(look))
    }

    override fun setOnboardingStep(step: OverlayOnboardingStep) {
        _uiState.update { if (it.onboardingStep == null) it else it.copy(onboardingStep = step) }
    }

    override fun endOnboarding() {
        prefs.edit().putBoolean(OverlayOnboarding.KEY_SEEN, true).apply()
        _uiState.update { it.copy(onboardingStep = null) }
    }

    override fun launchCompanion(section: String?) {
        runCatching {
            context.startActivity(
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .apply { section?.let { putExtra(MainActivity.EXTRA_SECTION, it) } },
            )
        }
    }

    /** Read and written on [rootWrites], so two quick taps toggle twice instead of both reading the old value. */
    private fun toggleIntKey(key: String, default: Int) = offMain(refreshAfter = true) {
        val cur = settings.getInt(key, default)
        settings.putInt(key, if (cur == 0) 1 else 0)
    }

    private companion object {
        const val BOTTOM_WRITE_INTERVAL_MS = 100L
        /** How long a slider keeps ignoring change notifications after its release or last write. */
        const val ECHO_HOLD_MS = 400L
        /** How long after a performance change the firmware gets to reset fan_mode before we check it. */
        const val FAN_FALLBACK_DELAY_MS = 1500L
        /** How long a play/pause press holds the icon while the player starts or stops (#88). */
        const val MUSIC_HOLD_MS = 3000L
        /** Swap Screens (#143): the panel's exit animation runs this long before the apps move (as Clear All Tasks). */
        const val SWAP_HIDE_DELAY_MS = 300L
        /** [ScreenSwap]'s own tag, so a script reads the press and the result from one log. */
        const val SWAP_TAG = "ScreenSwap"
        /** The Keyboard Switcher tile's press (#156), with [ImeSwitcher]'s own lines, for scripts. */
        const val IME_TAG = "ImeSwitcher"
        const val PREF_BATTERY_ESTIMATE = "battery_estimate"
        /** The Dual Screen volume slider's last spot, 0..1. */
        const val PREF_DUAL_VOLUME = "dual_volume"
        private const val GLOBAL_BLUETOOTH_ON = "bluetooth_on"
        private const val GLOBAL_ZEN_MODE = "zen_mode"
        // AudioManager's hidden VOLUME_CHANGED_ACTION and its stream extra.
        const val ACTION_VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        const val EXTRA_VOLUME_STREAM_TYPE = "android.media.EXTRA_VOLUME_STREAM_TYPE"
    }

    /**
     * When the "Sync overlay accent to stick LED" fork toggle is on, the Thor's ambient-LED color becomes the
     * overlay accent (inverted from the original theme→LED sync). Returns the opaque ARGB accent, or null when off.
     */
    private fun readAccentOverride(): Int? = ThorRgbController
        .accentOverride(context, prefs.getBoolean("rgb_accent_sync", false))
}

/** How long the Stick LED tile waits for the LED daemon before writing the nodes itself. */
private const val STICK_LED_FALLBACK_DELAY_MS = 400L
