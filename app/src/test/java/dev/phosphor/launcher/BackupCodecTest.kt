package dev.phosphor.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    private fun snap(vararg pairs: Pair<String, Any?>): Map<String, Any?> = mapOf(*pairs)

    /** The JVM org.json returns an iterator from keys(); Android returns a set. */
    private fun JSONObject.keySet(): Set<String> {
        val result = mutableSetOf<String>()
        val iterator = keys()
        while (iterator.hasNext()) result.add(iterator.next())
        return result
    }

    private val allSections = BackupCodec.Section.entries.toSet()

    @Test
    fun envelopeCarriesFormatSchemaAndVersions() {
        val text = BackupCodec.build(emptyMap(), allSections, "1.8.2", "2026-12-15T12:00:00Z")
        val root = JSONObject(text)
        assertEquals(BackupCodec.FORMAT_ID, root.getString("format"))
        assertEquals(1, root.getInt("schemaVersion"))
        assertEquals("2026-12-15T12:00:00Z", root.getString("createdAt"))
        assertEquals("1.8.2", root.getString("appVersion"))
        assertNotNull(root.getJSONObject("sections"))
    }

    @Test
    fun appearanceOnlyExportHasNoPersonalData() {
        val text = BackupCodec.build(
            snap(
                "weather_city" to "Kazan",
                "tools_notes" to "secret",
                "tools_todo" to """[{"id":"a","text":"x","done":false}]""",
                "favorite_apps" to """["com.a"]""",
                "dock_apps" to """["com.b"]""",
            ),
            setOf(BackupCodec.Section.APPEARANCE), "1.8.2", "2026-12-15T12:00:00Z")
        val sections = JSONObject(text).getJSONObject("sections")
        assertEquals(setOf("appearance"), sections.keySet())
        for (forbidden in listOf("weather_city", "tools_notes", "tools_todo", "favorite_apps", "dock_apps")) {
            assertFalse("$forbidden leaked", text.contains(forbidden))
        }
    }

    @Test
    fun fullExportCoversEverySection() {
        val text = BackupCodec.build(emptyMap(), allSections, "1.8.2", "2026-12-15T12:00:00Z")
        val sections = JSONObject(text).getJSONObject("sections")
        assertEquals(allSections.map { it.id }.toSet(), sections.keySet())
        for (section in BackupCodec.Section.entries) {
            // Nullable string fields with no stored value stay out of the file on
            // purpose; arrays always export their effective value, defaults included.
            val expected = BackupCodec.fields.count {
                it.section == section && (it.default != null || it.type == BackupCodec.Type.OBJECT_ARRAY)
            }
            assertEquals(section.id, expected, sections.getJSONObject(section.id).length())
        }
    }

    @Test
    fun emptySnapshotExportsEffectiveDefaults() {
        val text = BackupCodec.build(emptyMap(), allSections, "1.8.2", "2026-12-15T12:00:00Z")
        val sections = JSONObject(text).getJSONObject("sections")
        val appearance = sections.getJSONObject("appearance")
        assertEquals("phosphor", appearance.getString("theme"))
        assertTrue(appearance.getBoolean("crt"))
        assertTrue(appearance.getBoolean("lockClock"))
        assertFalse(appearance.has("pageAnimation"))
        val launcher = sections.getJSONObject("launcher")
        assertEquals(listOf("dashboard", "weather", "agenda", "monitor", "zen"),
            launcher.getJSONArray("pages").let { (0 until it.length()).map { i -> it.getString(i) } })
        val dock = launcher.getJSONArray("dock_apps")
        assertEquals(5, dock.length())
        for (i in 0 until 5) assertTrue("slot $i must be null", dock.isNull(i))
        val tools = sections.getJSONObject("tools")
        assertEquals(25, tools.getInt("pomo_focus"))
        assertEquals(0, sections.getJSONObject("tasks").getJSONArray("tools_todo").length())
        assertEquals("", sections.getJSONObject("notes").getString("tools_notes"))
        assertTrue(sections.getJSONObject("weather").getBoolean("weather_enabled"))
        val world = tools.getJSONArray("tools_world")
        assertTrue(world.length() >= 1)
        assertEquals("local", world.getJSONObject(0).getString("label"))
    }

    @Test
    fun russianMultilineWithQuotesSurvives() {
        val notes = "Купить\n«чай», два \"стакана\" \\ и / слэш"
        val text = BackupCodec.build(snap("tools_notes" to notes),
            setOf(BackupCodec.Section.NOTES), "1.8.2", "2026-12-15T12:00:00Z")
        val value = JSONObject(text).getJSONObject("sections")
            .getJSONObject("notes").getString("tools_notes")
        assertEquals(notes, value)
    }

    @Test
    fun taskOrderAndDoneFlagsPreserved() {
        val raw = """[{"id":"b2","text":"Купить чай","done":true},{"id":"a1","text":"Забрать заказ","done":false}]"""
        val text = BackupCodec.build(snap("tools_todo" to raw),
            setOf(BackupCodec.Section.TASKS), "1.8.2", "2026-12-15T12:00:00Z")
        val tasks = JSONObject(text).getJSONObject("sections")
            .getJSONObject("tasks").getJSONArray("tools_todo")
        assertEquals(2, tasks.length())
        assertEquals("b2", tasks.getJSONObject(0).getString("id"))
        assertTrue(tasks.getJSONObject(0).getBoolean("done"))
        assertFalse(tasks.getJSONObject(1).getBoolean("done"))
    }

    @Test
    fun dockNullsKeepPositions() {
        val raw = """["com.a",null,"com.c",null,null]"""
        val text = BackupCodec.build(snap("dock_apps" to raw),
            setOf(BackupCodec.Section.LAUNCHER), "1.8.2", "2026-12-15T12:00:00Z")
        val dock = JSONObject(text).getJSONObject("sections")
            .getJSONObject("launcher").getJSONArray("dock_apps")
        assertEquals(5, dock.length())
        assertEquals("com.a", dock.getString(0))
        assertTrue(dock.isNull(1))
        assertEquals("com.c", dock.getString(2))
        assertTrue(dock.isNull(3))
        assertTrue(dock.isNull(4))
    }

    @Test
    fun selectedEmptySectionDiffersFromAbsentSection() {
        val text = BackupCodec.build(snap("tools_notes" to "", "tools_todo" to "[]"),
            setOf(BackupCodec.Section.NOTES, BackupCodec.Section.TASKS), "1.8.2", "2026-12-15T12:00:00Z")
        val sections = JSONObject(text).getJSONObject("sections")
        assertEquals(setOf("notes", "tasks"), sections.keySet())
        assertEquals("", sections.getJSONObject("notes").getString("tools_notes"))
        assertEquals(0, sections.getJSONObject("tasks").getJSONArray("tools_todo").length())
    }

    @Test
    fun storedValuesWinOverDefaults() {
        val text = BackupCodec.build(
            snap("theme" to "amber", "units" to "f", "clock24" to false, "pomo_focus" to 40),
            setOf(BackupCodec.Section.APPEARANCE, BackupCodec.Section.LAUNCHER, BackupCodec.Section.TOOLS),
            "1.8.2", "2026-12-15T12:00:00Z")
        val sections = JSONObject(text).getJSONObject("sections")
        assertEquals("amber", sections.getJSONObject("appearance").getString("theme"))
        assertFalse(sections.getJSONObject("appearance").getBoolean("clock24"))
        assertEquals("f", sections.getJSONObject("launcher").getString("units"))
        assertEquals(40, sections.getJSONObject("tools").getInt("pomo_focus"))
    }

    @Test
    fun brokenStoredJsonFallsBackToDefault() {
        val text = BackupCodec.build(snap("pages" to "{not json", "dock_apps" to "###"),
            setOf(BackupCodec.Section.LAUNCHER), "1.8.2", "2026-12-15T12:00:00Z")
        val launcher = JSONObject(text).getJSONObject("sections").getJSONObject("launcher")
        assertEquals(5, launcher.getJSONArray("pages").length())
        assertEquals("dashboard", launcher.getJSONArray("pages").getString(0))
        assertEquals(5, launcher.getJSONArray("dock_apps").length())
        assertTrue(launcher.getJSONArray("dock_apps").isNull(0))
    }

    @Test
    fun registryConstraintsMatchCodeDefaults() {
        val units = BackupCodec.field("units")!!
        assertEquals(setOf("c", "f"), units.allowed)
        assertEquals("c", units.default)
        val dock = BackupCodec.field("dock_apps")!!
        @Suppress("UNCHECKED_CAST")
        assertEquals(List(5) { null }, dock.default as List<String?>)
        val pomo = BackupCodec.field("pomo_focus")!!
        assertEquals(1..180, pomo.intRange)
        assertEquals(setOf("full", "quiet", "bare"), BackupCodec.field("lines")!!.allowed)
        assertEquals(setOf("block", "round", "led", "ascii"), BackupCodec.field("clockFont")!!.allowed)
    }

    @Test
    fun validationAcceptsOwnExportAndRejectsForeignFiles() {
        val good = BackupCodec.build(emptyMap(), allSections, "1.8.2", "2026-12-15T12:00:00Z")
        assertTrue(BackupCodec.validate(good) is BackupCodec.Validation.Ok)
        assertTrue(BackupCodec.validate("{}") is BackupCodec.Validation.Err)
        assertTrue(BackupCodec.validate("""{"format":"other.backup","schemaVersion":1,"sections":{}}""")
            is BackupCodec.Validation.Err)
        assertTrue(BackupCodec.validate("""{"format":"dev.phosphor.launcher.backup","schemaVersion":2,"sections":{}}""")
            is BackupCodec.Validation.Err)
        assertTrue(BackupCodec.validate("""{"format":"dev.phosphor.launcher.backup","schemaVersion":1,"sections":{"personal":{}}}""")
            is BackupCodec.Validation.Err)
        assertTrue(BackupCodec.validate("""{"format":"dev.phosphor.launcher.backup","schemaVersion":1,"sections":{"appearance":[]}}""")
            is BackupCodec.Validation.Err)
        assertTrue(BackupCodec.validate("not json at all") is BackupCodec.Validation.Err)
    }

    private fun doc(sectionsJson: String, version: Int = BackupCodec.SCHEMA_VERSION): String =
        """{"format":"${BackupCodec.FORMAT_ID}","schemaVersion":$version,""" +
            """"createdAt":"2026-12-15T12:00:00Z","appVersion":"1.8.2","sections":$sectionsJson}"""

    private fun reason(v: BackupCodec.Validation): String = (v as BackupCodec.Validation.Err).reason

    @Test
    fun truncatedJsonRejected() {
        val good = BackupCodec.build(emptyMap(), allSections, "1.8.2", "2026-12-15T12:00:00Z")
        for (cut in listOf(10, good.length / 2, good.length - 5)) {
            assertTrue(BackupCodec.validate(good.substring(0, cut)) is BackupCodec.Validation.Err)
        }
    }

    @Test
    fun wrongTypesRejectedWithoutConversion() {
        assertEquals("type:crt", reason(BackupCodec.validate(doc("""{"appearance":{"crt":"yes"}}"""))))
        assertEquals("type:clock24", reason(BackupCodec.validate(doc("""{"appearance":{"clock24":"true"}}"""))))
        assertEquals("type:theme", reason(BackupCodec.validate(doc("""{"appearance":{"theme":5}}"""))))
        assertEquals("type:pomo_focus", reason(BackupCodec.validate(doc("""{"tools":{"pomo_focus":"25"}}"""))))
        assertEquals("type:tools_todo", reason(
            BackupCodec.validate(doc("""{"tasks":{"tools_todo":"[]"}}"""))))
    }

    @Test
    fun futureVersionRejectedPastVersionHasNoMigration() {
        assertEquals("schema",
            reason(BackupCodec.validate(doc("""{"appearance":{}}""", version = 2))))
        assertEquals("schema",
            reason(BackupCodec.validate(doc("""{"appearance":{}}""", version = 0))))
    }

    @Test
    fun rangesAndAllowedValuesRejected() {
        assertEquals("value:pomo_focus", reason(BackupCodec.validate(doc("""{"tools":{"pomo_focus":0}}"""))))
        assertEquals("value:theme", reason(BackupCodec.validate(doc("""{"appearance":{"theme":"neon"}}"""))))
        assertEquals("value:countdown_date", reason(
            BackupCodec.validate(doc("""{"tools":{"countdown_date":"tomorrow"}}"""))))
        assertTrue(BackupCodec.validate(doc("""{"tools":{"countdown_date":"2026-12-31"}}"""))
            is BackupCodec.Validation.Ok)
    }

    @Test
    fun optionalPagesAndSwipeTargetsRoundTripButUnknownActionsAreRejected() {
        val actions = """{"a/A":"page:cat","b/B":"quick:torch","c/C":"app:d/D"}"""
        val text = BackupCodec.build(snap("pages" to """["cat","aquarium","satellites"]""",
            "dock_swipes" to actions), setOf(BackupCodec.Section.LAUNCHER), "1", "now")
        val ok = BackupCodec.validate(text) as BackupCodec.Validation.Ok
        val launcher = ok.root.getJSONObject("sections").getJSONObject("launcher")
        assertEquals("app:d/D", launcher.getJSONObject("dock_swipes").getString("c/C"))
        for (invalid in listOf("quick:bad", "page:missing", "app:bad", "url:https://example.org")) {
            assertEquals("value:dock_swipes", reason(BackupCodec.validate(text.replace("quick:torch", invalid))))
        }
    }

    @Test
    fun dockRulesRejected() {
        assertEquals("value:dock_apps", reason(
            BackupCodec.validate(doc("""{"launcher":{"dock_apps":["a","b","c"]}}"""))))
        assertEquals("value:dock_apps", reason(BackupCodec.validate(
            doc("""{"launcher":{"dock_apps":["com.x/a","com.x/a","com.y/b","com.z/c","com.w/d"]}}"""))))
        assertEquals("type:dock_apps", reason(
            BackupCodec.validate(doc("""{"launcher":{"dock_apps":[1,2,3,4,5]}}"""))))
        assertTrue(BackupCodec.validate(
            doc("""{"launcher":{"dock_apps":["com.x/a",null,null,"com.y/b",null]}}"""))
            is BackupCodec.Validation.Ok)
    }

    @Test
    fun pagesAndQuickRulesRejected() {
        assertEquals("value:pages", reason(BackupCodec.validate(doc("""{"launcher":{"pages":[]}}"""))))
        val eleven = (0..10).joinToString(",") { "\"dashboard\"" }
        assertEquals("value:pages", reason(
            BackupCodec.validate(doc("""{"launcher":{"pages":[$eleven]}}"""))))
        assertEquals("value:pages", reason(
            BackupCodec.validate(doc("""{"launcher":{"pages":["dashboard","spaceship"]}}"""))))
        val quick11 = (0..10).joinToString(",") { "\"torch\"" }
        assertEquals("value:quick", reason(
            BackupCodec.validate(doc("""{"launcher":{"quick":[$quick11]}}"""))))
        assertEquals("value:quick", reason(
            BackupCodec.validate(doc("""{"launcher":{"quick":["teleport"]}}"""))))
        // Repeated pages stay legal.
        assertTrue(BackupCodec.validate(doc("""{"launcher":{"pages":["dashboard","dashboard"]}}"""))
            is BackupCodec.Validation.Ok)
    }

    @Test
    fun taskIdsUniqueAndShapesChecked() {
        assertEquals("value:tools_todo", reason(BackupCodec.validate(doc(
            """{"tasks":{"tools_todo":[{"id":"a","text":"x","done":false},{"id":"a","text":"y","done":true}]}}"""))))
        assertEquals("value:tools_todo", reason(BackupCodec.validate(doc(
            """{"tasks":{"tools_todo":[{"id":"a","text":"x","done":"false"}]}}"""))))
        assertTrue(BackupCodec.validate(doc(
            """{"tasks":{"tools_todo":[{"id":"a","text":"x","done":false},{"id":"b","text":"y","done":true}]}}"""))
            is BackupCodec.Validation.Ok)
    }

    @Test
    fun worldZonesChecked() {
        assertEquals("value:tools_world", reason(BackupCodec.validate(doc(
            """{"tools":{"tools_world":[{"label":"x","zone":"Mars/Olympus","automatic":true}]}}"""))))
        assertTrue(BackupCodec.validate(doc(
            """{"tools":{"tools_world":[{"label":"x","zone":"Europe/Samara","automatic":true}]}}"""))
            is BackupCodec.Validation.Ok)
    }

    @Test
    fun unknownKeysSkippedUnknownSectionsRejected() {
        val v = BackupCodec.validate(doc("""{"appearance":{"crt":true,"from_future":123}}"""))
        assertTrue(v is BackupCodec.Validation.Ok)
        assertEquals("section:layouts_x",
            reason(BackupCodec.validate(doc("""{"layouts_x":{}}"""))))
    }

    @Test
    fun oldFileWithoutLayoutsImportsAndPlanIgnoresUnknownKeys() {
        val v = BackupCodec.validate(doc(
            """{"appearance":{"theme":"amber","crt_future":1},"launcher":{"pages":["dashboard"]}}""")) as BackupCodec.Validation.Ok
        val plan = BackupImport.plan(v)
        assertEquals(listOf(BackupCodec.Section.APPEARANCE, BackupCodec.Section.LAUNCHER), plan.sections)
        assertEquals("amber", plan.values["theme"])
        assertEquals(false, plan.values.containsKey("crt_future"))
        assertEquals("[\"dashboard\"]", plan.values["pages"])
    }

    @Test
    fun readCapRefusesOversizeStreams() {
        val big = ByteArray(BackupImport.MAX_BYTES + 16)
        assertTrue(BackupImport.readStream(java.io.ByteArrayInputStream(big)) is BackupImport.Read.TooLarge)
        val ok = BackupImport.readStream(java.io.ByteArrayInputStream("{}".toByteArray()))
        assertEquals("{}", (ok as BackupImport.Read.Ok).text)
    }
}