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
import jr.brian.commandpannel.ui.theme.tccTextStyle

/*
 * Extras → Per-app → Per-app keyboard (#157, #160): the card, its app picker and its keyboard chooser. The picker and the
 * chooser replace the Per-app section while open (like Swap Screens' picker); B or Back returns to the row or to
 * Add an app. The focus requesters are [SwapExcludedFocus]'s (a row per package, and Add). The pane already scrolls
 * focus in through `PaddedBringIntoView`.
 */

/** The card: what it does, the master switch, the rules (tap to change the keyboard, Remove) and Add an app. */
@Composable
internal fun PerAppKeyboardCard(ui: PerAppKeyboardUi, model: PerAppKeyboardModel, focus: SwapExcludedFocus) {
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
    SectionHeader(stringResource(R.string.settings_per_app_kb_header), Modifier.tourTarget(TourSpot.PER_APP_KEYBOARD))
    Card(Modifier.tourTarget(TourSpot.PER_APP_KEYBOARD)) {
        CardTitle(stringResource(R.string.settings_per_app_kb_title))
        CardDesc(stringResource(R.string.settings_per_app_kb_desc))
        when {
            !ui.canWrite -> InfoLine(stringResource(R.string.settings_per_app_kb_no_permission), tone = p.textPrimary)
            ui.loaded && ui.keyboards.size < 2 -> InfoLine(stringResource(R.string.settings_per_app_kb_one_keyboard), tone = p.textPrimary)
        }
        Spacer(Modifier.height(4.dp))
        // The Keyboard switcher tile's gear lands on this switch (#158).
        Box(Modifier.jumpTarget(TourSpot.PER_APP_KEYBOARD)) {
            SwitchRow(
                stringResource(R.string.settings_per_app_kb_switch),
                stringResource(R.string.settings_per_app_kb_switch_desc),
                ui.enabled,
                model::setEnabled,
            )
        }
        Spacer(Modifier.height(4.dp))
        if (ui.rows.isEmpty()) InfoLine(stringResource(R.string.settings_per_app_kb_empty), tone = p.textTertiary)
        val keys = ui.rows.map { it.packageName }
        for (row in ui.rows) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).focusRequester(focus.row(row.packageName))) {
                    FocusRow(selected = false, onClick = { model.edit(row) }) {
                        AppIcon(row.packageName)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(row.appLabel ?: row.packageName, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
                            when {
                                row.imeLabel != null -> CardDesc(row.imeLabel)
                                ui.loaded -> InfoLine(stringResource(R.string.settings_per_app_kb_not_installed), tone = p.textTertiary)
                            }
                        }
                    }
                }
                Spacer(Modifier.width(8.dp))
                Chip(stringResource(R.string.settings_per_app_kb_remove)) {
                    focus.pending.value = SwapExcludedApps.focusAfterRemove(keys, row.packageName) ?: SwapExcludedFocus.ADD
                    model.remove(row.packageName)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.padding(horizontal = 12.dp).focusRequester(focus.add)) {
            AccentButton(stringResource(R.string.settings_per_app_kb_add), onClick = model::openPicker)
        }
    }
}

/** Picks an app for a new rule. Apps that already have one aren't offered. B or Back returns to Add an app. */
@Composable
internal fun PerAppKeyboardPicker(ui: PerAppKeyboardUi, model: PerAppKeyboardModel, focus: SwapExcludedFocus) {
    val close = {
        focus.pending.value = SwapExcludedFocus.ADD
        model.closePicker()
    }
    BackHandler(onBack = close)
    SearchableAppPicker(
        title = stringResource(R.string.settings_per_app_kb_picker_title),
        searchHint = stringResource(R.string.settings_per_app_kb_search),
        emptyText = stringResource(R.string.settings_per_app_kb_picker_empty),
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
 * Picks the keyboard for one app, from the enabled ones. Picking saves and returns to the app's row; B or Back
 * returns without saving (to the row, or to Add an app for a new one).
 */
@Composable
internal fun PerAppKeyboardChooserView(ui: PerAppKeyboardUi, model: PerAppKeyboardModel, focus: SwapExcludedFocus) {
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
    val selected = ui.rows.firstOrNull { it.packageName == c.packageName }?.imeId
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(c.packageName)
        Spacer(Modifier.width(12.dp))
        Text(c.label, color = p.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        AccentButton(stringResource(R.string.settings_back), onClick = close)
    }
    CardDesc(stringResource(R.string.settings_per_app_kb_chooser_desc))
    Card {
        if (ui.keyboards.isEmpty()) InfoLine(stringResource(R.string.settings_per_app_kb_chooser_empty), tone = p.textTertiary)
        // Focus starts on the keyboard the app has now, else the first one.
        val start = ui.keyboards.indexOfFirst { it.id == selected }.coerceAtLeast(0)
        ui.keyboards.forEachIndexed { i, ime ->
            Box(if (i == start) Modifier.focusRequester(firstFocus) else Modifier) {
                RadioRow(ime.label, ime.id == selected) {
                    focus.pending.value = c.packageName
                    model.choose(ime.id)
                }
            }
        }
    }
}
