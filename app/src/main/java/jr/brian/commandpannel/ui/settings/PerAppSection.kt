package jr.brian.commandpannel.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * Extras → Per-app (#160): every rule that follows the app in focus, one card each. Per-app keyboard (#157) is the
 * first; per-app refresh rate goes under it. A card's picker or chooser replaces the whole section while open, so the
 * other cards hide with the rest.
 */
@Composable
internal fun PerAppSection(vm: SettingsViewModel) {
    val keyboard by vm.perAppKeyboard.state.collectAsState()
    val keyboardFocus = rememberSwapExcludedFocus()
    DisposableEffect(Unit) {
        vm.perAppKeyboard.refresh()
        onDispose { vm.perAppKeyboard.closeSubViews() }
    }
    when {
        keyboard.pickerOpen -> PerAppKeyboardPicker(keyboard, vm.perAppKeyboard, keyboardFocus)
        keyboard.chooser != null -> PerAppKeyboardChooserView(keyboard, vm.perAppKeyboard, keyboardFocus)
        else -> {
            PerAppKeyboardCard(keyboard, vm.perAppKeyboard, keyboardFocus)
            // Per-app refresh rate's card goes here.
        }
    }
}
