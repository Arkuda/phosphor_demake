package dev.phosphor.launcher

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class ThemePack(val name: String, val values: Map<String, Any>) {
    val ink get() = Inks.get(values.getValue("theme") as String)
    val weather get() = WeatherArtStyle.fromKey(values.getValue("weather_art") as String)

    fun encode(): String = JSONObject().put("format", ThemePacks.FORMAT).put("version", 1)
        .put("name", name).put("appearance", JSONObject(values)).toString()

    fun applyTo(prefs: SharedPreferences) {
        val editor = prefs.edit()
        for ((key, value) in values) when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is String -> editor.putString(key, value)
            is Int -> editor.putInt(key, value)
        }
        editor.apply()
    }
}

/** A theme is a snapshot, not an overlay that keeps overwriting the user's later edits. */
internal object ThemePacks {
    const val FORMAT = "dev.phosphor.launcher.theme"
    const val LIBRARY = "theme_library_v1"
    const val LIMIT = 64
    const val MAX_NAME = 48
    private val keys = setOf("theme", "ambience", "weather_art", "clockFont", "frames", "lines", "crt",
        "pageAnimation", "themeCue", "worldBackdrop", "worldSector", "winterSnow", "winterFrost", "winterLight")

    private fun preset(title: String, id: String, font: String, sky: String, scene: String, transition: String,
                       cue: String, lines: String = "full", glass: Boolean = true, sector: Int? = null) =
        ThemePack(title, mapOf("theme" to id, "clockFont" to font, "ambience" to sky, "weather_art" to scene,
            "pageAnimation" to transition, "themeCue" to cue, "lines" to lines, "frames" to true, "crt" to glass,
            "worldBackdrop" to (sector != null), "worldSector" to (sector ?: 0)))

    val presets = listOf(
        preset("SOVIET-86", "soviet_86", "ascii", "off", "winter_station", "terminal", "key"),
        preset("NOSTROMO", "nostromo", "block", "stars", "terminal", "crt", "step"),
        preset("SUBMARINE", "submarine", "led", "off", "reef", "crt", "dial", "quiet"),
        preset("NUMITRON", "numitron", "round", "embers", "postcard", "crt", "click", "quiet"),
        preset("ARCTIC BASE", "arctic_base", "block", "snow", "winter_forest", "terminal", "step", glass = false),
        preset("BLACKBOX", "blackbox", "ascii", "off", "terminal", "none", "key", glass = false),
        preset("RADIO SHACK", "radio_shack", "led", "off", "forest_lake", "terminal", "dial", glass = false),
        preset("TOKYO 2099", "tokyo_2099", "round", "rain", "baked", "matrix", "key", sector = 3),
        preset("PAPER TERMINAL", "paper_terminal", "ascii", "off", "postcard", "none", "click", glass = false),
        preset("DEEP SPACE", "deep_space", "block", "stars", "orbital", "matrix", "step", "quiet")
    )

    private val paletteNames = presets.associate { it.values.getValue("theme") to it.name }
    fun paletteName(id: String): String? = paletteNames[id]

    fun capture(prefs: SharedPreferences, name: String): ThemePack {
        val map = mutableMapOf<String, Any>()
        for (key in keys) {
            val field = BackupCodec.field(key)!!
            map[key] = when (field.type) {
                BackupCodec.Type.BOOL -> prefs.getBoolean(key, field.default as Boolean)
                BackupCodec.Type.INT -> prefs.getInt(key, field.default as Int)
                else -> prefs.getString(key, null) ?: field.default ?: when (key) {
                    "pageAnimation" -> PageAnimation.CRT.key
                    else -> WeatherArtStyle.LANDSCAPE.key
                }
            }
        }
        return ThemePack(name, map)
    }

    fun validName(name: String) = name.isNotBlank() && name.length <= MAX_NAME && name == name.trim() &&
        name.none { it.isISOControl() || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' }

    private val optional = setOf("winterSnow", "winterFrost", "winterLight")
    private fun read(obj: JSONObject): ThemePack {
        require(obj.get("format") == FORMAT && obj.get("version") == 1 && obj.length() == 4)
        val name = obj.get("name") as String
        require(validName(name))
        val appearance = obj.getJSONObject("appearance")
        val map = mutableMapOf<String, Any>()
        for (key in appearance.keys()) {
            val value = appearance.get(key)
            require(key in keys && BackupCodec.checkValue(BackupCodec.field(key)!!, value) == null)
            map[key] = value
        }
        require(keys.all { it in map || it in optional })
        return ThemePack(name, map)
    }

    fun decode(raw: String): ThemePack? = runCatching {
        require(raw.length <= 8192)
        val parser = org.json.JSONTokener(raw)
        val pack = read(parser.nextValue() as JSONObject)
        require(parser.nextClean() == '\u0000')
        pack
    }.getOrNull()

    fun parseLibrary(raw: String): List<ThemePack>? = runCatching {
        val array = JSONArray(raw)
        require(array.length() <= LIMIT)
        val names = HashSet<String>()
        List(array.length()) { i ->
            read(array.getJSONObject(i)).also { require(names.add(it.name.lowercase(Locale.ROOT))) }
        }
    }.getOrNull()

    fun saved(prefs: SharedPreferences): List<ThemePack> = parseLibrary(prefs.getString(LIBRARY, "[]")!!) ?: emptyList()

    fun save(prefs: SharedPreferences, items: List<ThemePack>) {
        val data = JSONArray()
        items.forEach { data.put(JSONObject(it.encode())) }
        prefs.edit().putString(LIBRARY, data.toString()).apply()
    }

    fun uniqueName(name: String, existing: List<ThemePack>): String {
        var result = name
        var i = 2
        while (existing.any { it.name.equals(result, true) }) {
            val suffix = " $i"
            result = name.take(MAX_NAME - suffix.length).trimEnd { it.isHighSurrogate() || it.isWhitespace() } + suffix
            i++
        }
        return result
    }
}
