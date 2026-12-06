package jr.brian.commandpannel.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.RefreshRates
import jr.brian.commandpannel.ui.theme.tccTextStyle

/*
 * Extras → Per-app → Per-app refresh rate (#162): the card, its app picker and its rate chooser, laid out like
 * Per-app keyboard's. The picker and the chooser replace the Per-app section while open; B or Back returns to the row
 * or to Add an app. The focus requesters are [SwapExcludedFocus]'s. The pane already scrolls focus in through
 * `PaddedBringIntoView`.
 */

/** The card: what it does (both screens), the master switch, the rules (tap to change the rate, Remove) and Add an app. */
@Composable
internal fun PerAppRefreshCard(ui: PerAppRefreshUi, model: PerAppRefreshModel, focus: SwapExcludedFocus) {
    val pending = focus.pending.value
    LaunchedEffect(pending, ui.rows) {
        val target = pending ?: return@LaunchedEffect
        if (target != SwapExcludedFocus.ADD && ui.rows.none { it.packageName == target }) {
            focus.pending.value = SwapExcludedFocus.ADD
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        if (runCatching { focus.of(target).requestFocus() }.isFailure) runCatching { focus.add.requestFocus() }
        focus.pending.value = null
    }
    SectionHeader(stringResource(R.string.settings_per_app_rr_header), Modifier.tourTarget(TourSpot.PER_APP_REFRESH))
    Card(Modifier.tourTarget(TourSpot.PER_APP_REFRESH)) {
        CardTitle(stringResource(R.string.settings_per_app_rr_title))
        CardDesc(stringResource(R.string.settings_per_app_rr_desc))
        if (!ui.rootAvailable) InfoLine(stringResource(R.string.settings_per_app_rr_no_root), tone = p.textPrimary)
        Spacer(Modifier.height(4.dp))
        SwitchRow(
            stringResource(R.string.settings_per_app_rr_switch),
            stringResource(R.string.settings_per_app_rr_switch_desc),
            ui.enabled,
            model::setEnabled,
        )
        Spacer(Modifier.height(4.dp))
        if (ui.rows.isEmpty()) InfoLine(stringResource(R.string.settings_per_app_rr_empty), tone = p.textTertiary)
        val keys = ui.rows.map { it.packageName }
        for (row in ui.rows) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).focusRequester(focus.row(row.packageName))) {
                    FocusRow(selected = false, onClick = { model.edit(row) }) {
                        AppIcon(row.packageName)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(row.appLabel ?: row.packageName, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
                            CardDesc(stringResource(R.string.settings_per_app_rr_hz, row.hz))
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Chip(stringResource(R.string.settings_per_app_rr_remove)) {
                    focus.pending.value = SwapExcludedApps.focusAfterRemove(keys, row.packageName) ?: SwapExcludedFocus.ADD
                    model.remove(row.packageName)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.padding(horizontal = 12.dp).focusRequester(focus.add)) {
            AccentButton(stringResource(R.string.settings_per_app_rr_add), onClick = model::openPicker)
        }
    }
}

/** Picks an app for a new rule. Apps that already have one aren't offered. B or Back returns to Add an app. */
@Composable
internal fun PerAppRefreshPicker(ui: PerAppRefreshUi, model: PerAppRefreshModel, focus: SwapExcludedFocus) {
    val close = {
        focus.pending.value = SwapExcludedFocus.ADD
        model.closePicker()
    }
    BackHandler(onBack = close)
    SearchableAppPicker(
        title = stringResource(R.string.settings_per_app_rr_picker_title),
        searchHint = stringResource(R.string.settings_per_app_rr_search),
        emptyText = stringResource(R.string.settings_per_app_rr_picker_empty),
        query = ui.query,
        onQuery = model::setQuery,
        apps = ui.pickerApps,
        packageOf = { it.packageName },
        labelOf = { it.label },
        onPick = model::pick,
        onClose = close,
    )
}

/**
 * Picks the rate for one app, 60 or 120 Hz. Picking saves and returns to the app's row; B or Back returns without
 * saving (to the row, or to Add an app for a new one).
 */
@Composable
internal fun PerAppRefreshChooserView(ui: PerAppRefreshUi, model: PerAppRefreshModel, focus: SwapExcludedFocus) {
    val c = ui.chooser ?: return
    val close = {
        focus.pending.value = if (c.isNew) SwapExcludedFocus.ADD else c.packageName
        model.closeChooser()
    }
    BackHandler(onBack = close)
    val firstFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        runCatching { firstFocus.requestFocus() }
    }
    val selected = ui.rows.firstOrNull { it.packageName == c.packageName }?.hz
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(c.packageName)
        Spacer(Modifier.width(12.dp))
        Text(c.label, color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        AccentButton(stringResource(R.string.settings_back), onClick = close)
    }
    CardDesc(stringResource(R.string.settings_per_app_rr_chooser_desc))
    Card {
        // Focus starts on the rate the app has now, else the first one.
        val start = RefreshRates.RATES.indexOf(selected).coerceAtLeast(0)
        RefreshRates.RATES.forEachIndexed { i, hz ->
            Box(if (i == start) Modifier.focusRequester(firstFocus) else Modifier) {
                RadioRow(stringResource(R.string.settings_per_app_rr_hz, hz), hz == selected) {
                    focus.pending.value = c.packageName
                    model.choose(hz)
                }
            }
        }
    }
}
