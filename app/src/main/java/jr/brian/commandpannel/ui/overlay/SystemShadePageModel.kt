package jr.brian.commandpannel.ui.overlay

import jr.brian.commandpannel.system.ShadeAccess
import jr.brian.commandpannel.system.ShadeNotification
import jr.brian.commandpannel.system.SystemShadeUiState

/** What the System Shade page's notification card shows (#119). */
enum class ShadeBody {
    /** Nothing: notifications are off (the media card may still show), or access hasn't been checked yet. */
    NONE,

    /** Both switches are off: a short note pointing to the settings. */
    BOTH_OFF,

    /** No notification access: a message pointing to the System Shade section in Command Panel. */
    ACCESS,

    /** Access is allowed but there's nothing to list. */
    EMPTY,

    /** The notification list. */
    LIST,
}

/** One listed row: [hidden] while its title and text stay private (a `VISIBILITY_PRIVATE` notification, locked). */
data class ShadeRow(val notification: ShadeNotification, val hidden: Boolean)

/**
 * The list split for the "Ongoing" accordion (#124): [clearable] rows first, then the ones that can't be dismissed,
 * folded under one header. [ongoingShown] are the folded rows to draw now (empty while collapsed).
 */
data class ShadeSections(
    val clearable: List<ShadeRow>,
    val ongoing: List<ShadeRow>,
    val expanded: Boolean,
) {
    /** The accordion's header shows while anything can't be dismissed. */
    val showOngoingHeader: Boolean get() = ongoing.isNotEmpty()
    val ongoingShown: List<ShadeRow> get() = if (expanded) ongoing else emptyList()
}

/** A notification's age, for the row's short time label. */
sealed interface ShadeAge {
    data object Now : ShadeAge
    data class Minutes(val n: Int) : ShadeAge
    data class Hours(val n: Int) : ShadeAge
    data class Days(val n: Int) : ShadeAge
}

/** The System Shade page's pure logic (#119): sections, empty states, private content and time labels. */
object SystemShadePageModel {
    // android.app.Notification visibility values, so this stays free of Android classes.
    const val VISIBILITY_PUBLIC = 1
    const val VISIBILITY_PRIVATE = 0
    const val VISIBILITY_SECRET = -1

    /** How often the page refreshes its time labels and lock state while it shows. */
    const val TICK_MS = 30_000L

    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR

    /** The media card shows at the top while its switch is on and something is playing or paused. */
    fun showMedia(shade: SystemShadeUiState): Boolean = shade.mediaOn && shade.media != null

    /** What the notification card shows, given the rows left after [rows]. */
    fun body(shade: SystemShadeUiState, rows: List<ShadeRow>): ShadeBody = when {
        !shade.notificationsOn && !shade.mediaOn -> ShadeBody.BOTH_OFF
        shade.access in NO_ACCESS -> ShadeBody.ACCESS
        !shade.notificationsOn -> ShadeBody.NONE
        shade.access != ShadeAccess.GRANTED -> ShadeBody.NONE
        rows.isEmpty() -> ShadeBody.EMPTY
        else -> ShadeBody.LIST
    }

    private val NO_ACCESS = setOf(ShadeAccess.MISSING, ShadeAccess.REVOKED, ShadeAccess.NO_ROOT)

    /**
     * The rows to list. While [locked], secret notifications are left out and private ones keep their app and time
     * but hide their title, text and picture; unlocked, everything shows.
     */
    fun rows(notifications: List<ShadeNotification>, locked: Boolean): List<ShadeRow> =
        if (!locked) {
            notifications.map { ShadeRow(it, hidden = false) }
        } else {
            notifications
                .filter { it.visibility != VISIBILITY_SECRET }
                .map { ShadeRow(it, hidden = it.visibility == VISIBILITY_PRIVATE) }
        }

    /**
     * Splits [rows] for the "Ongoing" accordion (#124), keeping each half's order (newest first). Rows that can't be
     * dismissed fold under the header, collapsed unless [expanded].
     */
    fun sections(rows: List<ShadeRow>, expanded: Boolean): ShadeSections {
        val (clearable, ongoing) = rows.partition { it.notification.clearable }
        return ShadeSections(clearable, ongoing, expanded)
    }

    /** "Clear all" shows while a listed row can be cleared. */
    fun showClearAll(body: ShadeBody, rows: List<ShadeRow>): Boolean =
        body == ShadeBody.LIST && rows.any { it.notification.clearable }

    /** The row's age at [now]; a post time in the future (a clock change) counts as now. */
    fun age(postTime: Long, now: Long): ShadeAge {
        val d = (now - postTime).coerceAtLeast(0)
        return when {
            d < MINUTE -> ShadeAge.Now
            d < HOUR -> ShadeAge.Minutes((d / MINUTE).toInt())
            d < DAY -> ShadeAge.Hours((d / HOUR).toInt())
            else -> ShadeAge.Days((d / DAY).toInt())
        }
    }
}
