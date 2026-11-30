package jr.brian.commandpannel.system

import jr.brian.commandpannel.system.ClusterTuneContract as Ct
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fixtures are the wiki's example replies (AYN Odin 3, policies 0 and 6). */
class ClusterTuneTest {

    @Test
    fun `the contract's values never change`() {
        assertEquals("content://com.aure.clustertune.api", Ct.URI)
        assertEquals("com.aure.clustertune", Ct.PACKAGE)
        assertEquals(
            listOf("state.get", "tuning.get", "tuning.set", "profile.list", "profile.apply", "app.list", "app.set", "app.clear", "device.get", "api.info"),
            listOf(
                Ct.METHOD_STATE_GET, Ct.METHOD_TUNING_GET, Ct.METHOD_TUNING_SET, Ct.METHOD_PROFILE_LIST, Ct.METHOD_PROFILE_APPLY,
                Ct.METHOD_APP_LIST, Ct.METHOD_APP_SET, Ct.METHOD_APP_CLEAR, Ct.METHOD_DEVICE_GET, Ct.METHOD_API_INFO,
            ),
        )
        assertEquals(setOf("profile.apply", "tuning.set"), Ct.METHODS_WITH_REVISION)
        assertEquals(listOf("api_version", "if_revision"), listOf(Ct.EXTRA_API_VERSION, Ct.EXTRA_IF_REVISION))
        assertEquals("virtual_stock", Ct.PROFILE_STOCK)
    }

    // ---- parsing ----

    @Test
    fun `state get parses every field`() {
        val s = ClusterTuneParser.state(STATE)!!
        assertEquals(CtProfileRef("bundled_cq8725s_medium", "Medium Underclock"), s.profile)
        assertEquals("pserver", s.executionMethod)
        assertEquals(CtCpuState(6, 1017600, 2246400, "walt", null, null), s.cpu[1])
        assertEquals(CtGpuState(1100000000, "msm-adreno-tz", null), s.gpu)
        assertEquals(CtEffective("normal", "bundled_cq8725s_medium", "Medium Underclock", emptyList()), s.effective)
        assertFalse(s.autoTune!!.enabled)
        assertNull(s.autoTune!!.targetFps)
        assertNull(s.autoTune!!.packageName)
        assertEquals(CtAppDetection(true, null), s.appDetection)
    }

    @Test
    fun `state get keeps a null profile, execution method, gpu and effective null`() {
        val o = JSONObject(STATE).put("profile", JSONObject.NULL).put("execution_method", JSONObject.NULL)
            .put("gpu", JSONObject.NULL).put("effective", JSONObject.NULL)
        val s = ClusterTuneParser.state(o.toString())!!
        assertNull(s.profile)
        assertNull(s.executionMethod)
        assertNull(s.gpu)
        assertNull(s.effective)
        assertEquals(2, s.cpu.size)
        // As the Thor sent it: only effective is null.
        assertNull(ClusterTuneParser.state(JSONObject(STATE).put("effective", JSONObject.NULL).toString())!!.effective)
    }

    @Test
    fun `tuning get keeps null minimums and governors`() {
        val t = ClusterTuneParser.tuning(TUNING)!!
        assertEquals("7e5f24cdc5c80ef4", t.revision)
        assertEquals(listOf(CtCpuTuning(0, null, 2227200, null), CtCpuTuning(6, null, 2246400, null)), t.cpu)
        assertEquals(CtGpuTuning(1100000000, null), t.gpu)
    }

    @Test
    fun `profile list parses sources and settings`() {
        val p = ClusterTuneParser.profiles(PROFILES)!!
        assertTrue(p.available)
        assertNull(p.unavailableReason)
        assertEquals(listOf("bundled_cq8725s_medium", Ct.PROFILE_STOCK), p.profiles.map { it.id })
        assertEquals(listOf(Ct.SOURCE_BUNDLED, Ct.SOURCE_VIRTUAL), p.profiles.map { it.source })
        assertEquals(CtCpuTuning(6, null, 4320000, null), p.profiles[1].cpu[1])
    }

    @Test
    fun `device get parses steps, stock values and governors`() {
        val d = ClusterTuneParser.device(DEVICE)!!
        assertEquals(listOf(0, 6), d.cpu.map { it.id })
        assertEquals(listOf(384000L, 556800L, 3532800L), d.cpu[0].maxKhzSteps)
        assertEquals(4320000L, d.cpu[1].stockMaxKhz)
        assertEquals(5, d.cpu[1].governors.size)
        assertEquals(CtGpuInfo(listOf(160000000L, 222000000L, 1100000000L), 1100000000L, listOf("msm-adreno-tz")), d.gpu)
    }

    @Test
    fun `app list parses assignments`() {
        val a = ClusterTuneParser.apps(APPS)!!
        assertFalse(a.autoTuneEnabled)
        val x = a.assignments.single()
        assertEquals("dev.kitcatkode.totk", x.packageName)
        assertEquals("profile", x.type)
        assertEquals("bundled_cq8725s_medium", x.profile!!.id)
        assertNull(x.custom)
        assertNull(x.autoTuneFps)
        assertTrue(x.active)
    }

    @Test
    fun `tuning set reply carries the revision and adjusted values`() {
        val w = ClusterTuneParser.write(TUNING_SET)!!
        assertTrue(w.applied)
        assertNull(w.profile)
        assertEquals("0ef8bb99a0bc1aca", w.revision)
        assertEquals(
            listOf(CtAdjusted("cpu6.max", "2.4GHz", 2246400, null), CtAdjusted("gpu.max", "600", null, 525000000)),
            w.adjusted,
        )
    }

    @Test
    fun `app set and app clear replies parse`() {
        val set = ClusterTuneParser.write(APP_SET)!!
        assertEquals("custom", set.assignment!!.type)
        assertEquals(CtGpuTuning(607000000, null), set.assignment!!.custom!!.gpu)
        assertEquals(1, set.adjusted.size)
        assertEquals(true, ClusterTuneParser.write("""{"removed": true}""")!!.removed)
        assertEquals(false, ClusterTuneParser.write("""{"removed": false}""")!!.removed)
        assertNull(ClusterTuneParser.write(TUNING_SET)!!.removed)
    }

    @Test
    fun `malformed data parses to null`() {
        assertNull(ClusterTuneParser.state("not json"))
        assertNull(ClusterTuneParser.tuning("{}"))
    }

    // ---- status ----

    @Test
    fun `every reply code maps to a status`() {
        assertEquals(ClusterTuneStatus.Ready, ClusterTuneParser.status(Reply(true, Ct.CODE_OK, null, "{}")))
        assertEquals(ClusterTuneStatus.NotInstalled, ClusterTuneParser.status(Reply.notInstalled()))
        assertEquals(ClusterTuneStatus.AccessPending, ClusterTuneParser.status(fail(Ct.CODE_ACCESS_PENDING)))
        assertEquals(ClusterTuneStatus.AccessDenied, ClusterTuneParser.status(fail(Ct.CODE_ACCESS_DENIED)))
        listOf(
            Ct.CODE_INVALID_ARGUMENT, Ct.CODE_UNKNOWN_METHOD, Ct.CODE_UNSUPPORTED_VERSION, Ct.CODE_PROFILE_NOT_FOUND,
            Ct.CODE_AMBIGUOUS_PROFILE, Ct.CODE_UNSUPPORTED, Ct.CODE_CONFLICT, Ct.CODE_APPLY_FAILED, Ct.CODE_SUPERSEDED,
            Ct.CODE_PERSISTENCE_FAILED, Ct.CODE_OPERATION_FAILED, Ct.CODE_RESPONSE_TOO_LARGE,
            Reply.CODE_TRANSPORT_FAILED, "some_future_code",
        ).forEach { assertEquals(ClusterTuneStatus.Failed(it), ClusterTuneParser.status(fail(it))) }
    }

    @Test
    fun `unavailable carries its reason`() {
        listOf(Ct.REASON_NO_EXECUTION_METHOD, Ct.REASON_HOST_UNAVAILABLE, Ct.REASON_NO_CPU_POLICIES).forEach { reason ->
            val data = """{"reason": "$reason", "execution_method": null, "host_error": null}"""
            assertEquals(ClusterTuneStatus.Unavailable(reason), ClusterTuneParser.status(fail(Ct.CODE_UNAVAILABLE, data)))
        }
        assertEquals(ClusterTuneStatus.Unavailable(null), ClusterTuneParser.status(fail(Ct.CODE_UNAVAILABLE)))
    }

    // ---- client ----

    @Test
    fun `not installed stops the refresh after one call`() {
        val t = FakeTransport { _, _, _ -> Reply.notInstalled() }
        val c = ClusterTuneClient(t)
        c.refresh(CtRead.entries.toSet())
        assertEquals(ClusterTuneStatus.NotInstalled, c.ui.value.status)
        assertEquals(1, t.calls.size)
    }

    @Test
    fun `access pending stops the refresh and keeps what was read`() {
        var pending = false
        val c = ClusterTuneClient(FakeTransport { m, _, _ -> if (pending) fail(Ct.CODE_ACCESS_PENDING) else okFor(m) })
        c.refresh(CtRead.entries.toSet())
        assertEquals(ClusterTuneStatus.Ready, c.ui.value.status)
        pending = true
        c.refresh(setOf(CtRead.STATE))
        assertEquals(ClusterTuneStatus.AccessPending, c.ui.value.status)
        assertEquals("7e5f24cdc5c80ef4", c.ui.value.tuning!!.revision)
    }

    @Test
    fun `a full refresh fills every part and device get is read once`() {
        val t = FakeTransport { m, _, _ -> okFor(m) }
        val c = ClusterTuneClient(t)
        c.refresh(CtRead.entries.toSet())
        val ui = c.ui.value
        assertEquals(ClusterTuneStatus.Ready, ui.status)
        assertEquals(2, ui.profiles!!.profiles.size)
        assertEquals(2, ui.device!!.cpu.size)
        assertEquals(1, ui.apps!!.assignments.size)
        c.refresh(setOf(CtRead.DEVICE))
        assertEquals(1, t.calls.count { it.first == Ct.METHOD_DEVICE_GET })
        c.reset()
        c.refresh(setOf(CtRead.DEVICE))
        assertEquals(2, t.calls.count { it.first == Ct.METHOD_DEVICE_GET })
    }

    @Test
    fun `profile list reports unavailable tuning`() {
        val data = JSONObject(PROFILES).put("available", false).put("unavailable_reason", Ct.REASON_NO_EXECUTION_METHOD).toString()
        val c = ClusterTuneClient(FakeTransport { m, _, _ ->
            if (m == Ct.METHOD_PROFILE_LIST) Reply(true, Ct.CODE_OK, null, data)
            else fail(Ct.CODE_UNAVAILABLE, """{"reason": "no_execution_method"}""")
        })
        c.refresh(setOf(CtRead.STATE, CtRead.PROFILES))
        assertEquals(ClusterTuneStatus.Unavailable(Ct.REASON_NO_EXECUTION_METHOD), c.ui.value.status)
        assertEquals(2, c.ui.value.profiles!!.profiles.size)
    }

    @Test
    fun `writes send if_revision only where the method takes it`() {
        val t = FakeTransport { m, _, _ -> if (m.endsWith(".get") || m.endsWith(".list")) okFor(m) else Reply(true, Ct.CODE_OK, null, TUNING_SET) }
        val c = ClusterTuneClient(t)
        c.refresh(setOf(CtRead.TUNING))
        c.applyProfile("bundled_cq8725s_small")
        assertEquals(Triple(Ct.METHOD_PROFILE_APPLY, "bundled_cq8725s_small", "7e5f24cdc5c80ef4"), t.calls.last())
        // The reply's revision is used by the next write.
        c.setTuning("""{"cpu":[{"id":6,"max_khz":2246400}]}""")
        assertEquals("0ef8bb99a0bc1aca", t.calls.last().third)
        c.setApp("com.example.game", CtAppAssignment.Profile("medium"))
        assertNull(t.calls.last().third)
        c.clearApp("com.example.game")
        assertEquals(Triple(Ct.METHOD_APP_CLEAR, "com.example.game", null), t.calls.last())
    }

    @Test
    fun `a conflict re-reads state and tuning without retrying`() {
        val t = FakeTransport { m, _, _ ->
            if (m == Ct.METHOD_TUNING_SET) fail(Ct.CODE_CONFLICT, """{"revision": "newer"}""") else okFor(m)
        }
        val c = ClusterTuneClient(t)
        val out = c.setTuning("""{"gpu":{"max_hz":525000000}}""")
        assertEquals(CtWriteOutcome.Conflict, out)
        assertEquals(listOf(Ct.METHOD_TUNING_SET, Ct.METHOD_STATE_GET, Ct.METHOD_TUNING_GET), t.calls.map { it.first })
        assertEquals("7e5f24cdc5c80ef4", c.ui.value.tuning!!.revision)
    }

    @Test
    fun `a failed write reports its code and access denied clears the cache`() {
        var code = Ct.CODE_PROFILE_NOT_FOUND
        val c = ClusterTuneClient(FakeTransport { m, _, _ -> if (m == Ct.METHOD_PROFILE_APPLY) fail(code) else okFor(m) })
        c.refresh(CtRead.entries.toSet())
        assertEquals(CtWriteOutcome.Error(ClusterTuneStatus.Failed(code), "msg"), c.applyProfile("nope"))
        assertEquals(ClusterTuneStatus.Ready, c.ui.value.status)
        code = Ct.CODE_ACCESS_DENIED
        assertEquals(CtWriteOutcome.Error(ClusterTuneStatus.AccessDenied, "msg"), c.applyProfile("nope"))
        assertEquals(ClusterTuneUi(status = ClusterTuneStatus.AccessDenied), c.ui.value)
    }

    @Test
    fun `invalid app payloads never reach the transport`() {
        val t = FakeTransport { m, _, _ -> okFor(m) }
        val c = ClusterTuneClient(t)
        val bad = CtWriteOutcome.Error(ClusterTuneStatus.Failed(Ct.CODE_INVALID_ARGUMENT), null)
        assertEquals(bad, c.setApp("com.example.game medium", CtAppAssignment.Profile("x")))
        assertEquals(bad, c.clearApp("com.example.game\ncom.other"))
        assertTrue(t.calls.isEmpty())
    }

    // ---- payload builders ----

    @Test
    fun `tuning set JSON holds only the changed fields`() {
        val json = ClusterTuneJson.tuningSet(
            CtTuningEdit(
                cpu = listOf(
                    CtCpuEdit(6, maxKhz = CtChange.To(2246400L), minKhz = CtChange.Reset),
                    CtCpuEdit(0),
                ),
                gpu = CtGpuEdit(governor = CtChange.Reset),
            ),
        )!!
        assertFalse(json.contains('\n'))
        val o = JSONObject(json)
        val cpu = o.getJSONArray("cpu")
        assertEquals(1, cpu.length())
        val six = cpu.getJSONObject(0)
        assertEquals(setOf("id", "max_khz", "min_khz"), six.keys().asSequence().toSet())
        assertEquals(2246400L, six.getLong("max_khz"))
        assertTrue(six.isNull("min_khz"))
        assertEquals(setOf("governor"), o.getJSONObject("gpu").keys().asSequence().toSet())
        assertTrue(o.getJSONObject("gpu").isNull("governor"))
    }

    @Test
    fun `tuning set JSON refuses an empty edit and duplicate policies`() {
        assertNull(ClusterTuneJson.tuningSet(CtTuningEdit()))
        assertNull(ClusterTuneJson.tuningSet(CtTuningEdit(cpu = listOf(CtCpuEdit(6)), gpu = CtGpuEdit())))
        assertNull(
            ClusterTuneJson.tuningSet(
                CtTuningEdit(cpu = listOf(CtCpuEdit(6, maxKhz = CtChange.To(1L)), CtCpuEdit(6, minKhz = CtChange.To(1L)))),
            ),
        )
    }

    @Test
    fun `diff turns one tuning into another`() {
        val from = ClusterTuneParser.tuning(TUNING)!!
        val to = from.copy(
            cpu = listOf(CtCpuTuning(0, null, 2227200, null), CtCpuTuning(6, 1017600, 4320000, "schedutil")),
            gpu = CtGpuTuning(525000000, null),
        )
        val edit = ClusterTuneJson.diff(from, to)
        assertEquals(
            CtTuningEdit(
                cpu = listOf(CtCpuEdit(6, CtChange.To(4320000L), CtChange.To(1017600L), CtChange.To("schedutil"))),
                gpu = CtGpuEdit(maxHz = CtChange.To(525000000L)),
            ),
            edit,
        )
        // Back again: the minimum and governor return to Stock / default.
        val back = ClusterTuneJson.diff(to, from)
        assertEquals(CtCpuEdit(6, CtChange.To(2246400L), CtChange.Reset, CtChange.Reset), back.cpu.single())
        assertTrue(ClusterTuneJson.diff(from, from).let { it.cpu.isEmpty() && it.gpu == null })
    }

    @Test
    fun `app set payloads are one line and refuse injected packages`() {
        val profile = ClusterTuneJson.appSet("com.example.game", CtAppAssignment.Profile("medium\ncpu6.max=1"))!!
        assertFalse(profile.contains('\n'))
        assertEquals("medium\ncpu6.max=1", JSONObject(profile).getString("profile_id"))
        assertEquals("com.example.game", JSONObject(profile).getString("package"))

        val custom = ClusterTuneJson.appSet(
            "com.example.game",
            CtAppAssignment.Custom(CtTuningEdit(cpu = listOf(CtCpuEdit(6, maxKhz = CtChange.To(2246400L))))),
        )!!
        assertEquals(2246400L, JSONObject(custom).getJSONObject("custom").getJSONArray("cpu").getJSONObject(0).getLong("max_khz"))
        assertEquals("com.example.game autotune=60", ClusterTuneJson.appSet("com.example.game", CtAppAssignment.AutoTune(60)))

        listOf(
            "com.example.game medium", "com.example.game\ncom.other", "com.example.game\tx", " com.example.game",
            "com.example.game,cpu6.max=1", "nodots", "", "com.example.\"game",
        ).forEach { assertNull(it, ClusterTuneJson.appSet(it, CtAppAssignment.Profile("medium"))) }
        assertNull(ClusterTuneJson.appSet("com.example.game", CtAppAssignment.Profile(" ")))
        assertNull(ClusterTuneJson.appSet("com.example.game", CtAppAssignment.AutoTune(0)))
        assertNull(ClusterTuneJson.appSet("com.example.game", CtAppAssignment.AutoTune(1001)))
        // app.set rejects stock/default, so a Reset never goes out.
        assertNull(
            ClusterTuneJson.appSet(
                "com.example.game",
                CtAppAssignment.Custom(CtTuningEdit(cpu = listOf(CtCpuEdit(6, minKhz = CtChange.Reset)))),
            ),
        )
    }

    @Test
    fun `notification paths map to their re-reads`() {
        assertEquals(setOf(CtRead.STATE, CtRead.TUNING), CtRead.forPath("/state", false))
        assertEquals(setOf(CtRead.STATE, CtRead.TUNING), CtRead.forPath("/tuning", false))
        assertEquals(setOf(CtRead.PROFILES), CtRead.forPath("/profile", true))
        assertEquals(emptySet<CtRead>(), CtRead.forPath("/app", false))
        assertEquals(setOf(CtRead.APPS), CtRead.forPath("/app", true))
        assertEquals(setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES), CtRead.forPath(null, false))
        assertEquals(setOf(CtRead.STATE, CtRead.TUNING, CtRead.PROFILES, CtRead.APPS), CtRead.forPath("", true))
    }

    // ---- fakes and fixtures ----

    private class FakeTransport(private val answer: (String, String?, String?) -> Reply) : ClusterTuneTransport {
        val calls = mutableListOf<Triple<String, String?, String?>>()
        override fun call(method: String, arg: String?, ifRevision: String?): Reply {
            calls += Triple(method, arg, ifRevision)
            return answer(method, arg, ifRevision)
        }
    }

    private fun fail(code: String, data: String = "{}") = Reply(false, code, "msg", data)

    private fun okFor(method: String): Reply = Reply(
        true, Ct.CODE_OK, null,
        when (method) {
            Ct.METHOD_STATE_GET -> STATE
            Ct.METHOD_TUNING_GET -> TUNING
            Ct.METHOD_PROFILE_LIST -> PROFILES
            Ct.METHOD_DEVICE_GET -> DEVICE
            Ct.METHOD_APP_LIST -> APPS
            else -> "{}"
        },
    )

    private companion object {
        const val STATE = """{
          "profile": {"id": "bundled_cq8725s_medium", "name": "Medium Underclock"},
          "execution_method": "pserver",
          "cpu": [
            {"id": 0, "min_khz": 1996800, "max_khz": 2227200, "governor": "walt", "requested_min_khz": null, "requested_governor": null},
            {"id": 6, "min_khz": 1017600, "max_khz": 2246400, "governor": "walt", "requested_min_khz": null, "requested_governor": null}
          ],
          "gpu": {"max_hz": 1100000000, "governor": "msm-adreno-tz", "requested_governor": null},
          "effective": {"source": "normal", "id": "bundled_cq8725s_medium", "name": "Medium Underclock", "packages": []},
          "auto_tune": {"enabled": false, "active": false, "target_fps": null, "package": null, "status": null,
                        "reason": null, "measured_fps": null, "frame_backend": null, "message": null},
          "app_detection": {"connected": true, "error": null}
        }"""

        const val TUNING = """{
          "revision": "7e5f24cdc5c80ef4",
          "profile": {"id": "bundled_cq8725s_medium", "name": "Medium Underclock"},
          "cpu": [
            {"id": 0, "min_khz": null, "max_khz": 2227200, "governor": null},
            {"id": 6, "min_khz": null, "max_khz": 2246400, "governor": null}
          ],
          "gpu": {"max_hz": 1100000000, "governor": null}
        }"""

        const val TUNING_SET = """{
          "applied": true,
          "profile": null,
          "cpu": [{"id": 0, "max_khz": 2227200}, {"id": 6, "max_khz": 2246400}],
          "gpu": {"max_hz": 525000000},
          "revision": "0ef8bb99a0bc1aca",
          "adjusted": [
            {"setting": "cpu6.max", "requested": "2.4GHz", "applied_khz": 2246400},
            {"setting": "gpu.max", "requested": "600", "applied_hz": 525000000}
          ]
        }"""

        const val PROFILES = """{
          "available": true,
          "unavailable_reason": null,
          "execution_method": "pserver",
          "profiles": [
            {"id": "bundled_cq8725s_medium", "name": "Medium Underclock", "source": "bundled",
             "cpu": [{"id": 0, "min_khz": null, "max_khz": 2227200, "governor": null},
                     {"id": 6, "min_khz": null, "max_khz": 2246400, "governor": null}],
             "gpu": {"max_hz": 1100000000, "governor": null}},
            {"id": "virtual_stock", "name": "Stock", "source": "virtual",
             "cpu": [{"id": 0, "min_khz": null, "max_khz": 3532800, "governor": null},
                     {"id": 6, "min_khz": null, "max_khz": 4320000, "governor": null}],
             "gpu": {"max_hz": 1100000000, "governor": null}}
          ]
        }"""

        // The wiki shortens the step lists; these keep the first and last steps.
        const val DEVICE = """{
          "available": true,
          "unavailable_reason": null,
          "execution_method": "pserver",
          "cpu": [
            {"id": 0, "cores": [0],
             "min_khz": [384000, 556800, 3532800], "max_khz": [384000, 556800, 3532800],
             "stock_min_khz": 384000, "stock_max_khz": 3532800,
             "governors": ["walt", "conservative", "powersave", "performance", "schedutil"]},
            {"id": 6, "cores": [6],
             "min_khz": [1017600, 4320000], "max_khz": [1017600, 4320000],
             "stock_min_khz": 1017600, "stock_max_khz": 4320000,
             "governors": ["walt", "conservative", "powersave", "performance", "schedutil"]}
          ],
          "gpu": {"max_hz": [160000000, 222000000, 1100000000], "stock_max_hz": 1100000000, "governors": ["msm-adreno-tz"]}
        }"""

        const val APPS = """{
          "auto_tune_enabled": false,
          "app_detection": {"connected": true, "error": null},
          "assignments": [
            {"package": "dev.kitcatkode.totk", "label": "Tears of the Kingdom", "type": "profile",
             "profile": {"id": "bundled_cq8725s_medium", "name": "Medium Underclock"},
             "custom": null, "auto_tune": null, "active": true}
          ]
        }"""

        const val APP_SET = """{
          "assignment": {"package": "com.example.game", "label": "Example Game", "type": "custom", "profile": null,
                         "custom": {"cpu": [{"id": 6, "min_khz": null, "max_khz": 2246400, "governor": null}],
                                    "gpu": {"max_hz": 607000000, "governor": null}},
                         "auto_tune": null, "active": true},
          "app_detection": {"connected": true, "error": null},
          "adjusted": [{"setting": "cpu6.max", "requested": "2.4GHz", "applied_khz": 2246400}]
        }"""
    }
}
