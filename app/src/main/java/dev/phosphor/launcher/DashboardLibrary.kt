package dev.phosphor.launcher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Named dashboard layouts (H3): immutable built-in presets plus user items in
 * one versioned prefs value. The active id selects what the dashboard page
 * renders; a missing or unknown id keeps the stock adaptive screen. Presets
 * never enter the stored JSON - they are re-created from resources on load,
 * so editing one always means working on a copy.
 */
object DashboardLibrary {
    const val KEY = "dashboard_layouts_v1"
    const val SUPPORTED_VERSION = 1

    /** H2 stored the selected layout as a single JSON value; migrated once. */
    private const val LEGACY_KEY = "dashboard_layout_active"

    /**
     * Custom items carry their stored [name]; built-ins resolve [nameRes]
     * through resources so parsing and validation stay free of Android.
     */
    data class Item(
        val id: String,
        val name: String,
        val layout: DashboardLayout,
        val builtIn: Boolean,
        val nameRes: Int = 0,
    )

    data class Library(val version: Int, val active: String?, val items: List<Item>) {
        fun toJson(): String = JSONObject()
            .put("version", version)
            .put("active", active ?: JSONObject.NULL)
            .put("items", JSONArray().apply {
                items.filter { !it.builtIn }.forEach { item ->
                    put(JSONObject()
                        .put("id", item.id)
                        .put("name", item.name)
                        .put("layout", JSONObject(item.layout.toJson())))
                }
            })
            .toString()

        fun withActive(id: String?): Library = copy(active = id)

        fun with(item: Item): Library =
            copy(items = items.filterNot { it.id == item.id } + item)

        /** Removing the active item falls back to the stock screen. */
        fun without(id: String): Library =
            copy(items = items.filterNot { it.id == id }, active = if (active == id) null else active)
    }

    private fun layoutOf(id: String, cells: List<Triple<String, DashboardBlock.Kind, IntArray>>): DashboardLayout =
        DashboardLayout(
            DashboardLayout.SUPPORTED_VERSION, id, id,
            cells.map { (blockId, kind, c) ->
                DashboardBlock(blockId, kind, c[0], c[1], c[2], c[3], JSONObject())
            },
        )

    /** Immutable built-ins; display names resolve through resources per call. */
    fun displayName(item: Item): String =
        if (item.builtIn) L10n.text(item.nameRes) else item.name

    fun presets(): List<Item> = listOf(
        Item(
            "preset_standard", "", layoutOf("preset_standard", listOf(
                Triple("clock", DashboardBlock.Kind.CLOCK, intArrayOf(0, 0, 12, 6)),
                Triple("weather", DashboardBlock.Kind.WEATHER, intArrayOf(0, 6, 6, 9)),
                Triple("system", DashboardBlock.Kind.SYSTEM, intArrayOf(6, 6, 6, 9)),
                Triple("quick", DashboardBlock.Kind.QUICK, intArrayOf(0, 15, 12, 9)),
            )), true, R.string.layout_preset_standard,
        ),
        Item(
            "preset_minimum", "", layoutOf("preset_minimum", listOf(
                Triple("clock", DashboardBlock.Kind.CLOCK, intArrayOf(0, 0, 12, 6)),
                Triple("weather", DashboardBlock.Kind.WEATHER, intArrayOf(0, 6, 6, 9)),
            )), true, R.string.layout_preset_minimum,
        ),
        Item(
            "preset_work", "", layoutOf("preset_work", listOf(
                Triple("clock", DashboardBlock.Kind.CLOCK, intArrayOf(0, 0, 12, 6)),
                Triple("tasks", DashboardBlock.Kind.TASKS, intArrayOf(0, 6, 6, 10)),
                Triple("events", DashboardBlock.Kind.EVENTS, intArrayOf(6, 6, 6, 10)),
                Triple("voice", DashboardBlock.Kind.VOICE, intArrayOf(6, 16, 3, 3)),
            )), true, R.string.layout_preset_work,
        ),
        Item(
            "preset_monitor", "", layoutOf("preset_monitor", listOf(
                Triple("system", DashboardBlock.Kind.SYSTEM, intArrayOf(0, 0, 6, 8)),
                Triple("net", DashboardBlock.Kind.NET, intArrayOf(6, 0, 6, 8)),
                Triple("weather", DashboardBlock.Kind.WEATHER, intArrayOf(0, 8, 6, 8)),
                Triple("quick", DashboardBlock.Kind.QUICK, intArrayOf(6, 8, 6, 8)),
                Triple("month", DashboardBlock.Kind.MONTH, intArrayOf(0, 16, 12, 8)),
            )), true, R.string.layout_preset_monitor,
        ),
    )

    fun all(lib: Library): List<Item> = presets() + lib.items

    fun find(lib: Library, id: String): Item? = all(lib).firstOrNull { it.id == id }

    /** Null when nothing is selected or the id is unknown: the stock screen. */
    fun activeLayout(lib: Library): DashboardLayout? =
        lib.active?.let { find(lib, it)?.layout }

    fun load(prefs: SharedPreferences): Library {
        val raw = prefs.getString(KEY, "").orEmpty()
        if (raw.isNotBlank()) parse(raw)?.let { return it }
        val legacy = prefs.getString(LEGACY_KEY, "").orEmpty()
        val lib = if (legacy.isBlank()) {
            Library(SUPPORTED_VERSION, null, emptyList())
        } else {
            DashboardLayout.parse(legacy)?.let {
                Library(SUPPORTED_VERSION, it.id, listOf(Item(it.id, it.name, it, false)))
            } ?: Library(SUPPORTED_VERSION, null, emptyList())
        }
        save(prefs, lib)
        prefs.edit().remove(LEGACY_KEY).apply()
        return lib
    }

    fun save(prefs: SharedPreferences, lib: Library) {
        prefs.edit().putString(KEY, lib.toJson()).apply()
    }

    /** Null on any violation: wrong version, duplicate or blank ids, bad inner layout. */
    fun parse(raw: String): Library? {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (root.optInt("version", -1) != SUPPORTED_VERSION) return null
        val arr = root.optJSONArray("items") ?: return null
        val seen = HashSet<String>()
        val items = ArrayList<Item>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: return null
            val id = o.optString("id", "").trim()
            val name = o.optString("name", "").trim()
            if (id.isEmpty() || !seen.add(id) || name.isEmpty()) return null
            val layout = DashboardLayout.parse(o.optJSONObject("layout")?.toString() ?: "") ?: return null
            items.add(Item(id, name, layout, false))
        }
        val active = when (val v = root.opt("active")) {
            null, JSONObject.NULL -> null
            else -> v.toString()
        }
        return Library(SUPPORTED_VERSION, active, items)
    }

    fun newId(): String = "lay-" + UUID.randomUUID().toString().substring(0, 8)

    /**
     * Adds every incoming custom item as a fresh copy with a fresh id and an
     * unused name ("Name", "Name 2", ...); nothing is activated.
     */
    fun importCopies(lib: Library, incoming: Library): Library {
        val taken = HashSet(lib.items.map { it.name })
        val copies = incoming.items.filter { !it.builtIn }.map {
            val id = newId()
            var name = it.name
            var suffix = 2
            while (!taken.add(name)) {
                name = "${it.name} $suffix"
                suffix++
            }
            Item(id, name, it.layout.copy(id = id, name = name), false)
        }
        return lib.copy(items = lib.items + copies)
    }
}