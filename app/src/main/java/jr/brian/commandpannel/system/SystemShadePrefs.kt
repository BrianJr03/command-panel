package jr.brian.commandpannel.system

/** Pref keys for System Shade (#116, #117, #118). */
object SystemShadePrefs {
    /** "System Shade": the panel gets a page to the left of main (swipe right). Turns the whole feature on or off. Off by default. */
    const val ENABLED = "system_shade_enabled"

    /** Show notifications on the System Shade page. On by default. */
    const val NOTIFICATIONS = "system_shade_notifications"

    /** Show the media card on the System Shade page. On by default. */
    const val MEDIA = "system_shade_media"

    /** The page's "Ongoing" accordion (#124) is open. Collapsed by default; kept across swipes and panel hides. */
    const val ONGOING_EXPANDED = "system_shade_ongoing_expanded"
}
