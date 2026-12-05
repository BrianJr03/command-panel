package jr.brian.commandpannel.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import jr.brian.commandpannel.R
import jr.brian.commandpannel.replay.studio.ReplayStudioSummaryViewModel
import jr.brian.commandpannel.system.GradientSpec
import jr.brian.commandpannel.ui.theme.CustomLook
import java.util.UUID

/** The Studio section's cards, one focus requester each, in order: Theme, Gradient, Replay. */
internal const val STUDIO_CARDS = 3

/**
 * The Studio section: one card per studio, each with a preview and an Open button. Theme and Gradient Studio pick up
 * unsaved work first, the way their own Resume cards do; otherwise Theme Studio opens on the active look and Gradient
 * Studio on a new gradient. The previews show the active look, the gradient in use (or unsaved, or the first saved
 * one), and the newest clip.
 */
@Composable
internal fun StudioSection(
    state: SettingsState,
    /** [STUDIO_CARDS] requesters, so Back from a studio can put focus back on its Open button. */
    focus: List<FocusRequester>,
    openThemeStudio: (CustomLook) -> Unit,
    openGradientStudio: (GradientSpec) -> Unit,
    openReplayStudio: () -> Unit,
    replay: ReplayStudioSummaryViewModel = hiltViewModel(),
) {
    val newLookName = stringResource(R.string.theme_new_look_name, state.customLooks.size + 1)
    val newGradientName = stringResource(R.string.gradient_new_name, state.gradients.size + 1)
    val newGradient = remember(newGradientName) {
        GradientStudioRules.newGradient(UUID.randomUUID().toString(), newGradientName)
    }
    StudioCard(
        R.string.settings_studio_theme_title, R.string.settings_studio_theme_desc, focus[0],
        preview = { OverlayLookPreview(state, state.overlayLook, state.overlayCustomLook, width = STUDIO_PREVIEW_WIDTH) },
    ) {
        openThemeStudio(
            state.unsavedDraft?.takeIf { state.studioDraft == null }
                ?: state.overlayCustomLook
                ?: newCustomLook(newLookName, state.overlayLook),
        )
    }
    val shownGradient = state.unsavedGradientDraft
        ?: state.gradients.firstOrNull { it.id == state.activeGradientId }
        ?: state.gradients.firstOrNull()
        ?: newGradient
    StudioCard(
        R.string.settings_studio_gradient_title, R.string.settings_studio_gradient_desc, focus[1],
        preview = {
            GradientTilePreview(
                shownGradient, animate = false,
                modifier = Modifier.width(STUDIO_PREVIEW_WIDTH).aspectRatio(16f / 9f).clip(RoundedCornerShape(STUDIO_PREVIEW_CORNER)),
            )
        },
    ) { openGradientStudio(state.unsavedGradientDraft ?: newGradient) }

    val summary by replay.summary.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { replay.refresh() } }
    StudioCard(
        R.string.settings_replay_studio, R.string.settings_studio_replay_desc, focus[2],
        preview = { ReplayClipPreview(summary) },
        onOpen = openReplayStudio,
    )
}

@Composable
private fun StudioCard(titleRes: Int, descRes: Int, focus: FocusRequester, preview: @Composable () -> Unit, onOpen: () -> Unit) {
    // The card itself isn't focusable, so the requester lands on its Open button.
    Card(Modifier.focusRequester(focus)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box { preview() }
            Spacer(Modifier.width(18.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                CardTitle(stringResource(titleRes))
                CardDesc(stringResource(descRes))
                Spacer(Modifier.height(4.dp))
                // Gray until focused, then the accent, like the Updates card's What's new.
                Box { Chip(stringResource(R.string.settings_studio_open), onClick = onOpen) }
            }
        }
    }
}
