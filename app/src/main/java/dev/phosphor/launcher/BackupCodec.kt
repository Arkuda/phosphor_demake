package dev.phosphor.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId

/**
 * Portable backup format: one field registry shared by export (B1) and, later,
 * import validation and rollback (B2). Values are written in their effective
 * form with defaults included, so a missing key and an intentional empty list
 * stay distinguishable in the file. Snapshot values are the raw stored prefs
 * values (`null` when the key is absent); the codec owns every default,
 * constraint and conversion rule.
 */
object BackupCodec {
    const val FORMAT_ID = "dev.phosphor.launcher.backup"
    const val SCHEMA_VERSION = 1

    /** `personal` sections require an explicit opt-in and an unencrypted-file warning. */
    enum class Section(val id: String, val personal: Boolean) {
        APPEARANCE("appearance", false),
        LAUNCHER("launcher", false),
        TOOLS("tools", false),
        WEATHER("weather", true),
        NOTES("notes", true),
        TASKS("tasks", true),
        /** Named dashboard layouts (H3); never personal, replaced only on explicit choice. */
        LAYOUTS("layouts", false),
    }

    enum class Type { STRING, BOOL, INT, TEXT_ARRAY, NULLABLE_ARRAY, OBJECT, OBJECT_ARRAY }

    data class Field(
        val key: String,
        val section: Section,
        val type: Type,
        val default: Any?,
        val allowed: Set<String>? = null,
        val intRange: IntRange? = null,
    )

    private val inks = Inks.all.map { it.name }.toSet()

    // Ordered IDs shared by the pickers, dock shortcuts and backup validation.
    val pageKinds = setOf(
        "dashboard", "weather", "inbox", "monitor", "zen", "art", "agenda", "media",
        "apps", "favorites", "today", "notes", "todo", "pomodoro", "calc", "world",
        "sky", "battery", "storage", "fetch", "donut", "fire", "life", "pipes",
        "countdown", "progress", "binary", "fortune", "cat", "aquarium", "satellites",
        "living", "briefing", "console")

    val quickActions = setOf(
        "torch", "wifi", "bluetooth", "sound", "do not disturb", "location",
        "battery saver", "settings", "internet", "alarm", "calendar", "camera",
        "calc", "notifications", "display", "volume", "airplane mode", "hotspot",
        "search", "voicenote", "console", "briefing", "living")

    /** Component strings are kept verbatim; only shape is checked, never resolved. */
    fun componentOk(s: String): Boolean {
        val t = s.trim()
        if (t.isEmpty() || t.any { it.isWhitespace() }) return false
        val pkg = t.substringBefore('/')
        if (pkg.isEmpty()) return false
        val cls = t.substringAfter('/', "")
        return cls.isEmpty() || cls.isNotEmpty()
    }

    val fields: List<Field> = listOf(
        // Appearance: everything the launcher renders, no system wallpaper assignment.
        Field("theme", Section.APPEARANCE, Type.STRING, "phosphor", allowed = inks),
        Field(ThemePacks.LIBRARY, Section.APPEARANCE, Type.STRING, "[]"),
        Field("themeCue", Section.APPEARANCE, Type.STRING, "click", setOf("click", "key", "dial", "step")),
        Field("themeSounds", Section.APPEARANCE, Type.BOOL, false),
        Field("worldBackdrop", Section.APPEARANCE, Type.BOOL, false),
        Field("worldSector", Section.APPEARANCE, Type.INT, 0, intRange = 0..3),
        Field("lockWorld", Section.APPEARANCE, Type.BOOL, false),
        Field("ambience", Section.APPEARANCE, Type.STRING, "rain",
            setOf("off", "rain", "stars", "embers", "snow")),
        Field("winterSnow", Section.APPEARANCE, Type.INT, 2, intRange = 0..3),
        Field("winterFrost", Section.APPEARANCE, Type.INT, 2, intRange = 0..3),
        Field("winterLight", Section.APPEARANCE, Type.INT, 2, intRange = 0..3),
        Field("crt", Section.APPEARANCE, Type.BOOL, true),
        Field("frames", Section.APPEARANCE, Type.BOOL, true),
        Field("lines", Section.APPEARANCE, Type.STRING, "full", setOf("full", "quiet", "bare")),
        Field("clock24", Section.APPEARANCE, Type.BOOL, true),
        Field("clockFont", Section.APPEARANCE, Type.STRING, "block",
            setOf("block", "round", "led", "ascii")),
        Field("textSize", Section.APPEARANCE, Type.STRING, "medium",
            setOf("small", "medium", "large", "xl")),
        Field("pageAnimation", Section.APPEARANCE, Type.STRING, null,
            allowed = PageAnimation.entries.map { it.key }.toSet()),
        // Mirrors AsciiArt.DEFAULT_PIECE ("night-coast").
        Field("ascii_piece", Section.APPEARANCE, Type.STRING, "night-coast"),
        Field("ascii_mono", Section.APPEARANCE, Type.BOOL, false),
        Field("ascii_zen", Section.APPEARANCE, Type.BOOL, false),
        Field("weather_art", Section.APPEARANCE, Type.STRING, null,
            allowed = WeatherArtStyle.entries.map { it.key }.toSet()),
        Field("lockTheme", Section.APPEARANCE, Type.STRING, "match", allowed = setOf("match") + inks),
        Field("lockClock", Section.APPEARANCE, Type.BOOL, true),
        Field("lockWeather", Section.APPEARANCE, Type.BOOL, true),
        Field("lockBattery", Section.APPEARANCE, Type.BOOL, true),
        Field("lockEvent", Section.APPEARANCE, Type.BOOL, true),
        Field("lockNotifications", Section.APPEARANCE, Type.BOOL, true),
        Field("lockStat", Section.APPEARANCE, Type.STRING, "none",
            setOf("none", "battery", "day", "year", "weather")),
        // Launcher: component keys and order only, never resolved AppEntry objects.
        Field("language", Section.LAUNCHER, Type.STRING, "en", setOf("en", "ru")),
        Field("units", Section.LAUNCHER, Type.STRING, "c", setOf("c", "f")),
        Field("pages", Section.LAUNCHER, Type.TEXT_ARRAY,
            listOf("dashboard", "weather", "agenda", "monitor", "zen")),
        Field("quick", Section.LAUNCHER, Type.TEXT_ARRAY, emptyList<String>()),
        Field("dock_apps", Section.LAUNCHER, Type.NULLABLE_ARRAY, List(5) { null }),
        Field("dock_names", Section.LAUNCHER, Type.OBJECT, JSONObject()),
        Field("dock_swipes", Section.LAUNCHER, Type.OBJECT, JSONObject()),
        Field("cat_companion", Section.LAUNCHER, Type.BOOL, false),
        Field("favorite_apps", Section.LAUNCHER, Type.TEXT_ARRAY, emptyList<String>()),
        Field("favorites_grid", Section.LAUNCHER, Type.BOOL, false),
        // Tools: world clocks, countdown target and Pomodoro settings, no running session.
        Field("tools_world", Section.TOOLS, Type.OBJECT_ARRAY, null),
        Field("countdown_date", Section.TOOLS, Type.STRING, null),
        Field("pomo_focus", Section.TOOLS, Type.INT, 25, intRange = 1..180),
        Field("pomo_short", Section.TOOLS, Type.INT, 5, intRange = 1..180),
        Field("pomo_long", Section.TOOLS, Type.INT, 15, intRange = 1..180),
        Field("pomo_sound", Section.TOOLS, Type.BOOL, true),
        // Personal sections, written only on an explicit choice.
        Field("weather_city", Section.WEATHER, Type.STRING, null),
        Field("weather_enabled", Section.WEATHER, Type.BOOL, true),
        Field("tools_notes", Section.NOTES, Type.STRING, ""),
        Field("tools_todo", Section.TASKS, Type.OBJECT_ARRAY, emptyList<JSONObject>()),
        // Layouts: the whole versioned library value. Always exported (empty
        // library when nothing is stored); a file without the section leaves
        // the device library untouched on import.
        Field(
            DashboardLibrary.KEY, Section.LAYOUTS, Type.STRING,
            DashboardLibrary.Library(DashboardLibrary.SUPPORTED_VERSION, null, emptyList()).toJson(),
        ),
    )

    private fun validDockComponent(value: String) =
        value.indexOf('/') in 1 until value.lastIndex && value.indexOf('/') == value.lastIndexOf('/') &&
            value.none { it.isWhitespace() || it == ':' }

    fun field(key: String): Field? = fields.firstOrNull { it.key == key }

    fun sectionFor(id: String): Section? = Section.entries.firstOrNull { it.id == id }

    /** Default world clocks, mirroring the Tools migration when `tools_world` is absent. */
    fun defaultWorld(): JSONArray {
        val local = ZoneId.systemDefault().id
        val array = JSONArray()
        fun add(label: String, zone: String) {
            array.put(JSONObject().put("label", label).put("zone", zone).put("automatic", true))
        }
        add("local", local)
        for (zone in listOf("Europe/London", "America/New_York", "Asia/Tokyo")) {
            if (zone != local) add(zone.substringAfterLast('/').replace('_', ' ').lowercase(), zone)
        }
        return array
    }

    /**
     * Builds the backup document. `snapshot` carries stored values keyed by prefs
     * key (`null` when absent); only [sections] are written. Nullable fields that
     * are absent stay out of the file so a later restore cannot erase a setting
     * that was never configured.
     */
    fun build(
        snapshot: Map<String, Any?>,
        sections: Set<Section>,
        appVersion: String,
        createdAt: String,
    ): String {
        val root = JSONObject()
            .put("format", FORMAT_ID)
            .put("schemaVersion", SCHEMA_VERSION)
            .put("createdAt", createdAt)
            .put("appVersion", appVersion)
        val body = JSONObject()
        for (field in fields) {
            if (field.section !in sections) continue
            val value = effective(field, snapshot) ?: continue
            val sectionObject = body.optJSONObject(field.section.id)
                ?: JSONObject().also { body.put(field.section.id, it) }
            sectionObject.put(field.key, value)
        }
        root.put("sections", body)
        return root.toString()
    }

    private fun effective(field: Field, snapshot: Map<String, Any?>): Any? {
        val stored = snapshot[field.key]
        return when (field.type) {
            Type.BOOL -> stored as? Boolean ?: field.default as Boolean
            Type.INT -> stored as? Int ?: field.default as Int
            Type.STRING -> {
                val value = stored as? String
                if (value != null) value
                else field.default as String? ?: return null
            }
            Type.TEXT_ARRAY -> arrayFrom(stored, field.default as List<String>, nullable = false)
            Type.NULLABLE_ARRAY -> arrayFrom(stored, field.default as List<String?>, nullable = true)
            Type.OBJECT -> objectFrom(stored, field.default as JSONObject)
            Type.OBJECT_ARRAY -> {
                val fallback = if (field.key == "tools_world") {
                    val world = defaultWorld()
                    (0 until world.length()).map { world.get(it) }
                } else {
                    field.default as List<Any?>
                }
                arrayFrom(stored, fallback, nullable = false)
            }
        }
    }

    private fun arrayFrom(stored: Any?, fallback: List<Any?>, nullable: Boolean): JSONArray {
        val source = (stored as? String)?.let { runCatching { JSONArray(it) }.getOrNull() }
            ?: return buildArray(fallback, nullable)
        val result = JSONArray()
        for (i in 0 until source.length()) {
            val value = if (source.isNull(i)) null else source.get(i)
            when {
                value != null -> result.put(value)
                nullable -> result.put(JSONObject.NULL)
            }
        }
        return result
    }

    private fun buildArray(items: List<Any?>, nullable: Boolean): JSONArray {
        val result = JSONArray()
        for (item in items) {
            if (item == null) {
                if (nullable) result.put(JSONObject.NULL)
            } else result.put(item)
        }
        return result
    }

    private fun objectFrom(stored: Any?, fallback: JSONObject): JSONObject {
        val source = (stored as? String)?.let { runCatching { JSONObject(it) }.getOrNull() }
        return source ?: JSONObject(fallback.toString())
    }

    sealed interface Validation {
        data class Ok(val root: JSONObject) : Validation
        data class Err(val reason: String) : Validation
    }

    /**
     * Envelope check shared by import and rollback: known format id, supported
     * schema version and a sections object with known section ids only.
     */
    fun validate(text: String): Validation {
        var root = runCatching { JSONObject(text) }.getOrNull()
            ?: return Validation.Err("not-json")
        if (root.optString("format") != FORMAT_ID) return Validation.Err("format")
        val version = root.optInt("schemaVersion", -1)
        if (version != SCHEMA_VERSION) {
            // Past versions upgrade through explicit transformations only; a
            // future version is refused outright.
            val migrated = (if (version in 1 until SCHEMA_VERSION) migrate(root, version) else null)
                ?: return Validation.Err("schema")
            root = migrated
        }
        val sections = root.optJSONObject("sections") ?: return Validation.Err("sections")
        for (name in sections.keys()) {
            if (sectionFor(name) == null) return Validation.Err("section:$name")
            sections.optJSONObject(name) ?: return Validation.Err("section-type:$name")
        }
        // Deep pass: every known key must carry a value of its declared type and
        // pass its ranges. Unknown keys are ignored here and never reach prefs.
        for (name in sections.keys()) {
            val obj = sections.getJSONObject(name)
            for (key in obj.keys()) {
                val field = field(key) ?: continue
                val error = checkValue(field, obj.get(key))
                if (error != null) return Validation.Err(error)
            }
        }
        return Validation.Ok(root)
    }

    /** Explicit upgrades from older schema versions; empty until v2 ships. */
    private fun migrate(root: JSONObject, from: Int): JSONObject? = null

    /**
     * Type and range check for one stored value, without implicit conversions:
     * a JSON number is not a string, a string is not a boolean, and so on.
     */
    internal fun checkValue(f: Field, raw: Any?): String? {
        return when (f.type) {
        Type.BOOL -> if (raw is Boolean) null else "type:${f.key}"
        Type.INT -> when {
            raw !is Int -> "type:${f.key}"
            f.intRange != null && raw !in f.intRange!! -> "value:${f.key}"
            else -> null
        }
        Type.STRING -> {
            val s = raw as? String ?: return "type:${f.key}"
            if (f.key == ThemePacks.LIBRARY && ThemePacks.parseLibrary(s) == null) return "value:${f.key}"
            if (f.key == DashboardLibrary.KEY && DashboardLibrary.parse(s) == null) {
                return "value:${f.key}"
            }
            if (f.allowed != null && s !in f.allowed!!) return "value:${f.key}"
            if (f.key == "countdown_date" && s.isNotEmpty() &&
                runCatching { java.time.LocalDate.parse(s, java.time.format.DateTimeFormatter.ISO_LOCAL_DATE) }
                    .isFailure
            ) return "value:${f.key}"
            null
        }
        Type.TEXT_ARRAY -> {
            val arr = raw as? JSONArray ?: return "type:${f.key}"
            for (i in 0 until arr.length()) if (arr.get(i) !is String) return "type:${f.key}"
            val list = (0 until arr.length()).map { arr.getString(it) }
            when (f.key) {
                "pages" -> {
                    if (list.isEmpty() || list.size > 10) return "value:pages"
                    if (list.any { it !in pageKinds }) return "value:pages"
                }
                "quick" -> {
                    if (list.size > 10 || list.distinct().size != list.size) return "value:quick"
                    if (list.any { it !in quickActions }) return "value:quick"
                }
                "favorite_apps" -> {
                    if (list.any { !componentOk(it) }) return "value:favorite_apps"
                }
            }
            null
        }
        Type.NULLABLE_ARRAY -> {
            val arr = raw as? JSONArray ?: return "type:${f.key}"
            if (arr.length() != 5) return "value:${f.key}"
            val seen = HashSet<String>()
            for (i in 0 until arr.length()) {
                val v = if (arr.isNull(i)) null else arr.get(i) as? String
                    ?: return "type:${f.key}"
                if (v != null) {
                    if (!componentOk(v) || !seen.add(v)) return "value:${f.key}"
                }
            }
            null
        }
        Type.OBJECT -> {
            val o = raw as? JSONObject ?: return "type:${f.key}"
            for (k in o.keys()) {
                val value = o.get(k) as? String ?: return "type:${f.key}"
                if (f.key == "dock_swipes") {
                    val id = value.substringAfter(':', "")
                    val valid = when (value.substringBefore(':')) {
                        "app" -> validDockComponent(id)
                        "page" -> id in pageKinds
                        "quick" -> id in quickActions
                        else -> false
                    }
                    if (!validDockComponent(k) || !valid) return "value:dock_swipes"
                }
            }
            null
        }
        Type.OBJECT_ARRAY -> {
            val arr = raw as? JSONArray ?: return "type:${f.key}"
            val ids = HashSet<String>()
            for (i in 0 until arr.length()) {
                val o = arr.get(i) as? JSONObject ?: return "type:${f.key}"
                when (f.key) {
                    "tools_world" -> {
                        if (o.opt("label") !is String) return "value:tools_world"
                        if (runCatching { ZoneId.of(o.optString("zone")) }.isFailure) return "value:tools_world"
                        if (o.has("automatic") && o.get("automatic") !is Boolean) return "value:tools_world"
                    }
                    "tools_todo" -> {
                        val id = o.optString("id")
                        if (id.isEmpty() || !ids.add(id)) return "value:tools_todo"
                        if (o.opt("text") !is String) return "value:tools_todo"
                        if (o.opt("done") !is Boolean) return "value:tools_todo"
                    }
                }
            }
            null
        }
        }
    }
}