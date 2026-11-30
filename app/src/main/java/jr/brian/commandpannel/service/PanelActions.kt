package jr.brian.commandpannel.service

import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.system.SettingsRepository
import jr.brian.commandpannel.ui.overlay.OverlayActions

/**
 * The panel's [OverlayActions]: everything goes to [repository], except the panel plugins and the tiles the service
 * opens itself (Keyboard, Replay Studio).
 *
 * A named class, not an `object : OverlayActions by repository` inside the service (#125). Kotlin's incremental build
 * didn't regenerate that anonymous delegate when `setShadeOngoingExpanded` was added to [OverlayActions] with a no-op
 * body, so the panel got the no-op and the Ongoing header never opened. `PanelActionsTest` checks that this class
 * forwards every [OverlayActions] method, so a stale delegate fails the unit tests instead of shipping.
 */
internal class PanelActions(
    private val repository: SettingsRepository,
    private val onPanelPlugin: (String) -> Unit,
    private val onKeyboard: () -> Unit,
    private val onReplayStudio: () -> Unit,
) : OverlayActions by repository {
    override fun openPanelPlugin(key: String) = onPanelPlugin(key)

    override fun onTileClick(id: String) {
        when (id) {
            QuickSettingTileId.KEYBOARD.key -> onKeyboard()
            QuickSettingTileId.REPLAY_STUDIO.key -> onReplayStudio()
            else -> repository.onTileClick(id)
        }
    }
}
