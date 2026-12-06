package jr.brian.commandpannel.service

import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import jr.brian.commandpannel.BuildConfig
import jr.brian.commandpannel.MainActivity
import jr.brian.commandpannel.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import jr.brian.commandpannel.overlay.ExternalDisplayTapWaker
import jr.brian.commandpannel.overlay.OverlayHost
import jr.brian.commandpannel.overlay.OverlayToast
import jr.brian.commandpannel.plugin.PanelPluginRegistry
import jr.brian.commandpannel.plugin.PanelPluginSession
import jr.brian.commandpannel.plugin.PluginNavPrefs
import jr.brian.commandpannel.plugin.PanelPluginSwap.EndReason
import jr.brian.commandpannel.privileged.ReplayDebugFaults
import jr.brian.commandpannel.privileged.ReplayTarget
import jr.brian.commandpannel.replay.studio.PREF_PLAY_ON_SOURCE_SCREEN
import jr.brian.commandpannel.system.BackgroundImageDebug
import jr.brian.commandpannel.system.DisplayTopology
import jr.brian.commandpannel.system.FocusedAppWatcher
import jr.brian.commandpannel.system.KeyboardTile
import jr.brian.commandpannel.system.MonetSeedSync
import jr.brian.commandpannel.system.PerAppKeyboard
import jr.brian.commandpannel.system.PerAppRefresh
import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.system.ReplayBufferController
import jr.brian.commandpannel.system.ScreenModePlan
import jr.brian.commandpannel.system.ScreenSwap
import jr.brian.commandpannel.ui.overlay.ClusterTunePanelRequest
import jr.brian.commandpannel.ui.overlay.OverlayDebug
import jr.brian.commandpannel.ui.settings.SettingsCategory
import jr.brian.commandpannel.privileged.PrivilegedAccess
import jr.brian.commandpannel.system.BdsaDetector
import jr.brian.commandpannel.system.Prefs
import jr.brian.commandpannel.system.QuickLaunch
import jr.brian.commandpannel.system.ScreenModeController
import jr.brian.commandpannel.system.SettingsRepository
import jr.brian.commandpannel.system.StockCoexistence
import jr.brian.commandpannel.system.VolumeKeyChain
import jr.brian.commandpannel.ui.overlay.OverlayRoot
import jr.brian.commandpannel.ui.overlay.PanelPluginButton
import jr.brian.commandpannel.privileged.RootHelper
import jr.brian.commandpannel.replay.studio.ClipSavedNotice
import jr.brian.commandpannel.replay.studio.ReplayPauseGate
import jr.brian.commandpannel.replay.studio.ReplayPlayerActivity
import jr.brian.commandpannel.ui.theme.StudioDraft
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import dagger.hilt.android.AndroidEntryPoint

/**
 * Persistent foreground service that owns the bottom-screen overlay and answers the physical AYN button, the way the
 * stock `TccServices` does. It initializes the privileged layer, keeps the root helper connected, hosts the
 * [OverlayHost], and runs the [AynButtonMachine].
 *
 * The AYN broadcast is registered dynamically (while the service lives), matching stock; it is never a manifest
 * receiver. The app drives the control actions (`ACTION_SHOW_OVERLAY`, `ACTION_HIDE_OVERLAY`, …) through [control];
 * scripts and tests can still send them with `adb shell am broadcast` (see [CONTROL_PERMISSION]).
 */
@AndroidEntryPoint
class AssistantService : Service() {

    @Inject lateinit var privileged: PrivilegedAccess

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var overlay: OverlayHost
    private lateinit var keyguard: KeyguardManager
    private lateinit var machine: AynButtonMachine
    private lateinit var repository: SettingsRepository
    private lateinit var screenMode: ScreenModeController
    private lateinit var coexistence: StockCoexistence
    private lateinit var tapWaker: ExternalDisplayTapWaker
    private lateinit var replay: ReplayBufferController
    /**
     * Pauses the Replay Buffer while Replay Studio's player is in front (#46) and while the screen is off (#91); only
     * touched on [replayOps].
     */
    private val replayPauseGate = ReplayPauseGate()
    /**
     * Pause and resume, and the arms that must respect them, one at a time and in order, so a quick open-then-close
     * (or screen off-then-on) never re-arms before the pause ran.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val replayOps = Dispatchers.IO.limitedParallelism(1)
    private var replayPlayerWatch: Job? = null
    private lateinit var bdsa: BdsaDetector
    private lateinit var monetSeed: MonetSeedSync
    /** Which app has focus, shared by the per-app features (#159); runs on standby too. */
    private lateinit var focusedApps: FocusedAppWatcher
    /** Per-app keyboards (#157); runs on standby too, since it only touches the keyboard setting. */
    private lateinit var perAppKeyboard: PerAppKeyboard
    /** Per-app refresh rate (#162); runs on standby too, like per-app keyboards. */
    private lateinit var perAppRefresh: PerAppRefresh
    private lateinit var quickLaunchReturn: QuickLaunchReturnWatcher
    /** Installed Panel plugins (their nav buttons) and the session that hands them the bottom screen (#19). */
    private lateinit var plugins: PanelPluginRegistry
    private lateinit var pluginSession: PanelPluginSession
    private val handler = Handler(Looper.getMainLooper())
    /** Double-press feedback; our own window, since system toasts are dropped while the app has no window showing. */
    private val toast by lazy { OverlayToast(applicationContext) }

    /**
     * True while Better Dual Screen Assistant, or the other Command Panel build (debug / release), claims the hardware.
     * Command Panel then stands by: it ignores the AYN button, leaves the stock process alone, and stops driving screen
     * modes, so the two never fight. Its own UI (the companion and an explicitly requested overlay preview) keeps
     * working.
     */
    @Volatile private var standby = false
    /** Whether the hardware-facing parts (screen modes, tap waker) are running; flips with [standby]. */
    private var hardwareRunning = false
    /** Set once the startup standby decision is made; re-checks before that are ignored. */
    private var standbyDecided = false
    /**
     * Whether the screen is off, set on the main thread as the broadcast arrives (#91), so a save-or-arm request
     * decided on another thread already sees it. [replayPauseGate] holds the same state for the buffer itself.
     */
    @Volatile private var screenOff = false

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    quickLaunchReturn.cancel()
                    // The lid closed (or the screen went off): the panel is what's there when it opens.
                    pluginSession.end(EndReason.SCREEN_OFF)
                    coexistence.onScreenOff()
                    onScreenPower(on = false)
                }
                Intent.ACTION_SCREEN_ON -> {
                    // A blanked screen's helper layer is put back if SurfaceFlinger dropped it over the sleep.
                    if (hardwareRunning) screenMode.onScreenOn()
                    coexistence.onScreenOn()
                    recheckStandby(force = false)
                    onScreenPower(on = true)
                }
                Intent.ACTION_USER_PRESENT -> coexistence.onUserPresent()
                Intent.ACTION_SHUTDOWN -> coexistence.onShutdown()
            }
        }
    }

    /**
     * The firmware's AYN button and volume-key broadcasts. Exported with no permission, since the vendor sender can't
     * be told apart; a spoofed press can only do what a real press does.
     */
    private val firmwareReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = handleIntent(intent)
    }

    /**
     * Every other action, for `am broadcast` from adb (scripts, tests) and the system only: registered with
     * [CONTROL_PERMISSION], which the shell and system hold and an installed app doesn't get on its own. The app itself
     * sends these to the service directly with [control] instead (the service isn't exported).
     */
    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) = handleIntent(intent)
    }

    /** Handles an action from either receiver or [onStartCommand]. */
    private fun handleIntent(intent: Intent) {
        when (intent.action) {
            ACTION_TCC_BUTTON -> {
                val extras = intent.extras
                // Read like BDSA: a missing key_action_down is a key-up, never a long press (#14).
                @Suppress("DEPRECATION")
                val event = AynButtonEvent.parse { key -> extras?.get(key) }
                val down = event.down
                val long = event.longPress
                val keys = extras?.keySet()?.sorted()?.joinToString(",").orEmpty()
                Log.d(TAG, "AYN button down=$down long=$long standby=$standby extras=[$keys]")
                // On standby the other replacement answers the button; a cheap (cached) re-check picks up its
                // being turned off.
                if (standby) {
                    recheckStandby(force = false)
                } else {
                    // The stock app also got this press if it's no longer frozen; take the button back.
                    if (down) coexistence.ensureSuppressed()
                    machine.onEvent(down, long)
                }
            }
            VolumeKeyChain.ACTION -> {
                val keyType = intent.getStringExtra(VolumeKeyChain.EXTRA_KEY_TYPE)
                val owns = stockReplaced()
                Log.d(TAG, "volume key $keyType stockReplaced=$owns")
                if (owns) repository.onVolumeKey(keyType)
            }
            ACTION_SHOW_OVERLAY -> showPanel(auto = intent.getBooleanExtra(EXTRA_AUTO, false))
            // The companion's "Open ClusterTune screen" (#97); scripts send it too, in debug builds only.
            ACTION_SHOW_CLUSTERTUNE -> showClusterTunePage()
            ACTION_HIDE_OVERLAY -> overlay.hide()
            ACTION_TOGGLE_OVERLAY -> togglePanel(EndReason.PANEL_REQUESTED)
            ACTION_SET_REPLACE_STOCK -> coexistence.setEnabled(intent.getBooleanExtra(EXTRA_ENABLE, false))
            ACTION_RECHECK_COEXISTENCE -> recheckStandby(force = true)
            // Registered only in debug builds; checked again so a release build never acts on them.
            ACTION_DEBUG_PLUGIN_START -> if (BuildConfig.DEBUG) debugStartPlugin(intent)
            ACTION_DEBUG_PLUGIN_END -> if (BuildConfig.DEBUG) pluginSession.end(EndReason.DEBUG)
            ACTION_DEBUG_HELPER_STOP -> if (BuildConfig.DEBUG) {
                Log.i(TAG, "debug: stopping the root helper")
                RootHelper.shutdown()
            }
            ACTION_DEBUG_HELPER_START -> if (BuildConfig.DEBUG) scope.launch {
                Log.i(TAG, "debug: starting the root helper")
                privileged.initialize(applicationContext)
            }
            // Opens Replay Studio's player on a clip ([EXTRA_CLIP_PATH]), for scripts; the activity isn't exported.
            ACTION_DEBUG_OPEN_PLAYER -> if (BuildConfig.DEBUG) {
                // Optional: set "Play on the recorded screen" (#47) first, so scripts can try both ways.
                if (intent.hasExtra(EXTRA_PLAY_ON_SOURCE_SCREEN)) {
                    Prefs.of(applicationContext).edit().putBoolean(
                        PREF_PLAY_ON_SOURCE_SCREEN,
                        intent.getBooleanExtra(EXTRA_PLAY_ON_SOURCE_SCREEN, false),
                    ).commit()
                }
                intent.getStringExtra(EXTRA_CLIP_PATH)?.let {
                    ReplayPlayerActivity.launch(applicationContext, it)
                }
            }
            // The double press's save (toast and notification with View, #48), for scripts.
            ACTION_DEBUG_SAVE_OR_ARM -> if (BuildConfig.DEBUG) saveOrArmReplay(SOURCE_DOUBLE_PRESS)
            // The Mode tab's own path (dual / only top / only bottom), for scripts.
            ACTION_DEBUG_SELECT_MODE -> if (BuildConfig.DEBUG) repository.selectMode(intent.getIntExtra(EXTRA_MODE, 0))
            // The Performance dialog's path (with its fan fallback), and opening a tile's dialog, for scripts (#59).
            ACTION_DEBUG_SET_PERFORMANCE -> if (BuildConfig.DEBUG) repository.setPerformance(intent.getIntExtra(EXTRA_MODE, 0))
            ACTION_DEBUG_OPEN_DIALOG -> if (BuildConfig.DEBUG) {
                showPanel(auto = false)
                OverlayDebug.openDialog.value = intent.getStringExtra(EXTRA_TILE)
            }
            // The ClusterTune tile's tap (#96): cycles to the next checked profile, for scripts (#100).
            ACTION_DEBUG_CLUSTERTUNE_CYCLE -> if (BuildConfig.DEBUG) repository.onTileClick(QuickSettingTileId.CLUSTER_TUNE.key)
            // Swap Screens' engine (#141), for scripts; it logs its own `ScreenSwap` line once the moves return.
            ACTION_DEBUG_SWAP_SCREENS -> if (BuildConfig.DEBUG) scope.launch(Dispatchers.IO) {
                ScreenSwap(applicationContext, privileged).swap()
            }
            // The Swap screens tile's press (#143): guards, panel hide, swap and message, logged as `ScreenSwap: press:`.
            ACTION_DEBUG_SWAP_SCREENS_TILE -> if (BuildConfig.DEBUG) repository.onTileClick(QuickSettingTileId.SWAP_SCREENS.key)
            // The Keyboard Switcher tile's press (#156), logged as `ImeSwitcher: press:`.
            ACTION_DEBUG_KEYBOARD_SWITCHER_TILE -> if (BuildConfig.DEBUG) repository.onTileClick(QuickSettingTileId.KEYBOARD_SWITCHER.key)
            // Per-app keyboards (#157): sets or removes a rule, turns the feature on or off, and logs the state.
            ACTION_DEBUG_PER_APP_KEYBOARD -> if (BuildConfig.DEBUG) perAppKeyboard.debug(
                rulePackage = intent.getStringExtra(EXTRA_PACKAGE),
                ruleIme = intent.getStringExtra(EXTRA_IME),
                enabled = if (intent.hasExtra(EXTRA_ENABLE)) intent.getBooleanExtra(EXTRA_ENABLE, false) else null,
                clear = intent.getBooleanExtra(EXTRA_CLEAR, false),
            )
            // Per-app refresh rate (#162): the same, with `--es hz 60|120` for the rule.
            ACTION_DEBUG_PER_APP_REFRESH -> if (BuildConfig.DEBUG) perAppRefresh.debug(
                rulePackage = intent.getStringExtra(EXTRA_PACKAGE),
                hz = intent.getStringExtra(EXTRA_HZ),
                enabled = if (intent.hasExtra(EXTRA_ENABLE)) intent.getBooleanExtra(EXTRA_ENABLE, false) else null,
                clear = intent.getBooleanExtra(EXTRA_CLEAR, false),
            )
            // Simulated out of memory (#154), for scripts: `--es where capture` (default) fails the ring's next new
            // chunk while recording, `--es where save` fails the next save while it cuts its clip.
            ACTION_DEBUG_REPLAY_OOM -> if (BuildConfig.DEBUG) {
                val where = intent.getStringExtra(EXTRA_WHERE) ?: "capture"
                if (where == "save") ReplayDebugFaults.failNextSave()
                else ReplayDebugFaults.failNextChunk()
                Log.i(TAG, "debug replay oom armed: $where")
            }
            // Seeds (or removes) a look with a background image, or presses the Background image tile, for scripts (#57, #58).
            ACTION_DEBUG_BACKGROUND -> if (BuildConfig.DEBUG) {
                if (intent.getBooleanExtra(BackgroundImageDebug.EXTRA_PRESS_TILE, false)) {
                    repository.onTileClick(QuickSettingTileId.BACKGROUND_IMAGE.key)
                } else {
                    scope.launch(Dispatchers.IO) {
                        BackgroundImageDebug.handle(applicationContext, privileged, intent)
                    }
                }
            }
            // While the screen is off (#91) the switch is saved, and the buffer waits for screen on to arm.
            // Only the user's switches send this (companion toggle, panel tile), so arming here gets the "ready in" toast.
            ACTION_REPLAY_SET_ENABLED -> scope.launch(replayOps) {
                val allowArm = !replayPauseGate.asleep
                val wasArmed = replay.isArmed
                if (intent.hasExtra(EXTRA_ENABLE)) replay.setEnabled(intent.getBooleanExtra(EXTRA_ENABLE, false), allowArm)
                else replay.applyEnabledState(allowArm)
                if (!wasArmed) announceReplayReady()
            }
            ACTION_REPLAY_REARM -> scope.launch(replayOps) {
                // Asleep, the new settings apply when screen on arms the buffer, so an enabled buffer counts as armed.
                val asleep = replayPauseGate.asleep
                val armed = if (asleep) replayEnabled() else replayEnabled() && replay.rearm()
                sendBroadcast(Intent(ACTION_REPLAY_REARMED).setPackage(packageName).putExtra(EXTRA_REPLAY_ARMED, armed))
                // A user's setting change restarted it: the buffer starts over, so say when it's full again.
                if (armed && !asleep) announceReplayReady()
            }
            ACTION_REPLAY_SAVE -> scope.launch(Dispatchers.IO) {
                val result = replay.save()
                Log.i(TAG, "replay save: $result")
                sendBroadcast(replaySavedIntent(result))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        keyguard = getSystemService(KEYGUARD_SERVICE) as KeyguardManager
        repository = SettingsRepository(applicationContext, privileged)
        // Started with the screen off (e.g. a boot with the lid closed): nothing arms or polls until screen on (#91, #92).
        val interactive = getSystemService(PowerManager::class.java).isInteractive
        screenOff = !interactive
        if (!interactive) replayPauseGate.onScreenOff(armed = false)
        repository.setScreenInteractive(interactive)
        screenMode = ScreenModeController(
            applicationContext, privileged,
            onHideOverlay = {
                // A screen mode blanked a panel; Command Panel owns the bottom screen's power, so the plugin goes too.
                pluginSession.end(EndReason.BOTTOM_BLANKED)
                overlay.hide()
            },
            onBrightnessRestored = { repository.refresh() },
        )
        repository.onHideOverlay = { overlay.hide() }
        repository.onToast = { toast.show(it) }
        // Swap Screens (#143): a Quick Launch watch follows the display its app was on, which the swap is about to
        // change, so it ends here. (A press from the panel has already ended it: the open panel stops the watch.)
        repository.onScreensSwapping = { quickLaunchReturn.cancel() }
        coexistence = StockCoexistence(applicationContext, privileged, scope)
        tapWaker = ExternalDisplayTapWaker(applicationContext, privileged, scope)
        replay = ReplayBufferController(applicationContext, privileged)
        // The buffer ran out of memory and turned itself off (#154): say so, and what to change.
        replay.onStoppedOutOfMemory = {
            Log.i(TAG, "replay out of memory toast")
            toast.show(getString(R.string.msg_replay_out_of_memory))
        }
        bdsa = BdsaDetector(applicationContext, privileged)
        monetSeed = MonetSeedSync(applicationContext, scope)
        focusedApps = FocusedAppWatcher(applicationContext, privileged, scope)
        focusedApps.setScreenOn(interactive)
        perAppKeyboard = PerAppKeyboard(applicationContext, focusedApps, scope)
        perAppRefresh = PerAppRefresh(applicationContext, privileged, focusedApps, scope)
        plugins = PanelPluginRegistry(applicationContext, scope)
        Prefs.of(applicationContext).let {
            navHiddenPlugins.value = PluginNavPrefs.parse(it.getString(PluginNavPrefs.KEY, null))
            it.registerOnSharedPreferenceChangeListener(navPrefsListener)
        }
        pluginSession = PanelPluginSession(
            applicationContext,
            bottomDisplayId = { DisplayTopology(applicationContext).bottomDisplay?.displayId },
            showPanel = { onVisible -> overlay.show(onVisible) },
            hidePanel = { overlay.hide() },
        )
        val overlayActions = PanelActions(repository, ::startPanelPlugin, ::openKeyboard, ::openReplayStudio)
        overlay = OverlayHost(
            this,
            content = { _ ->
                val state by repository.uiState.collectAsState()
                val installed by plugins.plugins.collectAsState()
                val hiddenInNav by navHiddenPlugins.collectAsState()
                // Theme Studio's unsaved draft, shown live while it's open.
                val draft by StudioDraft.look.collectAsState()
                val shown = draft?.let { state.copy(look = it.baseLook, customLook = it) } ?: state
                OverlayRoot(
                    // A plugin hidden from the nav bar (Keyboard section, #43) still works from the Keyboard tile.
                    state = shown.copy(
                        panelPlugins = PluginNavPrefs.visible(installed, hiddenInNav) { it.key }
                            .map { PanelPluginButton(it.component, it.label) },
                    ),
                    actions = overlayActions,
                )
            },
            onVisibilityChanged = { repository.onOverlayVisibilityChanged(it) },
        )
        quickLaunchReturn = QuickLaunchReturnWatcher(
            context = applicationContext,
            scope = scope,
            shell = { privileged.shell(it) },
            isDeviceAwake = {
                getSystemService(PowerManager::class.java).isInteractive && !keyguard.isKeyguardLocked
            },
            // A plugin on the bottom screen counts as the panel being up: the user is busy there, so stop watching.
            isPanelShowing = { overlay.isShowing || pluginSession.busy },
            canReopen = { !standby && !screenMode.isBottomBlanked() && !pluginSession.busy },
            reopen = { overlay.show() },
        )
        repository.onQuickLaunched = ::onQuickLaunched
        machine = AynButtonMachine(
            isKeyguardLocked = { keyguard.isKeyguardLocked },
            isBlanked = { screenMode.isBlanked() },
            // During a plugin session the AYN press ends it and brings the panel back, instead of toggling.
            onToggleOverlay = { togglePanel(EndReason.AYN_PRESS) },
            // Long press: the plugin hides first, then the panel hides and the bottom screen blanks as usual.
            onHideOverlay = {
                pluginSession.end(EndReason.AYN_LONG_PRESS)
                overlay.hide()
            },
            onBlankBottom = { repository.selectMode(ScreenModePlan.BLANK_BOTTOM) },
            onWake = { repository.selectMode(ScreenModePlan.NONE) },
            doublePressEnabled = { Prefs.of(applicationContext).getBoolean(PREF_DOUBLE_PRESS_REPLAY, false) },
            onDoublePress = { saveOrArmReplay(SOURCE_DOUBLE_PRESS) },
            schedule = { ms, block ->
                val r = Runnable(block)
                handler.postDelayed(r, ms)
                ({ handler.removeCallbacks(r) })
            },
        )

        startAsForeground()
        registerAynReceiver()
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SHUTDOWN)
        })
        registerReceiver(packageReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        })
        // A plugin left showing by a service that died mid-session is told to hide; then list what's installed.
        pluginSession.clearStale()
        plugins.refresh()
        scope.launch {
            privileged.initialize(applicationContext)
            repository.start(scope)
            // After initialize, which grants the secure-settings write the system colors need.
            monetSeed.start()
            // Also after initialize: puts back a keyboard a rule left (crash, kill, reboot), then watches.
            perAppKeyboard.start()
            perAppRefresh.start()
            focusedApps.start()
            // Decide standby before touching the stock process or screen modes, so Command Panel never acts, even
            // briefly, while Better Dual Screen Assistant or the other build is in control (e.g. at boot).
            val inControl = withContext(Dispatchers.IO) {
                // The other build claimed stock more recently: this one's "Replace stock assistant" goes off.
                if (coexistence.sibling.siblingOwns()) coexistence.standDownForSibling()
                otherInControl(force = true)
            }
            applyStandby(inControl)
            coexistence.sibling.observe(::onStockOwnerChanged)
            withContext(replayOps) { replay.applyEnabledState(allowArm = !replayPauseGate.asleep) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // The companion's automatic preview on launch is skipped on standby, so it doesn't cover the other app's
            // overlay; an explicit show (preview button) still works.
            ACTION_SHOW_OVERLAY -> showPanel(auto = intent.getBooleanExtra(EXTRA_AUTO, false))
            // Only reachable through ExternalTriggerReceiver (the service isn't exported); a no-op on standby.
            ACTION_REPLAY_SAVE_OR_ARM -> saveOrArmReplay(SOURCE_EXTERNAL)
            // Sent by ReplayPlayerActivity (same app; the service isn't exported).
            ACTION_REPLAY_PLAYER_OPEN -> onReplayPlayer(open = true)
            ACTION_REPLAY_PLAYER_CLOSED -> onReplayPlayer(open = false)
            // The app's own controls (hide, toggle, replace stock, replay on/off, save, re-arm, …), see [control].
            null -> Unit
            else -> handleIntent(intent)
        }
        return START_STICKY
    }

    /** Plugins whose nav bar button is hidden ([PluginNavPrefs]), kept in step with the companion's toggle. */
    private val navHiddenPlugins = MutableStateFlow<Set<String>>(emptySet())
    private val navPrefsListener = SharedPreferences.OnSharedPreferenceChangeListener { p, key ->
        if (key == PluginNavPrefs.KEY) navHiddenPlugins.value = PluginNavPrefs.parse(p.getString(PluginNavPrefs.KEY, null))
    }

    override fun onDestroy() {
        Prefs.of(applicationContext).unregisterOnSharedPreferenceChangeListener(navPrefsListener)
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        runCatching { unregisterReceiver(firmwareReceiver) }
        runCatching { unregisterReceiver(controlReceiver) }
        runCatching { unregisterReceiver(screenReceiver) }
        runCatching { unregisterReceiver(packageReceiver) }
        coexistence.sibling.stop()
        coexistence.onStop()
        monetSeed.stop()
        perAppKeyboard.stop()
        perAppRefresh.stop()
        focusedApps.stop()
        if (hardwareRunning) tapWaker.stop()
        runCatching { replay.disarm() }
        quickLaunchReturn.cancel()
        pluginSession.destroy()
        repository.stop()
        // The service going away keeps the blank state, so a restart covers the panel again.
        if (hardwareRunning) screenMode.stop(handOver = false)
        overlay.destroy()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /**
     * Every request to show the panel goes through here, so the bottom screen has one owner (#19): showing the panel
     * ends a plugin session first, which brings the panel back. The companion's automatic preview ([auto]) skips the
     * show on standby, and leaves an active plugin alone.
     */
    private fun showPanel(auto: Boolean) {
        if (auto && standby) return
        if (pluginSession.keepsPluginOnShow(auto)) {
            Log.i(TAG, "automatic show skipped: a plugin has the bottom screen")
            return
        }
        pluginSession.end(EndReason.PANEL_REQUESTED)
        overlay.show()
    }

    /**
     * Shows the panel on its ClusterTune page (#97): page 1 of the pager while "Swipe to ClusterTune" is on, else the
     * page on its own. The request is set first, so a panel that's opening now picks it up on its first frame.
     */
    private fun showClusterTunePage() {
        ClusterTunePanelRequest.requestedAt.value = SystemClock.elapsedRealtime()
        showPanel(auto = false)
    }

    /** Toggles the panel, or, during a plugin session, ends it (which brings the panel back). */
    private fun togglePanel(reason: EndReason) {
        if (!pluginSession.end(reason)) overlay.toggle()
    }

    /** A plugin's nav button: hands it the bottom screen, unless Command Panel is on standby or the screen is blanked. */
    /**
     * The panel's Keyboard tile (#41): swaps in a ThorKBM with plugin mode, else opens the ThorKBM app on the top screen
     * (its keyboard comes up on the bottom screen, so the panel closes), else opens the companion's Keyboard section.
     */
    private fun openKeyboard() {
        val launchable = KeyboardTile.THORKBM_PACKAGES.filter { packageManager.getLaunchIntentForPackage(it) != null }.toSet()
        val action = KeyboardTile.decide(plugins.plugins.value.map { it.key }, launchable)
        Log.i(TAG, "keyboard tile: $action")
        when (action) {
            is KeyboardTile.Action.Swap -> startPanelPlugin(action.pluginKey)
            is KeyboardTile.Action.OpenApp -> {
                val launch = packageManager.getLaunchIntentForPackage(action.packageName) ?: return
                val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
                val started = runCatching {
                    startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), opts.toBundle())
                }.onFailure { Log.w(TAG, "keyboard tile: couldn't open ${action.packageName}", it) }.isSuccess
                if (started) overlay.hide()
            }
            KeyboardTile.Action.OpenCompanion -> runCatching {
                startActivity(
                    Intent(this, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                        .putExtra(MainActivity.EXTRA_SECTION, SettingsCategory.KEYBOARD.key),
                )
            }
        }
    }

    /** The panel's Replay Studio tile (#49): opens the companion on the top screen, straight onto Replay Studio. */
    private fun openReplayStudio() {
        Log.i(TAG, "replay studio tile: open")
        val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
        runCatching {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(MainActivity.EXTRA_SCREEN, MainActivity.SCREEN_REPLAY_STUDIO),
                opts.toBundle(),
            )
        }.onFailure { Log.w(TAG, "replay studio tile: couldn't open the companion", it) }
    }

    private fun startPanelPlugin(key: String) {
        if (standby || screenMode.isBottomBlanked()) {
            Log.i(TAG, "plugin $key not started: standby=$standby blanked=${screenMode.isBottomBlanked()}")
            return
        }
        val plugin = plugins.find(key) ?: run {
            Log.w(TAG, "plugin $key isn't listed")
            return
        }
        quickLaunchReturn.cancel()
        pluginSession.start(plugin)
    }

    /**
     * Debug builds only, for scripts: starts a plugin session as its nav button would. [EXTRA_PLUGIN_COMPONENT] picks
     * the service (default: the first listed one); [EXTRA_ALLOW_UNTRUSTED] also accepts a plugin signed with a key
     * that isn't allowlisted (a debug-signed test plugin). The version check still applies.
     */
    private fun debugStartPlugin(intent: Intent) {
        val wanted = intent.getStringExtra(EXTRA_PLUGIN_COMPONENT)
            ?.let { ComponentName.unflattenFromString(it)?.flattenToString() }
        val allowUntrusted = intent.getBooleanExtra(EXTRA_ALLOW_UNTRUSTED, false)
        scope.launch {
            val found = withContext(Dispatchers.IO) { plugins.query(allowUntrusted) }
            val plugin = if (wanted != null) found.firstOrNull { it.key == wanted } else found.firstOrNull()
            Log.i(TAG, "debug plugin start: wanted=$wanted untrusted=$allowUntrusted found=${plugin?.key}")
            if (plugin == null || standby || screenMode.isBottomBlanked()) return@launch
            // A second start while a session is busy is a no-op: showing the panel first would put it over the plugin.
            if (pluginSession.busy) {
                Log.i(TAG, "debug plugin start ignored: a session is busy")
                return@launch
            }
            quickLaunchReturn.cancel()
            // The panel is normally up when a tile is picked; a script may start from anywhere.
            overlay.show()
            pluginSession.start(plugin)
        }
    }

    /**
     * Replay Studio's player came to the front ([open], also its periodic check-in) or left it. The Replay Buffer pauses
     * so the clip isn't recorded, and comes back when the player leaves. While paused, a watch re-arms it if the player
     * is gone or stops checking in, so the buffer never stays off. [ReplayPauseGate] makes every decision.
     */
    private fun onReplayPlayer(open: Boolean) {
        scope.launch(replayOps) {
            val action = if (open) {
                replayPauseGate.onPlayerOpen(SystemClock.elapsedRealtime(), replay.isArmed)
            } else {
                replayPauseGate.onPlayerClose(replayEnabled())
            }
            applyReplayPauseAction(action, if (open) "player open" else "player closed")
            if (replayPauseGate.paused && replayPlayerWatch?.isActive != true) {
                replayPlayerWatch = scope.launch(replayOps) {
                    while (replayPauseGate.paused) {
                        delay(ReplayPauseGate.CHECK_MS)
                        val check = replayPauseGate.onCheck(
                            SystemClock.elapsedRealtime(),
                            playerAlive = ReplayPlayerActivity.isStarted,
                            enabled = replayEnabled(),
                        )
                        applyReplayPauseAction(check, "player watch")
                    }
                }
            }
        }
    }

    private fun replayEnabled(): Boolean = Prefs.of(applicationContext).getBoolean("replay_enabled", false)

    /**
     * The screen went off or came on (#91, #92). The Replay Buffer pauses for sleep without touching its pref, and
     * comes back on screen on unless Replay Studio's player still holds it. The panel's pollers follow too.
     */
    private fun onScreenPower(on: Boolean) {
        screenOff = !on
        repository.setScreenInteractive(on)
        focusedApps.setScreenOn(on)
        scope.launch(replayOps) {
            val action = if (on) replayPauseGate.onScreenOn(replayEnabled()) else replayPauseGate.onScreenOff(replay.isArmed)
            applyReplayPauseAction(action, if (on) "screen on" else "screen off")
        }
    }

    /**
     * Runs a [ReplayPauseGate] decision on the buffer, on [replayOps]. A disarm waits for a save that is cutting its
     * clip. Logged as `replay-pause:` for scripts (verify-46.sh, verify-sleep-drain.sh).
     */
    private suspend fun applyReplayPauseAction(action: ReplayPauseGate.Action, reason: String) {
        when (action) {
            ReplayPauseGate.Action.DISARM -> runCatching { replay.disarmAfterSave() }
                .onFailure { Log.w(TAG, "replay-pause: disarm failed", it) }
            ReplayPauseGate.Action.REARM -> if (!replay.isArmed) {
                runCatching { replay.arm() }.onFailure { Log.w(TAG, "replay-pause: re-arm failed", it) }
            }
            ReplayPauseGate.Action.NONE -> if (reason == "player watch") return
        }
        Log.i(TAG, "replay-pause: $reason -> $action paused=${replayPauseGate.paused} asleep=${replayPauseGate.asleep} armed=${replay.isArmed}")
    }

    /**
     * AYN double press or an external trigger ([source]): arms the Replay Buffer if it's off, otherwise saves a clip.
     * Either way, a toast says so. Only the external trigger checks standby here; the button handler already keeps
     * double presses from reaching the machine on standby. With the screen off (#91) the request is dropped: there's
     * no screen to toast on, and arming would keep the device awake.
     */
    private fun saveOrArmReplay(source: String) {
        scope.launch(Dispatchers.IO) {
            val action = replayTriggerAction(replay.isArmed, standby = source == SOURCE_EXTERNAL && standby, asleep = screenOff)
            Log.i(TAG, "save-or-arm ($source): $action screenOff=$screenOff")
            when (action) {
                ReplayTriggerAction.NONE -> return@launch
                ReplayTriggerAction.ARM -> {
                    // In order with the sleep pause, so an arm decided just before the screen went off can't outlive it.
                    val armedNow = withContext(replayOps) {
                        if (replayPauseGate.asleep) {
                            null
                        } else {
                            replay.setEnabled(true)
                            replay.isArmed
                        }
                    } ?: return@launch
                    // One toast: armed, when it's full, and how to save (#153).
                    val window = replay.armedWindowSeconds()
                    if (armedNow && window != null) {
                        Log.i(TAG, "replay ready toast: $window s ($source)")
                        val armed = if (source == SOURCE_EXTERNAL) R.plurals.msg_replay_trigger_armed else R.plurals.msg_replay_double_armed
                        toast.show(resources.getQuantityString(armed, window, window))
                    } else {
                        toast.show(getString(R.string.msg_replay_double_arm_failed))
                    }
                    return@launch
                }
                ReplayTriggerAction.SAVE -> Unit
            }
            // Say it right away; a second toast says how it went (saved, with View, or failed).
            val saving = when (replay.armedTarget) {
                ReplayTarget.TOP -> R.string.msg_replay_double_saving_top
                ReplayTarget.BOTTOM -> R.string.msg_replay_double_saving_bottom
                ReplayTarget.BOTH -> R.string.msg_replay_double_saving_both
            }
            toast.show(getString(saving, replay.clipSeconds()))
            val result = replay.save()
            Log.i(TAG, "replay save ($source): $result")
            sendBroadcast(replaySavedIntent(result))
            if (result.startsWith("error:")) {
                toast.show(ReplayBufferController.saveFailedMessage(this@AssistantService, result.removePrefix("error:")))
            }
            // The chosen card was removed (#75): the clip still saved, on internal storage, and the toast says so.
            ClipSavedNotice.savedPath(result)?.let { announceClipSaved(it, fellBack = replay.lastSaveFellBack) }
        }
    }

    /**
     * The user just armed the Replay Buffer (turned it on, or a setting change restarted it): "Replay Buffer will be
     * ready in N seconds" (#153). Automatic arms (service start, screen on, the player closing) don't call this.
     */
    private fun announceReplayReady() {
        val window = replay.armedWindowSeconds() ?: return
        Log.i(TAG, "replay ready toast: $window s")
        toast.show(resources.getQuantityString(R.plurals.msg_replay_ready_in, window, window))
    }

    /** [ACTION_REPLAY_SAVED] for [result], with the clip and wait lengths when it was saved before the buffer was full (#153). */
    private fun replaySavedIntent(result: String): Intent {
        val intent = Intent(ACTION_REPLAY_SAVED).setPackage(packageName).putExtra(EXTRA_REPLAY_RESULT, result)
        val early = replay.lastSaveEarly.takeUnless { result.startsWith("error:") } ?: return intent
        Log.i(TAG, "replay early save: clip=${early.clipSeconds} s window=${early.windowSeconds} s fullIn=${early.fullInSeconds} s")
        return intent
            .putExtra(EXTRA_REPLAY_CLIP_SECONDS, early.clipSeconds)
            .putExtra(EXTRA_REPLAY_WINDOW_SECONDS, early.windowSeconds)
            .putExtra(EXTRA_REPLAY_FULL_IN_SECONDS, early.fullInSeconds)
    }

    /** A clip was saved at [path]: a toast and a notification, both with View, which opens it in the player (#48). */
    private fun announceClipSaved(path: String, fellBack: Boolean = false) {
        // Saved before the buffer was full (#153): the same toast says how long the clip is and when clips are full.
        val early = replay.lastSaveEarly
        val msg = when {
            fellBack -> getString(R.string.msg_replay_saved_to_internal)
            early != null -> resources.getQuantityString(
                R.plurals.msg_replay_saved_early, early.fullInSeconds, early.clipSeconds, early.windowSeconds, early.fullInSeconds,
            )
            else -> getString(R.string.msg_replay_clip_saved)
        }
        toast.show(msg, getString(R.string.notif_clip_saved_view)) {
            Log.i(TAG, "clip-saved: view from toast")
            ReplayPlayerActivity.launch(applicationContext, path)
        }
        ClipSavedNotice.notify(applicationContext, path)
    }

    /**
     * Whether Command Panel stands in for the stock assistant, so it chains the volume keys to the bottom level (#7).
     * Stock does that in a receiver its `TccServices` registers, and "Replace stock assistant" keeps that service from
     * running: the process is frozen, and from the teardown its app binds the service only once at startup, which
     * fails while the suppress has it disabled, so it should stay down in the brief unfreeze windows too. With the option off, stock is running and chains them
     * itself; on standby the other replacement owns stock. Either way, acting too would move the level two steps.
     */
    private fun stockReplaced(): Boolean = !standby && coexistence.enabled.value

    /**
     * Quick Launch (or the app dock, #103) just opened [app]: close the panel, keep it, or close it and watch for the
     * app to close (#9). A new launch always replaces an earlier watch.
     */
    private fun onQuickLaunched(app: ComponentName) {
        quickLaunchReturn.cancel()
        val display = QuickLaunch.savedDisplay(applicationContext)
        val plan = QuickLaunch.savedAfter(applicationContext).planFor(display)
        if (plan.hidePanel) overlay.hide()
        if (plan.watchReturn) quickLaunchReturn.watch(app.packageName, display.displayId)
    }

    /** Re-checks for Better Dual Screen Assistant ([force] skips the detector's short cache) and applies the result. */
    private fun recheckStandby(force: Boolean) {
        scope.launch {
            val active = withContext(Dispatchers.IO) { otherInControl(force) }
            if (standbyDecided && active != standby) applyStandby(active)
        }
    }

    /** Whether BDSA or the other Command Panel build currently replaces the stock assistant (reads with root). */
    private suspend fun otherInControl(force: Boolean): Boolean = bdsa.detect(force).active || coexistence.sibling.siblingOwns()

    /**
     * The other build claimed (or released) the stock replacement. A claim turns this build's "Replace stock
     * assistant" off first, without restoring stock, then standby follows; a release lets this build leave standby.
     */
    private fun onStockOwnerChanged() {
        scope.launch {
            val siblingOwns = withContext(Dispatchers.IO) { coexistence.sibling.siblingOwns() }
            if (siblingOwns) coexistence.standDownForSibling()
            recheckStandby(force = false)
        }
    }

    /**
     * Enters or leaves standby. Entering stops screen-mode handling and the tap waker and hides the overlay, without
     * restoring or unfreezing stock (the other app owns it). Leaving starts them again and re-applies "Replace stock
     * assistant"; the other app already restored stock when it stood down, so there is nothing to hand over.
     */
    private fun applyStandby(active: Boolean) {
        standbyDecided = true
        standby = active
        coexistence.standby = active
        Log.i(TAG, "standby=$active")
        if (active) {
            quickLaunchReturn.cancel()
            pluginSession.end(EndReason.STANDBY)
            overlay.hide()
            if (hardwareRunning) {
                // Something else takes the screens: hand them over in dual.
                screenMode.stop(handOver = true)
                tapWaker.stop()
                hardwareRunning = false
            }
        } else if (!hardwareRunning) {
            screenMode.start()
            tapWaker.start()
            hardwareRunning = true
            coexistence.applyInitial()
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val pkg = intent.data?.schemeSpecificPart
            // Any install, update or removal can add or drop a Panel plugin.
            plugins.refresh()
            if (pkg == coexistence.sibling.siblingPackage) {
                // An owner that was uninstalled can't hand over; clear its record so neither build waits on it.
                val removed = intent.action == Intent.ACTION_PACKAGE_REMOVED && !intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
                scope.launch {
                    if (removed) withContext(Dispatchers.IO) { coexistence.sibling.clearIfOwner(pkg) }
                    recheckStandby(force = true)
                }
            } else if (pkg in BdsaDetector.PACKAGES) {
                recheckStandby(force = true)
            }
        }
    }

    private fun registerAynReceiver() {
        val firmware = IntentFilter().apply {
            addAction(ACTION_TCC_BUTTON)
            addAction(VolumeKeyChain.ACTION)
        }
        registerReceiver(firmwareReceiver, firmware, Context.RECEIVER_EXPORTED)
        // Exported, but only to senders holding CONTROL_PERMISSION (adb shell, system). Any other app's broadcast is
        // dropped by the system before it gets here, so it can't arm the replay buffer or turn off stock suppression.
        registerReceiver(controlReceiver, controlFilter(), CONTROL_PERMISSION, null, Context.RECEIVER_EXPORTED)
    }

    private fun controlFilter() = IntentFilter().apply {
        addAction(ACTION_SHOW_OVERLAY)
        addAction(ACTION_HIDE_OVERLAY)
        addAction(ACTION_TOGGLE_OVERLAY)
        addAction(ACTION_SET_REPLACE_STOCK)
        addAction(ACTION_RECHECK_COEXISTENCE)
        addAction(ACTION_REPLAY_SET_ENABLED)
        addAction(ACTION_REPLAY_SAVE)
        addAction(ACTION_REPLAY_REARM)
        if (BuildConfig.DEBUG) {
            addAction(ACTION_DEBUG_OPEN_PLAYER)
            addAction(ACTION_DEBUG_SAVE_OR_ARM)
            addAction(ACTION_DEBUG_PLUGIN_START)
            addAction(ACTION_DEBUG_PLUGIN_END)
            addAction(ACTION_DEBUG_HELPER_STOP)
            addAction(ACTION_DEBUG_HELPER_START)
            addAction(ACTION_DEBUG_SELECT_MODE)
            addAction(ACTION_DEBUG_SET_PERFORMANCE)
            addAction(ACTION_DEBUG_OPEN_DIALOG)
            addAction(ACTION_DEBUG_BACKGROUND)
            addAction(ACTION_SHOW_CLUSTERTUNE)
            addAction(ACTION_DEBUG_CLUSTERTUNE_CYCLE)
            addAction(ACTION_DEBUG_SWAP_SCREENS)
            addAction(ACTION_DEBUG_SWAP_SCREENS_TILE)
            addAction(ACTION_DEBUG_KEYBOARD_SWITCHER_TILE)
            addAction(ACTION_DEBUG_PER_APP_KEYBOARD)
            addAction(ACTION_DEBUG_PER_APP_REFRESH)
            addAction(ACTION_DEBUG_REPLAY_OOM)
        }
    }

    private fun startAsForeground() {
        val mgr = getSystemService(NotificationManager::class.java)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW)
        )
        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_running))
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    companion object {
        private const val TAG = "AssistantService"
        private const val CHANNEL_ID = "command_panel"
        private const val NOTIF_ID = 1

        /**
         * What a broadcast to the control actions must hold. `DUMP` is held by the adb shell and the system. An installed
         * app can only get it through adb or root (it's a development permission), so `adb shell am broadcast …` keeps
         * working for scripts while other apps on the device are refused.
         */
        const val CONTROL_PERMISSION = android.Manifest.permission.DUMP

        /**
         * Sends one of the control actions from inside the app, straight to the service (which isn't exported, so
         * only this app, root and the system can start it). Use this rather than a broadcast: the control receiver
         * requires [CONTROL_PERMISSION], which the app doesn't hold.
         */
        fun control(context: Context, action: String, configure: Intent.() -> Unit = {}) {
            val intent = Intent(context, AssistantService::class.java).setAction(action).apply(configure)
            runCatching { context.startService(intent) }
                .onFailure { Log.w(TAG, "couldn't send $action to the service", it) }
        }

        const val ACTION_TCC_BUTTON = "action.tcc.button.key.event"

        const val ACTION_SHOW_OVERLAY = "jr.brian.commandpannel.action.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "jr.brian.commandpannel.action.HIDE_OVERLAY"
        /** Show the panel on its ClusterTune page (#97). From the companion; a broadcast only in debug builds (scripts). */
        const val ACTION_SHOW_CLUSTERTUNE = "jr.brian.commandpannel.action.SHOW_CLUSTERTUNE"
        const val ACTION_TOGGLE_OVERLAY = "jr.brian.commandpannel.action.TOGGLE_OVERLAY"
        const val ACTION_SET_REPLACE_STOCK = "jr.brian.commandpannel.action.SET_REPLACE_STOCK"
        const val ACTION_REPLAY_SET_ENABLED = "jr.brian.commandpannel.action.REPLAY_SET_ENABLED"
        const val ACTION_REPLAY_SAVE = "jr.brian.commandpannel.action.REPLAY_SAVE"
        const val ACTION_REPLAY_SAVED = "jr.brian.commandpannel.action.REPLAY_SAVED"
        const val EXTRA_REPLAY_RESULT = "replay_result"
        /** On [ACTION_REPLAY_SAVED] only for a save before the buffer was full (#153). */
        const val EXTRA_REPLAY_CLIP_SECONDS = "replay_clip_seconds"
        const val EXTRA_REPLAY_WINDOW_SECONDS = "replay_window_seconds"
        const val EXTRA_REPLAY_FULL_IN_SECONDS = "replay_full_in_seconds"
        /** Restart a running Replay Buffer so a changed capture setting applies now; answered by [ACTION_REPLAY_REARMED]. */
        const val ACTION_REPLAY_REARM = "jr.brian.commandpannel.action.REPLAY_REARM"
        const val ACTION_REPLAY_REARMED = "jr.brian.commandpannel.action.REPLAY_REARMED"
        const val EXTRA_REPLAY_ARMED = "replay_armed"
        /** Arm the Replay Buffer if it's off, otherwise save a clip; sent by [ExternalTriggerReceiver]. */
        const val ACTION_REPLAY_SAVE_OR_ARM = "jr.brian.commandpannel.action.REPLAY_SAVE_OR_ARM"
        const val SOURCE_DOUBLE_PRESS = "double_press"
        const val SOURCE_EXTERNAL = "external"
        const val EXTRA_ENABLE = "enable"
        const val PREF_DOUBLE_PRESS_REPLAY = "ayn_double_press_replay"
        /** Re-run Better Dual Screen Assistant detection now (sent by the companion after it changes BDSA). */
        const val ACTION_RECHECK_COEXISTENCE = "jr.brian.commandpannel.action.RECHECK_COEXISTENCE"
        /** On [ACTION_SHOW_OVERLAY]: an automatic show (companion launch) that standby may skip. */
        const val EXTRA_AUTO = "auto"
        /** Debug builds only: start a Panel plugin session, as its nav button would (scripts). */
        const val ACTION_DEBUG_PLUGIN_START = "jr.brian.commandpannel.action.DEBUG_PLUGIN_START"
        /** Debug builds only: end the Panel plugin session. */
        const val ACTION_DEBUG_PLUGIN_END = "jr.brian.commandpannel.action.DEBUG_PLUGIN_END"
        /** Debug builds only: stop the root helper and keep it down until [ACTION_DEBUG_HELPER_START] (scripts). */
        const val ACTION_DEBUG_HELPER_STOP = "jr.brian.commandpannel.action.DEBUG_HELPER_STOP"
        /** Debug builds only: start (connect) the root helper again. */
        const val ACTION_DEBUG_HELPER_START = "jr.brian.commandpannel.action.DEBUG_HELPER_START"
        /** Debug builds only: pick a screen mode as the Mode tab does ([EXTRA_MODE]: 0 dual, 1 only top, 2 only bottom). */
        const val ACTION_DEBUG_SELECT_MODE = "jr.brian.commandpannel.action.DEBUG_SELECT_MODE"
        const val EXTRA_MODE = "mode"
        /** Debug builds only: set `performance_mode` as the Performance dialog does ([EXTRA_MODE]: 0, 1 or 2). */
        const val ACTION_DEBUG_SET_PERFORMANCE = "jr.brian.commandpannel.action.DEBUG_SET_PERFORMANCE"
        /** Debug builds only: show the panel with a tile's dialog open ([EXTRA_TILE], e.g. `fan`). */
        const val ACTION_DEBUG_OPEN_DIALOG = "jr.brian.commandpannel.action.DEBUG_OPEN_DIALOG"
        const val EXTRA_TILE = "tile"
        /** Debug builds only: seed or remove a background-image test look ([jr.brian.commandpannel.system.BackgroundImageDebug]). */
        const val ACTION_DEBUG_BACKGROUND = "jr.brian.commandpannel.action.DEBUG_BACKGROUND"
        /** Debug builds only: press the ClusterTune tile, cycling to the next checked profile (#100). */
        const val ACTION_DEBUG_CLUSTERTUNE_CYCLE = "jr.brian.commandpannel.action.DEBUG_CLUSTERTUNE_CYCLE"
        /**
         * Debug builds only: swap the screens' apps (#141), with no excluded apps. Logs one line, tag `ScreenSwap`, after
         * the moves return: `result=<Swapped|MovedOne|NothingToSwap|Excluded|Unavailable> [app=<pkg>|reason=<reason>]
         * top=<id|-> bottom=<id|-> via=<helper|shell>`, where `top` / `bottom` are the root task ids that moved off
         * each screen (see [jr.brian.commandpannel.system.ScreenSwap.logLine]).
         */
        const val ACTION_DEBUG_SWAP_SCREENS = "jr.brian.commandpannel.action.DEBUG_SWAP_SCREENS"
        /**
         * Debug builds only: press the Swap screens tile (#143), reading the excluded apps. Logs, tag `ScreenSwap`,
         * `press: refused=<reason>` (the panel stays as it was), or `press: guard=ok`, then the engine's `result=` line,
         * then `press: toast=<none|nothing|excluded|failed|no_root|no_bottom_screen>`.
         */
        const val ACTION_DEBUG_SWAP_SCREENS_TILE = "jr.brian.commandpannel.action.DEBUG_SWAP_SCREENS_TILE"
        /**
         * Debug builds only: press the Keyboard Switcher tile (#156). Logs, tag `ImeSwitcher`,
         * `press: refused=<no_permission|one_keyboard>` or `set: <id> ok=<bool>` then `press: switched=<id|none>`.
         */
        const val ACTION_DEBUG_KEYBOARD_SWITCHER_TILE = "jr.brian.commandpannel.action.DEBUG_KEYBOARD_SWITCHER_TILE"
        /**
         * Debug builds only (#157): [EXTRA_PACKAGE] with [EXTRA_IME] sets that app's rule (no or empty [EXTRA_IME]
         * removes it), [EXTRA_ENABLE] turns per-app keyboards on or off, [EXTRA_CLEAR] removes every rule. Then logs,
         * tag `ImeRules`, `debug: enabled=... rules=... restore=... lastSet=... polling=... helper=...`.
         */
        const val ACTION_DEBUG_PER_APP_KEYBOARD = "jr.brian.commandpannel.action.DEBUG_PER_APP_KEYBOARD"
        const val EXTRA_PACKAGE = "pkg"
        const val EXTRA_IME = "ime"
        const val EXTRA_CLEAR = "clear"
        /**
         * Debug builds only (#162): [EXTRA_PACKAGE] with [EXTRA_HZ] (60 or 120) sets that app's rule (no or another
         * [EXTRA_HZ] removes it), [EXTRA_ENABLE] turns per-app refresh rate on or off, [EXTRA_CLEAR] removes every
         * rule. Then logs, tag `RefreshRules`, `debug: enabled=... rules=... current=... restore=... lastSet=...`.
         */
        const val ACTION_DEBUG_PER_APP_REFRESH = "jr.brian.commandpannel.action.DEBUG_PER_APP_REFRESH"
        const val EXTRA_HZ = "hz"
        /**
         * Debug only (#154): simulates the Replay Buffer running out of memory. [EXTRA_WHERE] `capture` (default) or
         * `save`. Logs `debug replay oom armed: <where>`.
         */
        const val ACTION_DEBUG_REPLAY_OOM = "jr.brian.commandpannel.action.DEBUG_REPLAY_OOM"
        const val EXTRA_WHERE = "where"
        /** From Replay Studio's player: it's in front (sent again every minute as a check-in); pauses the buffer. */
        const val ACTION_REPLAY_PLAYER_OPEN = "jr.brian.commandpannel.action.REPLAY_PLAYER_OPEN"
        /** From Replay Studio's player: it left the front; the buffer re-arms if the user has it on. */
        const val ACTION_REPLAY_PLAYER_CLOSED = "jr.brian.commandpannel.action.REPLAY_PLAYER_CLOSED"
        /** Debug builds only: open Replay Studio's player on [EXTRA_CLIP_PATH] (scripts). */
        const val ACTION_DEBUG_OPEN_PLAYER = "jr.brian.commandpannel.action.DEBUG_OPEN_PLAYER"
        const val EXTRA_CLIP_PATH = "clip_path"
        /** Debug builds only: what a double press does (arm, or save a clip and announce it), for scripts (#48). */
        const val ACTION_DEBUG_SAVE_OR_ARM = "jr.brian.commandpannel.action.DEBUG_SAVE_OR_ARM"
        /** On [ACTION_DEBUG_OPEN_PLAYER]: sets "Play on the recorded screen" (#47) before opening. */
        const val EXTRA_PLAY_ON_SOURCE_SCREEN = "play_on_source_screen"
        /** On [ACTION_DEBUG_PLUGIN_START]: the plugin service, as `package/class`; the first listed one when missing. */
        const val EXTRA_PLUGIN_COMPONENT = "component"
        /** On [ACTION_DEBUG_PLUGIN_START]: also accept a plugin whose signing key isn't allowlisted. */
        const val EXTRA_ALLOW_UNTRUSTED = "allow_untrusted"

        /** True between [onCreate] and [onDestroy], so [ExternalTriggerReceiver] never starts the service itself. */
        @Volatile var isRunning = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, AssistantService::class.java)
            context.startForegroundService(intent)
        }
    }
}
