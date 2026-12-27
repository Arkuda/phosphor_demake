package dev.phosphor.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ThemePacksTest {
    private val source = ThemePacks.presets.first()

    @Test fun collectionsSurviveFileAndLauncherBackup() {
        val library = JSONArray()
        for (pack in ThemePacks.presets) {
            assertEquals(pack, ThemePacks.decode(pack.encode()))
            assertEquals(pack.values["theme"], pack.ink.name)
            assertEquals(pack.values["weather_art"], pack.weather.key)
            library.put(JSONObject(pack.encode()))
        }
        val text = BackupCodec.build(mapOf(ThemePacks.LIBRARY to library.toString(),
            "pages" to "[\"living\",\"briefing\",\"console\"]", "dock_swipes" to "{\"x/X\":\"quick:console\"}",
            "quick" to "[\"console\",\"briefing\",\"living\"]"),
            setOf(BackupCodec.Section.APPEARANCE, BackupCodec.Section.LAUNCHER), "1", "now")
        val ok = BackupCodec.validate(text) as BackupCodec.Validation.Ok
        val sections = ok.root.getJSONObject("sections")
        assertEquals("console", sections.getJSONObject("launcher").getJSONArray("pages").getString(2))
        assertEquals(ThemePacks.presets, ThemePacks.parseLibrary(sections.getJSONObject("appearance").getString(ThemePacks.LIBRARY)))
    }

    @Test fun weatherScenesRoundTripIndependentlyOfTheHomeBackdrop() {
        for ((sector, id) in listOf("living_station", "living_forest", "living_lake", "living_city").withIndex()) {
            val changed = source.copy(values = source.values + mapOf("weather_art" to id, "worldBackdrop" to false))
            val restored = ThemePacks.decode(changed.encode())!!
            assertEquals(sector, restored.weather.sector)
            assertEquals(false, restored.values["worldBackdrop"])
        }
        assertNull(WeatherArtStyle.fromKey("forest_lake").sector)
    }

    @Test fun foreignSettingsCannotChangePersonalDataOrEnableSound() {
        for ((key, value) in mapOf("tools_notes" to "x", "language" to "en", "themeSounds" to true,
            "worldSector" to 4, "frames" to "false", "weather_art" to "file:///x", "theme" to "missing",
            "lockWorld" to true, "worldBackdrop" to 1, "winterFrost" to -1)) {
            val invalid = JSONObject(source.encode())
            invalid.getJSONObject("appearance").put(key, value)
            assertNull(key, ThemePacks.decode(invalid.toString()))
            assertNull(key, ThemePacks.parseLibrary(JSONArray().put(invalid).toString()))
        }
        assertNull(ThemePacks.decode(source.encode()+" {}"))
        assertNull(ThemePacks.decode(JSONObject(source.encode()).put("version", 2).toString()))
        assertNull(ThemePacks.decode(source.copy(name = "\nредактор").encode()))
    }

    @Test fun duplicateImportsKeepBothWithoutSplittingUnicode() {
        val first = source.copy(name = "а".repeat(45) + "\ud83c\udf12")
        val second = ThemePacks.uniqueName(first.name, listOf(first))
        assertEquals("а".repeat(45) + " 2", second)
        val original = JSONObject(first.encode())
        assertNull(ThemePacks.parseLibrary(JSONArray().put(original).put(original).toString()))
        assertEquals(first, ThemePacks.decode(first.encode()))
    }
}
