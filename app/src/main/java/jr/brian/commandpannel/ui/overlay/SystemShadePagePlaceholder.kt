package jr.brian.commandpannel.ui.overlay

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The System Shade page's slot in the panel body pager (#116), left of main. Empty until the shade's content lands;
 * replace the call in `OverlayRoot`'s `shadePage` with the real page. [modifier] already fills the page and carries
 * the panel's page padding.
 */
@Composable
fun SystemShadePagePlaceholder(modifier: Modifier = Modifier) {
    Box(modifier)
}
