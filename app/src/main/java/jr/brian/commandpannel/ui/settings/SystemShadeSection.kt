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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import jr.brian.commandpannel.R
import jr.brian.commandpannel.ui.theme.tccTextStyle

/** Test tag on the section's main card (the tour spotlights it as [TourSpot.SYSTEM_SHADE_SECTION]). */
internal const val SYSTEM_SHADE_CARD_TAG = "system_shade_card"

/** How dim Notifications and Media are while the main switch is off. */
private const val DIMMED_ALPHA = 0.4f

/**
 * Extras → System Shade (#118): the main switch for the panel's System Shade page, what the page shows, and the
 * notification access it needs. It sits in the settings pane, which already scrolls focus in through
 * `PaddedBringIntoView`. Dimmed rows stay focusable, so turning the main switch off never drops gamepad focus.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemShadeSection(vm: SettingsViewModel) {
    val model = vm.systemShade
    val ui by model.state.collectAsState()
    LaunchedEffect(Unit) { model.refreshAccess() }

    Card(Modifier.tourTarget(TourSpot.SYSTEM_SHADE_SECTION).testTag(SYSTEM_SHADE_CARD_TAG)) {
        CardTitle(stringResource(R.string.settings_system_shade_title))
        CardDesc(stringResource(R.string.settings_system_shade_desc))
        Spacer(Modifier.height(6.dp))
        SwitchRow(
            stringResource(R.string.settings_system_shade_switch_title),
            stringResource(R.string.settings_system_shade_switch_desc),
            ui.enabled,
            model::setEnabled,
        )
        DimmableSwitchRow(
            stringResource(R.string.settings_system_shade_notifications_title),
            stringResource(R.string.settings_system_shade_notifications_desc),
            ui.notifications, active = ui.subSwitchesActive, onChange = model::setNotifications,
        )
        DimmableSwitchRow(
            stringResource(R.string.settings_system_shade_media_title),
            stringResource(R.string.settings_system_shade_media_desc),
            ui.media, active = ui.subSwitchesActive, onChange = model::setMedia,
        )
        if (!ui.subSwitchesActive) {
            InfoLine(stringResource(R.string.settings_system_shade_off_note), tone = p.textTertiary)
        }
    }

    if (ui.accessCardShown) {
        SectionHeader(stringResource(R.string.settings_system_shade_access_header))
        Card {
            Text(
                accessText(ui.access),
                color = if (ui.access == SystemShadeAccess.GRANTED) p.accent else p.textSecondary,
                fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = tccTextStyle(),
            )
            CardDesc(stringResource(R.string.settings_system_shade_access_desc))
            if (ui.canGrantWithRoot || ui.canOpenSystemScreen) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    Modifier.padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (ui.canGrantWithRoot) {
                        AccentButton(
                            stringResource(if (ui.granting) R.string.settings_system_shade_granting else R.string.settings_system_shade_grant_root),
                            onClick = model::grantWithRoot,
                        )
                    }
                    if (ui.canOpenSystemScreen) {
                        AccentButton(stringResource(R.string.settings_system_shade_open_access), onClick = model::openAccessSettings)
                    }
                }
            }
            ui.messageRes?.let { Spacer(Modifier.height(6.dp)); InfoLine(stringResource(it)) }
        }
    }
}

@Composable
private fun accessText(access: SystemShadeAccess): String = stringResource(
    when (access) {
        SystemShadeAccess.CHECKING -> R.string.settings_system_shade_access_checking
        SystemShadeAccess.GRANTED -> R.string.settings_system_shade_access_granted
        SystemShadeAccess.MISSING, SystemShadeAccess.NO_ROOT -> R.string.settings_system_shade_access_missing
    },
)

/**
 * A [SwitchRow] that's dimmed and does nothing while [active] is false. It stays focusable, so the D-pad can still
 * pass over it and focus never drops when it goes inactive under the cursor.
 */
@Composable
private fun DimmableSwitchRow(title: String, description: String, checked: Boolean, active: Boolean, onChange: (Boolean) -> Unit) {
    val change: (Boolean) -> Unit = { if (active) onChange(it) }
    FocusRow(selected = false, onClick = { change(!checked) }) {
        Column(
            Modifier.weight(1f).alpha(if (active) 1f else DIMMED_ALPHA),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(title, color = p.textPrimary, fontSize = 15.sp, style = tccTextStyle())
            CardDesc(description)
        }
        Spacer(Modifier.width(16.dp))
        Box(Modifier.alpha(if (active) 1f else DIMMED_ALPHA)) {
            AccentSwitch(checked, change)
        }
    }
}
