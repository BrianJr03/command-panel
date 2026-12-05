package jr.brian.commandpannel.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec

/**
 * Where a tile's own settings live (#158): the Tiles row's gear (or a long press on the row) jumps there. Null for
 * tiles with nothing of their own in the companion (the stock and Android tiles, Ambient LED, Stick LED and the rest).
 */
internal fun tileSettingsJump(tile: QuickSettingTileId): PaneJump? = when (tile) {
    QuickSettingTileId.KEYBOARD -> PaneJump(SettingsCategory.KEYBOARD, TourSpot.THORKBM)
    QuickSettingTileId.KEYBOARD_SWITCHER -> PaneJump(SettingsCategory.KEYBOARD, TourSpot.PER_APP_KEYBOARD)
    QuickSettingTileId.REPLAY_BUFFER -> PaneJump(SettingsCategory.REPLAY, TourSpot.REPLAY_BUFFER_SWITCH)
    QuickSettingTileId.REPLAY_STUDIO -> PaneJump(SettingsCategory.REPLAY, TourSpot.REPLAY_STUDIO)
    QuickSettingTileId.CLUSTER_TUNE -> PaneJump(SettingsCategory.CLUSTERTUNE, TourSpot.CLUSTERTUNE_SECTION)
    QuickSettingTileId.SWAP_SCREENS -> PaneJump(SettingsCategory.GENERAL, TourSpot.SWAP_SCREENS_EXCLUDED)
    QuickSettingTileId.BACKGROUND_IMAGE -> PaneJump(SettingsCategory.APPEARANCE, TourSpot.BACKGROUND_IMAGE)
    else -> null
}

/** The gear shows only while its row or the gear itself has focus, whether the tile is on or off. */
internal fun tileGearVisible(rowFocused: Boolean, gearFocused: Boolean): Boolean = rowFocused || gearFocused

/** The gear's size: the tile icon's circle, so a row with one is no taller than one without. */
private val TILE_GEAR_SIZE = 34.dp

/**
 * The gear's slot on a tile row: always [TILE_GEAR_SIZE], so the label and switch don't move as the gear fades in and
 * out with [visible]. Hidden, the gear leaves the composition, so it can't take focus or a tap. [modifier] goes on the
 * gear itself (its focus requester and focus tracking).
 */
@Composable
internal fun TileSettingsGearSlot(visible: Boolean, tileLabel: String, modifier: Modifier, onClick: () -> Unit) {
    val motion = LocalTccLookSpec.current.traits.animate
    Box(Modifier.size(TILE_GEAR_SIZE), contentAlignment = Alignment.Center) {
        AnimatedVisibility(
            visible,
            enter = if (motion) fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.8f) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.8f) else ExitTransition.None,
        ) {
            TileSettingsGear(tileLabel, modifier, onClick)
        }
    }
}

/** The gear itself: [IconChip]'s look (shape, colors, focus ring and scale) at the tile icon's size. */
@Composable
private fun TileSettingsGear(tileLabel: String, modifier: Modifier, onClick: () -> Unit) {
    val f = focusState()
    val shape = controlShape(10.dp)
    val scale by focusScale(f.value, 1.08f, "tileGearScale")
    Box(
        modifier.size(TILE_GEAR_SIZE)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape).background(if (f.value) p.accentSoft else p.surfaceHigh)
            .then(if (f.value) Modifier.border(1.5.dp, p.accent, shape) else Modifier)
            .focusControl(f, onClick)
            .noRippleClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            Icons.Rounded.Settings,
            contentDescription = stringResource(R.string.settings_tile_open_settings, tileLabel),
            tint = if (f.value) p.accent else p.textSecondary,
            modifier = Modifier.size(18.dp),
        )
    }
}
