package jr.brian.commandpannel.ui.components

import android.content.ComponentName
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalContext
import androidx.core.graphics.drawable.toBitmap
import jr.brian.commandpannel.ui.theme.tccDisplayTextStyle

/**
 * A tile/button icon source: either a stock app drawable (the 10 stock tiles, nav and mode buttons), a Material
 * icon (the extra Android/Tools tiles the stock app never shipped drawables for), or an installed app's launcher
 * icon (the Quick Launch nav button), or a Panel plugin service's icon (its nav button). [App] and [Plugin] icons are
 * full-color and must not be tinted ([fullColor]).
 */
sealed interface TileIcon {
    data class Stock(val name: String) : TileIcon
    data class Vector(val image: ImageVector) : TileIcon
    data class App(val component: ComponentName) : TileIcon
    /** A Panel plugin's service icon (its `android:icon`, falling back to its app's). */
    data class Plugin(val service: ComponentName) : TileIcon
    /** A letter drawn as the icon (the ClusterTune tile's live profile), bold in the look's display font, tinted like a glyph. */
    data class Letter(val letter: String) : TileIcon

    /** Keeps its own colors (an app or plugin icon), so it's drawn untinted. */
    val fullColor: Boolean get() = this is App || this is Plugin
}

@Composable
fun TileIcon.painter(): Painter = when (this) {
    is TileIcon.Stock -> rememberStockPainter(name)
    is TileIcon.Vector -> rememberVectorPainter(image)
    is TileIcon.Letter -> {
        val measurer = rememberTextMeasurer()
        val style = tccDisplayTextStyle()
        remember(letter, measurer, style) { LetterPainter(letter, measurer, style) }
    }
    is TileIcon.App -> {
        val context = LocalContext.current
        val bitmap = remember(component) {
            runCatching {
                context.packageManager.getActivityIcon(component).toBitmap(APP_ICON_PX, APP_ICON_PX).asImageBitmap()
            }.getOrNull()
        }
        // Uninstalled / unresolvable app: fall back to the stock app-manage glyph.
        if (bitmap != null) remember(bitmap) { BitmapPainter(bitmap) } else rememberStockPainter("ic_app_manage")
    }
    is TileIcon.Plugin -> {
        val context = LocalContext.current
        val bitmap = remember(service) {
            runCatching {
                val pm = context.packageManager
                pm.getServiceInfo(service, 0).loadIcon(pm).toBitmap(APP_ICON_PX, APP_ICON_PX).asImageBitmap()
            }.getOrNull()
        }
        if (bitmap != null) remember(bitmap) { BitmapPainter(bitmap) } else rememberStockPainter("ic_app_manage")
    }
}

private const val APP_ICON_PX = 144

/**
 * Draws [letter] centered and sized to the icon box, in white through the tint the [androidx.compose.foundation.Image]
 * applies, so it colors like the glyph icons do.
 */
private class LetterPainter(
    private val letter: String,
    private val measurer: TextMeasurer,
    private val style: TextStyle,
) : Painter() {
    private var filter: ColorFilter? = null
    override val intrinsicSize: Size = Size.Unspecified

    override fun applyColorFilter(colorFilter: ColorFilter?): Boolean {
        filter = colorFilter
        return true
    }

    override fun DrawScope.onDraw() {
        val layout = measurer.measure(
            letter,
            style.copy(
                color = Color.White, fontSize = (size.height * LETTER_HEIGHT).toSp(), fontWeight = FontWeight.Bold,
                lineHeight = TextUnit.Unspecified,
            ),
        )
        val topLeft = Offset((size.width - layout.size.width) / 2f, (size.height - layout.size.height) / 2f)
        drawIntoCanvas { canvas ->
            canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { colorFilter = filter })
            drawText(layout, topLeft = topLeft)
            canvas.restore()
        }
    }
}

/** The letter's font size as a share of the icon box, so a capital fills it about as much as a glyph icon does. */
private const val LETTER_HEIGHT = 0.95f
