package dev.phosphor.launcher

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** H3 library rules: presets fit the grid, storage round-trips, imports stay copies. */
class DashboardLibraryTest {

    private fun custom(id: String, name: String = id): DashboardLibrary.Item {
        val layout = DashboardLayout(
            1, id, name,
            listOf(DashboardBlock("b1", DashboardBlock.Kind.CLOCK, 0, 0, 12, 4, org.json.JSONObject())),
        )
        return DashboardLibrary.Item(id, name, layout, false)
    }

    @Test
    fun presetsFitGridAtNormalAndLargeText() {
        for (fontScale in floatArrayOf(1f, 1.2f)) {
            for (preset in DashboardLibrary.presets()) {
                val mins = preset.layout.blocks.map {
                    DashboardGrid.minSizeFor(it.kind, fontScale)
                }
                val placed = DashboardGrid.place(preset.layout.blocks.map { it.cell() }, mins)
                assertTrue("preset ${preset.id} overflows at $fontScale", placed.all { it != null })
                assertTrue(DashboardLayout.parse(preset.layout.toJson()) != null)
            }
        }
    }

    @Test
    fun libraryRoundTrips() {
        val lib = DashboardLibrary.Library(
            1, "custom-1", listOf(custom("custom-1", "my layout")),
        )
        val back = DashboardLibrary.parse(lib.toJson())
        assertNotNull(back)
        assertEquals("custom-1", back!!.active)
        assertEquals(1, back.items.size)
        assertEquals("my layout", back.items[0].name)
        assertEquals(lib.items[0].layout.toJson(), back.items[0].layout.toJson())
    }

    @Test
    fun parseRejectsBadLibraries() {
        val good = DashboardLibrary.Library(1, "a", listOf(custom("a"))).toJson()
        assertNull(DashboardLibrary.parse(good.replace("\"version\":1", "\"version\":2")))
        assertNull(DashboardLibrary.parse(good.replace("\"name\":\"a\"", "\"name\":\"\"")))
        val dup = org.json.JSONObject(good).put("items", org.json.JSONArray().apply {
            put(org.json.JSONObject(good).getJSONArray("items").getJSONObject(0))
            put(org.json.JSONObject(good).getJSONArray("items").getJSONObject(0))
        }).toString()
        assertNull(DashboardLibrary.parse(dup))
        assertNull(DashboardLibrary.parse(good.replace("\"blocks\":", "\"blocksX\":")))
        assertNull(DashboardLibrary.parse("not-json"))
        assertNull(DashboardLibrary.parse(""))
    }

    @Test
    fun removingActiveFallsBackToStock() {
        val lib = DashboardLibrary.Library(1, "a", listOf(custom("a"), custom("b")))
        val without = lib.without("a")
        assertNull(without.active)
        assertEquals(listOf("b"), without.items.map { it.id })
        assertNull(DashboardLibrary.activeLayout(without))
        val still = lib.without("b")
        assertEquals("a", still.active)
    }

    @Test
    fun importAddsCopiesWithFreshIdsAndResolvesNames() {
        val source = DashboardLibrary.Library(1, "a", listOf(custom("a", "dup"), custom("b", "dup")))
        val target = DashboardLibrary.Library(1, "a", listOf(custom("t1", "mine"), custom("t2", "dup")))
        val merged = DashboardLibrary.importCopies(target, source)
        assertEquals(4, merged.items.size)
        assertEquals("t1", merged.items[0].id)
        assertEquals("a", merged.active)
        // Colliding names get numbered suffixes instead of duplicates.
        assertEquals(listOf("mine", "dup", "dup 2", "dup 3"), merged.items.map { it.name })
        assertNotEquals(merged.items[2].layout.id, source.items[0].layout.id)
        assertTrue(merged.items.none { it.id == "a" || it.id == "b" })
    }

    @Test
    fun presetsNeverEnterStoredJson() {
        val lib = DashboardLibrary.Library(1, "preset_work", emptyList())
        val back = DashboardLibrary.parse(lib.toJson())!!
        assertEquals(0, back.items.size)
        assertEquals("preset_work", back.active)
        assertNotNull(DashboardLibrary.find(back, "preset_work"))
    }

    @Test
    fun backupCarriesAndValidatesLayouts() {
        val lib = DashboardLibrary.Library(1, "a", listOf(custom("a")))
        val doc = BackupCodec.build(
            snapshot = mapOf(DashboardLibrary.KEY to lib.toJson()),
            sections = setOf(BackupCodec.Section.LAYOUTS),
            appVersion = "1.8.2",
            createdAt = "2026-12-15T00:00:00Z",
        )
        val valid = BackupCodec.validate(doc)
        assertTrue(valid is BackupCodec.Validation.Ok)
        val plan = BackupImport.plan((valid as BackupCodec.Validation.Ok))
        assertEquals(BackupCodec.Section.LAYOUTS, plan.sections.single())
        assertEquals(lib.toJson(), plan.values[DashboardLibrary.KEY])

        val brokenLib = lib.toJson().replace("\"blocks\":", "\"blocksX\":")
        val broken = BackupCodec.build(
            snapshot = mapOf(DashboardLibrary.KEY to brokenLib),
            sections = setOf(BackupCodec.Section.LAYOUTS),
            appVersion = "1.8.2",
            createdAt = "2026-12-15T00:00:00Z",
        )
        assertTrue(BackupCodec.validate(broken) is BackupCodec.Validation.Err)

        // No stored library exports an empty one; import then replaces it as well.
        val empty = BackupCodec.build(
            snapshot = mapOf(DashboardLibrary.KEY to null),
            sections = setOf(BackupCodec.Section.LAYOUTS),
            appVersion = "1.8.2",
            createdAt = "2026-12-15T00:00:00Z",
        )
        val emptyLib = org.json.JSONObject(empty)
            .getJSONObject("sections").getJSONObject("layouts")
            .getString(DashboardLibrary.KEY)
        assertEquals(0, DashboardLibrary.parse(emptyLib)!!.items.size)
    }

    @Test
    fun legacySingleLayoutMigratesOnce() {
        val layout = custom("old", "legacy layout")
        val prefs = FakePrefs(mutableMapOf(
            "dashboard_layout_active" to layout.layout.toJson(),
        ))
        val lib = DashboardLibrary.load(prefs)
        assertEquals("old", lib.active)
        assertEquals("legacy layout", lib.items.single().name)
        assertFalse(prefs.map.containsKey("dashboard_layout_active"))
        assertTrue(prefs.map.containsKey(DashboardLibrary.KEY))
        val again = DashboardLibrary.load(prefs)
        assertEquals("old", again.active)
    }

    @Test
    fun emptyLibraryKeepsStockScreen() {
        val lib = DashboardLibrary.load(FakePrefs(mutableMapOf()))
        assertNull(lib.active)
        assertTrue(lib.items.isEmpty())
        assertNull(DashboardLibrary.activeLayout(lib))
    }
}

/** In-memory SharedPreferences for JVM tests; no Android runtime involved. */
private class FakePrefs(val map: MutableMap<String, Any?>) : SharedPreferences {
    override fun getAll(): MutableMap<String, *> = HashMap(map)

    override fun getString(key: String, defValue: String?): String? = map[key] as String? ?: defValue

    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        @Suppress("UNCHECKED_CAST") (map[key] as MutableSet<String>?) ?: defValues

    override fun getInt(key: String, defValue: Int): Int = map[key] as Int? ?: defValue

    override fun getLong(key: String, defValue: Long): Long = map[key] as Long? ?: defValue

    override fun getFloat(key: String, defValue: Float): Float = map[key] as Float? ?: defValue

    override fun getBoolean(key: String, defValue: Boolean): Boolean = map[key] as Boolean? ?: defValue

    override fun contains(key: String): Boolean = map.containsKey(key)

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editor : SharedPreferences.Editor {
        override fun putString(key: String, value: String?) = apply { map[key] = value }

        override fun putStringSet(key: String, values: MutableSet<String>?) = apply { map[key] = values }

        override fun putInt(key: String, value: Int) = apply { map[key] = value }

        override fun putLong(key: String, value: Long) = apply { map[key] = value }

        override fun putFloat(key: String, value: Float) = apply { map[key] = value }

        override fun putBoolean(key: String, value: Boolean) = apply { map[key] = value }

        override fun remove(key: String) = apply { map.remove(key) }

        override fun clear() = apply { map.clear() }

        override fun apply() = Unit

        override fun commit(): Boolean = true
    }
}