package jr.brian.commandpannel.ui.settings

import android.content.Context
import android.hardware.display.DisplayManager
import android.view.Display
import androidx.annotation.StringRes
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneRepository
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneTile
import jr.brian.commandpannel.system.ClusterTuneUi
import jr.brian.commandpannel.system.CtAdjusted
import jr.brian.commandpannel.system.CtAppAssignment
import jr.brian.commandpannel.system.CtAssignment
import jr.brian.commandpannel.system.CtChange
import jr.brian.commandpannel.system.CtCpuEdit
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.system.CtDevice
import jr.brian.commandpannel.system.CtGpuEdit
import jr.brian.commandpannel.system.CtGpuInfo
import jr.brian.commandpannel.system.CtProfile
import jr.brian.commandpannel.system.CtTuningEdit
import jr.brian.commandpannel.system.CtWriteOutcome
import jr.brian.commandpannel.system.Prefs
import jr.brian.commandpannel.system.QuickLaunch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Extras → ClusterTune → Per-app (#99): each app's own profile, custom max limits or Auto Tune target, through
 * ClusterTune's `app.list` / `app.set` / `app.clear`. The pure parts live in [ClusterTuneApps] (unit-tested); the
 * model keeps the picker and editor state and makes the calls.
 */

/** What the editor assigns: one of ClusterTune's three assignment types. */
enum class CtAppChoice { PROFILE, CUSTOM, AUTO_TUNE }

/** What a row says about an assignment. */
sealed interface CtAppRowText {
    data class Profile(val name: String) : CtAppRowText
    data object Custom : CtAppRowText

    /** [fps] is null when ClusterTune didn't send a target. */
    data class AutoTune(val fps: Int?) : CtAppRowText

    /** A type this build doesn't know. */
    data object Other : CtAppRowText
}

/** Why an assignment isn't in use (`active` false). */
enum class CtAppInactive { AUTO_TUNE_OFF, OTHER }

data class CtAppRow(val packageName: String, val label: String, val text: CtAppRowText, val inactive: CtAppInactive?)

/** An installed app the picker offers. */
data class CtPickerApp(val packageName: String, val label: String)

/** The editor's working copy. [cpuMax] maps a CPU policy id to its max in kHz; [gpuMax] is in Hz. */
data class CtAppEditor(
    val packageName: String,
    val label: String,
    /** True when the app has no assignment yet (opened from the picker). */
    val isNew: Boolean,
    val choice: CtAppChoice,
    val profileId: String?,
    val cpuMax: Map<Int, Long>,
    val gpuMax: Long?,
    val fps: Int,
)

/** The outcome of a save or remove, as the card shows it. */
sealed interface CtAppMessage {
    data class Saved(val label: String, val adjusted: List<CtAdjusted>) : CtAppMessage
    data class Removed(val label: String) : CtAppMessage

    /** [code] fills the string's `%1$s` when the string takes one. */
    data class Error(@StringRes val res: Int, val code: String? = null) : CtAppMessage
}

/** Pure helpers behind the per-app card, picker and editor. */
object ClusterTuneApps {
    const val TYPE_PROFILE = "profile"
    const val TYPE_CUSTOM = "custom"
    const val TYPE_AUTO_TUNE = "auto_tune"

    /** The FPS cap when the display's refresh rate can't be read. */
    const val FPS_FALLBACK_MAX = 120

    /** ClusterTune's own upper bound for an Auto Tune target. */
    const val FPS_API_MAX = 1000
    const val FPS_DEFAULT = 60
    val FPS_PRESETS = listOf(30, 40, 45, 60, 90, 120)

    /** Custom max limits stop at this share of stock, like the panel page's guard rail (#98). */
    const val FLOOR_FRACTION = 0.5

    fun rowText(a: CtAssignment, profiles: List<CtProfile>): CtAppRowText = when (a.type) {
        TYPE_PROFILE -> {
            val id = a.profile?.id
            val name = a.profile?.name?.takeIf { it.isNotBlank() }
                ?: profiles.firstOrNull { it.id == id }?.name
                ?: id.orEmpty()
            CtAppRowText.Profile(name)
        }
        TYPE_CUSTOM -> CtAppRowText.Custom
        TYPE_AUTO_TUNE -> CtAppRowText.AutoTune(a.autoTuneFps)
        else -> CtAppRowText.Other
    }

    /** Null while the assignment is in use. The only documented `active: false` is Auto Tune while it's off. */
    fun inactive(a: CtAssignment, autoTuneEnabled: Boolean): CtAppInactive? = when {
        a.active -> null
        a.type == TYPE_AUTO_TUNE && !autoTuneEnabled -> CtAppInactive.AUTO_TUNE_OFF
        else -> CtAppInactive.OTHER
    }

    /** The rows, by label. A label comes from ClusterTune, else [labelFor], else the package. */
    fun rows(
        assignments: List<CtAssignment>,
        profiles: List<CtProfile>,
        autoTuneEnabled: Boolean,
        labelFor: (String) -> String?,
    ): List<CtAppRow> = assignments.map { a ->
        CtAppRow(
            packageName = a.packageName,
            label = a.label?.takeIf { it.isNotBlank() } ?: labelFor(a.packageName)?.takeIf { it.isNotBlank() } ?: a.packageName,
            text = rowText(a, profiles),
            inactive = inactive(a, autoTuneEnabled),
        )
    }.sortedBy { it.label.lowercase() }

    /**
     * The picker's list: one entry per package, without ClusterTune itself or apps that already have an assignment,
     * matching [query] (label or package, any case), by label.
     */
    fun pickable(installed: List<CtPickerApp>, assigned: Set<String>, query: String): List<CtPickerApp> {
        val q = query.trim().lowercase()
        return installed.asSequence()
            .filter { it.packageName != Ct.PACKAGE && it.packageName !in assigned }
            .distinctBy { it.packageName }
            .filter { q.isEmpty() || q in it.label.lowercase() || q in it.packageName.lowercase() }
            .sortedBy { it.label.lowercase() }
            .toList()
    }

    // ---- FPS ----

    /** The highest Auto Tune target: the display's refresh rate, or [FPS_FALLBACK_MAX] when it's unknown. */
    fun fpsMax(refreshRate: Float?): Int {
        val r = refreshRate?.takeIf { it.isFinite() && it >= 1f }?.roundToInt() ?: return FPS_FALLBACK_MAX
        return r.coerceAtMost(FPS_API_MAX)
    }

    fun clampFps(fps: Int, max: Int): Int = fps.coerceIn(1, max.coerceAtLeast(1))

    fun fpsPresets(max: Int): List<Int> = FPS_PRESETS.filter { it <= max }

    // ---- steps (a local helper; dedupe with #98's page model at merge if it grows one) ----

    /**
     * The steps the editor offers: ascending, without those under [FLOOR_FRACTION] of [stock] (all of them if none are
     * left). [lifted] is the panel's "Allow lower limits" (#98), which drops the floor here too.
     */
    fun allowedSteps(steps: List<Long>, stock: Long?, lifted: Boolean = false): List<Long> {
        val sorted = steps.filter { it > 0 }.distinct().sorted()
        if (lifted) return sorted
        val top = stock ?: sorted.lastOrNull() ?: return sorted
        val floor = (top * FLOOR_FRACTION).toLong()
        return sorted.filter { it >= floor }.ifEmpty { sorted }
    }

    /** The step nearest [value] (the higher one on a tie); [value] itself with no steps. */
    fun snap(value: Long, steps: List<Long>): Long =
        steps.minWithOrNull(compareBy<Long> { abs(it - value) }.thenByDescending { it }) ?: value

    /** [delta] steps from [value] (snapped first), held at the ends. */
    fun step(value: Long, steps: List<Long>, delta: Int): Long {
        if (steps.isEmpty()) return value
        val i = steps.indexOf(snap(value, steps))
        return steps[(i + delta).coerceIn(0, steps.lastIndex)]
    }

    /** The step at [fraction] (0..1) of the track, for a tap or drag. */
    fun stepAt(fraction: Float, steps: List<Long>): Long? {
        if (steps.isEmpty()) return null
        return steps[(fraction.coerceIn(0f, 1f) * steps.lastIndex).roundToInt()]
    }

    fun cpuSteps(policy: CtCpuPolicy, lifted: Boolean = false): List<Long> =
        allowedSteps(policy.maxKhzSteps, policy.stockMaxKhz, lifted)
    fun gpuSteps(gpu: CtGpuInfo?, lifted: Boolean = false): List<Long> =
        gpu?.let { allowedSteps(it.maxHzSteps, it.stockMaxHz, lifted) }.orEmpty()

    // ---- editor ----

    /**
     * The editor for [packageName]: [existing]'s values when it has an assignment, else a profile pick. Custom values
     * start at the existing ones, else at stock (snapped to the offered steps).
     */
    fun editorFor(
        packageName: String,
        label: String,
        existing: CtAssignment?,
        profiles: List<CtProfile>,
        device: CtDevice?,
        fpsMax: Int,
        lifted: Boolean = false,
    ): CtAppEditor {
        val custom = existing?.custom
        val cpu = device?.cpu.orEmpty().mapNotNull { policy ->
            val steps = cpuSteps(policy, lifted)
            if (steps.isEmpty()) return@mapNotNull null
            val start = custom?.cpu?.firstOrNull { it.id == policy.id }?.maxKhz ?: policy.stockMaxKhz ?: steps.last()
            policy.id to snap(start, steps)
        }.toMap()
        val gpuSteps = gpuSteps(device?.gpu, lifted)
        val gpu = if (gpuSteps.isEmpty()) null else snap(custom?.gpu?.maxHz ?: device?.gpu?.stockMaxHz ?: gpuSteps.last(), gpuSteps)
        val choice = when (existing?.type) {
            TYPE_CUSTOM -> CtAppChoice.CUSTOM
            TYPE_AUTO_TUNE -> CtAppChoice.AUTO_TUNE
            else -> CtAppChoice.PROFILE
        }
        val profileId = existing?.profile?.id?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull { it.id != Ct.PROFILE_STOCK }?.id
            ?: profiles.firstOrNull()?.id
        return CtAppEditor(
            packageName = packageName,
            label = label,
            isNew = existing == null,
            choice = choice,
            profileId = profileId,
            cpuMax = cpu,
            gpuMax = gpu,
            fps = clampFps(existing?.autoTuneFps ?: FPS_DEFAULT.coerceAtMost(fpsMax), fpsMax),
        )
    }

    /**
     * What Save sends, or null when it can't: no profile picked, no steps known for Custom, or an FPS target out of
     * range. Custom sends max limits only, so ClusterTune keeps the saved minimums and governors.
     */
    fun payload(e: CtAppEditor, fpsMax: Int): CtAppAssignment? = when (e.choice) {
        CtAppChoice.PROFILE -> e.profileId?.takeIf { it.isNotBlank() }?.let { CtAppAssignment.Profile(it) }
        CtAppChoice.CUSTOM -> {
            val cpu = e.cpuMax.toSortedMap().map { (id, khz) -> CtCpuEdit(id, maxKhz = CtChange.To(khz)) }
            val gpu = e.gpuMax?.let { CtGpuEdit(maxHz = CtChange.To(it)) }
            if (cpu.isEmpty() && gpu == null) null else CtAppAssignment.Custom(CtTuningEdit(cpu, gpu))
        }
        CtAppChoice.AUTO_TUNE -> e.fps.takeIf { it in 1..minOf(fpsMax, FPS_API_MAX) }?.let { CtAppAssignment.AutoTune(it) }
    }

    /** Whether Save is offered: a payload, and Auto Tune only while ClusterTune has it on. */
    fun canSave(e: CtAppEditor, fpsMax: Int, autoTuneEnabled: Boolean): Boolean =
        payload(e, fpsMax) != null && (e.choice != CtAppChoice.AUTO_TUNE || autoTuneEnabled)

    // ---- messages ----

    /** A write's outcome as the card shows it. [choice] is what was saved (null for a remove). */
    fun message(outcome: CtWriteOutcome, label: String, choice: CtAppChoice?): CtAppMessage = when (outcome) {
        is CtWriteOutcome.Done ->
            if (choice == null) CtAppMessage.Removed(label) else CtAppMessage.Saved(label, outcome.result.adjusted)
        CtWriteOutcome.Conflict -> CtAppMessage.Error(R.string.msg_clustertune_conflict)
        is CtWriteOutcome.Error -> error(outcome.status, choice)
    }

    fun error(status: ClusterTuneStatus, choice: CtAppChoice?): CtAppMessage.Error = when (status) {
        is ClusterTuneStatus.Failed -> when (status.code) {
            Ct.CODE_PROFILE_NOT_FOUND, Ct.CODE_AMBIGUOUS_PROFILE -> CtAppMessage.Error(R.string.msg_clustertune_app_profile_missing)
            // `unsupported`: Auto Tune is off, or GPU values without GPU tuning.
            Ct.CODE_UNSUPPORTED -> CtAppMessage.Error(
                if (choice == CtAppChoice.AUTO_TUNE) R.string.msg_clustertune_app_autotune_off
                else R.string.msg_clustertune_app_gpu_unsupported,
            )
            Ct.CODE_INVALID_ARGUMENT -> CtAppMessage.Error(R.string.msg_clustertune_app_invalid)
            else -> CtAppMessage.Error(R.string.msg_clustertune_app_failed, status.code)
        }
        // Not ready (access, not installed, unavailable): the tile's status messages.
        else -> CtAppMessage.Error(ClusterTuneTile.messageFor(status))
    }

    /** An adjusted value in MHz, or null when ClusterTune didn't say what it applied. */
    fun adjustedMhz(a: CtAdjusted): Long? = a.appliedKhz?.let { it / 1_000 } ?: a.appliedHz?.let { it / 1_000_000 }
}

/** Everything the per-app card, picker and editor draw. */
data class ClusterTuneAppsUi(
    /** False until the first `app.list` came back. */
    val loaded: Boolean = false,
    val rows: List<CtAppRow> = emptyList(),
    val autoTuneEnabled: Boolean = false,
    /** True unless ClusterTune says app detection isn't connected. */
    val detectionConnected: Boolean = true,
    val profiles: List<CtProfile> = emptyList(),
    val device: CtDevice? = null,
    /** The picker's list, or null while the installed apps load. Only meaningful while [pickerOpen]. */
    val pickerApps: List<CtPickerApp>? = null,
    val pickerOpen: Boolean = false,
    val query: String = "",
    val editor: CtAppEditor? = null,
    val fpsMax: Int = ClusterTuneApps.FPS_FALLBACK_MAX,
    /** A save or remove is in flight. */
    val busy: Boolean = false,
    val message: String? = null,
)

/** The per-app card's state and actions, owned by [SettingsViewModel]. Main thread. */
class ClusterTuneAppsModel(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repo: ClusterTuneRepository,
) {
    private data class Local(
        val installed: List<CtPickerApp>? = null,
        val pickerOpen: Boolean = false,
        val query: String = "",
        val editor: CtAppEditor? = null,
        val busy: Boolean = false,
        val message: String? = null,
    )

    private val local = MutableStateFlow(Local())
    private val fpsMax = ClusterTuneApps.fpsMax(
        runCatching {
            context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate
        }.getOrNull(),
    )
    private var loadingInstalled = false
    private var watched = false

    val state: StateFlow<ClusterTuneAppsUi> = combine(repo.ui, local) { ui, l -> build(ui, l) }
        .stateIn(scope, SharingStarted.Eagerly, build(repo.ui.value, local.value))

    private fun build(ui: ClusterTuneUi, l: Local): ClusterTuneAppsUi {
        val apps = ui.apps
        val profiles = ui.profiles?.profiles.orEmpty()
        val labels = l.installed?.associate { it.packageName to it.label }.orEmpty()
        val assignments = apps?.assignments.orEmpty()
        return ClusterTuneAppsUi(
            loaded = apps != null,
            rows = ClusterTuneApps.rows(assignments, profiles, apps?.autoTuneEnabled == true) { labels[it] },
            autoTuneEnabled = apps?.autoTuneEnabled == true,
            detectionConnected = (apps?.appDetection ?: ui.state?.appDetection)?.connected != false,
            profiles = profiles,
            device = ui.device,
            pickerApps = l.installed?.let { ClusterTuneApps.pickable(it, assignments.map { a -> a.packageName }.toSet(), l.query) },
            pickerOpen = l.pickerOpen,
            query = l.query,
            editor = l.editor,
            fpsMax = fpsMax,
            busy = l.busy,
            message = l.message,
        )
    }

    /** The card is on screen: keep `app.list` fresh (and know the installed apps' labels). */
    fun watch(on: Boolean) {
        if (watched == on) return
        watched = on
        repo.setAppsWatched(on)
        if (on) loadInstalled()
    }

    /** Leaving the section closes the picker and editor, so it opens on the card next time. */
    fun closeSubViews() = update { it.copy(pickerOpen = false, query = "", editor = null) }

    fun openPicker() {
        loadInstalled()
        update { it.copy(pickerOpen = true, query = "", message = null) }
    }

    fun setQuery(q: String) = update { it.copy(query = q) }

    fun closePicker() = update { it.copy(pickerOpen = false, query = "") }

    fun pick(app: CtPickerApp) = openEditor(app.packageName, app.label, existing = null)

    /** Opens the editor on an existing row. */
    fun edit(row: CtAppRow) {
        val existing = repo.ui.value.apps?.assignments?.firstOrNull { it.packageName == row.packageName }
        openEditor(row.packageName, row.label, existing)
    }

    private fun openEditor(pkg: String, label: String, existing: CtAssignment?) {
        val ui = repo.ui.value
        val editor = ClusterTuneApps.editorFor(pkg, label, existing, ui.profiles?.profiles.orEmpty(), ui.device, fpsMax, allowLower())
        update { it.copy(pickerOpen = false, query = "", editor = editor, message = null) }
    }

    fun closeEditor() = update { it.copy(editor = null) }

    fun setChoice(choice: CtAppChoice) = editEditor { e ->
        // Custom opened before ClusterTune shared its steps: fill them in now.
        if (choice == CtAppChoice.CUSTOM && e.cpuMax.isEmpty() && e.gpuMax == null) {
            val ui = repo.ui.value
            val fresh = ClusterTuneApps.editorFor(e.packageName, e.label, null, ui.profiles?.profiles.orEmpty(), ui.device, fpsMax, allowLower())
            e.copy(choice = choice, cpuMax = fresh.cpuMax, gpuMax = fresh.gpuMax)
        } else {
            e.copy(choice = choice)
        }
    }

    fun setProfile(id: String) = editEditor { it.copy(profileId = id) }

    /** The panel's "Allow lower limits" (#98) lifts the floor here too. */
    private fun allowLower(): Boolean =
        Prefs.of(context).getBoolean(ClusterTuneRepository.PREF_ALLOW_LOWER, false)

    fun cpuSteps(policy: CtCpuPolicy): List<Long> = ClusterTuneApps.cpuSteps(policy, allowLower())
    fun gpuSteps(gpu: CtGpuInfo?): List<Long> = ClusterTuneApps.gpuSteps(gpu, allowLower())

    fun stepCpu(policy: CtCpuPolicy, delta: Int) = editEditor { e ->
        val steps = cpuSteps(policy)
        val now = e.cpuMax[policy.id] ?: return@editEditor e
        e.copy(cpuMax = e.cpuMax + (policy.id to ClusterTuneApps.step(now, steps, delta)))
    }

    fun setCpuAt(policy: CtCpuPolicy, fraction: Float) = editEditor { e ->
        val v = ClusterTuneApps.stepAt(fraction, cpuSteps(policy)) ?: return@editEditor e
        e.copy(cpuMax = e.cpuMax + (policy.id to v))
    }

    fun stepGpu(delta: Int) = editEditor { e ->
        val now = e.gpuMax ?: return@editEditor e
        e.copy(gpuMax = ClusterTuneApps.step(now, gpuSteps(repo.ui.value.device?.gpu), delta))
    }

    fun setGpuAt(fraction: Float) = editEditor { e ->
        e.copy(gpuMax = ClusterTuneApps.stepAt(fraction, gpuSteps(repo.ui.value.device?.gpu)) ?: e.gpuMax)
    }

    fun setFps(fps: Int) = editEditor { it.copy(fps = ClusterTuneApps.clampFps(fps, fpsMax)) }

    fun save() {
        val l = local.value
        val e = l.editor ?: return
        if (l.busy) return
        val payload = ClusterTuneApps.payload(e, fpsMax)
        if (payload == null) {
            setMessage(CtAppMessage.Error(R.string.msg_clustertune_app_invalid))
            return
        }
        update { it.copy(busy = true, message = null) }
        scope.launch {
            val outcome = repo.setApp(e.packageName, payload)
            val msg = ClusterTuneApps.message(outcome, e.label, e.choice)
            update { it.copy(busy = false, editor = if (outcome is CtWriteOutcome.Done) null else it.editor) }
            setMessage(msg)
            if (outcome is CtWriteOutcome.Done) repo.refreshApps()
        }
    }

    /** Clears [packageName]'s assignment; [onRemoved] runs (main thread) once ClusterTune confirms. */
    fun remove(packageName: String, label: String, onRemoved: () -> Unit = {}) {
        if (local.value.busy) return
        update { it.copy(busy = true, message = null) }
        scope.launch {
            val outcome = repo.clearApp(packageName)
            update { it.copy(busy = false, editor = if (outcome is CtWriteOutcome.Done) null else it.editor) }
            setMessage(ClusterTuneApps.message(outcome, label, null))
            if (outcome is CtWriteOutcome.Done) {
                repo.refreshApps()
                onRemoved()
            }
        }
    }

    /** The companion is going away. */
    fun close() {
        if (watched) repo.setAppsWatched(false)
        watched = false
    }

    private fun loadInstalled() {
        if (local.value.installed != null || loadingInstalled) return
        loadingInstalled = true
        scope.launch {
            val apps = runCatching {
                withContext(Dispatchers.IO) {
                    QuickLaunch.listApps(context).map { CtPickerApp(it.component.packageName, it.label) }
                }
            }.getOrDefault(emptyList())
            loadingInstalled = false
            update { it.copy(installed = apps) }
        }
    }

    private fun setMessage(m: CtAppMessage) = update { it.copy(message = text(m)) }

    private fun text(m: CtAppMessage): String = when (m) {
        is CtAppMessage.Removed -> context.getString(R.string.msg_clustertune_app_removed, m.label)
        is CtAppMessage.Saved -> {
            val items = m.adjusted.map { a ->
                ClusterTuneApps.adjustedMhz(a)?.let { context.getString(R.string.msg_clustertune_app_adjusted_item, a.setting, it) }
                    ?: a.setting
            }
            if (items.isEmpty()) context.getString(R.string.msg_clustertune_app_saved, m.label)
            else context.resources.getQuantityString(
                R.plurals.msg_clustertune_app_adjusted, items.size, m.label, items.size, items.joinToString(", "),
            )
        }
        is CtAppMessage.Error ->
            if (m.code != null) context.getString(m.res, m.code) else context.getString(m.res)
    }

    private fun editEditor(transform: (CtAppEditor) -> CtAppEditor) =
        update { l -> l.editor?.let { l.copy(editor = transform(it), message = null) } ?: l }

    private inline fun update(transform: (Local) -> Local) {
        local.value = transform(local.value)
    }
}
