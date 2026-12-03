package jr.brian.commandpannel.system

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.EnergySavingsLeaf
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.settings.ClusterTuneCycle
import jr.brian.commandpannel.ui.settings.ClusterTunePrefs
import jr.brian.commandpannel.ui.settings.ClusterTuneProfileItem

/**
 * Which icon a ClusterTune profile gets on the tile (#96), by how hard it caps the clocks: [LIGHT] (bolt, nearly full
 * speed), [MEDIUM] (gauge), [HEAVY] (leaf, the most battery saved).
 */
enum class CtIconKind { STOCK, LIGHT, MEDIUM, HEAVY, TUNE }

/** The ClusterTune tile's label: a profile's own name, or one of our strings. */
sealed interface CtTileTitle {
    data class Name(val name: String) : CtTileTitle
    data class Res(@StringRes val id: Int) : CtTileTitle
}

/** Pure helpers behind the ClusterTune tile: icon, label, tap messages and the cycle order. */
object ClusterTuneTile {

    // Words describe the underclock, so "small" is a light cap and "large" a heavy one.
    // The Thor's bundled ids are bundled_qcs8550_small|moderate|aggressive (Small, Medium, Large Underclock).
    private val LIGHT_WORDS = setOf("small", "light", "mild", "performance")
    private val MEDIUM_WORDS = setOf("medium", "moderate", "mid", "balanced")
    private val HEAVY_WORDS = setOf("large", "aggressive", "heavy", "powersave", "eco", "battery")

    /**
     * Stock, then bundled ids by keyword (they look like `bundled_<soc>_small|medium|large`). User profiles keep the
     * Tune icon whatever they're called; so do custom values (null [id]) and ids without a keyword.
     */
    fun kindFor(id: String?, source: String?): CtIconKind {
        if (id == null || source == Ct.SOURCE_USER) return CtIconKind.TUNE
        if (id == Ct.PROFILE_STOCK) return CtIconKind.STOCK
        val words = id.lowercase().split(Regex("[^a-z0-9]+")).toSet()
        return when {
            words.any { it in LIGHT_WORDS } -> CtIconKind.LIGHT
            words.any { it in MEDIUM_WORDS } -> CtIconKind.MEDIUM
            words.any { it in HEAVY_WORDS } -> CtIconKind.HEAVY
            else -> CtIconKind.TUNE
        }
    }

    fun icon(kind: CtIconKind): TileIcon = TileIcon.Vector(
        when (kind) {
            CtIconKind.STOCK -> Icons.Filled.Memory
            CtIconKind.LIGHT -> Icons.Filled.Bolt
            CtIconKind.MEDIUM -> Icons.Filled.Speed
            CtIconKind.HEAVY -> Icons.Filled.EnergySavingsLeaf
            CtIconKind.TUNE -> Icons.Filled.Tune
        },
    )

    /**
     * The tile's icon: the live profile's first letter or digit, so each profile reads at a glance. Stock keeps its own
     * icon (its name starts like Small Underclock's), and custom values or a ClusterTune that isn't ready keep theirs.
     */
    fun tileIcon(ui: ClusterTuneUi): TileIcon = letterFor(ui)?.let { TileIcon.Letter(it) } ?: icon(kindFor(ui))

    /** The live profile's first letter or digit, uppercased, or null when the tile shows an icon instead. */
    fun letterFor(ui: ClusterTuneUi): String? {
        if (ui.status != ClusterTuneStatus.Ready) return null
        val profile = ui.state?.profile ?: return null
        if (profile.id == Ct.PROFILE_STOCK) return null
        val name = profile.name
        var i = 0
        while (i < name.length) {
            val cp = name.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase()
            i += Character.charCount(cp)
        }
        return null
    }

    /** The live profile's icon kind; its source comes from `profile.list` when we have it. */
    fun kindFor(ui: ClusterTuneUi): CtIconKind {
        if (ui.status != ClusterTuneStatus.Ready) return CtIconKind.TUNE
        val id = ui.state?.profile?.id
        return kindFor(id, ui.profiles?.profiles?.firstOrNull { it.id == id }?.source)
    }

    fun title(ui: ClusterTuneUi): CtTileTitle = when (val s = ui.status) {
        ClusterTuneStatus.Ready -> {
            val state = ui.state
            when {
                state == null -> CtTileTitle.Res(R.string.tile_clustertune_name)
                state.profile == null -> CtTileTitle.Res(R.string.tile_clustertune_custom)
                else -> CtTileTitle.Name(state.profile.name)
            }
        }
        ClusterTuneStatus.Unknown -> CtTileTitle.Res(R.string.tile_clustertune_name)
        ClusterTuneStatus.NotInstalled -> CtTileTitle.Res(R.string.tile_clustertune_not_installed)
        ClusterTuneStatus.NeedsUpdate -> CtTileTitle.Res(R.string.tile_clustertune_needs_update)
        ClusterTuneStatus.AccessPending, ClusterTuneStatus.AccessDenied -> CtTileTitle.Res(R.string.tile_clustertune_no_access)
        is ClusterTuneStatus.Unavailable, is ClusterTuneStatus.Failed -> {
            if (s is ClusterTuneStatus.Unavailable && s.reason == Ct.REASON_NO_EXECUTION_METHOD) {
                CtTileTitle.Res(R.string.tile_clustertune_setup)
            } else {
                CtTileTitle.Res(R.string.tile_clustertune_unavailable)
            }
        }
    }

    /** Lit while the live limits aren't Stock. */
    fun active(ui: ClusterTuneUi): Boolean =
        ui.status == ClusterTuneStatus.Ready && ui.state != null && ui.state.profile?.id != Ct.PROFILE_STOCK

    /** The toast for a tap while ClusterTune isn't ready, or for a failed write. */
    @StringRes
    fun messageFor(status: ClusterTuneStatus): Int = when (status) {
        ClusterTuneStatus.Ready, is ClusterTuneStatus.Failed -> R.string.msg_clustertune_failed
        ClusterTuneStatus.Unknown -> R.string.msg_clustertune_loading
        ClusterTuneStatus.NotInstalled -> R.string.msg_clustertune_not_installed
        ClusterTuneStatus.NeedsUpdate -> R.string.msg_clustertune_needs_update
        ClusterTuneStatus.AccessPending -> R.string.msg_clustertune_access_pending
        ClusterTuneStatus.AccessDenied -> R.string.msg_clustertune_access_denied
        is ClusterTuneStatus.Unavailable -> when (status.reason) {
            Ct.REASON_NO_EXECUTION_METHOD -> R.string.msg_clustertune_no_execution_method
            Ct.REASON_HOST_UNAVAILABLE -> R.string.msg_clustertune_host_unavailable
            else -> R.string.msg_clustertune_unavailable
        }
    }

    /**
     * The profiles a tap cycles through: the companion's list ([ClusterTunePrefs.CYCLE], read the same way the
     * section reads it, [ClusterTuneCycle.read]). [profiles] null means not read yet.
     */
    fun cycle(cycleCsv: String?, profiles: List<CtProfile>?): List<String> =
        ClusterTuneCycle.read(cycleCsv, profiles.orEmpty().map { ClusterTuneProfileItem(it.id, it.name, it.source) })

    /** The id after [liveId] in [cycle], wrapping around; the first when [liveId] isn't in it. Null if empty. */
    fun next(cycle: List<String>, liveId: String?): String? {
        if (cycle.isEmpty()) return null
        val i = cycle.indexOf(liveId)
        return if (i < 0) cycle.first() else cycle[(i + 1) % cycle.size]
    }
}
