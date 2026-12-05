package jr.brian.commandpannel.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.theme.tccTextStyle

/*
 * General → Swap Screens (#144): the card listing the apps Swap Screens leaves alone, and its app picker. The picker
 * replaces the General section while open (like App dock's); B or Back returns to the card. The pane already scrolls
 * focus in through `PaddedBringIntoView`, so the first and last rows aren't clipped.
 */

/** Each row's Remove chip and the Add button's focus requesters, and where focus goes next (a row's package, or [ADD]). */
internal class SwapExcludedFocus {
    private val rows = mutableMapOf<String, FocusRequester>()
    val add = FocusRequester()
    val pending: MutableState<String?> = mutableStateOf(null)

    fun row(pkg: String): FocusRequester = rows.getOrPut(pkg) { FocusRequester() }
    fun of(target: String): FocusRequester = if (target == ADD) add else row(target)

    companion object {
        const val ADD = ""
    }
}

@Composable
internal fun rememberSwapExcludedFocus(): SwapExcludedFocus = remember { SwapExcludedFocus() }

/**
 * The card: what it's for, links that jump to the Swap Screens tile and Screen mode button switches, the excluded apps
 * with Remove, and Add an app.
 */
@Composable
internal fun SwapExcludedCard(
    ui: SwapExcludedUi,
    model: SwapExcludedModel,
    focus: SwapExcludedFocus,
    onJump: (PaneJump) -> Unit,
) {
    val pending = focus.pending.value
    LaunchedEffect(pending, ui.rows) {
        val target = pending ?: return@LaunchedEffect
        // A picked app's row shows up once saved; until then (or if it never does) Add keeps focus.
        if (target != SwapExcludedFocus.ADD && ui.rows.none { it.packageName == target }) {
            focus.pending.value = SwapExcludedFocus.ADD
            return@LaunchedEffect
        }
        repeat(2) { withFrameNanos { } }
        if (runCatching { focus.of(target).requestFocus() }.isFailure) runCatching { focus.add.requestFocus() }
        focus.pending.value = null
    }
    SectionHeader(stringResource(R.string.settings_swap_excluded_header), Modifier.tourTarget(TourSpot.SWAP_SCREENS_EXCLUDED))
    Card(Modifier.tourTarget(TourSpot.SWAP_SCREENS_EXCLUDED)) {
        CardTitle(stringResource(R.string.settings_swap_excluded_title))
        CardDesc(stringResource(R.string.settings_swap_excluded_desc))
        Spacer(Modifier.height(4.dp))
        CardDesc(stringResource(R.string.settings_swap_screens_where))
        // The Swap Screens tile's gear lands on its first link (#158).
        Box(Modifier.jumpTarget(TourSpot.SWAP_SCREENS_EXCLUDED)) {
            FocusRow(selected = false, onClick = { onJump(PaneJump(SettingsCategory.QUICK_TOGGLES, TourSpot.SWAP_SCREENS_TILE)) }) {
                Text(stringResource(R.string.settings_swap_screens_tile_link), color = p.textSecondary, fontSize = 13.sp, style = tccTextStyle())
            }
        }
        FocusRow(selected = false, onClick = { onJump(PaneJump(SettingsCategory.NAV_BAR, TourSpot.SWAP_SCREENS_NAV_BUTTON)) }) {
            Text(stringResource(R.string.settings_swap_screens_nav_link), color = p.textSecondary, fontSize = 13.sp, style = tccTextStyle())
        }
        Spacer(Modifier.height(4.dp))
        if (ui.rows.isEmpty()) {
            InfoLine(stringResource(R.string.settings_swap_excluded_empty), tone = p.textTertiary)
        }
        val keys = ui.rows.map { it.packageName }
        for (row in ui.rows) {
            // The row has nothing to open, so its Remove chip is the focus stop (laid out like a FocusRow's content).
            Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(row.packageName)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(row.label ?: row.packageName, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
                    if (ui.loaded && !row.installed) {
                        InfoLine(stringResource(R.string.settings_swap_excluded_not_installed), tone = p.textTertiary)
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(Modifier.focusRequester(focus.row(row.packageName))) {
                    Chip(stringResource(R.string.settings_swap_excluded_remove)) {
                        focus.pending.value = SwapExcludedApps.focusAfterRemove(keys, row.packageName) ?: SwapExcludedFocus.ADD
                        model.remove(row.packageName)
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.padding(horizontal = 12.dp).focusRequester(focus.add)) {
            AccentButton(stringResource(R.string.settings_swap_excluded_add), onClick = model::openPicker)
        }
    }
}

/** Picks an app to leave alone. Apps already in the list aren't offered. B or Back returns to Add an app. */
@Composable
internal fun SwapExcludedPicker(ui: SwapExcludedUi, model: SwapExcludedModel, focus: SwapExcludedFocus) {
    if (!ui.pickerOpen) return
    val close = {
        focus.pending.value = SwapExcludedFocus.ADD
        model.closePicker()
    }
    BackHandler(onBack = close)
    SearchableAppPicker(
        title = stringResource(R.string.settings_swap_excluded_picker_title),
        searchHint = stringResource(R.string.settings_swap_excluded_search),
        emptyText = stringResource(R.string.settings_swap_excluded_picker_empty),
        query = ui.query,
        onQuery = model::setQuery,
        apps = ui.pickerApps,
        packageOf = { it.packageName },
        labelOf = { it.label },
        onPick = { app ->
            focus.pending.value = app.packageName
            model.pick(app)
        },
        onClose = close,
    )
}
