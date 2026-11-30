package jr.brian.commandpannel.system

/**
 * System Shade data (#117): what the panel's shade page shows, as plain values. Images (small icons, large icons,
 * media art) are never in here: each one has an id, and the bitmap is fetched with [SystemShadeRepository.image]
 * (or `OverlayActions.shadeImage`), so `OverlayUiState` equality stays cheap and a bitmap never forces a recompose.
 */
data class SystemShadeUiState(
    /** [SystemShadePrefs.ENABLED]: the shade page exists at all. */
    val enabled: Boolean = false,
    /** [SystemShadePrefs.NOTIFICATIONS]: the page lists notifications. */
    val notificationsOn: Boolean = true,
    /** [SystemShadePrefs.MEDIA]: the page shows the media card. */
    val mediaOn: Boolean = true,
    /** Whether Command Panel may read notifications and media sessions (the companion's settings card shows it). */
    val access: ShadeAccess = ShadeAccess.UNKNOWN,
    /** Newest first, already filtered ([ShadeNotifications.build]). Empty while off, without access, or before the first read. */
    val notifications: List<ShadeNotification> = emptyList(),
    /** The media card, or null when nothing is playing or paused (or the media card is off). */
    val media: ShadeMedia? = null,
    /** [SystemShadePrefs.ONGOING_EXPANDED]: the page's "Ongoing" accordion is open (#124). */
    val ongoingExpanded: Boolean = false,
) {
    /** At least one listed notification can be cleared, so "Clear all" has something to do. */
    val anyClearable: Boolean get() = notifications.any { it.clearable }
}

/** Notification access for the shade's listener. */
enum class ShadeAccess {
    /** Not checked yet. */
    UNKNOWN,

    /** The listener is allowed; notifications and media sessions can be read. */
    GRANTED,

    /** Not allowed, and Command Panel couldn't (or hasn't tried to) allow it. */
    MISSING,

    /** Command Panel allowed it once and someone turned it off in Android's settings; it isn't turned back on by itself. */
    REVOKED,

    /** Not allowed and there's no root to allow it, so the user has to allow it in Android's settings. */
    NO_ROOT,
}

/**
 * One notification row. [key] is the system's stable key (`StatusBarNotification.key`), used for open and dismiss.
 * The icons are ids for [SystemShadeRepository.image], null when there is none.
 */
data class ShadeNotification(
    val key: String,
    val packageName: String,
    /** The app's name; the package name until it is looked up. */
    val appLabel: String,
    val title: String,
    val text: String,
    /** `StatusBarNotification.postTime`, epoch millis. */
    val postTime: Long,
    val ongoing: Boolean,
    val clearable: Boolean,
    /** `Notification.visibility` (public, private, secret). */
    val visibility: Int,
    /** `Notification.color`, the app's accent for its icon (0 when unset). */
    val color: Int = 0,
    val smallIconId: String? = null,
    val largeIconId: String? = null,
    /** Tapping opens something (it has a content intent). */
    val openable: Boolean = false,
    /** `StatusBarNotification.groupKey`; a lone notification has a group of its own. */
    val groupKey: String = key,
    val isGroupSummary: Boolean = false,
    /** A media-style notification (it carries a media session); the media card stands in for it. */
    val isMedia: Boolean = false,
)

/** The media card: the preferred session's track and what its transport allows. [artId] is for [SystemShadeRepository.image]. */
data class ShadeMedia(
    val packageName: String,
    val appLabel: String,
    val title: String,
    val artist: String,
    val artId: String? = null,
    val isPlaying: Boolean = false,
    val canPrevious: Boolean = true,
    val canNext: Boolean = true,
    /** The session has an activity to open (tapping the card). */
    val openable: Boolean = false,
)

/** Filtering, grouping and sorting for the notification list. Pure, so it is unit-tested. */
object ShadeNotifications {
    /** The list never grows past this; the oldest are dropped. */
    const val MAX = 50

    /**
     * The rows to show from everything the listener has:
     * - drops [ownPackage]'s notifications (the panel's own service notice and the like),
     * - drops rows with neither a title nor text (nothing to read),
     * - drops a group summary while any of its children is listed (the children say more); a summary on its own stays,
     * - drops media notifications from [mediaPackage], whose media card already shows them,
     * - sorts newest first (ties by key, so the order is stable) and keeps at most [max].
     */
    fun build(
        all: List<ShadeNotification>,
        ownPackage: String,
        mediaPackage: String? = null,
        max: Int = MAX,
    ): List<ShadeNotification> {
        val readable = all.filter {
            it.packageName != ownPackage && (it.title.isNotBlank() || it.text.isNotBlank()) &&
                !(it.isMedia && mediaPackage != null && it.packageName == mediaPackage)
        }
        val groupsWithChildren = readable.filter { !it.isGroupSummary }.mapTo(HashSet()) { it.groupKey }
        return readable
            .filter { !(it.isGroupSummary && it.groupKey in groupsWithChildren) }
            .distinctBy { it.key }
            .sortedWith(compareByDescending<ShadeNotification> { it.postTime }.thenBy { it.key })
            .take(max)
    }

    /** The keys "Clear all" cancels: the listed rows that can be cleared. */
    fun clearableKeys(shown: List<ShadeNotification>): List<String> = shown.filter { it.clearable }.map { it.key }

    /** The icon ids [shown] uses, so the image cache can drop the rest. */
    fun imageIds(shown: List<ShadeNotification>): Set<String> =
        shown.flatMapTo(HashSet()) { listOfNotNull(it.smallIconId, it.largeIconId) }

    /** An icon id that changes whenever the notification is posted again (an update may bring a new icon). */
    fun iconId(kind: String, key: String, postTime: Long): String = "$kind:$key@$postTime"
}

/** When the shade asks the system to bind its listener again (#122). Pure, so it is unit-tested. */
object ShadeRebind {
    /** At most one rebind request per this while the listener stays unbound. */
    const val MIN_INTERVAL_MS = 5_000L

    /**
     * True when the shade is on, access is allowed, the listener isn't connected or was [snoozed] (unbound on request,
     * which a connection that's still open doesn't show), and no request went out in the last [MIN_INTERVAL_MS]
     * ([lastRequestAt] null when none has since the listener last connected).
     */
    fun shouldRebind(
        enabled: Boolean,
        access: ShadeAccess,
        connected: Boolean,
        snoozed: Boolean,
        now: Long,
        lastRequestAt: Long?,
    ): Boolean =
        enabled && access == ShadeAccess.GRANTED && (!connected || snoozed) &&
            (lastRequestAt == null || now - lastRequestAt >= MIN_INTERVAL_MS)
}

/** Which media session the card follows. Pure, so it is unit-tested. */
object ShadeMediaPick {
    // android.media.session.PlaybackState values, so this stays free of Android classes.
    const val STATE_NONE = 0
    const val STATE_STOPPED = 1
    const val STATE_PAUSED = 2
    const val STATE_PLAYING = 3
    const val STATE_FAST_FORWARDING = 4
    const val STATE_REWINDING = 5
    const val STATE_BUFFERING = 6
    const val STATE_ERROR = 7
    const val STATE_CONNECTING = 8
    const val STATE_SKIPPING_TO_PREVIOUS = 9
    const val STATE_SKIPPING_TO_NEXT = 10
    const val STATE_SKIPPING_TO_QUEUE_ITEM = 11

    /** One active session, in `MediaSessionManager.getActiveSessions` order (most important first). */
    data class Candidate(val packageName: String, val state: Int?, val hasTrack: Boolean)

    /** True while the session plays or is about to (the play/pause button shows Pause). */
    fun isPlaying(state: Int?): Boolean = when (state) {
        STATE_PLAYING, STATE_FAST_FORWARDING, STATE_REWINDING, STATE_BUFFERING, STATE_CONNECTING,
        STATE_SKIPPING_TO_PREVIOUS, STATE_SKIPPING_TO_NEXT, STATE_SKIPPING_TO_QUEUE_ITEM -> true
        else -> false
    }

    /**
     * The index of the session to show, or null for no card. The first playing one wins; otherwise the first paused
     * one with a track (so a paused song stays on the card); sessions of [ownPackage], and stopped, errored or
     * trackless ones, never show.
     */
    fun pick(candidates: List<Candidate>, ownPackage: String): Int? {
        val usable = candidates.withIndex().filter { (_, c) ->
            c.packageName != ownPackage && c.hasTrack &&
                c.state != STATE_STOPPED && c.state != STATE_ERROR && c.state != STATE_NONE
        }
        return (usable.firstOrNull { isPlaying(it.value.state) } ?: usable.firstOrNull())?.index
    }

    /**
     * What the previous / next buttons may do, from `PlaybackState.actions` ([actions] null when the session hasn't
     * said, then both are offered).
     */
    fun canPrevious(actions: Long?): Boolean = actions == null || actions and ACTION_SKIP_TO_PREVIOUS != 0L
    fun canNext(actions: Long?): Boolean = actions == null || actions and ACTION_SKIP_TO_NEXT != 0L

    /** An art id that changes with the track and with the art's size (art often arrives after the title). */
    fun artId(packageName: String, title: String, artist: String, width: Int, height: Int): String =
        "art:$packageName|$title|$artist|${width}x$height"

    const val ACTION_SKIP_TO_PREVIOUS = 1L shl 4
    const val ACTION_SKIP_TO_NEXT = 1L shl 5
}
