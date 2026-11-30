package jr.brian.commandpannel.ui.overlay

/**
 * The panel's pager positions, so a reopen lands where the user left off: the body (System Shade, main page or
 * ClusterTune, kept as the page itself since the side pages come and go, #116), the nav bar (buttons or app dock) and
 * the Quick Tiles pages. Every show builds a new panel, so they're kept here for the
 * life of the service, like the nav tab. Only the real panel window reads and writes them, not look previews.
 */
object PanelPages {
    @Volatile var body = PanelPage.MAIN
    @Volatile var nav = 0
    @Volatile var tiles = 0

    /** [saved] when the pager has that page now, else its first page. */
    fun restore(saved: Int, pageCount: Int): Int = if (saved in 0 until pageCount) saved else 0
}
