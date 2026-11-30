package jr.brian.commandpannel.ui.settings

import android.content.SharedPreferences
import jr.brian.commandpannel.system.AppDock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDockSlotsTest {
    private val a = "com.a/.Main"
    private val b = "com.b/.Main"
    private val c = "com.c/.Main"
    private val d = "com.d/.Main"
    private val e = "com.e/.Main"
    private val f = "com.f/.Main"

    // ---- set ----

    @Test fun setReplacesASetSlot() = assertEquals(listOf(a, d, c), AppDockSlots.set(listOf(a, b, c), 1, d))

    @Test fun setOnAnEmptySlotAppendsSoGapsCollapse() {
        assertEquals(listOf(a, b), AppDockSlots.set(listOf(a), 4, b))
        assertEquals(listOf(a), AppDockSlots.set(emptyList(), 2, a))
    }

    @Test fun setNeverAddsADuplicate() {
        assertEquals(listOf(a, b), AppDockSlots.set(listOf(a, b), 4, a))
        assertEquals(listOf(a, b), AppDockSlots.set(listOf(a, b), 1, a))
    }

    @Test fun setCapsAtFive() {
        val full = listOf(a, b, c, d, e)
        assertEquals(full, AppDockSlots.set(full, 5, f))
        assertEquals(listOf(a, b, c, d, f), AppDockSlots.set(full, 4, f))
    }

    @Test fun setIgnoresBlankAndNegative() {
        assertEquals(listOf(a), AppDockSlots.set(listOf(a), 1, "  "))
        assertEquals(listOf(a), AppDockSlots.set(listOf(a), -1, b))
    }

    // ---- clear ----

    @Test fun clearRemovesAndCollapses() = assertEquals(listOf(a, c), AppDockSlots.clear(listOf(a, b, c), 1))

    @Test fun clearOutOfRangeIsANoOp() {
        assertEquals(listOf(a), AppDockSlots.clear(listOf(a), 3))
        assertEquals(listOf(a), AppDockSlots.clear(listOf(a), -1))
    }

    // ---- reorder ----

    @Test fun moveToKeepsTheOthersInOrder() {
        val five = listOf(a, b, c, d, e)
        assertEquals(listOf(b, c, d, a, e), AppDockSlots.moveTo(five, 0, 3))
        assertEquals(listOf(e, a, b, c, d), AppDockSlots.moveTo(five, 4, 0))
        assertEquals(listOf(a, c, b, d, e), AppDockSlots.moveTo(five, 1, 2))
    }

    @Test fun moveToOutOfRangeIsANoOpAndStaysCapped() {
        assertEquals(listOf(a, b, c), AppDockSlots.moveTo(listOf(a, b, c), 0, 3))
        assertEquals(listOf(a, b, c), AppDockSlots.moveTo(listOf(a, b, c), -1, 0))
        assertEquals(listOf(b, a, c, d, e), AppDockSlots.moveTo(listOf(a, b, c, d, e, f), 0, 1))
    }

    @Test fun reorderTakesTheDroppedOrder() =
        assertEquals(listOf(c, a, b), AppDockSlots.reorder(listOf(a, b, c), listOf(c, a, b)))

    @Test fun reorderOnlyKeepsDockAppsAndStaysCapped() {
        // A stranger or a duplicate in the dropped order is ignored; a dock app it left out goes to the end.
        assertEquals(listOf(b, a, c), AppDockSlots.reorder(listOf(a, b, c), listOf(b, f, b, a)))
        assertEquals(5, AppDockSlots.reorder(listOf(a, b, c, d, e), listOf(e, d, c, b, a, f)).size)
    }

    @Test fun pickedIndexIsTheLandingSlot() {
        assertEquals(1, AppDockSlots.pickedIndex(listOf(a, b), 4))
        assertEquals(0, AppDockSlots.pickedIndex(listOf(b, c), 0))
    }

    @Test fun normalizeDropsBlankAndDuplicatesAndCaps() =
        assertEquals(listOf(a, b, c, d, e), AppDockSlots.normalize(listOf(a, " ", b, a, c, d, e, f)))

    // ---- picker ----

    private val installed = listOf(
        DockPickerApp(c, "com.c", "Chrome"),
        DockPickerApp(a, "com.a", "Alpha"),
        DockPickerApp(b, "com.b", "Beta"),
        DockPickerApp(a, "com.a", "Alpha"),
    )

    @Test fun pickableLeavesOutDockAppsAndSortsByLabel() =
        assertEquals(listOf("Alpha", "Chrome"), AppDockSlots.pickable(installed, listOf(b), "").map { it.label })

    @Test fun pickableMatchesLabelOrPackageAnyCase() {
        assertEquals(listOf("Beta"), AppDockSlots.pickable(installed, emptyList(), "  BE ").map { it.label })
        assertEquals(listOf("Chrome"), AppDockSlots.pickable(installed, emptyList(), "com.c").map { it.label })
        assertTrue(AppDockSlots.pickable(installed, listOf(a, b, c), "").isEmpty())
    }

    @Test fun emptyHintOnlyWhileOnWithNoApps() {
        assertTrue(AppDockSlots.showEmptyHint(true, emptyList()))
        assertFalse(AppDockSlots.showEmptyHint(true, listOf(a)))
        assertFalse(AppDockSlots.showEmptyHint(false, emptyList()))
    }

    @Test fun hideLabelsOnlyOnceAnAppIsSet() {
        assertFalse(AppDockSlots.showHideLabels(true, emptyList()))
        assertTrue(AppDockSlots.showHideLabels(true, listOf(a)))
        assertFalse(AppDockSlots.showHideLabels(false, listOf(a)))
    }

    @Test fun launchOptionsShowForQuickLaunchOrADockWithApps() {
        assertTrue(AppDockSlots.showLaunchOptions(quickLaunchSet = true, dockEnabled = false, dockKeys = emptyList()))
        assertTrue(AppDockSlots.showLaunchOptions(quickLaunchSet = false, dockEnabled = true, dockKeys = listOf(a)))
        assertFalse(AppDockSlots.showLaunchOptions(quickLaunchSet = false, dockEnabled = true, dockKeys = emptyList()))
        // A dock that's off keeps its apps but doesn't launch them.
        assertFalse(AppDockSlots.showLaunchOptions(quickLaunchSet = false, dockEnabled = false, dockKeys = listOf(a)))
    }

    // ---- toggle ----

    @Test fun turningTheDockOffAndOnKeepsTheApps() {
        val prefs = FakePrefs()
        val csv = "$a,$b,$c"
        prefs.edit().putString(AppDock.PREF_APPS, csv).apply()
        val store = AppDockStore(prefs)
        assertFalse(store.enabled())
        store.setEnabled(true)
        store.setEnabled(false)
        assertFalse(store.enabled())
        assertEquals(csv, prefs.getString(AppDock.PREF_APPS, null))
        store.setEnabled(true)
        assertTrue(store.enabled())
        assertEquals(csv, prefs.getString(AppDock.PREF_APPS, null))
    }

    @Test fun hideLabelsIsSavedAndTheDockSwitchLeavesIt() {
        val store = AppDockStore(FakePrefs())
        assertFalse(store.hideLabels())
        store.setHideLabels(true)
        store.setEnabled(true)
        store.setEnabled(false)
        assertTrue(store.hideLabels())
        store.setHideLabels(false)
        assertFalse(store.hideLabels())
    }

    /** An in-memory [SharedPreferences] for the store test. */
    private class FakePrefs : SharedPreferences {
        val map = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = map
        override fun getString(key: String, defValue: String?) = map[key] as String? ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?) = map[key] as MutableSet<String>? ?: defValues
        override fun getInt(key: String, defValue: Int) = map[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long) = map[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float) = map[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean) = map[key] as Boolean? ?: defValue
        override fun contains(key: String) = key in map
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            override fun putString(key: String, value: String?) = also { map[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?) = also { map[key] = values }
            override fun putInt(key: String, value: Int) = also { map[key] = value }
            override fun putLong(key: String, value: Long) = also { map[key] = value }
            override fun putFloat(key: String, value: Float) = also { map[key] = value }
            override fun putBoolean(key: String, value: Boolean) = also { map[key] = value }
            override fun remove(key: String) = also { map.remove(key) }
            override fun clear() = also { map.clear() }
            override fun commit() = true
            override fun apply() = Unit
        }
    }
}
