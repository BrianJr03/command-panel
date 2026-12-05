package jr.brian.commandpannel.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract
import jr.brian.commandpannel.system.QuickSettingTileId
import jr.brian.commandpannel.ui.theme.tccTextStyle

/**
 * Extras → ClusterTune (#95): the switch that adds the ClusterTune tile (and asks ClusterTune for access), its status,
 * the profiles the tile cycles, the panel's ClusterTune page and the Performance mode note. It sits in the settings
 * pane, which already scrolls focus in through `PaddedBringIntoView`. Controls stay pressable while ClusterTune is
 * busy, so gamepad focus never drops.
 */
@Composable
internal fun ClusterTuneSection(state: SettingsState, vm: SettingsViewModel) {
    val ui by vm.clusterTune.state.collectAsState()
    val enabled = QuickSettingTileId.CLUSTER_TUNE.key in state.enabledTiles
    // Opening the section with the tile on re-reads ClusterTune, so the status is current. With it off, only the
    // package manager is asked whether ClusterTune is installed (#113): no access prompt before the switch.
    LaunchedEffect(enabled) { if (enabled) vm.clusterTune.refresh() else vm.clusterTune.checkInstalled() }

    // Per-app (#99): app.list is kept fresh only while the section shows it.
    val apps = vm.clusterTuneApps
    val appsUi by apps.state.collectAsState()
    val ready = enabled && ui.status is ClusterTuneSectionStatus.Ready
    if (ready) {
        DisposableEffect(Unit) {
            apps.watch(true)
            onDispose { apps.watch(false) }
        }
    }
    // Leaving the section (or ClusterTune dropping out) closes the picker and editor.
    DisposableEffect(Unit) { onDispose { apps.closeSubViews() } }
    LaunchedEffect(ready) { if (!ready) apps.closeSubViews() }
    val addFocus = remember { FocusRequester() }
    val rowFocus = remember { mutableMapOf<String, FocusRequester>() }
    // Where focus goes once the picker or editor closes: a row's package, or null for Add an app.
    var returnTo by remember { mutableStateOf<String?>(null) }
    // A new app's editor returns focus to its row once saved (Add an app until the row shows up).
    LaunchedEffect(appsUi.editor?.packageName) { appsUi.editor?.let { returnTo = it.packageName } }
    // A removed row takes its focus with it: move it to Add an app.
    var removing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(appsUi.rows, removing) {
        val pkg = removing ?: return@LaunchedEffect
        if (appsUi.rows.none { it.packageName == pkg }) {
            repeat(2) { withFrameNanos { } }
            runCatching { addFocus.requestFocus() }
            removing = null
        }
    }
    val subViewOpen = ready && (appsUi.pickerOpen || appsUi.editor != null)
    var wasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(subViewOpen) {
        if (subViewOpen) { wasOpen = true; return@LaunchedEffect }
        if (!wasOpen) return@LaunchedEffect
        wasOpen = false
        repeat(2) { withFrameNanos { } }
        val row = returnTo?.takeIf { pkg -> appsUi.rows.any { it.packageName == pkg } }?.let { rowFocus[it] }
        if (row == null || runCatching { row.requestFocus() }.isFailure) runCatching { addFocus.requestFocus() }
    }
    if (subViewOpen) {
        // B / Back closes the picker or editor and stays in the companion (a text field being edited catches it first).
        BackHandler { if (appsUi.editor != null) apps.closeEditor() else apps.closePicker() }
        if (appsUi.editor != null) ClusterTuneAppEditor(appsUi, apps) { pkg -> returnTo = null; removing = pkg } else ClusterTuneAppPicker(appsUi, apps)
        return
    }

    Card(Modifier.tourTarget(TourSpot.CLUSTERTUNE_SECTION)) {
        CardTitle(stringResource(R.string.settings_clustertune_title))
        CardDesc(stringResource(R.string.settings_clustertune_desc))
        InfoLine(stringResource(R.string.settings_clustertune_app_note), tone = p.textTertiary)
        Spacer(Modifier.height(6.dp))
        // The ClusterTune tile's gear lands on this switch (#158).
        Box(Modifier.jumpTarget(TourSpot.CLUSTERTUNE_SECTION)) {
            SwitchRow(
                stringResource(R.string.settings_clustertune_switch_title),
                stringResource(R.string.settings_clustertune_switch_desc),
                enabled,
            ) { on ->
                vm.setTileEnabled(QuickSettingTileId.CLUSTER_TUNE.key, on)
                // The first call from here, so ClusterTune's access prompt shows on this screen and not over a game.
                if (on) vm.clusterTune.refresh()
            }
        }
        // Shown with the tile off too while ClusterTune isn't installed, with Get ClusterTune (#113).
        ClusterTuneSetupStatus.shown(enabled, ui.status, ui.installed, ui.needsUpdate)?.let { status ->
            Spacer(Modifier.height(6.dp))
            ClusterTuneStatusLine(status, vm.clusterTune)
            // A ClusterTune helper left running by an older version blocks the new one until a restart (#140).
            if (status == ClusterTuneSectionStatus.HostUnavailable || status == ClusterTuneSectionStatus.NotAnswering) {
                Spacer(Modifier.height(6.dp))
                InfoLine(stringResource(R.string.settings_clustertune_restart_note), tone = p.textTertiary)
            }
        }
        ui.message?.let { Spacer(Modifier.height(6.dp)); InfoLine(it) }
    }

    if (enabled) {
        SectionHeader(stringResource(R.string.settings_clustertune_cycle_header))
        Card {
            CardDesc(stringResource(R.string.settings_clustertune_cycle_desc))
            if (ui.profiles.isEmpty()) {
                InfoLine(stringResource(R.string.settings_clustertune_cycle_empty), tone = p.textTertiary)
            } else {
                for (profile in ui.profiles) {
                    val checked = profile.id in ui.cycle
                    CheckRow(profile.name, profileSourceLabel(profile), checked) {
                        vm.clusterTune.setCycleProfile(profile.id, it)
                    }
                }
            }
        }

        SectionHeader(stringResource(R.string.settings_clustertune_panel_header))
        Card {
            SwitchRow(
                stringResource(R.string.settings_clustertune_swipe_title),
                stringResource(R.string.settings_clustertune_swipe_desc),
                ui.swipePage,
                vm.clusterTune::setSwipePage,
            )
            Spacer(Modifier.height(6.dp))
            Box(Modifier.padding(horizontal = 12.dp)) {
                AccentButton(stringResource(R.string.settings_clustertune_open_screen), onClick = vm.clusterTune::openScreen)
            }
        }

        if (ready) {
            ClusterTuneAppsCard(
                appsUi, addFocus,
                rowFocus = { pkg -> rowFocus.getOrPut(pkg) { FocusRequester() } },
                openClusterTune = vm.clusterTune::openClusterTune,
                onAdd = { returnTo = null; apps.openPicker() },
                onEdit = { row -> returnTo = row.packageName; apps.edit(row) },
                onRemove = { row -> apps.remove(row.packageName, row.label) { removing = row.packageName } },
            )
        }
    }

    InfoLine(stringResource(R.string.settings_clustertune_performance_note), tone = p.textTertiary)
}

/** The status line, with the one button that helps from there. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ClusterTuneStatusLine(status: ClusterTuneSectionStatus, model: ClusterTuneSectionModel) {
    val ready = status is ClusterTuneSectionStatus.Ready
    Text(
        clusterTuneStatusText(status),
        color = if (ready) p.accent else p.textSecondary,
        fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
    )
    val action: Pair<Int, () -> Unit>? = when (status) {
        ClusterTuneSectionStatus.NotInstalled -> R.string.settings_clustertune_get to model::openReleases
        ClusterTuneSectionStatus.NeedsUpdate -> R.string.settings_clustertune_update to model::openReleases
        ClusterTuneSectionStatus.AccessPending,
        ClusterTuneSectionStatus.AccessDenied -> R.string.settings_clustertune_open_app to model::openClusterTune
        ClusterTuneSectionStatus.NoExecutionMethod -> R.string.settings_clustertune_open_app to model::openClusterTune
        ClusterTuneSectionStatus.NotAnswering -> R.string.settings_clustertune_reconnect to model::reconnect
        ClusterTuneSectionStatus.AccessStalled -> R.string.settings_clustertune_open_app to model::openClusterTune
        is ClusterTuneSectionStatus.Ready, ClusterTuneSectionStatus.Checking -> null
        else -> R.string.settings_clustertune_retry to model::refresh
    }
    if (status == ClusterTuneSectionStatus.AccessStalled) {
        Text(
            stringResource(R.string.settings_clustertune_allow_hint),
            color = p.textSecondary, fontSize = 13.sp, style = tccTextStyle(),
        )
    }
    if (action != null) {
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            AccentButton(stringResource(action.first), onClick = action.second)
            // Denied or pending: once allowed in ClusterTune, Check again picks it up without leaving the section.
            if (status == ClusterTuneSectionStatus.AccessDenied || status == ClusterTuneSectionStatus.AccessPending) {
                AccentButton(stringResource(R.string.settings_clustertune_retry), onClick = model::refresh)
            }
            // Pending with no answer for a while (#106): the prompt may never have shown, so a fresh connection asks again.
            if (status == ClusterTuneSectionStatus.AccessStalled) {
                AccentButton(stringResource(R.string.settings_clustertune_reconnect), onClick = model::reconnect)
            }
        }
    }
}

@Composable
internal fun clusterTuneStatusText(status: ClusterTuneSectionStatus): String = when (status) {
    ClusterTuneSectionStatus.Checking -> stringResource(R.string.settings_clustertune_status_checking)
    ClusterTuneSectionStatus.NotAnswering, ClusterTuneSectionStatus.AccessStalled ->
        stringResource(R.string.settings_clustertune_status_not_answering)
    ClusterTuneSectionStatus.NotInstalled -> stringResource(R.string.settings_clustertune_status_not_installed)
    ClusterTuneSectionStatus.NeedsUpdate -> stringResource(R.string.settings_clustertune_status_update)
    ClusterTuneSectionStatus.AccessPending -> stringResource(R.string.settings_clustertune_status_pending)
    ClusterTuneSectionStatus.AccessDenied -> stringResource(R.string.settings_clustertune_status_denied)
    ClusterTuneSectionStatus.NoExecutionMethod -> stringResource(R.string.settings_clustertune_status_no_method)
    ClusterTuneSectionStatus.HostUnavailable -> stringResource(R.string.settings_clustertune_status_host)
    is ClusterTuneSectionStatus.Unavailable ->
        if (status.reason == "no_cpu_policies") stringResource(R.string.settings_clustertune_status_no_cpu)
        else stringResource(R.string.settings_clustertune_status_unavailable)
    is ClusterTuneSectionStatus.Failed ->
        stringResource(R.string.settings_clustertune_status_failed, status.code ?: "?")
    is ClusterTuneSectionStatus.Ready ->
        status.executionMethod?.takeIf { it.isNotBlank() }
            ?.let { stringResource(R.string.settings_clustertune_status_ready_method, executionMethodLabel(it)) }
            ?: stringResource(R.string.settings_clustertune_status_ready)
}

/** ClusterTune's `execution_method` as people know it; a method we don't know shows as sent. */
@Composable
private fun executionMethodLabel(method: String): String = when (method) {
    "pserver" -> stringResource(R.string.settings_clustertune_method_pserver)
    "root" -> stringResource(R.string.settings_clustertune_method_root)
    else -> method
}

@Composable
private fun profileSourceLabel(profile: ClusterTuneProfileItem): String = stringResource(
    when (profile.source) {
        ClusterTuneContract.SOURCE_USER -> R.string.settings_clustertune_source_user
        ClusterTuneContract.SOURCE_BUNDLED -> R.string.settings_clustertune_source_bundled
        else -> R.string.settings_clustertune_source_default
    },
)

/** A focusable checkbox row; A or a tap flips it. */
@Composable
private fun CheckRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    FocusRow(selected = false, onClick = { onChange(!checked) }) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
            CardDesc(description)
        }
        Spacer(Modifier.width(16.dp))
        Checkbox(
            checked = checked,
            onCheckedChange = onChange,
            colors = CheckboxDefaults.colors(checkedColor = p.accent, checkmarkColor = p.onAccent, uncheckedColor = p.textTertiary),
        )
    }
}
