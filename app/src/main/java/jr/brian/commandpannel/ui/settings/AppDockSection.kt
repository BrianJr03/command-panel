package jr.brian.commandpannel.ui.settings

import android.content.ComponentName
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.AppDock
import jr.brian.commandpannel.ui.components.TileIcon
import jr.brian.commandpannel.ui.components.painter
import jr.brian.commandpannel.ui.theme.tccTextStyle

/*
 * Panel → Nav Bar → App dock (#104): the "Swipe to app dock" switch, the slots and the app picker. Set apps are an
 * order list like Button Order (same [ReorderListState] and rows): drag the handle or long-press to reorder; with a
 * controller, A on the handle picks the app up, the D-pad moves it, A drops it. A or a tap on the row opens the picker
 * to replace the app. Empty slots follow as "Empty slot" rows. The picker replaces the Nav Bar section while open; B or
 * Back returns to the slot it was opened from. The pane already scrolls focus in through `PaddedBringIntoView`.
 */

/** Where focus goes next: a set app's row by [key], else the empty slot row at [index]. */
internal data class DockTarget(val key: String?, val index: Int)

/** The slot rows' focus requesters, and where focus goes next (after a clear or the picker closing). */
internal class AppDockFocus {
    private val apps = mutableMapOf<String, FocusRequester>()
    private val empty = mutableMapOf<Int, FocusRequester>()
    val pending: MutableState<DockTarget?> = mutableStateOf(null)

    fun app(key: String): FocusRequester = apps.getOrPut(key) { FocusRequester() }
    fun empty(index: Int): FocusRequester = empty.getOrPut(index) { FocusRequester() }
    fun of(t: DockTarget): FocusRequester = t.key?.let(::app) ?: empty(t.index)

    /** Slot [index] in [keys]: its app's row, or the empty row there. */
    fun slot(keys: List<String>, index: Int) = DockTarget(keys.getOrNull(index), index)
}

@Composable
internal fun rememberAppDockFocus(): AppDockFocus = remember { AppDockFocus() }

/** The App dock card: the switch, its note, and the slots while the dock is on. */
@Composable
internal fun AppDockCard(ui: AppDockUi, model: AppDockModel, focus: AppDockFocus, scroll: ScrollState, viewport: () -> Rect) {
    val pending = focus.pending.value
    LaunchedEffect(pending) {
        val target = pending ?: return@LaunchedEffect
        repeat(2) { withFrameNanos { } }
        runCatching { focus.of(target).requestFocus() }
        focus.pending.value = null
    }
    val keys = ui.keys
    val labels = ui.slots.associate { it.key to it.label }
    val scope = rememberCoroutineScope()
    val reorder = remember(scroll) { ReorderListState(keys, scope, scroll, viewport) }
    // The saved order updates on drop.
    reorder.onCommit = model::reorder
    LaunchedEffect(keys) { reorder.sync(keys) }

    SectionHeader(stringResource(R.string.settings_dock_header), Modifier.tourTarget(TourSpot.APP_DOCK_CARD))
    val isNew = LocalNewBadges.current.state.cardNew(SettingsCategory.NAV_BAR, NewItems.CARD_APP_DOCK)
    val title = stringResource(R.string.settings_dock_switch)
    Card(
        Modifier.tourTarget(TourSpot.APP_DOCK_CARD)
            .newCard(SettingsCategory.NAV_BAR, NewItems.CARD_APP_DOCK).newCornerDot(isNew, p.accent, p.bg)
    ) {
        // In a Box, so the zero-size label (the corner dot, described for TalkBack) adds no gap to the card's column.
        Box {
            SwitchRow(
                title,
                stringResource(R.string.settings_dock_switch_desc),
                ui.enabled,
                model::setEnabled,
            )
            if (isNew) NewBadgeLabel(title)
        }
        // Off hides the slots but keeps the saved apps, so turning it back on brings the same dock back.
        if (!ui.enabled) return@Card
        if (AppDockSlots.showEmptyHint(ui.enabled, keys)) {
            InfoLine(stringResource(R.string.settings_dock_hint_empty), tone = p.textTertiary)
        } else {
            CardDesc(stringResource(R.string.settings_dock_order_desc))
        }
        Spacer(Modifier.height(4.dp))
        OrderList(
            reorder = reorder,
            label = { k -> labels[k] ?: stringResource(R.string.settings_dock_not_installed) },
            leading = { k -> DockIcon(k) },
            onOpen = { k -> keys.indexOf(k).takeIf { it >= 0 }?.let(model::openPicker) },
            trailing = { k ->
                Chip(stringResource(R.string.settings_clear)) {
                    val i = keys.indexOf(k)
                    if (i < 0) return@Chip
                    model.clear(i)
                    // The next app (or an empty slot) takes this row's place.
                    focus.pending.value = focus.slot(AppDockSlots.clear(keys, i), i)
                }
            },
            focusOf = focus::app,
        )
        for (i in keys.size until AppDock.MAX) EmptySlotRow(i, focus) { model.openPicker(i) }
        // Only once there's an app to label (#115).
        if (AppDockSlots.showHideLabels(ui.enabled, keys)) {
            SwitchRow(
                stringResource(R.string.settings_dock_hide_labels),
                stringResource(R.string.settings_dock_hide_labels_desc),
                ui.hideLabels,
                model::setHideLabels,
            )
        }
    }
}

@Composable
private fun DockIcon(key: String) {
    val component = remember(key) { ComponentName.unflattenFromString(key) }
    // An uninstalled app falls back to the stock glyph.
    if (component != null) Image(TileIcon.App(component).painter(), null, Modifier.size(32.dp))
    else Box(Modifier.size(32.dp).clip(controlShape(8.dp)).background(p.surfaceHigh))
}

/** Laid out like an order row (number, icon, text) so the slots line up. */
@Composable
private fun EmptySlotRow(index: Int, focus: AppDockFocus, onOpen: () -> Unit) {
    Box(Modifier.focusRequester(focus.empty(index))) {
        FocusRow(selected = false, onClick = onOpen) {
            Text("${index + 1}", color = p.textTertiary, fontSize = 13.sp, style = tccTextStyle(), modifier = Modifier.width(26.dp))
            Box(Modifier.size(32.dp).clip(controlShape(8.dp)).background(p.surfaceHigh))
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.settings_dock_empty_slot), color = p.textTertiary, fontSize = 15.sp, style = tccTextStyle())
        }
    }
}

/** Picks an app for the open slot. Apps already in the dock aren't offered. B or Back returns to the slot. */
@Composable
internal fun AppDockPicker(ui: AppDockUi, model: AppDockModel, focus: AppDockFocus) {
    val slot = ui.pickerSlot ?: return
    val close = {
        focus.pending.value = focus.slot(ui.keys, slot)
        model.closePicker()
    }
    BackHandler(onBack = close)
    SearchableAppPicker(
        // An empty slot fills the first free one (gaps collapse), so name where the app will land.
        title = stringResource(R.string.settings_dock_picker_title, minOf(slot, ui.slots.size) + 1),
        searchHint = stringResource(R.string.settings_dock_search),
        emptyText = stringResource(R.string.settings_dock_picker_empty),
        query = ui.query,
        onQuery = model::setQuery,
        apps = ui.pickerApps,
        packageOf = { it.packageName },
        labelOf = { it.label },
        onPick = { app ->
            val landed = model.pick(app)
            focus.pending.value = if (landed != null) DockTarget(app.key, landed) else focus.slot(ui.keys, slot)
        },
        onClose = close,
    )
}
