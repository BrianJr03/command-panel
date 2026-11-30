package jr.brian.commandpannel.ui.settings

import android.content.SharedPreferences
import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.SystemShadePrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import jr.brian.commandpannel.system.ShadeAccess
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the System Shade section (#118): its switches, the dimmed sub-switches and the access card. */
class SystemShadeSectionTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val resumed = MutableStateFlow(false)

    @After
    fun tearDown() = scope.cancel()

    private class FakeAccess(var state: SystemShadeAccess, var grantWorks: Boolean = true) : SystemShadeAccessSource {
        var reads = 0
        var grants = 0
        val live = MutableSharedFlow<SystemShadeAccess>(extraBufferCapacity = 8)
        override val updates: Flow<SystemShadeAccess> get() = live
        override suspend fun read(): SystemShadeAccess { reads++; return state }
        override suspend fun grant(): Boolean {
            grants++
            if (grantWorks) state = SystemShadeAccess.GRANTED
            return grantWorks
        }
    }

    private fun model(
        prefs: FakePrefs = FakePrefs(),
        access: FakeAccess = FakeAccess(SystemShadeAccess.MISSING),
        opens: Boolean = true,
        onOpen: () -> Unit = {},
    ) = SystemShadeSectionModel(
        prefs, scope, access, io = Dispatchers.Unconfined, resumed = resumed,
        openSystemScreen = { onOpen(); opens },
    )

    // ---- prefs ----

    @Test
    fun `nothing saved is off, with Notifications and Media on`() {
        val s = model().state.value
        assertFalse(s.enabled)
        assertTrue(s.notifications)
        assertTrue(s.media)
        assertEquals(SystemShadeSwitches.Values(false, true, true), SystemShadeSwitches.read { _, d -> d })
    }

    @Test
    fun `saved values are read back`() {
        val prefs = FakePrefs().apply {
            map[SystemShadePrefs.ENABLED] = true
            map[SystemShadePrefs.NOTIFICATIONS] = false
            map[SystemShadePrefs.MEDIA] = true
        }
        val s = model(prefs).state.value
        assertTrue(s.enabled)
        assertFalse(s.notifications)
        assertTrue(s.media)
    }

    @Test
    fun `the main switch saves the pref and turns the whole feature on and off`() {
        val prefs = FakePrefs()
        val m = model(prefs)
        m.setEnabled(true)
        assertEquals(true, prefs.map[SystemShadePrefs.ENABLED])
        assertTrue(m.state.value.enabled)
        m.setEnabled(false)
        assertEquals(false, prefs.map[SystemShadePrefs.ENABLED])
        assertFalse(m.state.value.enabled)
    }

    // ---- dimmed sub-switches ----

    @Test
    fun `Notifications and Media are dimmed and ignored while the main switch is off`() {
        val prefs = FakePrefs()
        val m = model(prefs)
        assertFalse(m.state.value.subSwitchesActive)
        m.setNotifications(false)
        m.setMedia(false)
        assertTrue(m.state.value.notifications)
        assertTrue(m.state.value.media)
        assertFalse(SystemShadePrefs.NOTIFICATIONS in prefs.map)
        assertFalse(SystemShadePrefs.MEDIA in prefs.map)
    }

    @Test
    fun `Notifications and Media save while the main switch is on, and keep their values when it goes off`() {
        val prefs = FakePrefs()
        val m = model(prefs)
        m.setEnabled(true)
        assertTrue(m.state.value.subSwitchesActive)
        m.setNotifications(false)
        m.setMedia(false)
        assertEquals(false, prefs.map[SystemShadePrefs.NOTIFICATIONS])
        assertEquals(false, prefs.map[SystemShadePrefs.MEDIA])
        m.setEnabled(false)
        assertFalse(m.state.value.subSwitchesActive)
        assertFalse(m.state.value.notifications)
        assertFalse(m.state.value.media)
        m.setEnabled(true)
        m.setMedia(true)
        assertEquals(true, prefs.map[SystemShadePrefs.MEDIA])
        assertFalse(m.state.value.notifications)
    }

    // ---- access card ----

    @Test
    fun `access state from granted and root`() {
        assertEquals(SystemShadeAccess.GRANTED, SystemShadeAccessState.of(granted = true, rootAvailable = false))
        assertEquals(SystemShadeAccess.GRANTED, SystemShadeAccessState.of(granted = true, rootAvailable = true))
        assertEquals(SystemShadeAccess.MISSING, SystemShadeAccessState.of(granted = false, rootAvailable = true))
        assertEquals(SystemShadeAccess.NO_ROOT, SystemShadeAccessState.of(granted = false, rootAvailable = false))
    }

    @Test
    fun `the access card shows only while the shade is on, with the buttons that fit`() {
        val off = SystemShadeSectionUi(enabled = false, access = SystemShadeAccess.MISSING)
        assertFalse(off.accessCardShown)

        val missing = SystemShadeSectionUi(enabled = true, access = SystemShadeAccess.MISSING)
        assertTrue(missing.accessCardShown)
        assertTrue(missing.canGrantWithRoot)
        assertTrue(missing.canOpenSystemScreen)

        val noRoot = missing.copy(access = SystemShadeAccess.NO_ROOT)
        assertFalse(noRoot.canGrantWithRoot)
        assertTrue(noRoot.canOpenSystemScreen)

        val granted = missing.copy(access = SystemShadeAccess.GRANTED)
        assertFalse(granted.canGrantWithRoot)
        assertFalse(granted.canOpenSystemScreen)

        val checking = missing.copy(access = SystemShadeAccess.CHECKING)
        assertFalse(checking.canGrantWithRoot)
        assertFalse(checking.canOpenSystemScreen)
    }

    @Test
    fun `access is read when asked, on turning on, and when the companion comes back`() {
        val access = FakeAccess(SystemShadeAccess.NO_ROOT)
        val m = model(access = access)
        assertEquals(SystemShadeAccess.CHECKING, m.state.value.access)
        m.refreshAccess()
        assertEquals(SystemShadeAccess.NO_ROOT, m.state.value.access)
        access.state = SystemShadeAccess.GRANTED
        m.setEnabled(true)
        assertEquals(SystemShadeAccess.GRANTED, m.state.value.access)
        access.state = SystemShadeAccess.MISSING
        resumed.value = true
        assertEquals(SystemShadeAccess.MISSING, m.state.value.access)
    }

    @Test
    fun `the card follows a grant that lands after the switch turns on`() {
        // The switch reads access at once (still missing); the background root grant (#117) lands a moment later.
        val access = FakeAccess(SystemShadeAccess.MISSING)
        val m = model(access = access)
        m.setEnabled(true)
        assertEquals(SystemShadeAccess.MISSING, m.state.value.access)
        assertTrue(m.state.value.canGrantWithRoot)
        access.state = SystemShadeAccess.GRANTED
        access.live.tryEmit(SystemShadeAccess.GRANTED)
        assertEquals(SystemShadeAccess.GRANTED, m.state.value.access)
        assertFalse(m.state.value.canGrantWithRoot)
        assertFalse(m.state.value.canOpenSystemScreen)
        // "Not checked yet" from a fresh repository never replaces a known state.
        access.live.tryEmit(SystemShadeAccess.CHECKING)
        assertEquals(SystemShadeAccess.GRANTED, m.state.value.access)
        // Taken back elsewhere: the card follows that too.
        access.live.tryEmit(SystemShadeAccess.MISSING)
        assertEquals(SystemShadeAccess.MISSING, m.state.value.access)
    }

    @Test
    fun `the panel's access states map onto the card's`() {
        assertEquals(SystemShadeAccess.CHECKING, SystemShadeAccessState.from(ShadeAccess.UNKNOWN))
        assertEquals(SystemShadeAccess.GRANTED, SystemShadeAccessState.from(ShadeAccess.GRANTED))
        assertEquals(SystemShadeAccess.MISSING, SystemShadeAccessState.from(ShadeAccess.MISSING))
        assertEquals(SystemShadeAccess.MISSING, SystemShadeAccessState.from(ShadeAccess.REVOKED))
        assertEquals(SystemShadeAccess.NO_ROOT, SystemShadeAccessState.from(ShadeAccess.NO_ROOT))
    }

    @Test
    fun `Allow with root grants and reads access again`() {
        val access = FakeAccess(SystemShadeAccess.MISSING)
        val m = model(access = access)
        m.setEnabled(true)
        m.grantWithRoot()
        assertEquals(1, access.grants)
        assertEquals(SystemShadeAccess.GRANTED, m.state.value.access)
        assertFalse(m.state.value.granting)
        assertNull(m.state.value.messageRes)
        // Granted: nothing more to grant.
        m.grantWithRoot()
        assertEquals(1, access.grants)
    }

    @Test
    fun `a failed root grant says so and keeps the fallback`() {
        val access = FakeAccess(SystemShadeAccess.MISSING, grantWorks = false)
        val m = model(access = access)
        m.setEnabled(true)
        m.grantWithRoot()
        assertEquals(SystemShadeAccess.MISSING, m.state.value.access)
        assertEquals(R.string.msg_system_shade_grant_failed, m.state.value.messageRes)
        assertTrue(m.state.value.canOpenSystemScreen)
    }

    @Test
    fun `no root means no grant`() {
        val access = FakeAccess(SystemShadeAccess.NO_ROOT)
        val m = model(access = access)
        m.setEnabled(true)
        m.grantWithRoot()
        assertEquals(0, access.grants)
    }

    @Test
    fun `Open notification access opens the system screen, and says so when it can't`() {
        var opened = 0
        val ok = model(onOpen = { opened++ })
        ok.openAccessSettings()
        assertEquals(1, opened)
        assertNull(ok.state.value.messageRes)

        val bad = model(opens = false)
        bad.openAccessSettings()
        assertEquals(R.string.msg_system_shade_open_failed, bad.state.value.messageRes)
    }

    /** An in-memory [SharedPreferences]. */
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
