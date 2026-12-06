package jr.brian.commandpannel.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {

    @Test
    fun encodeDecodeRoundTripsExportedKeys() {
        val prefs = mapOf(
            "replace_stock_assistant" to true,
            "qs_enabled_tiles" to "focus_lock,wifi",
            "quick_launch_display" to 4,
            "overlay_look" to "AURORA_GLASS",
            "companion_follow_look" to true,
            TelemetryMonitor.PREF_TASK_FPS to true,
            "ignored_key" to "should not survive",   // not in the allow-list
        )
        val json = SettingsBackup.encode(prefs, "1.0")
        val decoded = SettingsBackup.decode(json)!!
        assertEquals(true, decoded["replace_stock_assistant"])
        assertEquals("focus_lock,wifi", decoded["qs_enabled_tiles"])
        assertEquals(4, decoded["quick_launch_display"])
        assertEquals("AURORA_GLASS", decoded["overlay_look"])
        assertEquals(true, decoded["companion_follow_look"])
        assertEquals(true, decoded[TelemetryMonitor.PREF_TASK_FPS])
        assertTrue("ignored_key" !in decoded)
    }

    @Test
    fun decodeRejectsForeignOrNewerBackups() {
        assertNull(SettingsBackup.decode("""{"format":"something-else","prefs":{}}"""))
        assertNull(SettingsBackup.decode("""{"format":"command-panel-backup","schemaVersion":99,"prefs":{}}"""))
        assertNull(SettingsBackup.decode("not json"))
    }

    @Test
    fun railGroupOrdersAreBackedUp() {
        val prefs = mapOf(
            "rail_order" to "general,diagnostics",
            "rail_group_order" to "advanced,panel,look,extras",
            "rail_sections_look" to "themes,appearance",
        )
        val decoded = SettingsBackup.decode(SettingsBackup.encode(prefs, "1.0"))!!
        assertEquals(prefs, decoded)
    }

    @Test
    fun appDockIsBackedUp() {
        val prefs = mapOf(
            AppDock.PREF_ENABLED to true, AppDock.PREF_APPS to "com.a/.Main,com.b/com.b.Home",
            AppDock.PREF_HIDE_LABELS to true, "nav_bar_hide_labels" to true,
        )
        assertEquals(prefs, SettingsBackup.decode(SettingsBackup.encode(prefs, "1.0")))
    }

    @Test
    fun swapScreensExcludedAppsAreBackedUpAsAStringSet() {
        val prefs = mapOf("swap_screens_excluded" to setOf("org.ppsspp.ppsspp", "com.example.game"))
        val json = SettingsBackup.encode(prefs, "1.0")
        assertTrue(json.contains("\"stringSet\""))
        assertEquals(prefs, SettingsBackup.decode(json))
        // An empty set round-trips as empty, not missing.
        val empty = mapOf("swap_screens_excluded" to emptySet<String>())
        assertEquals(empty, SettingsBackup.decode(SettingsBackup.encode(empty, "1.0")))
    }

    @Test
    fun perAppKeyboardRulesAreBackedUpButNotTheRestoreState() {
        val rules = ImeRulesPrefs.encodeRules(mapOf("com.android.settings" to "org.futo.inputmethod.latin/.LatinIME"))
        val kept = mapOf(ImeRulesPrefs.ENABLED to true, ImeRulesPrefs.RULES to rules)
        val prefs = kept + mapOf(ImeRulesPrefs.RESTORE_POINT to "a/.A", ImeRulesPrefs.LAST_SET to "b/.B")
        assertEquals(kept, SettingsBackup.decode(SettingsBackup.encode(prefs, "1.0")))
    }

    @Test
    fun perAppRefreshRulesAreBackedUpButNotTheRestoreState() {
        val rules = PerAppRefreshPrefs.encodeRules(mapOf("com.android.settings" to 60))
        val kept = mapOf(PerAppRefreshPrefs.ENABLED to true, PerAppRefreshPrefs.RULES to rules)
        val prefs = kept + mapOf(PerAppRefreshPrefs.RESTORE_POINT to "60:120", PerAppRefreshPrefs.LAST_SET to "60:60")
        assertEquals(kept, SettingsBackup.decode(SettingsBackup.encode(prefs, "1.0")))
    }

    @Test
    fun onlyNamesExportWritesAreBackups() {
        assertTrue(SettingsBackup.isBackupName("command-panel-backup-20261121-134500.json"))
        // Planted files in the shared folder: shell metacharacters, spaces, other names, paths.
        assertFalse(SettingsBackup.isBackupName("x;reboot;.json"))
        assertFalse(SettingsBackup.isBackupName("command-panel-backup-20261121-134500.json;id"))
        assertFalse(SettingsBackup.isBackupName("command-panel-backup-\$(id)-134500.json"))
        assertFalse(SettingsBackup.isBackupName("command-panel-backup-20261121-134500 .json"))
        assertFalse(SettingsBackup.isBackupName("../command-panel-backup-20261121-134500.json"))
        assertFalse(SettingsBackup.isBackupName("notes.json"))
    }

    @Test
    fun listingSkipsPlantedNamesAndKeepsOrder() {
        val ls = """
            x;rm -rf sdcard;.json
            command-panel-backup-20261121-134500.json
            evil `id`.json
            command-panel-backup-20261001-090000.json
        """.trimIndent()
        assertEquals(
            listOf("command-panel-backup-20261121-134500.json", "command-panel-backup-20261001-090000.json"),
            SettingsBackup.names(ls),
        )
    }
}
