package jr.brian.commandpannel.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.GradientSpec
import jr.brian.commandpannel.ui.theme.CustomLook

/**
 * The Studio section: one card per studio, each opening it. Theme and Gradient Studio pick up unsaved work first, the
 * way their own Resume cards do; otherwise Theme Studio opens on the active look and Gradient Studio on a new gradient.
 */
/** The Studio section's cards, one focus requester each, in order: Theme, Gradient, Replay. */
internal const val STUDIO_CARDS = 3

@Composable
internal fun StudioSection(
    state: SettingsState,
    /** [STUDIO_CARDS] requesters, so Back from a studio can put focus back on its Open button. */
    focus: List<FocusRequester>,
    openThemeStudio: (CustomLook) -> Unit,
    openGradientStudio: (GradientSpec) -> Unit,
    openReplayStudio: () -> Unit,
) {
    val newLookName = stringResource(R.string.theme_new_look_name, state.customLooks.size + 1)
    val newGradientName = stringResource(R.string.gradient_new_name, state.gradients.size + 1)
    StudioCard(R.string.settings_studio_theme_title, R.string.settings_studio_theme_desc, focus[0]) {
        openThemeStudio(
            state.unsavedDraft?.takeIf { state.studioDraft == null }
                ?: state.overlayCustomLook
                ?: newCustomLook(newLookName, state.overlayLook),
        )
    }
    StudioCard(R.string.settings_studio_gradient_title, R.string.settings_studio_gradient_desc, focus[1]) {
        openGradientStudio(
            state.unsavedGradientDraft
                ?: GradientStudioRules.newGradient(java.util.UUID.randomUUID().toString(), newGradientName),
        )
    }
    StudioCard(R.string.settings_replay_studio, R.string.settings_studio_replay_desc, focus[2], openReplayStudio)
}

@Composable
private fun StudioCard(titleRes: Int, descRes: Int, focus: FocusRequester, onOpen: () -> Unit) {
    // The card itself isn't focusable, so the requester lands on its Open button.
    Card(Modifier.focusRequester(focus)) {
        CardTitle(stringResource(titleRes))
        CardDesc(stringResource(descRes))
        Spacer(Modifier.height(10.dp))
        AccentButton(stringResource(R.string.settings_studio_open), onClick = onOpen)
    }
}
