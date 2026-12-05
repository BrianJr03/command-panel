package jr.brian.commandpannel.ui.settings

import jr.brian.commandpannel.R
import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import jr.brian.commandpannel.system.ClusterTuneJson
import jr.brian.commandpannel.system.ClusterTuneStatus
import jr.brian.commandpannel.system.CtAdjusted
import jr.brian.commandpannel.system.CtAppAssignment
import jr.brian.commandpannel.system.CtAssignment
import jr.brian.commandpannel.system.CtChange
import jr.brian.commandpannel.system.CtCpuEdit
import jr.brian.commandpannel.system.CtCpuPolicy
import jr.brian.commandpannel.system.CtCpuTuning
import jr.brian.commandpannel.system.CtCustom
import jr.brian.commandpannel.system.CtDevice
import jr.brian.commandpannel.system.CtGpuEdit
import jr.brian.commandpannel.system.CtGpuInfo
import jr.brian.commandpannel.system.CtGpuTuning
import jr.brian.commandpannel.system.CtProfile
import jr.brian.commandpannel.system.CtProfileRef
import jr.brian.commandpannel.system.CtTuningEdit
import jr.brian.commandpannel.system.CtWriteOutcome
import jr.brian.commandpannel.system.CtWriteResult
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Covers the per-app card's pure parts (#99): row text, picker filtering, FPS bounds, payloads, steps and errors. */
class ClusterTuneAppsTest {

    private val profiles = listOf(
        CtProfile(Ct.PROFILE_STOCK, "Stock", Ct.SOURCE_VIRTUAL, emptyList(), null),
        CtProfile("bundled_x_small", "Small", Ct.SOURCE_BUNDLED, emptyList(), null),
        CtProfile("user_cool", "Cool", Ct.SOURCE_USER, emptyList(), null),
    )

    private fun assignment(
        type: String,
        pkg: String = "com.game.one",
        label: String? = "Game One",
        profile: CtProfileRef? = null,
        custom: CtCustom? = null,
        fps: Int? = null,
        active: Boolean = true,
    ) = CtAssignment(pkg, label, type, profile, custom, fps, active)

    private val big = CtCpuPolicy(
        id = 6, cores = listOf(6, 7), minKhzSteps = emptyList(),
        maxKhzSteps = listOf(400_000, 1_000_000, 1_600_000, 2_000_000, 2_400_000),
        stockMinKhz = null, stockMaxKhz = 2_400_000, governors = emptyList(),
    )
    private val little = CtCpuPolicy(
        id = 0, cores = listOf(0, 1, 2, 3), minKhzSteps = emptyList(),
        maxKhzSteps = listOf(300_000, 1_200_000, 1_800_000), stockMinKhz = null, stockMaxKhz = 1_800_000, governors = emptyList(),
    )
    private val gpu = CtGpuInfo(listOf(200_000_000, 400_000_000, 680_000_000), 680_000_000, emptyList())
    private val device = CtDevice(true, null, "pserver", listOf(little, big), gpu)

    // ---- row text ----

    @Test
    fun `a profile row shows the profile's name`() {
        val a = assignment(ClusterTuneApps.TYPE_PROFILE, profile = CtProfileRef("user_cool", "Cool"))
        assertEquals(CtAppRowText.Profile("Cool"), ClusterTuneApps.rowText(a, profiles))
    }

    @Test
    fun `a profile row without a name looks it up in the profile list, then falls back to the id`() {
        val known = assignment(ClusterTuneApps.TYPE_PROFILE, profile = CtProfileRef("bundled_x_small", ""))
        assertEquals(CtAppRowText.Profile("Small"), ClusterTuneApps.rowText(known, profiles))
        val gone = assignment(ClusterTuneApps.TYPE_PROFILE, profile = CtProfileRef("user_gone", ""))
        assertEquals(CtAppRowText.Profile("user_gone"), ClusterTuneApps.rowText(gone, profiles))
    }

    @Test
    fun `custom, auto tune and unknown types`() {
        assertEquals(CtAppRowText.Custom, ClusterTuneApps.rowText(assignment(ClusterTuneApps.TYPE_CUSTOM), profiles))
        assertEquals(CtAppRowText.AutoTune(60), ClusterTuneApps.rowText(assignment(ClusterTuneApps.TYPE_AUTO_TUNE, fps = 60), profiles))
        assertEquals(CtAppRowText.Other, ClusterTuneApps.rowText(assignment("something_new"), profiles))
    }

    @Test
    fun `inactive reasons`() {
        assertNull(ClusterTuneApps.inactive(assignment(ClusterTuneApps.TYPE_AUTO_TUNE, fps = 60), autoTuneEnabled = false))
        assertEquals(
            CtAppInactive.AUTO_TUNE_OFF,
            ClusterTuneApps.inactive(assignment(ClusterTuneApps.TYPE_AUTO_TUNE, active = false), autoTuneEnabled = false),
        )
        assertEquals(
            CtAppInactive.OTHER,
            ClusterTuneApps.inactive(assignment(ClusterTuneApps.TYPE_PROFILE, active = false), autoTuneEnabled = true),
        )
    }

    @Test
    fun `rows sort by label, falling back to our label and then the package`() {
        val rows = ClusterTuneApps.rows(
            listOf(
                assignment(ClusterTuneApps.TYPE_CUSTOM, pkg = "com.z.game", label = null),
                assignment(ClusterTuneApps.TYPE_CUSTOM, pkg = "com.a.game", label = null),
                assignment(ClusterTuneApps.TYPE_CUSTOM, pkg = "com.b.game", label = "Beta"),
            ),
            profiles, autoTuneEnabled = true,
        ) { if (it == "com.z.game") "Alpha" else null }
        assertEquals(listOf("Alpha", "Beta", "com.a.game"), rows.map { it.label })
    }

    // ---- picker ----

    private val installed = listOf(
        CtPickerApp("com.game.two", "Zelda Clone"),
        CtPickerApp("com.game.one", "Game One"),
        CtPickerApp(Ct.PACKAGE, "ClusterTune"),
        CtPickerApp("com.retro.arch", "RetroArch"),
        CtPickerApp("com.retro.arch", "RetroArch (second activity)"),
    )

    @Test
    fun `the picker skips ClusterTune, assigned apps and duplicate packages, by label`() {
        val list = ClusterTuneApps.pickable(installed, assigned = setOf("com.game.one"), query = "")
        assertEquals(listOf("com.retro.arch", "com.game.two"), list.map { it.packageName })
    }

    @Test
    fun `the picker search matches label or package, any case`() {
        assertEquals(listOf("com.game.two"), ClusterTuneApps.pickable(installed, emptySet(), " zELDA ").map { it.packageName })
        assertEquals(listOf("com.game.one", "com.game.two"), ClusterTuneApps.pickable(installed, emptySet(), "com.game").map { it.packageName })
        assertTrue(ClusterTuneApps.pickable(installed, emptySet(), "nothing here").isEmpty())
    }

    // ---- FPS ----

    @Test
    fun `fps max follows the refresh rate, with a fallback and ClusterTune's cap`() {
        assertEquals(120, ClusterTuneApps.fpsMax(119.88f))
        assertEquals(60, ClusterTuneApps.fpsMax(60f))
        assertEquals(ClusterTuneApps.FPS_FALLBACK_MAX, ClusterTuneApps.fpsMax(null))
        assertEquals(ClusterTuneApps.FPS_FALLBACK_MAX, ClusterTuneApps.fpsMax(0f))
        assertEquals(ClusterTuneApps.FPS_FALLBACK_MAX, ClusterTuneApps.fpsMax(Float.NaN))
        assertEquals(1000, ClusterTuneApps.fpsMax(5000f))
    }

    @Test
    fun `fps clamps between 1 and the max, and presets stop at the max`() {
        assertEquals(1, ClusterTuneApps.clampFps(0, 60))
        assertEquals(60, ClusterTuneApps.clampFps(90, 60))
        assertEquals(45, ClusterTuneApps.clampFps(45, 60))
        assertEquals(listOf(30, 40, 45, 60), ClusterTuneApps.fpsPresets(60))
    }

    // ---- steps ----

    @Test
    fun `allowed steps drop those under half of stock`() {
        assertEquals(listOf(1_600_000L, 2_000_000L, 2_400_000L), ClusterTuneApps.cpuSteps(big))
        assertEquals(listOf(400_000_000L, 680_000_000L), ClusterTuneApps.gpuSteps(gpu))
        // Nothing left above the floor: keep every step rather than none.
        assertEquals(listOf(100L, 200L), ClusterTuneApps.allowedSteps(listOf(200, 100), stock = 1_000))
        // "Allow lower limits" drops the floor, like the panel page.
        assertEquals(listOf(100L, 200L, 600L), ClusterTuneApps.allowedSteps(listOf(600, 200, 100), stock = 1_000, lifted = true))
        assertEquals(listOf(600L), ClusterTuneApps.allowedSteps(listOf(600, 200, 100), stock = 1_000))
    }

    @Test
    fun `snap and step move along the steps and hold at the ends`() {
        val steps = listOf(100L, 200L, 300L)
        assertEquals(200L, ClusterTuneApps.snap(240, steps))
        assertEquals(200L, ClusterTuneApps.snap(150, steps)) // a tie goes up
        assertEquals(300L, ClusterTuneApps.step(200, steps, 1))
        assertEquals(300L, ClusterTuneApps.step(300, steps, 1))
        assertEquals(100L, ClusterTuneApps.step(110, steps, -1))
        assertEquals(100L, ClusterTuneApps.stepAt(0f, steps))
        assertEquals(200L, ClusterTuneApps.stepAt(0.5f, steps))
        assertEquals(300L, ClusterTuneApps.stepAt(2f, steps))
        assertNull(ClusterTuneApps.stepAt(0.5f, emptyList()))
    }

    // ---- editor and payload ----

    @Test
    fun `a new app's editor starts on a profile, at stock, with a 60 FPS target`() {
        val e = ClusterTuneApps.editorFor("com.game.one", "Game One", null, profiles, device, fpsMax = 120)
        assertTrue(e.isNew)
        assertEquals(CtAppChoice.PROFILE, e.choice)
        assertEquals("bundled_x_small", e.profileId) // the first that isn't Stock
        assertEquals(mapOf(0 to 1_800_000L, 6 to 2_400_000L), e.cpuMax)
        assertEquals(680_000_000L, e.gpuMax)
        assertEquals(60, e.fps)
        assertEquals(30, ClusterTuneApps.editorFor("p.q", "Q", null, profiles, device, fpsMax = 30).fps)
    }

    @Test
    fun `an existing assignment's editor starts from its values`() {
        val custom = assignment(
            ClusterTuneApps.TYPE_CUSTOM,
            custom = CtCustom(listOf(CtCpuTuning(6, null, 1_900_000, null)), CtGpuTuning(400_000_000, null)),
        )
        val e = ClusterTuneApps.editorFor("com.game.one", "Game One", custom, profiles, device, fpsMax = 120)
        assertFalse(e.isNew)
        assertEquals(CtAppChoice.CUSTOM, e.choice)
        assertEquals(2_000_000L, e.cpuMax[6]) // snapped
        assertEquals(1_800_000L, e.cpuMax[0]) // not in the assignment: stock
        assertEquals(400_000_000L, e.gpuMax)

        val auto = ClusterTuneApps.editorFor(
            "com.game.one", "Game One", assignment(ClusterTuneApps.TYPE_AUTO_TUNE, fps = 90), profiles, device, fpsMax = 60,
        )
        assertEquals(CtAppChoice.AUTO_TUNE, auto.choice)
        assertEquals(60, auto.fps)
    }

    private fun editor(choice: CtAppChoice) =
        ClusterTuneApps.editorFor("com.game.one", "Game One", null, profiles, device, fpsMax = 120).copy(choice = choice)

    @Test
    fun `a profile payload is the profile id`() {
        assertEquals(CtAppAssignment.Profile("user_cool"), ClusterTuneApps.payload(editor(CtAppChoice.PROFILE).copy(profileId = "user_cool"), 120))
        assertNull(ClusterTuneApps.payload(editor(CtAppChoice.PROFILE).copy(profileId = null), 120))
    }

    @Test
    fun `a custom payload sends max limits only, by policy id`() {
        val e = editor(CtAppChoice.CUSTOM).copy(cpuMax = mapOf(6 to 2_000_000L, 0 to 1_200_000L), gpuMax = 400_000_000L)
        val expected = CtAppAssignment.Custom(
            CtTuningEdit(
                cpu = listOf(CtCpuEdit(0, maxKhz = CtChange.To(1_200_000L)), CtCpuEdit(6, maxKhz = CtChange.To(2_000_000L))),
                gpu = CtGpuEdit(maxHz = CtChange.To(400_000_000L)),
            ),
        )
        val payload = ClusterTuneApps.payload(e, 120)
        assertEquals(expected, payload)
        val custom = JSONObject(ClusterTuneJson.appSet("com.game.one", payload!!)!!).getJSONObject("custom")
        val cpu = custom.getJSONArray("cpu")
        assertEquals(2, cpu.length())
        assertEquals(1_200_000L, cpu.getJSONObject(0).getLong("max_khz"))
        assertFalse(cpu.getJSONObject(0).has("min_khz"))
        assertFalse(cpu.getJSONObject(0).has("governor"))
        assertEquals(400_000_000L, custom.getJSONObject("gpu").getLong("max_hz"))
        assertFalse(custom.getJSONObject("gpu").has("governor"))
        assertNull(ClusterTuneApps.payload(e.copy(cpuMax = emptyMap(), gpuMax = null), 120))
    }

    @Test
    fun `an auto tune payload is the fps, within range`() {
        assertEquals(CtAppAssignment.AutoTune(45), ClusterTuneApps.payload(editor(CtAppChoice.AUTO_TUNE).copy(fps = 45), 120))
        assertNull(ClusterTuneApps.payload(editor(CtAppChoice.AUTO_TUNE).copy(fps = 144), 120))
        assertNull(ClusterTuneApps.payload(editor(CtAppChoice.AUTO_TUNE).copy(fps = 0), 120))
    }

    @Test
    fun `save is offered for auto tune only while it's on`() {
        val e = editor(CtAppChoice.AUTO_TUNE)
        assertTrue(ClusterTuneApps.canSave(e, 120, autoTuneEnabled = true))
        assertFalse(ClusterTuneApps.canSave(e, 120, autoTuneEnabled = false))
        assertTrue(ClusterTuneApps.canSave(editor(CtAppChoice.PROFILE), 120, autoTuneEnabled = false))
    }

    // ---- messages ----

    private fun failed(code: String) = CtWriteOutcome.Error(ClusterTuneStatus.Failed(code), null)

    @Test
    fun `done outcomes say saved, with adjusted values, or removed`() {
        val adjusted = listOf(CtAdjusted("cpu6.max", "2.3GHz", 2_246_400, null))
        val done = CtWriteOutcome.Done(CtWriteResult(true, null, null, adjusted, null, null))
        assertEquals(CtAppMessage.Saved("Game", adjusted), ClusterTuneApps.message(done, "Game", CtAppChoice.CUSTOM))
        assertEquals(CtAppMessage.Removed("Game"), ClusterTuneApps.message(done, "Game", null))
        assertEquals(2_246L, ClusterTuneApps.adjustedMhz(adjusted[0]))
        assertEquals(607L, ClusterTuneApps.adjustedMhz(CtAdjusted("gpu.max", "600", null, 607_000_000)))
        assertNull(ClusterTuneApps.adjustedMhz(CtAdjusted("cpu6.max", "x", null, null)))
    }

    @Test
    fun `error codes map to messages`() {
        fun res(outcome: CtWriteOutcome, choice: CtAppChoice?) = ClusterTuneApps.message(outcome, "Game", choice)
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_profile_missing), res(failed(Ct.CODE_PROFILE_NOT_FOUND), CtAppChoice.PROFILE))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_profile_missing), res(failed(Ct.CODE_AMBIGUOUS_PROFILE), CtAppChoice.PROFILE))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_autotune_off), res(failed(Ct.CODE_UNSUPPORTED), CtAppChoice.AUTO_TUNE))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_gpu_unsupported), res(failed(Ct.CODE_UNSUPPORTED), CtAppChoice.CUSTOM))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_invalid), res(failed(Ct.CODE_INVALID_ARGUMENT), CtAppChoice.CUSTOM))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_app_failed, "persistence_failed"), res(failed(Ct.CODE_PERSISTENCE_FAILED), null))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_conflict), res(CtWriteOutcome.Conflict, CtAppChoice.PROFILE))
    }

    @Test
    fun `blocked statuses use the existing ClusterTune status messages`() {
        fun res(status: ClusterTuneStatus) = ClusterTuneApps.message(CtWriteOutcome.Error(status, null), "Game", CtAppChoice.PROFILE)
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_access_denied), res(ClusterTuneStatus.AccessDenied))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_access_pending), res(ClusterTuneStatus.AccessPending))
        assertEquals(CtAppMessage.Error(R.string.msg_clustertune_not_installed), res(ClusterTuneStatus.NotInstalled))
        assertEquals(
            CtAppMessage.Error(R.string.msg_clustertune_host_unavailable),
            res(ClusterTuneStatus.Unavailable(Ct.REASON_HOST_UNAVAILABLE)),
        )
    }
}
