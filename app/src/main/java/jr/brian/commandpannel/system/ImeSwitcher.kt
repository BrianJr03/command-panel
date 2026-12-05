package jr.brian.commandpannel.system

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import android.util.Log
import android.view.inputmethod.InputMethodManager
import androidx.annotation.StringRes
import jr.brian.commandpannel.R

/**
 * Switches the system keyboard (#156): the Keyboard Switcher tile's press, and later per-app rules. Writes
 * `Settings.Secure.DEFAULT_INPUT_METHOD`, which needs WRITE_SECURE_SETTINGS (PermissionGranter grants it at startup).
 * The ordering rules live in [ImeOrder] so they're unit tested.
 */
class ImeSwitcher(private val context: Context) {

    /** An enabled keyboard: its id (`package/class`, as the setting stores it) and its display name. */
    data class Ime(val id: String, val label: String)

    /** Why a switch can't happen. */
    enum class Refusal(val logName: String, @StringRes val messageRes: Int) {
        NO_PERMISSION("no_permission", R.string.msg_ime_switch_no_permission),
        ONE_KEYBOARD("one_keyboard", R.string.msg_ime_switch_one_keyboard),
    }

    private val resolver get() = context.contentResolver

    /** The enabled keyboards, in the order Android's settings list them. */
    fun list(): List<Ime> {
        val imm = context.getSystemService(InputMethodManager::class.java) ?: return emptyList()
        val infos = runCatching { imm.enabledInputMethodList }.getOrDefault(emptyList())
        val byId = infos.associateBy { it.id }
        val pm = context.packageManager
        val enabledSetting = Settings.Secure.getString(resolver, Settings.Secure.ENABLED_INPUT_METHODS)
        return ImeOrder.order(enabledSetting, infos.map { it.id }).mapNotNull { id ->
            val info = byId[id] ?: return@mapNotNull null
            Ime(id, runCatching { info.loadLabel(pm).toString() }.getOrDefault(info.packageName))
        }
    }

    /** The current keyboard's id, or null when none is set. */
    fun current(): String? = Settings.Secure.getString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.takeIf { it.isNotBlank() }

    fun canWrite(): Boolean =
        context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Why a switch can't happen right now with [enabled] keyboards, or null when it can. */
    fun refusal(enabled: List<Ime> = list()): Refusal? = ImeOrder.refusal(canWrite(), enabled.size)

    /** Makes [id] the system keyboard. Returns whether the setting took it. */
    fun set(id: String): Boolean {
        val ok = runCatching { Settings.Secure.putString(resolver, Settings.Secure.DEFAULT_INPUT_METHOD, id) }
            .onFailure { Log.w(TAG, "couldn't set the keyboard to $id", it) }
            .getOrDefault(false)
        Log.i(TAG, "set: $id ok=$ok")
        return ok
    }

    /** Switches to the keyboard after the current one. Returns the keyboard it switched to, or null when it didn't. */
    fun next(): Ime? {
        val enabled = list()
        if (refusal(enabled) != null) return null
        val target = ImeOrder.next(enabled.map { it.id }, current()) ?: return null
        return enabled.firstOrNull { it.id == target }?.takeIf { set(it.id) }
    }

    companion object {
        private const val TAG = "ImeSwitcher"
    }
}

/** The pure ordering rules behind [ImeSwitcher]. No Android dependencies, so it's unit tested. */
object ImeOrder {

    /**
     * The enabled keyboards in the setting's order. [enabledSetting] is `Settings.Secure.ENABLED_INPUT_METHODS`
     * (`id;subtype:id2;...`); [available] is what Android reports as enabled and installed. An id in the setting
     * that isn't [available] (uninstalled) is skipped; one [available] lists but the setting doesn't (a system
     * keyboard enabled implicitly) goes at the end.
     */
    fun order(enabledSetting: String?, available: List<String>): List<String> {
        val parsed = enabledSetting.orEmpty().split(':')
            .map { it.substringBefore(';').trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val known = available.toSet()
        val ordered = parsed.filter { it in known }
        return ordered + available.distinct().filter { it !in ordered }
    }

    /**
     * The keyboard after [current] in [enabled], wrapping around. A [current] that isn't in the list (unset, or
     * disabled since) goes to the first one. Null when there's nothing else to switch to.
     */
    fun next(enabled: List<String>, current: String?): String? {
        if (enabled.isEmpty()) return null
        val index = enabled.indexOf(current)
        if (index < 0) return enabled.first()
        if (enabled.size < 2) return null
        return enabled[(index + 1) % enabled.size]
    }

    /** Why a switch can't happen, or null when it can: no permission first, then fewer than two keyboards. */
    fun refusal(canWrite: Boolean, enabledCount: Int): ImeSwitcher.Refusal? = when {
        !canWrite -> ImeSwitcher.Refusal.NO_PERMISSION
        enabledCount < 2 -> ImeSwitcher.Refusal.ONE_KEYBOARD
        else -> null
    }
}
