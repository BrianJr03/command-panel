package jr.brian.commandpannel.system

import androidx.annotation.StringRes
import jr.brian.commandpannel.R
import jr.brian.commandpannel.privileged.ScreenSwapResult

/**
 * Pure rules behind the Swap screens tile and the Screen mode tab's button (#143): whether a press may swap, and what
 * the panel says afterward. No Android dependencies, so it's unit tested; [SettingsRepository] reads the inputs.
 */
object SwapScreensGuard {

    /** Why a press doesn't swap. [logName] goes into the `ScreenSwap` log for scripts. */
    enum class Refusal(val logName: String, @StringRes val messageRes: Int) {
        /** No root helper and no root shell: the tasks can't be read or moved. */
        NO_ROOT("no_root", R.string.msg_swap_screens_no_root),
        /** Only one display is there. */
        NO_BOTTOM_SCREEN("no_bottom_screen", R.string.msg_swap_screens_no_bottom),
        /** "Only top screen": Command Panel has blanked the bottom screen. */
        BOTTOM_BLANKED("bottom_blanked", R.string.msg_swap_screens_bottom_blanked),
        /** "Only bottom screen", or the vendor's display mode isn't dual. */
        SINGLE_SCREEN("single_screen", R.string.msg_swap_screens_single_screen),
        /** The bottom display is off: the lid is closed (or the screen is asleep). */
        BOTTOM_OFF("bottom_off", R.string.msg_swap_screens_bottom_off),
    }

    /**
     * The first reason a press can't swap, or null when it can. [blankState] is Command Panel's own screen-off state
     * ([ScreenModePlan.NONE] / [ScreenModePlan.BLANK_BOTTOM] / [ScreenModePlan.BLANK_TOP]), [vendorMode] the
     * firmware's `dual_screen_display_mode` (0 is dual), [bottomPresent] whether a second display exists and
     * [bottomOn] whether it's on.
     */
    fun refusal(rootAvailable: Boolean, blankState: Int, vendorMode: Int, bottomPresent: Boolean, bottomOn: Boolean): Refusal? = when {
        !rootAvailable -> Refusal.NO_ROOT
        !bottomPresent -> Refusal.NO_BOTTOM_SCREEN
        blankState == ScreenModePlan.BLANK_BOTTOM -> Refusal.BOTTOM_BLANKED
        blankState != ScreenModePlan.NONE || vendorMode != 0 -> Refusal.SINGLE_SCREEN
        !bottomOn -> Refusal.BOTTOM_OFF
        else -> null
    }

    /**
     * Whether the tile and the button are grayed out: without root, or outside dual. They stay pressable so a press
     * can say why. The lid isn't part of it, since the panel can't be seen with the lid closed.
     */
    fun grayedOut(rootAvailable: Boolean, blankState: Int, vendorMode: Int): Boolean =
        !rootAvailable || blankState != ScreenModePlan.NONE || vendorMode != 0

    /** What the panel says after a swap ran. A swap that moved something says nothing: the screens show it. */
    sealed interface Message {
        /** Short name for the `ScreenSwap` log. */
        val logName: String

        data class Text(@StringRes val res: Int, override val logName: String) : Message

        /** [res] takes the app's label as `%1$s`; [packageName] is the app, for the label lookup. */
        data class AboutApp(@StringRes val res: Int, val packageName: String, override val logName: String) : Message
    }

    fun messageFor(result: ScreenSwapResult): Message? = when (result) {
        is ScreenSwapResult.Swapped, is ScreenSwapResult.MovedOne -> null
        ScreenSwapResult.NothingToSwap -> Message.Text(R.string.msg_swap_screens_nothing, "nothing")
        is ScreenSwapResult.Excluded -> Message.AboutApp(R.string.msg_swap_screens_excluded, result.packageName, "excluded")
        is ScreenSwapResult.Unavailable -> when (result.reason) {
            ScreenSwapResult.REASON_NO_ROOT -> Message.Text(Refusal.NO_ROOT.messageRes, Refusal.NO_ROOT.logName)
            ScreenSwapResult.REASON_NO_BOTTOM_DISPLAY ->
                Message.Text(Refusal.NO_BOTTOM_SCREEN.messageRes, Refusal.NO_BOTTOM_SCREEN.logName)
            else -> Message.Text(R.string.msg_swap_screens_failed, "failed")
        }
    }
}
