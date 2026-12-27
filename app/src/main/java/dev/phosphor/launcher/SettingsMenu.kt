package dev.phosphor.launcher

import android.Manifest
import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Settings navigation inside one full-screen overlay. Levels are addressed by
 * stable IDs instead of row positions, so reordering rows cannot rebind an
 * action to the wrong button. The header arrow and the system Back pop one
 * level; at the root they close the menu. Scroll position is kept per visited
 * path, and any watched preference change rebuilds the open panel in place
 * (language, theme and text size changes redraw immediately).
 */
class SettingsMenu(private val host: MainActivity, initialSection: String) {

    private val prefs = host.prefs
    private val path = mutableListOf(initialSection)
    private var weatherDraft = WeatherArtStyle.fromKey(prefs.getString("weather_art", null))
    private val scrolls = HashMap<String, Int>()
    private val backupSelection = linkedSetOf(
        BackupCodec.Section.APPEARANCE, BackupCodec.Section.LAUNCHER, BackupCodec.Section.TOOLS)
    private var root: LinearLayout? = null
    private var scroller: ScrollView? = null
    private var rebuildPosted = false

    private companion object {
        const val ROOT = "root"
        const val WEATHER = "weather"
        const val WEATHER_STYLE = "weather_style"

        /** Keys whose change must redraw the panel; volatile caches are ignored. */
        val WATCHED = setOf(
            "language", "theme", "textSize", "ambience", "crt", "frames", "lines",
            "winterSnow", "winterFrost", "winterLight",
            "worldBackdrop", "worldSector", "lockWorld", "themeSounds", "themeCue", ThemePacks.LIBRARY,
            "clock24", "clockFont", "units", "pageAnimation", "pages", "quick", "ascii_piece",
            "weather_art", "weather_city", "weather_enabled",
            "lockTheme", "lockClock", "lockWeather", "lockBattery", "lockEvent",
            "lockNotifications", "lockStat",
            DashboardLibrary.KEY,
        )
    }

    private sealed interface Item
    private data class Row(
        val id: String, val title: String, val value: String? = null,
        val navigates: Boolean = false, val action: () -> Unit
    ) : Item
    private data class Caption(val title: String) : Item

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key in WATCHED && !rebuildPosted) {
            rebuildPosted = true
            root?.post { rebuildPosted = false; rebuild() }
        }
    }

    fun show() {
        val panel = TerminalOverlay.panel(host, Inks.get(prefs.getString("theme", "phosphor")))
        root = panel
        rebuild()
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        TerminalOverlay.push(host, panel,
            onBack = {
                // Also runs on programmatic close (onDestroy → dismissAll):
                // never re-open a parent here, just clean up.
                prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
                root = null
                scroller = null
                host.onSettingsClosed()
            },
            onBackKey = { onBackKey() })
    }

    fun dismiss() {
        root?.let { TerminalOverlay.close(it) }
    }

    /** Redraws an open panel after the layout library changed elsewhere. */
    internal fun refresh() {
        if (root != null) rebuild()
    }

    /** System Back: pop one level. False at the root lets the overlay close itself. */
    fun onBackKey(): Boolean {
        if (path.size > 1) { goUp(); return true }
        return false
    }

    private fun headerBack() {
        if (path.size > 1) goUp() else dismiss()
    }

    private fun goTo(id: String) {
        saveScroll(); scroller = null; path.add(id); rebuild()
    }

    private fun goUp() {
        saveScroll(); scroller = null; path.removeAt(path.lastIndex); rebuild()
    }

    private fun scrollKey() = path.joinToString("/")

    private fun saveScroll() {
        scroller?.let { scrolls[scrollKey()] = it.scrollY }
    }

    private fun title(): String = when (path.last()) {
        "language" -> L10n.text(R.string.menus_language)
        "home" -> L10n.text(R.string.menus_home)
        "appearance" -> L10n.text(R.string.menus_appearance)
        "packs" -> L10n.text(R.string.packs_title)
        WEATHER -> L10n.text(R.string.menus_weather_location)
        WEATHER_STYLE -> L10n.text(R.string.menus_ascii_weather)
        "lock" -> L10n.text(R.string.menus_lock_screen)
        "backup" -> L10n.text(R.string.menus_backup)
        "layouts" -> L10n.text(R.string.menus_layouts)
        "system" -> L10n.text(R.string.menus_system)
        else -> L10n.text(R.string.menus_settings)
    }

    private fun rebuild() {
        saveScroll()
        val target = scrolls[scrollKey()] ?: 0
        val r = root ?: return
        val ink = Inks.get(prefs.getString("theme", "phosphor"))
        val level = path.last()
        host.setWeatherPreviewVisible(level == WEATHER_STYLE)
        r.removeAllViews()
        r.setBackgroundColor(ink.bg)
        r.addView(TerminalOverlay.header(host, ink, title()) { headerBack() })
        val sv = if (level == WEATHER_STYLE) {
            WeatherStyleChooser.addTo(host, r, ink, weatherDraft, onSelect = { weatherDraft = it }) {
                if (weatherDraft != WeatherArtStyle.fromKey(prefs.getString("weather_art", null))) {
                    prefs.edit().putString("weather_art", weatherDraft.key).apply()
                }
                goUp()
            }
        } else {
            val col = LinearLayout(TerminalOverlay.safe(host)).apply { orientation = LinearLayout.VERTICAL }
            buildLevel(level, col, ink)
            TerminalOverlay.scrollable(host, col).also { r.addView(it, LinearLayout.LayoutParams(-1, 0, 1f)) }
        }
        scroller = sv
        sv.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                sv.viewTreeObserver.removeOnGlobalLayoutListener(this)
                if (target > 0) sv.scrollTo(0, target)
            }
        })
    }

    // ------------------------------------------------------------------ levels

    private fun buildLevel(level: String, col: LinearLayout, ink: Ink) {
        when (level) {
            ROOT -> {
                row(col, ink, Row("language", L10n.text(R.string.menus_language), languageName(), true) { goTo("language") })
                row(col, ink, Row("home", L10n.text(R.string.menus_home), navigates = true) { goTo("home") })
                row(col, ink, Row("appearance", L10n.text(R.string.menus_appearance), navigates = true) { goTo("appearance") })
                row(col, ink, Row(WEATHER, L10n.text(R.string.menus_weather_location), navigates = true) { goTo(WEATHER) })
                row(col, ink, Row("lock", L10n.text(R.string.menus_lock_screen), navigates = true) { goTo("lock") })
                row(col, ink, Row("backup", L10n.text(R.string.menus_backup), navigates = true) { goTo("backup") })
                row(col, ink, Row("system", L10n.text(R.string.menus_system), navigates = true) { goTo("system") })
                caption(col, ink, L10n.text(R.string.menus_open))
                row(col, ink, Row("console", L10n.pageName("console"), navigates = true) { host.openConsole() })
                row(col, ink, Row("briefing", L10n.pageName("briefing"), navigates = true) { host.openPage("briefing") })
                row(col, ink, Row("living", L10n.pageName("living"), navigates = true) { host.openPage("living") })
                row(col, ink, Row("favorites", L10n.text(R.string.page_favorites), navigates = true) { host.openFavorites() })
                row(col, ink, Row("agenda", L10n.text(R.string.menus_calendar_events), navigates = true) { host.openAgenda() })
            }
            "language" -> {
                val ru = L10n.text(R.string.menus_language_russian)
                val en = L10n.text(R.string.menus_language_english)
                row(col, ink, Row("lang_ru", if (L10n.isRussian) "● $ru" else ru) { setLanguage("ru") })
                row(col, ink, Row("lang_en", if (!L10n.isRussian) "● $en" else en) { setLanguage("en") })
            }
            "home" -> {
                row(col, ink, Row("pages", L10n.text(R.string.menus_pages), "${host.pages().size}/10") { host.editPage() })
                row(col, ink, Row("constructor", L10n.text(R.string.menus_constructor)) { host.enterBlockEditor() })
                val lib = DashboardLibrary.load(prefs)
                val activeName = lib.active?.let { DashboardLibrary.find(lib, it)?.let(DashboardLibrary::displayName) }
                row(col, ink, Row("layouts", L10n.text(R.string.menus_layouts),
                    activeName ?: L10n.text(R.string.menus_layout_stock)) { goTo("layouts") })
                row(col, ink, Row("dock", L10n.text(R.string.menus_dock_apps)) { host.dock.settings() })
                row(col, ink, Row("quick", L10n.text(R.string.menus_quick_actions), "${host.quickActionCount()}/10") { host.editQuick() })
                row(col, ink, Row("animation", L10n.text(R.string.menus_page_animation),
                    PageAnimation.fromKey(prefs.getString("pageAnimation", null)).label) { choosePageAnimation() })
            }
            "layouts" -> {
                val lib = DashboardLibrary.load(prefs)
                for (item in DashboardLibrary.presets() + lib.items) {
                    row(col, ink, Row("lay_${item.id}",
                        (if (lib.active == item.id) "● " else "") + DashboardLibrary.displayName(item),
                        if (item.builtIn) L10n.text(R.string.menus_layout_builtin) else null,
                    ) { itemMenu(item) })
                }
                row(col, ink, Row("import_layout", L10n.text(R.string.menus_layout_import)) {
                    host.startLayoutImport()
                })
            }
            "packs" -> {
                val studio = host.themeStudio
                row(col, ink, Row("current", L10n.text(R.string.packs_current), navigates = true) { studio.current() })
                row(col, ink, Row("import", L10n.text(R.string.packs_import)) { studio.importFile() })
                val custom = ThemePacks.saved(prefs)
                if (custom.isNotEmpty()) caption(col, ink, L10n.text(R.string.packs_saved))
                for (pack in custom) {
                    row(col, ink, Row("user_${pack.name}", pack.name, navigates = true) { studio.preview(pack, saved = true) })
                }
                caption(col, ink, L10n.text(R.string.packs_factory))
                for (pack in ThemePacks.presets) {
                    row(col, ink, Row(pack.name, pack.name, pack.weather.label) { studio.preview(pack) })
                }
            }
            "appearance" -> {
                row(col, ink, Row("theme", L10n.text(R.string.menus_theme), L10n.valueName(prefs.getString("theme", "phosphor")!!)) { chooseTheme() })
                row(col, ink, Row("packs", L10n.text(R.string.packs_title), navigates = true) { goTo("packs") })
                row(col, ink, Row("worldBackdrop", L10n.text(R.string.living_backdrop), L10n.onOff(prefs.getBoolean("worldBackdrop", false))) { toggle("worldBackdrop", false) })
                row(col, ink, Row("themeSounds", L10n.text(R.string.packs_sounds), L10n.onOff(prefs.getBoolean("themeSounds", false))) { toggle("themeSounds", false) })
                if (!prefs.getBoolean("worldBackdrop", false)) {
                    if (WinterAtmosphere.active(ink)) {
                        val levels = listOf(R.string.common_off, R.string.menus_winter_low,
                            R.string.menus_winter_mid, R.string.menus_winter_high).map { L10n.text(it) }
                        for ((key, label) in WinterAtmosphere.controls(ink)) {
                            val title = L10n.text(label)
                            row(col, ink, Row(key, title, levels[prefs.getInt(key, 2)]) {
                                host.choose(title, levels) { prefs.edit().putInt(key, it).apply() }
                            })
                        }
                    } else {
                        row(col, ink, Row("ambience", L10n.text(R.string.menus_ambience), L10n.valueName(prefs.getString("ambience", "rain")!!)) { chooseAmbience() })
                    }
                }
                row(col, ink, Row("crt", L10n.text(R.string.menus_crt), L10n.onOff(prefs.getBoolean("crt", true))) { toggle("crt", true) })
                row(col, ink, Row("frames", L10n.text(R.string.menus_frames), L10n.onOff(prefs.getBoolean("frames", true))) { toggle("frames", true) })
                row(col, ink, Row("lines", L10n.text(R.string.menus_lines), L10n.valueName(prefs.getString("lines", "full")!!)) { chooseLines() })
                row(col, ink, Row("text_size", L10n.text(R.string.menus_text_size), L10n.valueName(prefs.getString("textSize", "medium")!!)) { chooseTextSize() })
                row(col, ink, Row("clock_format", L10n.text(R.string.menus_clock_format),
                    L10n.text(if (prefs.getBoolean("clock24", true)) R.string.menus_clock_24 else R.string.menus_clock_12)) { toggle("clock24", true) })
                row(col, ink, Row("clock_font", L10n.text(R.string.menus_clock_font), L10n.valueName(prefs.getString("clockFont", "block")!!)) { chooseClockFont() })
                row(col, ink, Row("art", L10n.text(R.string.menus_art), host.art.selected.displayName) { host.artSettings() })
            }
            WEATHER -> {
                row(col, ink, Row("units", L10n.text(R.string.menus_units), if (prefs.getString("units", "c") == "f") "°F" else "°C") { chooseUnits() })
                row(col, ink, Row("city", L10n.text(R.string.menus_choose_city)) {
                    host.input(L10n.text(R.string.menus_weather_city), prefs.getString("weather_city", "") ?: "") { city ->
                        if (city.isNotBlank()) host.device.refreshWeather(city.trim())
                    }
                })
                row(col, ink, Row("location", L10n.text(R.string.menus_approximate_location)) {
                    host.permission(Manifest.permission.ACCESS_COARSE_LOCATION) { host.device.refreshWeather("") }
                })
                row(col, ink, Row("refresh", L10n.text(R.string.menus_refresh)) { host.device.refreshWeather() })
                val style = WeatherArtStyle.fromKey(prefs.getString("weather_art", null))
                row(col, ink, Row("style", L10n.text(R.string.menus_ascii_weather), style.label, navigates = true) {
                    weatherDraft = style
                    goTo(WEATHER_STYLE)
                })
                row(col, ink, Row("clear", L10n.text(R.string.menus_clear_weather)) {
                    prefs.edit().remove("weather_city").remove("weather_cache")
                        .putBoolean("weather_enabled", false).apply()
                    host.device.refreshWeather()
                })
            }
            "lock" -> {
                row(col, ink, Row("wallpaper", L10n.text(R.string.menus_set_wallpaper)) { setWallpaper() })
                row(col, ink, Row("lockWorld", L10n.pageName("living"), L10n.onOff(prefs.getBoolean("lockWorld", false))) { toggle("lockWorld", false) })
                row(col, ink, Row("theme", L10n.text(R.string.menus_lock_theme), L10n.valueName(prefs.getString("lockTheme", "match")!!)) { chooseLockTheme() })
                row(col, ink, Row("clock", L10n.text(R.string.menus_clock), L10n.onOff(prefs.getBoolean("lockClock", true))) { toggle("lockClock", true) })
                row(col, ink, Row("weather", L10n.text(R.string.page_weather), L10n.onOff(prefs.getBoolean("lockWeather", true))) { toggle("lockWeather", true) })
                row(col, ink, Row("battery", L10n.text(R.string.menus_battery), L10n.onOff(prefs.getBoolean("lockBattery", true))) { toggle("lockBattery", true) })
                row(col, ink, Row("event", L10n.text(R.string.menus_event), L10n.onOff(prefs.getBoolean("lockEvent", true))) { toggle("lockEvent", true) })
                row(col, ink, Row("notifications", L10n.text(R.string.menus_notifications), L10n.onOff(prefs.getBoolean("lockNotifications", true))) { toggle("lockNotifications", true) })
                row(col, ink, Row("stat", L10n.text(R.string.menus_lock_stat), L10n.valueName(prefs.getString("lockStat", "none")!!)) { chooseLockStat() })
            }
            "backup" -> {
                row(col, ink, Row("preset_settings", L10n.text(R.string.menus_backup_preset_settings)) {
                    applyPreset(setOf(
                        BackupCodec.Section.APPEARANCE, BackupCodec.Section.LAUNCHER, BackupCodec.Section.TOOLS))
                })
                row(col, ink, Row("preset_appearance", L10n.text(R.string.menus_backup_preset_appearance)) {
                    applyPreset(setOf(BackupCodec.Section.APPEARANCE))
                })
                row(col, ink, Row("preset_all", L10n.text(R.string.menus_backup_preset_all)) {
                    applyPreset(BackupCodec.Section.entries.toMutableSet())
                })
                caption(col, ink, L10n.text(R.string.menus_backup_sections))
                sectionRow(col, ink, BackupCodec.Section.APPEARANCE, L10n.text(R.string.menus_appearance))
                sectionRow(col, ink, BackupCodec.Section.LAUNCHER, L10n.text(R.string.menus_backup_launcher))
                sectionRow(col, ink, BackupCodec.Section.TOOLS, L10n.text(R.string.menus_backup_tools))
                sectionRow(col, ink, BackupCodec.Section.WEATHER, L10n.text(R.string.menus_weather_location))
                sectionRow(col, ink, BackupCodec.Section.NOTES, L10n.text(R.string.menus_backup_notes))
                sectionRow(col, ink, BackupCodec.Section.TASKS, L10n.text(R.string.menus_backup_tasks))
                sectionRow(col, ink, BackupCodec.Section.LAYOUTS, L10n.text(R.string.menus_layouts))
                row(col, ink, Row("import", L10n.text(R.string.menus_backup_import)) {
                    host.startBackupImport()
                })
                if (BackupImport.snapshotExists(host)) {
                    row(col, ink, Row("rollback", L10n.text(R.string.menus_backup_rollback)) {
                        host.rollbackBackup()
                    })
                    row(col, ink, Row("del_snapshot", L10n.text(R.string.menus_backup_delete_snapshot)) {
                        host.deleteBackupSnapshot()
                    })
                }
                row(col, ink, Row("save", L10n.text(R.string.menus_backup_save), "${backupSelection.size}/7") {
                    host.startBackupExport(backupSelection.toSet())
                })
            }
            "system" -> {
                row(col, ink, Row("permissions", L10n.text(R.string.menus_optional_permissions)) { host.permissions() })
                row(col, ink, Row("default_launcher", L10n.text(R.string.menus_default_launcher)) { host.setDefaultLauncher() })
                row(col, ink, Row("about", L10n.text(R.string.menus_about_privacy)) { showAbout() })
            }
        }
    }

    // ------------------------------------------------------------------ row views

    private fun row(col: LinearLayout, ink: Ink, row: Row) {
        if (col.childCount > 0) col.addView(TerminalOverlay.divider(host, ink),
            LinearLayout.LayoutParams(-1, NativeDialogs.dp(host, 1)))
        col.addView(rowView(ink, row), LinearLayout.LayoutParams(-1, -2))
    }

    private fun caption(col: LinearLayout, ink: Ink, title: String) {
        if (col.childCount > 0) col.addView(TerminalOverlay.divider(host, ink),
            LinearLayout.LayoutParams(-1, NativeDialogs.dp(host, 1)))
        val tv = TextView(TerminalOverlay.safe(host)).apply {
            text = title
            textSize = 13f
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(ink.dim)
            val pad = NativeDialogs.dp(host, 16)
            setPadding(pad, NativeDialogs.dp(host, 10), pad, NativeDialogs.dp(host, 4))
        }
        col.addView(tv, LinearLayout.LayoutParams(-1, -2))
    }

    private fun rowView(ink: Ink, row: Row): View {
        val ctx = TerminalOverlay.safe(host)
        val pad = NativeDialogs.dp(host, 16)
        // XL keeps every label at full width; the value moves below instead of squeezing it.
        val xl = prefs.getString("textSize", "medium") == "xl"
        val line = LinearLayout(ctx).apply {
            orientation = if (xl) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = NativeDialogs.dp(host, 48)
            setPadding(pad, NativeDialogs.dp(host, 10), pad, NativeDialogs.dp(host, 10))
            background = NativeDialogs.rowBackground(ink)
            isClickable = true
            setOnTouchListener { v, e -> v.isPressed = e.action == MotionEvent.ACTION_DOWN; false }
        }
        val titleView = TextView(ctx).apply {
            text = row.title
            textSize = 16f
            setTextColor(ink.fg)
            typeface = Typeface.MONOSPACE
        }
        val titleParams = LinearLayout.LayoutParams(if (xl) -1 else 0, -2)
        if (!xl) titleParams.weight = 1f
        line.addView(titleView, titleParams)
        val right = row.value ?: if (row.navigates) "›" else null
        if (right != null) {
            val valueView = TextView(ctx).apply {
                text = right
                textSize = 16f
                setTextColor(ink.dim)
                typeface = Typeface.MONOSPACE
                gravity = Gravity.END
                if (!xl) setPadding(NativeDialogs.dp(host, 8), 0, 0, 0)
            }
            line.addView(valueView, LinearLayout.LayoutParams(if (xl) -1 else -2, -2))
        }
        line.setOnClickListener { row.action() }
        return line
    }

    // ------------------------------------------------------------------ actions

    private fun languageName() = L10n.text(
        if (L10n.isRussian) R.string.menus_language_russian else R.string.menus_language_english)

    private fun applyPreset(sections: Set<BackupCodec.Section>) {
        backupSelection.clear()
        backupSelection.addAll(sections)
        rebuild()
    }

    private fun sectionRow(col: LinearLayout, ink: Ink, section: BackupCodec.Section, title: String) {
        val on = section in backupSelection
        row(col, ink, Row("section_${section.id}", title, L10n.onOff(on)) {
            if (on) backupSelection.remove(section) else backupSelection.add(section)
            rebuild()
        })
    }

    // ------------------------------------------------------------- layouts

    private fun itemMenu(item: DashboardLibrary.Item) {
        val lib = DashboardLibrary.load(prefs)
        val opts = mutableListOf<String>()
        val acts = mutableListOf<() -> Unit>()
        if (lib.active != item.id) {
            opts += L10n.text(R.string.menus_layout_select)
            acts += {
                DashboardLibrary.save(prefs, lib.withActive(item.id))
                host.toast(L10n.text(R.string.menus_layout_active, DashboardLibrary.displayName(item)))
                refresh()
            }
        }
        opts += L10n.text(R.string.menus_layout_preview)
        acts += { host.enterBlockEditor(item) }
        if (!item.builtIn) {
            opts += L10n.text(R.string.menus_layout_rename)
            acts += {
                host.input(L10n.text(R.string.menus_layout_rename), item.name) { name ->
                    if (name.isNotBlank()) {
                        DashboardLibrary.save(prefs, DashboardLibrary.load(prefs).with(item.copy(name = name.trim())))
                        refresh()
                    }
                }
            }
            opts += L10n.text(R.string.menus_layout_copy)
            acts += {
                val cur = DashboardLibrary.load(prefs)
                val id = DashboardLibrary.newId()
                val name = DashboardLibrary.displayName(item)
                DashboardLibrary.save(prefs, cur.with(
                    DashboardLibrary.Item(id, name, item.layout.copy(id = id, name = name), false)))
                refresh()
            }
            opts += L10n.text(R.string.menus_layout_delete)
            acts += {
                val ink = Inks.get(prefs.getString("theme", "phosphor"))
                TerminalOverlay.message(host, ink, L10n.text(R.string.menus_layout_delete),
                    L10n.text(R.string.menus_layout_delete_confirm, item.name),
                    L10n.text(R.string.menus_continue), {
                        DashboardLibrary.save(prefs, DashboardLibrary.load(prefs).without(item.id))
                        refresh()
                    }, L10n.text(R.string.common_cancel), null)
            }
            opts += L10n.text(R.string.menus_layout_export)
            acts += { host.startLayoutExport(item) }
        }
        host.choose(L10n.text(R.string.menus_layout_title, DashboardLibrary.displayName(item)), opts) { n -> acts[n]() }
    }

    private fun setLanguage(key: String) {
        if (prefs.getString("language", "en") != key) prefs.edit().putString("language", key).apply()
    }

    private fun toggle(key: String, default: Boolean) {
        prefs.edit().putBoolean(key, !prefs.getBoolean(key, default)).apply()
    }

    private fun chooseTheme() {
        host.choose(L10n.text(R.string.menus_inks), Inks.all.map { L10n.valueName(it.name) }) {
            prefs.edit().putString("theme", Inks.all[it].name).apply()
        }
    }

    private fun chooseAmbience() {
        val a = listOf("off", "rain", "stars", "embers", "snow")
        host.choose(L10n.text(R.string.menus_ambience), a.map(L10n::valueName)) {
            prefs.edit().putString("ambience", a[it]).apply()
        }
    }

    private fun chooseLines() {
        val a = listOf("full", "quiet", "bare")
        host.choose(L10n.text(R.string.menus_lines), a.map(L10n::valueName)) {
            prefs.edit().putString("lines", a[it]).apply()
        }
    }

    private fun chooseTextSize() {
        val a = listOf("small", "medium", "large", "xl")
        host.choose(L10n.text(R.string.menus_text_size), a.map(L10n::valueName)) {
            prefs.edit().putString("textSize", a[it]).apply()
        }
    }

    private fun chooseClockFont() {
        val a = listOf("block", "round", "led", "ascii")
        host.choose(L10n.text(R.string.menus_clock_font), a.map(L10n::valueName)) {
            prefs.edit().putString("clockFont", a[it]).apply()
        }
    }

    private fun chooseUnits() {
        host.choose(L10n.text(R.string.menus_temperature_wind),
            listOf(L10n.text(R.string.menus_celsius), L10n.text(R.string.menus_fahrenheit))) {
            prefs.edit().putString("units", if (it == 0) "c" else "f").apply()
        }
    }

    private fun choosePageAnimation() {
        val current = PageAnimation.fromKey(prefs.getString("pageAnimation", null))
        host.choose(L10n.text(R.string.menus_page_animation),
            PageAnimation.entries.map { if (it == current) "● ${it.label}" else it.label }) {
            prefs.edit().putString("pageAnimation", PageAnimation.entries[it].key).apply()
        }
    }

    private fun chooseLockTheme() {
        val a = listOf("match") + Inks.all.map { it.name }
        host.choose(L10n.text(R.string.menus_lock_theme), a.map(L10n::valueName)) {
            prefs.edit().putString("lockTheme", a[it]).apply()
        }
    }

    private fun chooseLockStat() {
        val a = listOf("none", "battery", "day", "year", "weather")
        host.choose(L10n.text(R.string.menus_lock_stat), a.map(L10n::valueName)) {
            prefs.edit().putString("lockStat", a[it]).apply()
        }
    }

    private fun setWallpaper() {
        val ink = Inks.get(prefs.getString("theme", "phosphor"))
        TerminalOverlay.message(host, ink,
            L10n.text(R.string.menus_android_clock), L10n.text(R.string.menus_wallpaper_instructions),
            L10n.text(R.string.menus_continue), {
                host.open(Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER)
                    .putExtra(WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
                        ComponentName(host, PhosphorWallpaper::class.java)))
            }, L10n.text(R.string.common_cancel), null)
    }

    private fun showAbout() {
        val ink = Inks.get(prefs.getString("theme", "phosphor"))
        TerminalOverlay.message(host, ink, L10n.text(R.string.menus_about_title),
            L10n.text(R.string.menus_about_body) + "\n\n" + L10n.text(R.string.launcher_privacy),
            L10n.text(R.string.common_close), null)
    }
}