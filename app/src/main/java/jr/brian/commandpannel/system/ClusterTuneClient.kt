package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import jr.brian.commandpannel.ui.settings.ClusterTuneRestoreSnapshot
import org.json.JSONArray
import org.json.JSONObject

// ClusterTune API client (#94): transport, reply models, parsers, payload builders and the blocking client core.
// No Android types here, so it all runs in plain JVM tests; ClusterTuneRepository adds the ContentResolver,
// the observer and the threading.

/**
 * One API reply, as plain values so tests never build a `Bundle`. [dataJson] is the reply's `data` object (`{}` when
 * absent). Transport failures use the local codes below, which ClusterTune never sends.
 */
data class Reply(val ok: Boolean, val code: String, val message: String?, val dataJson: String) {
    companion object {
        /** `contentResolver.call` threw `IllegalArgumentException` or returned null: no provider for the authority. */
        const val CODE_NOT_INSTALLED = "cp_not_installed"

        /** Like [CODE_NOT_INSTALLED], but ClusterTune itself is installed: a build without the API (#140). */
        const val CODE_NEEDS_UPDATE = "cp_needs_update"

        /** The binder call itself failed (ClusterTune died mid-call, …). Counts as [ClusterTuneStatus.Failed]. */
        const val CODE_TRANSPORT_FAILED = "cp_transport_failed"

        fun notInstalled() = Reply(false, CODE_NOT_INSTALLED, null, "{}")

        fun needsUpdate() = Reply(false, CODE_NEEDS_UPDATE, null, "{}")

        /** The reply for a call that found no provider, by what is on the device (#140). */
        fun noProvider(presence: CtPresence) = if (presence == CtPresence.NEEDS_UPDATE) needsUpdate() else notInstalled()
    }
}

/** One blocking API call. [ifRevision] goes in the `if_revision` extra when set. */
fun interface ClusterTuneTransport {
    fun call(method: String, arg: String?, ifRevision: String?): Reply
}

/** Whether Command Panel can use ClusterTune right now. */
sealed interface ClusterTuneStatus {
    /** Nothing read yet (feature off, or the first read hasn't come back). */
    data object Unknown : ClusterTuneStatus
    data object Ready : ClusterTuneStatus
    data object NotInstalled : ClusterTuneStatus

    /** ClusterTune is installed, but it has no API provider: a build from before the API (#140). */
    data object NeedsUpdate : ClusterTuneStatus

    /** The user hasn't answered ClusterTune's access question yet, or it expired. */
    data object AccessPending : ClusterTuneStatus
    data object AccessDenied : ClusterTuneStatus

    /** ClusterTune can't reach its privileged host. [reason] is one of the contract's `REASON_*`, or null if missing. */
    data class Unavailable(val reason: String?) : ClusterTuneStatus

    /** Any other failure, including codes this build doesn't know. */
    data class Failed(val code: String) : ClusterTuneStatus

    /** No call can succeed until the user acts (install, allow), so a refresh stops at the first of these. */
    val blocksCalls: Boolean
        get() = this == NotInstalled || this == NeedsUpdate || this == AccessPending || this == AccessDenied

    /** No API provider on the device (#140): nothing to call until ClusterTune is installed or updated. */
    val noProvider: Boolean get() = this == NotInstalled || this == NeedsUpdate
}

// ---- models (nullable wherever the API says a value can be null) ----

data class CtProfileRef(val id: String, val name: String)

/** A CPU policy's limits as `state.get` reports them (effective values, plus this ClusterTune run's requests). */
data class CtCpuState(
    val id: Int,
    val minKhz: Long?,
    val maxKhz: Long?,
    val governor: String?,
    val requestedMinKhz: Long?,
    val requestedGovernor: String?,
)

data class CtGpuState(val maxHz: Long?, val governor: String?, val requestedGovernor: String?)

/** Who applied the live settings: `source` is `normal`, `app`, `combined`, `sleep`, `manual` or `stock`. */
data class CtEffective(val source: String, val id: String?, val name: String?, val packages: List<String>)

data class CtAutoTune(
    val enabled: Boolean,
    val active: Boolean,
    val targetFps: Int?,
    val packageName: String?,
    val status: String?,
    val reason: String?,
    val measuredFps: Double?,
    val frameBackend: String?,
    val message: String?,
)

data class CtAppDetection(val connected: Boolean, val error: String?)

/** `state.get`. [profile] is null for custom values or while Auto Tune is active. */
data class CtState(
    val profile: CtProfileRef?,
    val executionMethod: String?,
    val cpu: List<CtCpuState>,
    val gpu: CtGpuState?,
    val effective: CtEffective?,
    val autoTune: CtAutoTune?,
    val appDetection: CtAppDetection?,
)

/** A CPU policy's saved values (tuning, profile or custom assignment). Null min = Stock, null governor = default. */
data class CtCpuTuning(val id: Int, val minKhz: Long?, val maxKhz: Long?, val governor: String?)

/** Null [maxHz] means Stock (tuning) or "leave alone" (profile); null governor = default. */
data class CtGpuTuning(val maxHz: Long?, val governor: String?)

/** `tuning.get`. */
data class CtTuning(val revision: String, val profile: CtProfileRef?, val cpu: List<CtCpuTuning>, val gpu: CtGpuTuning?)

data class CtProfile(
    val id: String,
    val name: String,
    /** `user`, `bundled` or `virtual` (Stock). */
    val source: String,
    val cpu: List<CtCpuTuning>,
    val gpu: CtGpuTuning?,
)

/** `profile.list`. It still answers while tuning is unavailable, with [available] false. */
data class CtProfiles(
    val available: Boolean,
    val unavailableReason: String?,
    val executionMethod: String?,
    val profiles: List<CtProfile>,
)

/** A CPU policy's supported steps (ascending), for slider detents. An empty [governors] list can't be changed. */
data class CtCpuPolicy(
    val id: Int,
    val cores: List<Int>,
    val minKhzSteps: List<Long>,
    val maxKhzSteps: List<Long>,
    val stockMinKhz: Long?,
    val stockMaxKhz: Long?,
    val governors: List<String>,
)

data class CtGpuInfo(val maxHzSteps: List<Long>, val stockMaxHz: Long?, val governors: List<String>)

/** `device.get`. [gpu] is null without GPU tuning. */
data class CtDevice(
    val available: Boolean,
    val unavailableReason: String?,
    val executionMethod: String?,
    val cpu: List<CtCpuPolicy>,
    val gpu: CtGpuInfo?,
)

data class CtCustom(val cpu: List<CtCpuTuning>, val gpu: CtGpuTuning?)

/** One `app.list` assignment. [type] is `profile`, `custom` or `auto_tune`; the matching field is set. */
data class CtAssignment(
    val packageName: String,
    val label: String?,
    val type: String,
    val profile: CtProfileRef?,
    val custom: CtCustom?,
    val autoTuneFps: Int?,
    val active: Boolean,
)

/** `app.list`. */
data class CtApps(val autoTuneEnabled: Boolean, val appDetection: CtAppDetection?, val assignments: List<CtAssignment>)

/** A value ClusterTune snapped to a supported step: [appliedKhz] for CPU settings, [appliedHz] for the GPU. */
data class CtAdjusted(val setting: String, val requested: String, val appliedKhz: Long?, val appliedHz: Long?)

/**
 * A successful write's `data`. `profile.apply` / `tuning.set` fill [applied], [profile], [revision] and [adjusted];
 * `app.set` fills [assignment] and [adjusted]; `app.clear` fills [removed].
 */
data class CtWriteResult(
    val applied: Boolean,
    val profile: CtProfileRef?,
    val revision: String?,
    val adjusted: List<CtAdjusted>,
    val assignment: CtAssignment?,
    val removed: Boolean?,
)

/** Pure parsers for replies and their `data` objects. Each returns null when `data` isn't the expected shape. */
object ClusterTuneParser {

    fun status(reply: Reply): ClusterTuneStatus = when {
        reply.ok -> ClusterTuneStatus.Ready
        reply.code == Reply.CODE_NOT_INSTALLED -> ClusterTuneStatus.NotInstalled
        reply.code == Reply.CODE_NEEDS_UPDATE -> ClusterTuneStatus.NeedsUpdate
        reply.code == Ct.CODE_ACCESS_PENDING -> ClusterTuneStatus.AccessPending
        reply.code == Ct.CODE_ACCESS_DENIED -> ClusterTuneStatus.AccessDenied
        reply.code == Ct.CODE_UNAVAILABLE -> ClusterTuneStatus.Unavailable(parse(reply.dataJson) { it.str("reason") })
        else -> ClusterTuneStatus.Failed(reply.code)
    }

    /** `data.revision` of a `conflict` reply: the tuning's current revision. */
    fun conflictRevision(data: String): String? = parse(data) { it.str("revision") }

    fun state(data: String): CtState? = parse(data) { o ->
        CtState(
            profile = o.obj("profile")?.let(::profileRef),
            executionMethod = o.str("execution_method"),
            cpu = o.objects("cpu").map {
                CtCpuState(
                    id = it.getInt("id"),
                    minKhz = it.long("min_khz"),
                    maxKhz = it.long("max_khz"),
                    governor = it.str("governor"),
                    requestedMinKhz = it.long("requested_min_khz"),
                    requestedGovernor = it.str("requested_governor"),
                )
            },
            gpu = o.obj("gpu")?.let { CtGpuState(it.long("max_hz"), it.str("governor"), it.str("requested_governor")) },
            effective = o.obj("effective")?.let {
                CtEffective(it.str("source") ?: "", it.str("id"), it.str("name"), it.strings("packages"))
            },
            autoTune = o.obj("auto_tune")?.let {
                CtAutoTune(
                    enabled = it.optBoolean("enabled"),
                    active = it.optBoolean("active"),
                    targetFps = it.int("target_fps"),
                    packageName = it.str("package"),
                    status = it.str("status"),
                    reason = it.str("reason"),
                    measuredFps = (it.opt("measured_fps") as? Number)?.toDouble(),
                    frameBackend = it.str("frame_backend"),
                    message = it.str("message"),
                )
            },
            appDetection = o.obj("app_detection")?.let(::appDetection),
        )
    }

    fun tuning(data: String): CtTuning? = parse(data) { o ->
        CtTuning(
            revision = o.getString("revision"),
            profile = o.obj("profile")?.let(::profileRef),
            cpu = o.objects("cpu").map(::cpuTuning),
            gpu = o.obj("gpu")?.let(::gpuTuning),
        )
    }

    fun profiles(data: String): CtProfiles? = parse(data) { o ->
        CtProfiles(
            available = o.optBoolean("available"),
            unavailableReason = o.str("unavailable_reason"),
            executionMethod = o.str("execution_method"),
            profiles = o.objects("profiles").map {
                CtProfile(
                    id = it.getString("id"),
                    name = it.getString("name"),
                    source = it.str("source") ?: "",
                    cpu = it.objects("cpu").map(::cpuTuning),
                    gpu = it.obj("gpu")?.let(::gpuTuning),
                )
            },
        )
    }

    fun device(data: String): CtDevice? = parse(data) { o ->
        CtDevice(
            available = o.optBoolean("available"),
            unavailableReason = o.str("unavailable_reason"),
            executionMethod = o.str("execution_method"),
            cpu = o.objects("cpu").map {
                CtCpuPolicy(
                    id = it.getInt("id"),
                    cores = it.longs("cores").map(Long::toInt),
                    minKhzSteps = it.longs("min_khz"),
                    maxKhzSteps = it.longs("max_khz"),
                    stockMinKhz = it.long("stock_min_khz"),
                    stockMaxKhz = it.long("stock_max_khz"),
                    governors = it.strings("governors"),
                )
            },
            gpu = o.obj("gpu")?.let { CtGpuInfo(it.longs("max_hz"), it.long("stock_max_hz"), it.strings("governors")) },
        )
    }

    fun apps(data: String): CtApps? = parse(data) { o ->
        CtApps(
            autoTuneEnabled = o.optBoolean("auto_tune_enabled"),
            appDetection = o.obj("app_detection")?.let(::appDetection),
            assignments = o.objects("assignments").map(::assignment),
        )
    }

    fun write(data: String): CtWriteResult? = parse(data) { o ->
        CtWriteResult(
            applied = o.optBoolean("applied"),
            profile = o.obj("profile")?.let(::profileRef),
            revision = o.str("revision"),
            adjusted = o.objects("adjusted").map {
                CtAdjusted(it.str("setting") ?: "", it.str("requested") ?: "", it.long("applied_khz"), it.long("applied_hz"))
            },
            assignment = o.obj("assignment")?.let(::assignment),
            removed = if (o.has("removed") && !o.isNull("removed")) o.optBoolean("removed") else null,
        )
    }

    private fun profileRef(o: JSONObject) = CtProfileRef(o.getString("id"), o.getString("name"))

    private fun appDetection(o: JSONObject) = CtAppDetection(o.optBoolean("connected"), o.str("error"))

    private fun cpuTuning(o: JSONObject) =
        CtCpuTuning(o.getInt("id"), o.long("min_khz"), o.long("max_khz"), o.str("governor"))

    private fun gpuTuning(o: JSONObject) = CtGpuTuning(o.long("max_hz"), o.str("governor"))

    private fun assignment(o: JSONObject) = CtAssignment(
        packageName = o.getString("package"),
        label = o.str("label"),
        type = o.str("type") ?: "",
        profile = o.obj("profile")?.let(::profileRef),
        custom = o.obj("custom")?.let { CtCustom(it.objects("cpu").map(::cpuTuning), it.obj("gpu")?.let(::gpuTuning)) },
        autoTuneFps = o.obj("auto_tune")?.int("target_fps"),
        active = o.optBoolean("active"),
    )

    private inline fun <T> parse(data: String, block: (JSONObject) -> T): T? =
        runCatching { block(JSONObject(data)) }.getOrNull()

    // org.json's optString turns JSON null into "null" and optLong turns it into 0, so read nullables by hand.
    private fun JSONObject.str(key: String): String? = opt(key) as? String
    private fun JSONObject.long(key: String): Long? = (opt(key) as? Number)?.toLong()
    private fun JSONObject.int(key: String): Int? = (opt(key) as? Number)?.toInt()
    private fun JSONObject.obj(key: String): JSONObject? = optJSONObject(key)
    private fun JSONObject.objects(key: String): List<JSONObject> =
        optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun JSONObject.longs(key: String): List<Long> =
        optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { (a.opt(it) as? Number)?.toLong() } } ?: emptyList()
    private fun JSONObject.strings(key: String): List<String> =
        optJSONArray(key)?.let { a -> (0 until a.length()).mapNotNull { a.opt(it) as? String } } ?: emptyList()
}

// ---- write payloads ----

/** One field of a tuning edit: [Reset] is Stock (frequencies) or default (governors), sent as JSON null. */
sealed interface CtChange<out T> {
    data object Reset : CtChange<Nothing>
    data class To<T>(val value: T) : CtChange<T>
}

/** Changes to one CPU policy. A null field is left as saved and isn't sent. */
data class CtCpuEdit(
    val id: Int,
    val maxKhz: CtChange<Long>? = null,
    val minKhz: CtChange<Long>? = null,
    val governor: CtChange<String>? = null,
)

data class CtGpuEdit(val maxHz: CtChange<Long>? = null, val governor: CtChange<String>? = null)

data class CtTuningEdit(val cpu: List<CtCpuEdit> = emptyList(), val gpu: CtGpuEdit? = null)

/** What `app.set` assigns to a package. */
sealed interface CtAppAssignment {
    data class Profile(val id: String) : CtAppAssignment

    /** Values only: `app.set` rejects Stock / default, so an edit holding a [CtChange.Reset] is refused. */
    data class Custom(val edit: CtTuningEdit) : CtAppAssignment

    /** 1..1000 FPS; needs ClusterTune's experimental Auto Tune setting. */
    data class AutoTune(val fps: Int) : CtAppAssignment
}

/** Builds write arguments. Every result is one line (org.json escapes newlines), and invalid input gives null. */
object ClusterTuneJson {

    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")

    /** An Android package name, so it can't smuggle a second setting or line into an argument. */
    fun isValidPackage(pkg: String): Boolean = PACKAGE_NAME.matches(pkg)

    /**
     * The JSON form of `tuning.set` with only the changed fields, or null when nothing changes or a CPU id repeats
     * (ClusterTune requires at least one setting and no duplicate policies).
     */
    fun tuningSet(edit: CtTuningEdit): String? = tuningObject(edit)?.toString()

    /** The edit that turns [from] into [to], field by field, for example to revert to a saved snapshot. */
    fun diff(from: CtTuning, to: CtTuning): CtTuningEdit {
        val before = from.cpu.associateBy { it.id }
        val cpu = to.cpu.mapNotNull { t ->
            val f = before[t.id]
            CtCpuEdit(
                id = t.id,
                maxKhz = change(f?.maxKhz, t.maxKhz, f == null),
                minKhz = change(f?.minKhz, t.minKhz, f == null),
                governor = change(f?.governor, t.governor, f == null),
            ).takeIf { it.maxKhz != null || it.minKhz != null || it.governor != null }
        }
        val gpu = to.gpu?.let { t ->
            CtGpuEdit(change(from.gpu?.maxHz, t.maxHz, from.gpu == null), change(from.gpu?.governor, t.governor, from.gpu == null))
                .takeIf { it.maxHz != null || it.governor != null }
        }
        return CtTuningEdit(cpu, gpu)
    }

    /**
     * The `app.set` argument, or null if [pkg] isn't a package name or the assignment is invalid. A profile or custom
     * values use the JSON form; Auto Tune uses the short form (`<pkg> autotune=FPS`), the only one the wiki spells out.
     */
    fun appSet(pkg: String, assignment: CtAppAssignment): String? {
        if (!isValidPackage(pkg)) return null
        return when (assignment) {
            is CtAppAssignment.Profile ->
                assignment.id.takeIf { it.isNotBlank() }?.let { JSONObject().put("package", pkg).put("profile_id", it).toString() }
            is CtAppAssignment.Custom -> {
                val e = assignment.edit
                val resets = e.cpu.any { it.maxKhz == CtChange.Reset || it.minKhz == CtChange.Reset || it.governor == CtChange.Reset } ||
                    e.gpu?.maxHz == CtChange.Reset || e.gpu?.governor == CtChange.Reset
                if (resets) null else tuningObject(e)?.let { JSONObject().put("package", pkg).put("custom", it).toString() }
            }
            is CtAppAssignment.AutoTune -> if (assignment.fps in 1..1000) "$pkg autotune=${assignment.fps}" else null
        }
    }

    private fun <T> change(from: T?, to: T?, missing: Boolean): CtChange<T>? = when {
        !missing && from == to -> null
        to == null -> CtChange.Reset
        else -> CtChange.To(to)
    }

    private fun tuningObject(edit: CtTuningEdit): JSONObject? {
        if (edit.cpu.map { it.id }.toSet().size != edit.cpu.size) return null
        val cpu = JSONArray()
        edit.cpu.forEach { c ->
            val o = JSONObject().put("id", c.id)
            o.putChange("max_khz", c.maxKhz)
            o.putChange("min_khz", c.minKhz)
            o.putChange("governor", c.governor)
            if (o.length() > 1) cpu.put(o)
        }
        val gpu = edit.gpu?.let { g -> JSONObject().also { it.putChange("max_hz", g.maxHz); it.putChange("governor", g.governor) } }
        val out = JSONObject()
        if (cpu.length() > 0) out.put("cpu", cpu)
        if (gpu != null && gpu.length() > 0) out.put("gpu", gpu)
        return out.takeIf { it.length() > 0 }
    }

    private fun JSONObject.putChange(key: String, change: CtChange<*>?) {
        when (change) {
            null -> Unit
            CtChange.Reset -> put(key, JSONObject.NULL)
            is CtChange.To -> put(key, change.value)
        }
    }
}

// ---- restore snapshot ----

/** The tuning as it was before Command Panel's first write, restored when the feature is turned off. */
data class CtSnapshot(val profile: CtProfileRef?, val cpu: List<CtCpuTuning>, val gpu: CtGpuTuning?)

/** Saves and loads the restore snapshot (pref `clustertune_restore_snapshot`): `cpu` / `gpu` plus the profile ref. */
object ClusterTuneSnapshot {

    fun of(tuning: CtTuning) = CtSnapshot(tuning.profile, tuning.cpu, tuning.gpu)

    fun encode(snapshot: CtSnapshot): String {
        val o = JSONObject()
        o.put("profile", snapshot.profile?.let { JSONObject().put("id", it.id).put("name", it.name) } ?: JSONObject.NULL)
        o.put("cpu", JSONArray().also { a ->
            snapshot.cpu.forEach { c ->
                a.put(
                    JSONObject().put("id", c.id).put("min_khz", c.minKhz ?: JSONObject.NULL)
                        .put("max_khz", c.maxKhz ?: JSONObject.NULL).put("governor", c.governor ?: JSONObject.NULL),
                )
            }
        })
        o.put("gpu", snapshot.gpu?.let {
            JSONObject().put("max_hz", it.maxHz ?: JSONObject.NULL).put("governor", it.governor ?: JSONObject.NULL)
        } ?: JSONObject.NULL)
        return o.toString()
    }

    /** Null when [json] is missing or isn't a snapshot. Reuses the `tuning.get` parser (same shape, no revision). */
    fun decode(json: String?): CtSnapshot? {
        if (json.isNullOrBlank()) return null
        val withRevision = runCatching { JSONObject(json).put("revision", "") }.getOrNull() ?: return null
        return ClusterTuneParser.tuning(withRevision.toString())?.let { CtSnapshot(it.profile, it.cpu, it.gpu) }
    }

    /**
     * The snapshot in the restore decision's terms ([ClusterTuneRestore.decide]): its profile while ClusterTune still
     * has it ([profileIds] null means unknown, so try it), else every saved value as custom tuning.
     */
    fun toRestore(snapshot: CtSnapshot, profileIds: Set<String>?): ClusterTuneRestoreSnapshot {
        val profile = snapshot.profile
        if (profile != null && (profileIds == null || profile.id in profileIds)) return ClusterTuneRestoreSnapshot.Profile(profile.id)
        return ClusterTuneRestoreSnapshot.Custom(valuesJson(snapshot) ?: "")
    }

    /** `tuning.set` JSON that puts back every saved value (null ones as Stock / default), or null if there are none. */
    fun valuesJson(snapshot: CtSnapshot): String? = ClusterTuneJson.tuningSet(
        CtTuningEdit(
            cpu = snapshot.cpu.map { CtCpuEdit(it.id, it.maxKhz.toChange(), it.minKhz.toChange(), it.governor.toChange()) },
            gpu = snapshot.gpu?.let { CtGpuEdit(it.maxHz.toChange(), it.governor.toChange()) },
        ),
    )

    private fun <T> T?.toChange(): CtChange<T> = if (this == null) CtChange.Reset else CtChange.To(this)
}

// ---- client core ----

/** What ClusterTune can be asked to re-read, in the order a refresh reads them. */
enum class CtRead(val method: String) {
    STATE(Ct.METHOD_STATE_GET),
    TUNING(Ct.METHOD_TUNING_GET),
    PROFILES(Ct.METHOD_PROFILE_LIST),
    DEVICE(Ct.METHOD_DEVICE_GET),
    APPS(Ct.METHOD_APP_LIST);

    companion object {
        /**
         * The reads a change notification on [path] (the URI's path, like `/state`) calls for. The root or an unknown
         * path re-reads everything that can change; `/app` only counts while [appsWatched].
         */
        fun forPath(path: String?, appsWatched: Boolean): Set<CtRead> {
            val apps = if (appsWatched) setOf(APPS) else emptySet()
            return when (path?.trim('/')?.substringBefore('/')) {
                Ct.PATH_STATE, Ct.PATH_TUNING -> setOf(STATE, TUNING)
                Ct.PATH_PROFILE -> setOf(PROFILES)
                Ct.PATH_APP -> apps
                else -> setOf(STATE, TUNING, PROFILES) + apps
            }
        }
    }
}

/**
 * Re-checks while ClusterTune's access question is unanswered (#95): it sends no change notification when the user
 * allows access, so the repository asks again every [INTERVAL_MS] for at most [WINDOW_MS] after the status turned
 * `access_pending`, and never otherwise.
 */
object CtAccessRecheck {
    const val INTERVAL_MS = 3_000L
    const val WINDOW_MS = 60_000L

    /** The wait before the next re-check, or null once the window that began at [sinceMs] is over. */
    fun nextDelay(sinceMs: Long, nowMs: Long): Long? =
        if (nowMs < sinceMs || nowMs - sinceMs + INTERVAL_MS > WINDOW_MS) null else INTERVAL_MS
}

/**
 * When the repository reads ClusterTune (#106). In use is read live from the roster csv every time, never from a value
 * cached by a pref listener, so a missed change notice can't leave the repository idle while the tile is on.
 */
object CtActivation {
    /** The ClusterTune tile is in the roster (`qs_enabled_tiles`, a csv of tile keys). */
    fun inUse(enabledTilesCsv: String?, tileKey: String): Boolean =
        enabledTilesCsv?.split(",")?.any { it.trim() == tileKey } == true

    /** Active while in use and someone needs it: the service, or an open companion screen. */
    fun wanted(inUse: Boolean, serviceStarted: Boolean, holders: Int): Boolean =
        inUse && (serviceStarted || holders > 0)

    enum class RefreshAction {
        /** Already active: queue the reads. */
        READ,
        /** Not active though it should be: activate now, which reads everything. */
        ACTIVATE,
        /** Not in use, or nobody needs it: stay idle (no access prompt). */
        NONE,
    }

    fun onRefresh(active: Boolean, inUse: Boolean, serviceStarted: Boolean, holders: Int): RefreshAction = when {
        active -> RefreshAction.READ
        wanted(inUse, serviceStarted, holders) -> RefreshAction.ACTIVATE
        else -> RefreshAction.NONE
    }
}

/** Whether ClusterTune's API can be reached at all (#140), from the package manager. */
enum class CtPresence {
    /** The API provider (`com.aure.clustertune.api`) is on the device. */
    PROVIDER,

    /** ClusterTune is installed, but a build without the API provider. */
    NEEDS_UPDATE,

    MISSING;

    /** The status to show while the provider is missing, or null when it's there. */
    val missingStatus: ClusterTuneStatus?
        get() = when (this) {
            PROVIDER -> null
            NEEDS_UPDATE -> ClusterTuneStatus.NeedsUpdate
            MISSING -> ClusterTuneStatus.NotInstalled
        }

    companion object {
        fun of(packageInstalled: Boolean, providerPresent: Boolean): CtPresence = when {
            providerPresent -> PROVIDER
            packageInstalled -> NEEDS_UPDATE
            else -> MISSING
        }
    }
}

/** Looks ClusterTune's provider up and (un)registers the repository's change observer on it (#140). The test seam. */
interface CtObserverRegistrar {
    fun presence(): CtPresence

    /** Registers the observer. Throws `SecurityException` (or `IllegalArgumentException`) when there's no provider. */
    fun register()

    fun unregister()
}

sealed interface CtLinkResult {
    data object Linked : CtLinkResult

    /** Not registered: [status] is what to show ([ClusterTuneStatus.noProvider]), [error] what registering threw. */
    data class Missing(val status: ClusterTuneStatus, val error: Throwable?) : CtLinkResult
}

/**
 * The change observer's registration (#140). Registering an observer on an authority with no provider throws a
 * `SecurityException` for apps targeting O or later, and that crashed Command Panel on every start once the tile was
 * on with ClusterTune missing or too old to have the API. This never throws: it checks the provider first and catches
 * what registering throws anyway (the app removed in between). [link] again to retry once ClusterTune is there.
 */
class CtObserverLink(private val registrar: CtObserverRegistrar) {

    /** Whether the observer is registered now. */
    var linked: Boolean = false
        private set

    fun link(): CtLinkResult {
        if (linked) return CtLinkResult.Linked
        val presence = runCatching { registrar.presence() }.getOrDefault(CtPresence.PROVIDER)
        presence.missingStatus?.let { return CtLinkResult.Missing(it, null) }
        return try {
            registrar.register()
            linked = true
            CtLinkResult.Linked
        } catch (e: RuntimeException) {
            // SecurityException for a missing provider on Android O and up, or anything else: never crash on it.
            CtLinkResult.Missing(ClusterTuneStatus.NotInstalled, e)
        }
    }

    fun unlink() {
        if (!linked) return
        linked = false
        runCatching { registrar.unregister() }
    }
}

/**
 * The "isn't answering" watchdog (#106): if ClusterTune still hasn't given a real answer [STALL_MS] after the
 * repository went active (or the screen came on, or a reconnect), with the screen on and someone holding the
 * repository, the companion offers Reconnect.
 */
object CtWatchdog {
    const val STALL_MS = 10_000L

    /** The statuses that mean nothing usable came back yet. */
    fun waiting(status: ClusterTuneStatus): Boolean =
        status == ClusterTuneStatus.Unknown || status == ClusterTuneStatus.AccessPending

    /** How long to wait before checking, from a start at [sinceMs]. */
    fun delayUntilCheck(sinceMs: Long, nowMs: Long): Long = (sinceMs + STALL_MS - nowMs).coerceIn(0L, STALL_MS)

    fun stalled(status: ClusterTuneStatus, sinceMs: Long?, nowMs: Long, screenOn: Boolean, held: Boolean): Boolean =
        sinceMs != null && screenOn && held && waiting(status) && nowMs >= sinceMs && nowMs - sinceMs >= STALL_MS
}

/** Everything the UI shows about ClusterTune. */
data class ClusterTuneUi(
    val status: ClusterTuneStatus = ClusterTuneStatus.Unknown,
    val state: CtState? = null,
    val tuning: CtTuning? = null,
    val profiles: CtProfiles? = null,
    val device: CtDevice? = null,
    val apps: CtApps? = null,
)

sealed interface CtWriteOutcome {
    data class Done(val result: CtWriteResult) : CtWriteOutcome

    /** The tuning changed since we read it; nothing was written and the state was re-read. Not retried. */
    data object Conflict : CtWriteOutcome

    /** [status] is [ClusterTuneStatus.Failed] with the code, or what blocks calls (access, not installed, …). */
    data class Error(val status: ClusterTuneStatus, val message: String?) : CtWriteOutcome
}

/**
 * The blocking core behind [ClusterTuneRepository]: reads, writes and the cached [ui]. Not thread-safe and every call
 * blocks (the first can wait up to 60 s on the access question), so the repository runs it on one IO thread at a time.
 */
class ClusterTuneClient(private val transport: ClusterTuneTransport) {

    private val _ui = MutableStateFlow(ClusterTuneUi())
    val ui: StateFlow<ClusterTuneUi> = _ui.asStateFlow()

    /**
     * Re-reads [reads] in [CtRead] order. [CtRead.DEVICE] is read once per session (see [reset]) unless [forceDevice].
     * Stops at the first reply that [ClusterTuneStatus.blocksCalls], so an unanswered access question isn't asked
     * about again by every read.
     */
    fun refresh(reads: Set<CtRead>, forceDevice: Boolean = false) {
        for (read in CtRead.entries) {
            if (read !in reads) continue
            if (read == CtRead.DEVICE && !forceDevice && _ui.value.device != null) continue
            val reply = transport.call(read.method, null, null)
            val status = ClusterTuneParser.status(reply)
            if (status.blocksCalls) {
                block(status)
                return
            }
            if (!reply.ok) {
                // Only state.get speaks for the whole API; other reads failing leave their cached values alone.
                if (read == CtRead.STATE || status is ClusterTuneStatus.Unavailable) _ui.update { it.copy(status = status) }
                continue
            }
            when (read) {
                CtRead.STATE -> ClusterTuneParser.state(reply.dataJson)?.let { s ->
                    _ui.update { it.copy(status = ClusterTuneStatus.Ready, state = s) }
                }
                CtRead.TUNING -> ClusterTuneParser.tuning(reply.dataJson)?.let { t -> _ui.update { it.copy(tuning = t) } }
                CtRead.PROFILES -> ClusterTuneParser.profiles(reply.dataJson)?.let { p ->
                    _ui.update {
                        it.copy(
                            profiles = p,
                            status = if (!p.available) ClusterTuneStatus.Unavailable(p.unavailableReason) else it.status.readyIfBlocked(),
                        )
                    }
                }
                // Cached only once tuning works, so the steps can't stick at an empty list.
                CtRead.DEVICE -> ClusterTuneParser.device(reply.dataJson)?.takeIf { it.available }?.let { d ->
                    _ui.update { it.copy(device = d) }
                }
                CtRead.APPS -> ClusterTuneParser.apps(reply.dataJson)?.let { a -> _ui.update { it.copy(apps = a) } }
            }
        }
    }

    /** With [conditional] false, no `if_revision` goes out (a restore, whose revision has moved on by design). */
    fun applyProfile(id: String, conditional: Boolean = true): CtWriteOutcome =
        write(Ct.METHOD_PROFILE_APPLY, id, conditional)

    /** [json] is from [ClusterTuneJson.tuningSet] (or the short syntax). See [applyProfile] for [conditional]. */
    fun setTuning(json: String, conditional: Boolean = true): CtWriteOutcome =
        write(Ct.METHOD_TUNING_SET, json, conditional)

    fun setApp(pkg: String, assignment: CtAppAssignment): CtWriteOutcome {
        val arg = ClusterTuneJson.appSet(pkg, assignment) ?: return invalid()
        return write(Ct.METHOD_APP_SET, arg)
    }

    fun clearApp(pkg: String): CtWriteOutcome {
        if (!ClusterTuneJson.isValidPackage(pkg)) return invalid()
        return write(Ct.METHOD_APP_CLEAR, pkg)
    }

    /** ClusterTune's provider is missing (#140): show [status] ([ClusterTuneStatus.noProvider]) without calling it. */
    fun markMissing(status: ClusterTuneStatus) = block(status)

    /** Forgets everything read, the cached `device.get` included (the feature was switched off). */
    fun reset() {
        _ui.value = ClusterTuneUi()
    }

    private fun write(method: String, arg: String, conditional: Boolean = true): CtWriteOutcome {
        val revision = if (conditional && method in Ct.METHODS_WITH_REVISION) _ui.value.tuning?.revision else null
        val reply = transport.call(method, arg, revision)
        if (reply.ok) {
            val result = ClusterTuneParser.write(reply.dataJson)
                ?: return CtWriteOutcome.Error(ClusterTuneStatus.Failed(Ct.CODE_OPERATION_FAILED), reply.message)
            // Keep if_revision current for a quick second write; the /tuning notification re-reads the rest.
            result.revision?.let { rev -> _ui.update { ui -> ui.copy(tuning = ui.tuning?.copy(revision = rev)) } }
            return CtWriteOutcome.Done(result)
        }
        if (reply.code == Ct.CODE_CONFLICT) {
            refresh(setOf(CtRead.STATE, CtRead.TUNING))
            return CtWriteOutcome.Conflict
        }
        val status = ClusterTuneParser.status(reply)
        if (status.blocksCalls) block(status)
        else if (status is ClusterTuneStatus.Unavailable) _ui.update { it.copy(status = status) }
        return CtWriteOutcome.Error(status, reply.message)
    }

    /** Not installed or denied: drop what we read, since it may be stale or someone else's. */
    private fun block(status: ClusterTuneStatus) {
        _ui.update {
            if (status == ClusterTuneStatus.AccessPending) it.copy(status = status) else ClusterTuneUi(status = status)
        }
    }

    private fun ClusterTuneStatus.readyIfBlocked() = if (blocksCalls || this == ClusterTuneStatus.Unknown) ClusterTuneStatus.Ready else this

    private fun invalid() = CtWriteOutcome.Error(ClusterTuneStatus.Failed(Ct.CODE_INVALID_ARGUMENT), null)
}
