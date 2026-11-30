package jr.brian.commandpannel.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import androidx.core.graphics.drawable.toBitmap
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.ui.theme.tccTextStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Extras → ClusterTune → Per-app (#99): the card, the app picker and the assignment editor. The picker and editor
 * replace the section's content while open (like Quick Launch's app picker); B or Back returns to the card.
 */

/** The Per-app card: the assignments, the app detection hint and Add an app. */
@Composable
internal fun ClusterTuneAppsCard(
    ui: ClusterTuneAppsUi,
    addFocus: FocusRequester,
    rowFocus: (String) -> FocusRequester,
    openClusterTune: () -> Unit,
    onAdd: () -> Unit,
    onEdit: (CtAppRow) -> Unit,
    onRemove: (CtAppRow) -> Unit,
) {
    SectionHeader(stringResource(R.string.settings_clustertune_app_header))
    Card {
        CardDesc(stringResource(R.string.settings_clustertune_app_desc))
        if (!ui.detectionConnected) {
            Spacer(Modifier.height(4.dp))
            InfoLine(stringResource(R.string.settings_clustertune_app_detection_off), tone = p.textPrimary)
            Box(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                AccentButton(stringResource(R.string.settings_clustertune_open_app), onClick = openClusterTune)
            }
        }
        Spacer(Modifier.height(4.dp))
        when {
            !ui.loaded -> InfoLine(stringResource(R.string.settings_clustertune_app_loading), tone = p.textTertiary)
            ui.rows.isEmpty() -> InfoLine(stringResource(R.string.settings_clustertune_app_empty), tone = p.textTertiary)
            else -> for (row in ui.rows) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).focusRequester(rowFocus(row.packageName))) {
                        FocusRow(selected = false, onClick = { onEdit(row) }) {
                            AppIcon(row.packageName)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(row.label, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
                                CardDesc(rowText(row.text))
                                row.inactive?.let { InfoLine(inactiveText(it), tone = p.textTertiary) }
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Chip(stringResource(R.string.settings_clustertune_app_remove), enabled = !ui.busy, focusableWhenDisabled = true) {
                        onRemove(row)
                    }
                }
            }
        }
        ui.message?.let { Spacer(Modifier.height(4.dp)); InfoLine(it) }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.padding(horizontal = 12.dp).focusRequester(addFocus)) {
            AccentButton(stringResource(R.string.settings_clustertune_app_add), onClick = onAdd)
        }
    }
}

/** Picks an installed app for a new assignment. */
@Composable
internal fun ClusterTuneAppPicker(ui: ClusterTuneAppsUi, model: ClusterTuneAppsModel) {
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        runCatching { searchFocus.requestFocus() }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.settings_clustertune_app_picker_title), color = p.textPrimary, fontSize = 18.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
        )
        AccentButton(stringResource(R.string.settings_back), onClick = model::closePicker)
    }
    GamepadTextField(
        value = ui.query,
        onValueChange = model::setQuery,
        textStyle = tccTextStyle().copy(color = p.textPrimary, fontSize = 15.sp),
        modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
        placeholder = stringResource(R.string.settings_clustertune_app_search),
    )
    val apps = ui.pickerApps
    when {
        apps == null -> CardDesc(stringResource(R.string.settings_loading))
        apps.isEmpty() -> CardDesc(stringResource(R.string.settings_clustertune_app_picker_empty))
        else -> Card {
            for (app in apps) {
                FocusRow(selected = false, onClick = { model.pick(app) }) {
                    AppIcon(app.packageName)
                    Spacer(Modifier.width(12.dp))
                    Text(app.label, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle(), modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

/** Sets one app's assignment: a profile, custom max limits, or an Auto Tune target. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ClusterTuneAppEditor(ui: ClusterTuneAppsUi, model: ClusterTuneAppsModel, onRemoved: (String) -> Unit) {
    val e = ui.editor ?: return
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(2) { androidx.compose.runtime.withFrameNanos { } }
        runCatching { firstFocus.requestFocus() }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(e.packageName)
        Spacer(Modifier.width(12.dp))
        Text(e.label, color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        AccentButton(stringResource(R.string.settings_back), onClick = model::closeEditor)
    }
    CardDesc(stringResource(R.string.settings_clustertune_app_editor_desc))
    Card {
        FlowRow(
            Modifier.focusRequester(firstFocus),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Chip(stringResource(R.string.settings_clustertune_app_choice_profile), selected = e.choice == CtAppChoice.PROFILE) {
                model.setChoice(CtAppChoice.PROFILE)
            }
            Chip(stringResource(R.string.settings_clustertune_app_choice_custom), selected = e.choice == CtAppChoice.CUSTOM) {
                model.setChoice(CtAppChoice.CUSTOM)
            }
            // Grayed out (still focusable, so focus never drops) while ClusterTune's Auto Tune is off.
            Chip(
                stringResource(R.string.settings_clustertune_app_choice_autotune),
                selected = e.choice == CtAppChoice.AUTO_TUNE,
                enabled = ui.autoTuneEnabled,
                focusableWhenDisabled = true,
            ) { model.setChoice(CtAppChoice.AUTO_TUNE) }
        }
        if (!ui.autoTuneEnabled) InfoLine(stringResource(R.string.settings_clustertune_app_autotune_off), tone = p.textTertiary)
        Spacer(Modifier.height(6.dp))
        when (e.choice) {
            CtAppChoice.PROFILE -> {
                if (ui.profiles.isEmpty()) InfoLine(stringResource(R.string.settings_clustertune_app_profiles_empty), tone = p.textTertiary)
                for (profile in ui.profiles) RadioRow(profile.name, e.profileId == profile.id) { model.setProfile(profile.id) }
            }
            CtAppChoice.CUSTOM -> CustomLimits(ui, e, model)
            CtAppChoice.AUTO_TUNE -> if (ui.autoTuneEnabled) {
                StepSliderRow(
                    title = stringResource(R.string.settings_clustertune_app_fps),
                    value = stringResource(R.string.settings_clustertune_app_fps_value, e.fps),
                    fraction = if (ui.fpsMax > 1) (e.fps - 1f) / (ui.fpsMax - 1f) else 1f,
                    onStep = { model.setFps(e.fps + it) },
                    onFraction = { model.setFps(1 + Math.round(it * (ui.fpsMax - 1))) },
                )
                InfoLine(stringResource(R.string.settings_clustertune_app_fps_desc, ui.fpsMax), tone = p.textTertiary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (fps in ClusterTuneApps.fpsPresets(ui.fpsMax)) {
                        Chip(stringResource(R.string.settings_clustertune_app_fps_value, fps), selected = e.fps == fps) { model.setFps(fps) }
                    }
                }
            }
        }
        ui.message?.let { Spacer(Modifier.height(4.dp)); InfoLine(it) }
        Spacer(Modifier.height(6.dp))
        FlowRow(
            Modifier.padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            AccentButton(
                stringResource(R.string.settings_clustertune_app_save),
                enabled = !ui.busy && ClusterTuneApps.canSave(e, ui.fpsMax, ui.autoTuneEnabled),
                onClick = model::save,
            )
            if (!e.isNew) {
                AccentButton(stringResource(R.string.settings_clustertune_app_remove), enabled = !ui.busy) {
                    model.remove(e.packageName, e.label) { onRemoved(e.packageName) }
                }
            }
        }
    }
}

@Composable
private fun CustomLimits(ui: ClusterTuneAppsUi, e: CtAppEditor, model: ClusterTuneAppsModel) {
    val device = ui.device
    if (device == null || (e.cpuMax.isEmpty() && e.gpuMax == null)) {
        InfoLine(stringResource(R.string.settings_clustertune_app_custom_unavailable), tone = p.textTertiary)
        return
    }
    InfoLine(stringResource(R.string.settings_clustertune_app_custom_note), tone = p.textTertiary)
    for (policy in device.cpu) {
        val value = e.cpuMax[policy.id] ?: continue
        val steps = model.cpuSteps(policy)
        StepSliderRow(
            title = cpuTitle(policy),
            value = stringResource(R.string.settings_clustertune_app_mhz, value / 1_000),
            fraction = fractionOf(value, steps),
            onStep = { model.stepCpu(policy, it) },
            onFraction = { model.setCpuAt(policy, it) },
        )
    }
    e.gpuMax?.let { gpu ->
        StepSliderRow(
            title = stringResource(R.string.settings_clustertune_app_gpu),
            value = stringResource(R.string.settings_clustertune_app_mhz, gpu / 1_000_000),
            fraction = fractionOf(gpu, model.gpuSteps(device.gpu)),
            onStep = model::stepGpu,
            onFraction = model::setGpuAt,
        )
    }
    InfoLine(stringResource(R.string.settings_clustertune_app_slider_hint), tone = p.textTertiary)
}

private fun fractionOf(value: Long, steps: List<Long>): Float {
    if (steps.size < 2) return 1f
    return steps.indexOf(ClusterTuneApps.snap(value, steps)).toFloat() / steps.lastIndex
}

@Composable
private fun cpuTitle(policy: CtCpuPolicy): String =
    if (policy.cores.isEmpty()) stringResource(R.string.settings_clustertune_app_cpu_policy, policy.id)
    else stringResource(
        R.string.settings_clustertune_app_cpu,
        if (policy.cores.size == 1) policy.cores.first().toString() else "${policy.cores.min()}-${policy.cores.max()}",
    )

/**
 * A slider for the D-pad: focus lands on the whole row, Left / Right move one step (consumed, so the pane doesn't
 * send Left to the rail), and Up / Down leave as usual. A tap or drag on the track picks the nearest step.
 */
@Composable
private fun StepSliderRow(
    title: String,
    value: String,
    fraction: Float,
    onStep: (Int) -> Unit,
    onFraction: (Float) -> Unit,
) {
    val f = focusState()
    val shape = controlShape(12.dp)
    val scale by focusScale(f.value, 1.015f, "stepScale")
    Column(
        Modifier.fillMaxWidth()
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .clip(shape)
            .background(if (f.value) p.surfaceHigh else androidx.compose.ui.graphics.Color.Transparent)
            .then(if (f.value) Modifier.border(1.5.dp, p.accent, shape) else Modifier)
            .onKeyEvent { k ->
                val delta = when (k.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onKeyEvent false
                }
                if (k.type == KeyEventType.KeyDown) onStep(delta)
                true
            }
            .focusControl(f) {}
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle(), modifier = Modifier.weight(1f))
            Text(value, color = if (f.value) p.accent else p.textSecondary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle())
        }
        Box(
            Modifier.fillMaxWidth().height(20.dp)
                .pointerInput(Unit) { detectTapGestures { onFraction(it.x / size.width) } }
                .pointerInput(Unit) { detectHorizontalDragGestures { change, _ -> onFraction(change.position.x / size.width) } },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(6.dp).clip(shape).background(p.border))
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).clip(shape).background(p.accent))
        }
    }
}

@Composable
private fun rowText(t: CtAppRowText): String = when (t) {
    is CtAppRowText.Profile -> t.name
    CtAppRowText.Custom -> stringResource(R.string.settings_clustertune_app_type_custom)
    is CtAppRowText.AutoTune -> t.fps?.let { stringResource(R.string.settings_clustertune_app_type_autotune, it) }
        ?: stringResource(R.string.settings_clustertune_app_choice_autotune)
    CtAppRowText.Other -> stringResource(R.string.settings_clustertune_app_type_other)
}

@Composable
private fun inactiveText(r: CtAppInactive): String = stringResource(
    when (r) {
        CtAppInactive.AUTO_TUNE_OFF -> R.string.settings_clustertune_app_inactive_autotune
        CtAppInactive.OTHER -> R.string.settings_clustertune_app_inactive
    },
)

/** The app's launcher icon, loaded off the main thread; a blank square until then (or when it can't be read). */
@Composable
private fun AppIcon(packageName: String) {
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
