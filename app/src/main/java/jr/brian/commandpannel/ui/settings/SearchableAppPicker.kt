package jr.brian.commandpannel.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.theme.tccTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * A searchable list of installed apps that replaces a section's content while open (ClusterTune per-app #99, App
 * dock #104). Focus starts on the search field, a [GamepadTextField]. The caller filters [apps] (null while loading)
 * and handles B / Back with a `BackHandler`, so B returns to its card without leaving the companion.
 */
@Composable
internal fun <T> SearchableAppPicker(
    title: String,
    searchHint: String,
    emptyText: String,
    query: String,
    onQuery: (String) -> Unit,
    apps: List<T>?,
    packageOf: (T) -> String,
    labelOf: (T) -> String,
    onPick: (T) -> Unit,
    onClose: () -> Unit,
) {
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { searchFocus.requestFocus() }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        AccentButton(stringResource(R.string.settings_back), onClick = onClose)
    }
    GamepadTextField(
        value = query,
        onValueChange = onQuery,
        textStyle = tccTextStyle().copy(color = p.textPrimary, fontSize = 15.sp),
        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
        placeholder = searchHint,
    )
    when {
        apps == null -> CardDesc(stringResource(R.string.settings_loading))
        apps.isEmpty() -> CardDesc(emptyText)
        else -> Card {
            for (app in apps) {
                FocusRow(selected = false, onClick = { onPick(app) }) {
                    AppIcon(packageOf(app))
                    Spacer(Modifier.width(12.dp))
                    Text(labelOf(app), color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle(), modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** The app's launcher icon, loaded off the main thread; a blank square until then (or when it can't be read). */
@Composable
internal fun AppIcon(packageName: String) {
    val context = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, packageName) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                context.packageManager.getApplicationIcon(packageName).toBitmap(APP_ICON_PX, APP_ICON_PX).asImageBitmap()
            }.getOrNull()
        }
    }
    val bmp = icon
    if (bmp != null) Image(bmp, contentDescription = null, modifier = Modifier.size(32.dp))
    else Box(Modifier.size(32.dp).clip(controlShape(8.dp)).background(p.surfaceHigh))
}

private const val APP_ICON_PX = 96
