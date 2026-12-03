package jr.brian.commandpannel.ui.settings

import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.view.Display
import androidx.annotation.StringRes
import jr.brian.commandpannel.CompanionPresence
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract
import jr.brian.commandpannel.system.ClusterTuneInstall
import jr.brian.commandpannel.system.CtPresence
import jr.brian.commandpannel.system.ClusterTuneRepository
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.ClusterTuneUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/*
 * Extras → ClusterTune (#95). The section is built against [ClusterTuneSource], a small interface of its own, so it
 * only sees what it draws; [clusterTuneSource] adapts the ClusterTune repository (#94) to it.
 */

/** Where to get ClusterTune when it isn't installed. */
internal const val CLUSTER_TUNE_RELEASES_URL = "https://github.com/AurelioB/ClusterTune/releases"

/** The section's own prefs. Both are read by the panel too (the tile's cycle, and the swipe page, #97). */
object ClusterTunePrefs {
    /** The profiles the tile cycles through: an ordered CSV of profile IDs, in ClusterTune's order. */
    const val CYCLE = "clustertune_cycle_profiles"

    /** "Swipe to ClusterTune": the panel gets a second page for ClusterTune. Off by default. */
    const val SWIPE_PAGE = "clustertune_swipe_page"
}

/** One profile from `profile.list`. [source] is ClusterTune's `user`, `bundled` or `virtual` ([ClusterTuneContract]). */
data class ClusterTuneProfileItem(val id: String, val name: String, val source: String)

/** What the section's status line shows. Mirrors #94's `ClusterTuneStatus`, with `unavailable` reasons split out. */
sealed interface ClusterTuneSectionStatus {
    /** Nothing heard from ClusterTune yet. */
    data object Checking : ClusterTuneSectionStatus
    data object NotInstalled : ClusterTuneSectionStatus
    /** Installed, but too old to have the API (#140). */
    data object NeedsUpdate : ClusterTuneSectionStatus
    /** ClusterTune is showing its access prompt (`access_pending`). */
    data object AccessPending : ClusterTuneSectionStatus
    data object AccessDenied : ClusterTuneSectionStatus
    /** `unavailable` / `no_execution_method`: no PServer or root. */
    data object NoExecutionMethod : ClusterTuneSectionStatus
    /** `unavailable` / `host_unavailable`: worth retrying. */
    data object HostUnavailable : ClusterTuneSectionStatus
    /** `unavailable` with another reason (`no_cpu_policies`, or one we don't know). */
    data class Unavailable(val reason: String?) : ClusterTuneSectionStatus
    /** Any other error code. */
    data class Failed(val code: String?) : ClusterTuneSectionStatus
    data class Ready(val executionMethod: String?) : ClusterTuneSectionStatus
    /** Still nothing heard after [jr.brian.commandpannel.system.CtWatchdog.STALL_MS] (#106): offer Reconnect. */
    data object NotAnswering : ClusterTuneSectionStatus
    /** Access still pending after the same wait (#106): the prompt may not have shown. Offer Open ClusterTune too. */
    data object AccessStalled : ClusterTuneSectionStatus
}

/** What the section reads from ClusterTune. */
data class ClusterTuneSourceState(
    val status: ClusterTuneSectionStatus = ClusterTuneSectionStatus.Checking,
    /** From `profile.list`, in ClusterTune's order. Empty until access is granted. */
    val profiles: List<ClusterTuneProfileItem> = emptyList(),
) {
    companion object {
        /**
         * The repository's state as the section shows it. [stalled] is the repository's watchdog (#106). Pure, so it
         * is unit-tested.
         */
        fun from(ui: ClusterTuneUi, stalled: Boolean = false) = ClusterTuneSourceState(
            status = when (val s = ui.status) {
                ClusterTuneStatus.Unknown ->
                    if (stalled) ClusterTuneSectionStatus.NotAnswering else ClusterTuneSectionStatus.Checking
                ClusterTuneStatus.AccessPending ->
                    if (stalled) ClusterTuneSectionStatus.AccessStalled else ClusterTuneSectionStatus.AccessPending
                ClusterTuneStatus.Ready ->
                    ClusterTuneSectionStatus.Ready(ui.profiles?.executionMethod ?: ui.state?.executionMethod)
                ClusterTuneStatus.NotInstalled -> ClusterTuneSectionStatus.NotInstalled
                ClusterTuneStatus.NeedsUpdate -> ClusterTuneSectionStatus.NeedsUpdate
                ClusterTuneStatus.AccessDenied -> ClusterTuneSectionStatus.AccessDenied
                is ClusterTuneStatus.Unavailable -> when (s.reason) {
                    ClusterTuneContract.REASON_NO_EXECUTION_METHOD -> ClusterTuneSectionStatus.NoExecutionMethod
                    ClusterTuneContract.REASON_HOST_UNAVAILABLE -> ClusterTuneSectionStatus.HostUnavailable
                    else -> ClusterTuneSectionStatus.Unavailable(s.reason)
                }
                is ClusterTuneStatus.Failed -> ClusterTuneSectionStatus.Failed(s.code)
            },
            profiles = ui.profiles?.profiles.orEmpty().map { ClusterTuneProfileItem(it.id, it.name, it.source) },
        )
    }
}

/** The section's view of ClusterTune: [clusterTuneSource] adapts the repository (#94). */
interface ClusterTuneSource {
    val state: StateFlow<ClusterTuneSourceState>

    /**
     * Reads ClusterTune again (off the main thread). The first call from Command Panel shows ClusterTune's access
     * prompt, which is why the section's switch makes it: the prompt comes up on the companion, not over a game.
     */
    fun refresh()

    /** Reconnect (#106): drops a stuck connection to ClusterTune and reads everything again. */
    fun reconnect() = refresh()

    /** The companion stops showing ClusterTune (its ViewModel is cleared). */
    fun close()
}

/**
 * The repository adapter. It holds the repository (`acquire`) until [close], so the repository reads while the
 * companion is open even without the overlay service; it still stays idle until the tile is in the roster, so no
 * access prompt comes up before the switch is turned on.
 */
private class RepositoryClusterTuneSource(
    private val repo: ClusterTuneRepository,
    scope: CoroutineScope,
) : ClusterTuneSource {
    init {
        repo.acquire()
        // Allowing access in ClusterTune (its notification, its dialog) sends no change notification: read again
        // whenever the companion comes back to the front. refresh() also activates the repository if it's idle while
        // the tile is on (#106).
        scope.launch { CompanionPresence.resumed.drop(1).filter { it }.collect { repo.refresh() } }
    }

    override val state: StateFlow<ClusterTuneSourceState> =
        combine(repo.ui, repo.stalled) { ui, stalled -> ClusterTuneSourceState.from(ui, stalled) }
            .stateIn(scope, SharingStarted.Eagerly, ClusterTuneSourceState.from(repo.ui.value, repo.stalled.value))

    override fun refresh() = repo.refresh()

    override fun reconnect() = repo.reconnect()

    private var closed = false

    override fun close() {
        if (closed) return
        closed = true
        repo.release()
    }
}

/** The section's source over the process's ClusterTune repository. Main thread; [ClusterTuneSource.close] it. */
internal fun clusterTuneSource(context: Context, scope: CoroutineScope): ClusterTuneSource =
    RepositoryClusterTuneSource(ClusterTuneRepository.get(context), scope)

/** Everything the section draws. */
data class ClusterTuneSectionUi(
    val status: ClusterTuneSectionStatus = ClusterTuneSectionStatus.Checking,
    val profiles: List<ClusterTuneProfileItem> = emptyList(),
    /** The checked profiles, in ClusterTune's order. */
    val cycle: List<String> = emptyList(),
    val swipePage: Boolean = false,
    /** The last action's outcome (an app that wouldn't open, the last cycle profile), or null. */
    val message: String? = null,
    /** Whether ClusterTune's API provider is on the device, from the package manager (no call to ClusterTune, #113). */
    val installed: Boolean = true,
    /** ClusterTune is installed, but without the API provider: too old (#140). */
    val needsUpdate: Boolean = false,
)

/**
 * The status the section's line shows (#113), or null for none. Pure, so it is unit-tested.
 *
 * With the tile on, whatever ClusterTune says, except that while it's still being asked (or not answering) and isn't
 * on the device at all, "isn't installed" shows at once. With the tile off the repository stays idle, so no access
 * prompt comes up before the switch: only "isn't installed", from the package manager, so people learn how to get
 * ClusterTune before turning on a tile for it.
 */
object ClusterTuneSetupStatus {
    fun shown(
        tileOn: Boolean,
        status: ClusterTuneSectionStatus,
        installed: Boolean,
        needsUpdate: Boolean = false,
    ): ClusterTuneSectionStatus? = when {
        !installed && (!tileOn || status == ClusterTuneSectionStatus.Checking || status == ClusterTuneSectionStatus.NotAnswering) ->
            if (needsUpdate) ClusterTuneSectionStatus.NeedsUpdate else ClusterTuneSectionStatus.NotInstalled
        tileOn -> status
        else -> null
    }
}

/**
 * The section's state and actions, owned by [SettingsViewModel]. The main switch itself goes through
 * [SettingsViewModel.setTileEnabled], so the section and Tiles share one roster.
 */
class ClusterTuneSectionModel(
    private val context: Context,
    private val prefs: SharedPreferences,
    scope: CoroutineScope,
    private val source: ClusterTuneSource,
    /** Shows the panel on its ClusterTune page (#97). */
    private val showPanelPage: () -> Unit = {},
) {
    private val local = MutableStateFlow(readLocal())

    private data class Local(val cycleCsv: String?, val swipePage: Boolean, val message: String?, val presence: CtPresence)

    private fun readLocal() = Local(
        prefs.getString(ClusterTunePrefs.CYCLE, null),
        prefs.getBoolean(ClusterTunePrefs.SWIPE_PAGE, false),
        null,
        presence(),
    )

    init {
        // Installing ClusterTune happens outside the companion: look again whenever it comes back to the front.
        scope.launch { CompanionPresence.resumed.filter { it }.collect { checkInstalled() } }
    }

    val state: StateFlow<ClusterTuneSectionUi> = combine(source.state, local) { s, l ->
        ClusterTuneSectionUi(
            status = s.status,
            profiles = s.profiles,
            cycle = ClusterTuneCycle.read(l.cycleCsv, s.profiles),
            swipePage = l.swipePage,
            message = l.message,
            installed = l.presence == CtPresence.PROVIDER,
            needsUpdate = l.presence == CtPresence.NEEDS_UPDATE,
        )
    }.stateIn(scope, SharingStarted.Eagerly, ClusterTuneSectionUi())

    /**
     * Looks for ClusterTune's API provider on the device (#113), and for ClusterTune without it (too old, #140). Only
     * the package manager: unlike [refresh], it never calls ClusterTune, so no access prompt comes up while the tile
     * is off.
     */
    fun checkInstalled() {
        val now = presence()
        if (now != local.value.presence) local.value = local.value.copy(presence = now)
    }

    private fun presence(): CtPresence = ClusterTuneInstall.presence(context)

    /** Asks ClusterTune again (the switch turning on, the section opening, Check again). */
    fun refresh() = source.refresh()

    /** Reconnect, when ClusterTune isn't answering (#106). */
    fun reconnect() = source.reconnect()

    fun setCycleProfile(id: String, checked: Boolean) {
        val s = state.value
        val next = ClusterTuneCycle.toggle(s.cycle, id, checked, s.profiles)
        if (next == s.cycle) {
            if (!checked) setMessage(context.getString(R.string.msg_clustertune_keep_one))
            return
        }
        val csv = ClusterTuneCycle.encode(next)
        prefs.edit().putString(ClusterTunePrefs.CYCLE, csv).apply()
        local.value = local.value.copy(cycleCsv = csv, message = null)
    }

    fun setSwipePage(on: Boolean) {
        prefs.edit().putBoolean(ClusterTunePrefs.SWIPE_PAGE, on).apply()
        local.value = local.value.copy(swipePage = on)
    }

    fun openScreen() = showPanelPage()

    /** Opens ClusterTune on the top screen (to allow access, or to set it up). */
    fun openClusterTune() {
        val intent = context.packageManager.getLaunchIntentForPackage(ClusterTuneContract.PACKAGE)
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent == null || !startOnTop(intent)) setMessage(context.getString(R.string.msg_clustertune_open_failed))
    }

    /** Opens ClusterTune's GitHub releases in the browser on the top screen. */
    fun openReleases() {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(CLUSTER_TUNE_RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startOnTop(intent)) setMessage(context.getString(R.string.msg_clustertune_no_browser))
    }

    private fun startOnTop(intent: Intent): Boolean {
        val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY).toBundle()
        return runCatching { context.startActivity(intent, opts) }.isSuccess
    }

    private fun setMessage(text: String?) {
        local.value = local.value.copy(message = text)
    }
}

/** The tile's cycle list (`clustertune_cycle_profiles`). Pure, so it is unit-tested. */
object ClusterTuneCycle {
    /** Stock plus every bundled profile, in ClusterTune's order. The one default, for the section and the tile. */
    fun default(profiles: List<ClusterTuneProfileItem>): List<String> = profiles
        .filter { it.id == ClusterTuneContract.PROFILE_STOCK || it.source == ClusterTuneContract.SOURCE_BUNDLED }
        .map { it.id }

    /**
     * The saved cycle against the current [profiles]: IDs that are gone are dropped and the rest follow ClusterTune's
     * order. Nothing saved, or nothing saved still there, is [default]. With no profiles known yet, the saved IDs as
     * they are.
     */
    fun read(csv: String?, profiles: List<ClusterTuneProfileItem>): List<String> {
        val saved = csv?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct().orEmpty()
        if (profiles.isEmpty()) return saved
        val kept = profiles.map { it.id }.filter { it in saved }
        return kept.ifEmpty { default(profiles) }
    }

    /**
     * [current] with [id] checked or unchecked, in ClusterTune's order. Unchecking the last one is refused (returns
     * [current]), since the tile needs something to cycle; so is an ID [profiles] doesn't have.
     */
    fun toggle(current: List<String>, id: String, checked: Boolean, profiles: List<ClusterTuneProfileItem>): List<String> {
        if (profiles.none { it.id == id }) return current
        val set = current.toMutableSet()
        if (checked) set += id else if (set.size > 1) set -= id
        return profiles.map { it.id }.filter { it in set }
    }

    fun encode(ids: List<String>): String = ids.joinToString(",")
}

/** What Command Panel saved before it first changed ClusterTune's limits, to put back when the feature is turned off. */
sealed interface ClusterTuneRestoreSnapshot {
    /** A saved profile was live: restore it with `profile.apply`. */
    data class Profile(val id: String) : ClusterTuneRestoreSnapshot

    /** A custom tuning was live (no profile): restore it with `tuning.set`, JSON form (`cpu` / `gpu` only). */
    data class Custom(val tuningJson: String) : ClusterTuneRestoreSnapshot
}

/** What to do with the snapshot when the ClusterTune tile leaves the roster. */
sealed interface ClusterTuneRestoreAction {
    /** `profile.apply(id)`, then clear the snapshot. */
    data class ApplyProfile(val id: String) : ClusterTuneRestoreAction

    /** `tuning.set(json)` (without `if_revision`), then clear the snapshot. */
    data class SetTuning(val json: String) : ClusterTuneRestoreAction

    /** Nothing to call; clear the snapshot if there is one. */
    data object ClearOnly : ClusterTuneRestoreAction

    /** Nothing to call; show [messageRes]. [clearSnapshot] false keeps it for a later try. */
    data class Report(@StringRes val messageRes: Int, val clearSnapshot: Boolean) : ClusterTuneRestoreAction
}

/** The restore-on-disable decision. Pure, so it is unit-tested; the calls themselves are made where the roster is saved. */
object ClusterTuneRestore {
    /**
     * @param snapshot what was saved before Command Panel's first change, or null when it never changed anything.
     * @param ready ClusterTune is reachable and has granted access.
     * @param profileIds the IDs from `profile.list`, or null when not known (then a saved profile is tried anyway, and
     *   a `profile_not_found` reply gets [R.string.msg_clustertune_restore_missing]).
     * @param liveProfileId the profile live right now, from `state.get`.
     */
    fun decide(
        snapshot: ClusterTuneRestoreSnapshot?,
        ready: Boolean,
        profileIds: Set<String>?,
        liveProfileId: String?,
    ): ClusterTuneRestoreAction = when {
        snapshot == null -> ClusterTuneRestoreAction.ClearOnly
        !ready -> ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_unavailable, clearSnapshot = false)
        snapshot is ClusterTuneRestoreSnapshot.Profile -> when {
            snapshot.id.isBlank() || (profileIds != null && snapshot.id !in profileIds) ->
                ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_missing, clearSnapshot = true)
            snapshot.id == liveProfileId -> ClusterTuneRestoreAction.ClearOnly
            else -> ClusterTuneRestoreAction.ApplyProfile(snapshot.id)
        }
        snapshot is ClusterTuneRestoreSnapshot.Custom -> snapshot.tuningJson.trim().let { json ->
            if (json.startsWith("{") && json.endsWith("}") && json.length > 2) ClusterTuneRestoreAction.SetTuning(json)
            else ClusterTuneRestoreAction.Report(R.string.msg_clustertune_restore_missing, clearSnapshot = true)
        }
        else -> ClusterTuneRestoreAction.ClearOnly
    }
}
