package jr.brian.commandpannel.ui.overlay

import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.BuildConfig
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ShadeMedia
import jr.brian.commandpannel.ui.components.TccCard
import jr.brian.commandpannel.ui.components.noRippleClickable
import jr.brian.commandpannel.ui.components.pressScale
import jr.brian.commandpannel.ui.theme.LocalTccColors

/** What the media card shows, from [ShadeMedia]. Pure, so it is unit-tested. */
internal data class ShadeMediaCardUi(
    /** The track's title, or the app's name when the session has no title. */
    val title: String,
    /** Null when the session has no artist (the line is left out). */
    val artist: String?,
    /** The app's name, null when it already stands in for the title. */
    val app: String?,
    val playing: Boolean,
    @StringRes val playPauseLabel: Int,
    val previousEnabled: Boolean,
    val nextEnabled: Boolean,
    /** Taps on the art and the text open the session's app. */
    val openable: Boolean,
)

internal object ShadeMediaCardModel {
    fun from(media: ShadeMedia): ShadeMediaCardUi {
        val titled = media.title.isNotBlank()
        return ShadeMediaCardUi(
            title = if (titled) media.title.trim() else media.appLabel,
            artist = media.artist.trim().takeIf { it.isNotEmpty() },
            app = media.appLabel.takeIf { titled && it.isNotBlank() },
            playing = media.isPlaying,
            playPauseLabel = playPauseLabel(media.isPlaying),
            previousEnabled = media.canPrevious,
            nextEnabled = media.canNext,
            openable = media.openable,
        )
    }

    /** The play/pause button says what a tap does: Pause while playing, Play otherwise. */
    @StringRes
    fun playPauseLabel(playing: Boolean): Int = if (playing) R.string.overlay_media_pause else R.string.overlay_media_play

    /** A disabled button stays in place, faded. */
    fun buttonAlpha(enabled: Boolean): Float = if (enabled) 1f else DISABLED_ALPHA

    const val DISABLED_ALPHA = 0.35f
}

/**
 * The System Shade page's media card (#120): art, title, artist and app, with previous / play-pause / next for the
 * active media session. Touch only, like the rest of the panel. Taps on the art or the text open the session's app
 * when it has one. Debug builds log each control's bounds (`shade_media_*`) and the play state ("shade media
 * playing=…") under [OverlayDebug.TAG] for the device scripts.
 */
@Composable
fun SystemShadeMediaCard(media: ShadeMedia, actions: OverlayActions, modifier: Modifier = Modifier) {
    val colors = LocalTccColors.current
    val ui = remember(media) { ShadeMediaCardModel.from(media) }
    if (BuildConfig.DEBUG) {
        LaunchedEffect(ui.playing) { Log.d(OverlayDebug.TAG, "shade media playing=${ui.playing}") }
    }
    val open = if (ui.openable) Modifier.noRippleClickable { actions.openShadeMedia() } else Modifier
    TccCard(modifier.fillMaxWidth().debugBounds("shade_media_card")) {
        Row(
            Modifier.fillMaxWidth().padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaArt(
                media.artId, actions,
                Modifier.debugBounds("shade_media_art").then(if (ui.openable) Modifier.pressScale() else Modifier).then(open),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).then(open).debugBounds("shade_media_text")) {
                Text(
                    ui.title, color = colors.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                ui.artist?.let {
                    Text(it, color = colors.secondary, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                ui.app?.let {
                    Text(it, color = colors.tertiary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Spacer(Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TransportButton(
                    Icons.Rounded.SkipPrevious, stringResource(R.string.overlay_media_previous), ui.previousEnabled,
                    "shade_media_prev",
                ) { actions.shadeMediaPrevious() }
                TransportButton(
                    if (ui.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    stringResource(ui.playPauseLabel), enabled = true, debugName = "shade_media_playpause",
                    size = 46.dp, background = colors.accent, tint = Color.White,
                ) { actions.shadeMediaPlayPause() }
                TransportButton(
                    Icons.Rounded.SkipNext, stringResource(R.string.overlay_media_next), ui.nextEnabled,
                    "shade_media_next",
                ) { actions.shadeMediaNext() }
            }
        }
    }
}

/** The track's art, cropped to a rounded square, or a note on the look's color while there's none. */
@Composable
private fun MediaArt(artId: String?, actions: OverlayActions, modifier: Modifier) {
    val colors = LocalTccColors.current
    val art = remember(artId) { artId?.let { actions.shadeImage(it) }?.asImageBitmap() }
    Box(
        modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(colors.fifth),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            // The title says what it is; the art adds nothing for a screen reader.
            Image(art, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(64.dp))
        } else {
            Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = colors.tertiary, modifier = Modifier.size(30.dp))
        }
    }
}

@Composable
private fun TransportButton(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    debugName: String,
    size: Dp = 40.dp,
    background: Color = Color.Transparent,
    tint: Color = LocalTccColors.current.primary,
    onClick: () -> Unit,
) {
    Box(
        Modifier.debugBounds(debugName)
            .then(if (enabled) Modifier.pressScale() else Modifier)
            .size(size)
            .clip(CircleShape)
            .background(background)
            .alpha(ShadeMediaCardModel.buttonAlpha(enabled))
            .noRippleClickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(26.dp))
    }
}
