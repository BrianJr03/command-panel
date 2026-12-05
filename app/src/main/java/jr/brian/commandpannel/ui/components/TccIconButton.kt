package jr.brian.commandpannel.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import jr.brian.commandpannel.ui.components.looks.LookPaint
import jr.brian.commandpannel.ui.components.looks.renderer
import jr.brian.commandpannel.ui.theme.LocalTccColors
import jr.brian.commandpannel.ui.theme.LocalTccLookSpec
import jr.brian.commandpannel.ui.theme.lookLabel
import jr.brian.commandpannel.ui.theme.tccLookColors
import jr.brian.commandpannel.ui.theme.tccTextStyle

/**
 * The stock icon-circle button (`TCCButtonView`): a circular icon with a two-line caption, used by the nav bar,
 * the quick-setting tiles and the screen-mode buttons.
 *
 *  - circle background: `fifthColor` normally, a purple radial glow when active (stock `bg_qs_item_selected`)
 *  - icon tint: `secondary` → white when active
 *  - caption: `secondary` → `primary` when active
 */
@Composable
fun TccIconButton(
    iconBase: String,
    label: String,
    circleSize: Dp,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    labelSize: TextUnit = 10.sp,
    iconInset: Dp = circleSize * 0.27f,
    variant: TccTileVariant = TccTileVariant.QUICK_SETTING,
    index: Int = 0,
    showLabel: Boolean = true,
    pressAnimation: Boolean = false,
    onClick: (() -> Unit)? = null,
) = TccIconButton(TileIcon.Stock(iconBase), label, circleSize, modifier, active, labelSize, iconInset, variant, index, showLabel, pressAnimation, onClick = onClick)

@Composable
fun TccIconButton(
    icon: TileIcon,
    label: String,
    circleSize: Dp,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    labelSize: TextUnit = 10.sp,
    iconInset: Dp = circleSize * 0.27f,
    variant: TccTileVariant = TccTileVariant.QUICK_SETTING,
    index: Int = 0,
    /** `false` draws the icon only (the label still names it for accessibility). */
    showLabel: Boolean = true,
    /** Shrink the button while it's pressed ([pressScale]). */
    pressAnimation: Boolean = false,
    /** What screen readers say for the icon; [label] when null. */
    contentDescription: String? = null,
    onClick: (() -> Unit)? = null,
) {
    val colors = LocalTccColors.current
    val spec = LocalTccLookSpec.current
    val lookColors = tccLookColors()
    val paint = LookPaint(spec, colors, lookColors)

    val isNav = variant == TccTileVariant.NAV_BAR
    val navRenderer = spec.traits.nav.renderer()
    // Column-highlight nav styles draw the selection around the whole item and show a bare icon.
    val columnHighlight = isNav && navRenderer.columnHighlight

    val base = when {
        onClick == null -> modifier
        pressAnimation -> modifier.pressScale().noRippleClickable { onClick() }
        else -> modifier.noRippleClickable { onClick() }
    }

    val iconTint = if (columnHighlight) navRenderer.iconTint(paint, active)
    else lookTileIconTint(spec, colors, lookColors, active, index)

    val labelText = lookLabel(label).let {
        if (isNav) navRenderer.label(it, active) else it
    }
    val labelColor = when {
        columnHighlight -> navRenderer.textColor(paint, active)
        isNav -> if (active) colors.primary else colors.secondary
        else -> spec.traits.tile.renderer().labelColor(paint, active) ?: (if (active) colors.primary else colors.secondary)
    }
    val showIcon = !isNav || navRenderer.showIcon

    Column(
        modifier = base,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (columnHighlight) 5.dp else 3.dp),
    ) {
        if (showIcon) {
            // Column-highlight nav (glass pill, etc.) boxes just the icon — with padding so the selection has room —
            // and lets the label sit below it, instead of cramming the whole icon+label column into the box.
            val iconContainer = when {
                columnHighlight && active ->
                    Modifier.then(navRenderer.highlight(paint)).padding(horizontal = 14.dp, vertical = 9.dp)
                columnHighlight -> Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                else -> Modifier.size(circleSize).tccTile(spec, colors, lookColors, selected = active, index = index)
            }
            val imageModifier = if (columnHighlight) Modifier.size(circleSize - iconInset * 2)
            else Modifier.padding(iconInset).size(circleSize - iconInset * 2)
            Box(modifier = iconContainer, contentAlignment = Alignment.Center) {
                Image(
                    painter = icon.painter(),
                    contentDescription = contentDescription ?: label,
                    // App launcher and plugin icons keep their own colors.
                    colorFilter = if (icon.fullColor) null else stockIconColorFilter(iconTint),
                    // A launcher icon carries its own transparent margin, so in the nav bar it is scaled up at draw time
                    // to read as large as the glyph icons; the box (and so the label's position) stays the same.
                    modifier = if (isNav && icon.fullColor) {
                        imageModifier.graphicsLayer { scaleX = NAV_APP_ICON_SCALE; scaleY = NAV_APP_ICON_SCALE }
                    } else imageModifier,
                )
            }
        }
        if (showLabel) Text(
            text = labelText,
            color = labelColor,
            fontSize = if (isNav) labelSize * navRenderer.labelScale else labelSize,
            textAlign = TextAlign.Center,
            // Nav labels stay on one line and are width-capped so a long app name can't push the other buttons.
            maxLines = if (isNav) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            style = tccTextStyle(),
            modifier = if (isNav) Modifier.widthIn(max = circleSize * 2f * navRenderer.labelScale) else Modifier,
        )
    }
}

/** Draw scale for an app's launcher icon in the nav bar: its art fills about 85% of what a glyph icon does in the same box. */
private const val NAV_APP_ICON_SCALE = 1.2f
