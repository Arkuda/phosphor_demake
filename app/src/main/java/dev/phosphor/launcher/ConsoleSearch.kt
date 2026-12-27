package dev.phosphor.launcher

import dev.phosphor.launcher.CommandParser.Op
import org.json.JSONArray
import org.json.JSONException

/** Resolve only installed launcher entries and registered pages/sections. No web fallback. */
internal class ConsoleSearch(private val host: MainActivity, private val panel: ConsolePanel) {
    private val appSearch = AppSearch()
    private data class Target(val id: String, val title: String, val terms: String) {
        fun exact(query: String) = id == query || title.equals(query, true) || terms.split('|').any { it == query }
        fun matches(query: String) = id.contains(query) || title.contains(query, true) || terms.contains(query)
    }
    private val sections = listOf(
        Target("language", L10n.text(R.string.menus_language), "язык|english|русский|language"),
        Target("home", L10n.text(R.string.menus_home), "home screen|главный экран|док|dock|страницы|pages|быстрые действия|quick actions|анимация|animation|конструктор|макеты|layouts|dashboard"),
        Target("appearance", L10n.text(R.string.menus_appearance), "оформление|тема|темы|theme|themes|цвет|color|шрифт|font|часы|clock|размер текста|text size|атмосфера|ambience|элт|crt|рамки|frames|линии|lines|ascii|art|снег|snow"),
        Target("weather", L10n.text(R.string.menus_weather_location), "погода|город|city|единицы|units|местоположение|геолокация|location|прогноз|forecast"),
        Target("lock", L10n.text(R.string.menus_lock_screen), "lock screen|экран блокировки|обои|wallpaper|уведомления|notifications|battery|батарея"),
        Target("backup", L10n.text(R.string.menus_backup), "резервные копии|бэкап|копия|backups|импорт|import|экспорт|export|восстановить|restore"),
        Target("system", L10n.text(R.string.menus_system), "система и доступ|разрешения|доступ|permissions|access|launcher|лаунчер|о приложении|конфиденциальность|about|privacy")
    )
    private val pages = BackupCodec.pageKinds.map { id ->
        Target(id, L10n.pageName(id), when (id) {
            "dashboard" -> "home|главная|домой"
            "briefing" -> "brief|сводка|сводка дня|брифинг"
            "living" -> "панорама|живой мир|мир|panorama|living world"
            "console" -> "terminal|терминал|консоль|командная строка"
            "agenda" -> "calendar|календарь|события"
            "inbox" -> "notifications|уведомления"
            "monitor" -> "мониторинг"
            "art" -> "арт"
            "zen" -> "дзен"
            "media" -> "медиа"
            "apps" -> "приложения"
            "favorites" -> "избранное"
            "weather" -> "погода"
            "today" -> "сегодня"
            "notes" -> "заметки"
            "todo" -> "задачи|tasks"
            "pomodoro" -> "помодоро"
            "calc" -> "calculator|калькулятор"
            "world" -> "world clocks|мировое время"
            "sky" -> "небо"
            "battery" -> "батарея"
            "storage" -> "хранилище"
            "fetch" -> "устройство|device"
            "donut" -> "пончик"
            "fire" -> "огонь"
            "life" -> "жизнь"
            "pipes" -> "трубы"
            "countdown" -> "отсчёт|отсчет"
            "progress" -> "прогресс"
            "binary" -> "бинарный"
            "fortune" -> "предсказание"
            "cat" -> "кот|котик"
            "satellites" -> "спутники"
            "aquarium" -> "аквариум"
            else -> ""
        })
    }

    fun suggest(text: String, result: MutableSet<String>) {
        val prefix = text.substringBefore(' ')
        val query = text.substringAfter(' ', "").trim()
        when (val op = CommandParser.parse(prefix).op) {
            Op.PAGE, Op.SETTINGS -> {
                val targets = if (op == Op.PAGE) pages else sections
                for (target in targets) if (target.matches(query)) {
                    result.add("$prefix ${target.title}")
                    if (result.size >= 8) break
                }
            }
            Op.APP, Op.OPEN, Op.MATCH -> {
                val bare = op == Op.MATCH
                val name = if (bare) text else query
                if (name.length < 2) return
                val find = CommandParser.appName(name)
                for (app in host.device.apps) if (app.label.startsWith(find, true)) {
                    result.add(if (bare) app.label else "$prefix ${app.label}")
                    if (result.size >= 8) break
                }
            }
            else -> Unit
        }
    }

    private fun page(id: String) { panel.dismiss(); host.openPage(id) }
    private fun section(id: String) { panel.dismiss(); host.openSection(id) }
    private fun launch(app: AppEntry) { panel.dismiss(); host.drawer(false); host.device.launch(app) }

    fun run(op: Op, text: String) {
        val query = text.lowercase()
        if (op == Op.SETTINGS && query.isEmpty()) { panel.dismiss(); host.settings(); return }
        if (op == Op.TASKS || op == Op.NOTES) {
            if (query.isEmpty()) page(if (op == Op.TASKS) "todo" else "notes")
            else if (!content(query, op)) panel.line(L10n.text(R.string.console_no_matches))
            return
        }
        if (op == Op.OPEN || op == Op.MATCH) {
            if (query == "настройки" || query == "settings") { panel.dismiss(); host.settings(); return }
            pages.firstOrNull { it.exact(query) }?.let { page(it.id); return }
        }
        if (op == Op.PAGE || op == Op.SETTINGS || op == Op.FIND) {
            if (op == Op.FIND && query.isEmpty()) { panel.line(L10n.text(R.string.console_find_hint)); return }
            var found = false
            for (list in if (op == Op.PAGE) listOf(pages) else if (op == Op.SETTINGS) listOf(sections) else listOf(pages, sections)) {
                val targets = list.filter { it.matches(query) }
                val isPage = list === pages
                fun visit(item: Target) = if (isPage) page(item.id) else section(item.id)
                if (op != Op.FIND && query.isNotEmpty()) {
                    val single = targets.firstOrNull { it.exact(query) } ?: targets.singleOrNull()
                    if (single != null) { visit(single); return }
                }
                for (target in targets) {
                    found = true
                    val title = if (isPage) R.string.console_page_result else R.string.console_settings_result
                    panel.line(L10n.text(title, target.title)) { visit(target) }
                }
            }
            if (op == Op.FIND) {
                if (content(query, Op.TASKS)) found = true
                if (content(query, Op.NOTES)) found = true
                if (apps(query, false)) found = true
            }
            if (!found) panel.line(L10n.text(R.string.console_no_matches))
            return
        }
        if (query.isEmpty()) { page("apps"); return }
        if (!apps(query, op != Op.APP_SEARCH)) panel.line(L10n.text(if (host.device.apps.isEmpty()) R.string.menus_apps_loading else R.string.menus_no_apps))
    }

    private fun apps(query: String, open: Boolean): Boolean {
        val name = CommandParser.appName(query).lowercase()
        val found = host.device.apps.mapNotNull { app ->
            val label = app.label.lowercase()
            val score = if (label == name) -1 else appSearch.rank(name, label) ?: return@mapNotNull null
            if (score == 30 && name.length < 3) return@mapNotNull null
            score to app
        }.sortedBy { it.first }
        if (found.isEmpty()) return false
        val best = found.first()
        if (open && best.first <= 0 && found.getOrNull(1)?.first != best.first) {
            launch(best.second)
        } else {
            for ((_, app) in found.take(10)) {
                val pkg = app.component.packageName
                val identity = if (found.any { (_, other) -> other !== app && other.label == app.label && other.component.packageName == pkg })
                    app.component.flattenToShortString() else pkg
                panel.line("↗ ${app.label}\n$identity") { launch(app) }
            }
            if (found.size > 10) panel.line(L10n.text(R.string.console_narrow))
        }
        return true
    }

    private fun content(query: String, op: Op): Boolean {
        val tasks = op == Op.TASKS
        val id = if (tasks) "todo" else "notes"
        fun excerpt(line: String): String? {
            val i = line.indexOf(query, ignoreCase = true)
            if (i < 0) return null
            val start = maxOf(0, i - 48)
            val end = minOf(line.length, i + query.length + 96)
            return (if (start == 0) "" else "…") + line.substring(start, end) + (if (end == line.length) "" else "…")
        }
        val matches = if (tasks) {
            val items = try { JSONArray(host.prefs.getString("tools_todo", "[]")) } catch (_: JSONException) { return false }
            (0 until items.length()).asSequence().mapNotNull { index ->
                val item = items.optJSONObject(index) ?: return@mapNotNull null
                val text = excerpt(item.optString("text")) ?: return@mapNotNull null
                val mark = if (item.optBoolean("done")) "[x]" else "[ ]"
                "$mark $text"
            }
        } else host.prefs.getString("tools_notes", "").orEmpty().lineSequence().mapNotNull(::excerpt)
        val hits = matches.take(9).toList()
        if (hits.isEmpty()) return false
        panel.line("↗ ${L10n.pageName(id)}\n" + hits.take(8).joinToString("\n")) { page(id) }
        if (hits.size > 8) panel.line(L10n.text(R.string.console_narrow))
        return true
    }
}
