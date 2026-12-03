package jr.brian.commandpannel.system

/** Swap Screens' prefs (#139): the Screen mode tab's button (#143) and the apps that keep their screen (#144). */
object SwapScreensPrefs {
    /** "Swap screens button" (companion Nav Bar section): adds the button to the panel's Screen mode tab. Off by default. */
    const val NAV_BUTTON = "nav_swap_screens_button"

    /**
     * Packages a swap leaves where they are (a String set, empty by default). The tile and the button both read it
     * in [SettingsRepository]'s swap; the companion's excluded-apps card (#144) writes it.
     */
    const val EXCLUDED = "swap_screens_excluded"
}
