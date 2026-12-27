package dev.phosphor.launcher

import android.content.Intent
import android.provider.AlarmClock
import dev.phosphor.launcher.CommandParser.Op
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.math.MathContext

internal class CommandConsole(private val host: MainActivity, private val tools: Tools) {
    private val prefs get() = host.prefs
    private var active: ConsolePanel? = null
    private var pending: ConsoleData? = null
    private var lastResult: String? = null
    private val history = mutableListOf<String>()
    private val aliases = linkedMapOf<String, String>()
    private var rates: ConsoleConversions.Rates? = null
    private var language = ""
    private var examples = emptyList<String>()
    private var exampleActions = emptyList<() -> Unit>()
    private var shortcuts = emptyList<String>()
    private var suggestions = emptyList<String>()
    private val openPrompt: () -> Unit = { show() }

    private companion object {
        const val HISTORY = "console_history"
        const val REMEMBER = "console_remember"
        const val ALIASES = "console_aliases"
        const val RATES = "console_rates"
        const val HISTORY_LIMIT = 30
        const val ALIAS_LIMIT = 32
    }

    private fun samples() {
        if (language == L10n.language) return
        language = L10n.language
        lastResult = null
        examples = L10n.text(R.string.console_examples).lines()
        exampleActions = examples.map { command -> { show(command) } }
        shortcuts = L10n.text(R.string.console_shortcuts).split('|')
        suggestions = shortcuts + examples
    }

    /** The home page never mirrors typed text, search hits, weather locations or command history. */
    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        samples()
        val step = 60f * maxOf(1f, u.fontScale)
        val left = x + 18f
        val width = w - 36f
        val top = y + 34f * u.fontScale
        val end = y + h - 14f
        u.panel(L10n.text(R.string.page_console), x, y, w, h, "~/phosphor")
        u.button(L10n.text(R.string.console_prompt), left, top, width, step, openPrompt)
        var row = top + step + 14f
        val output = lastResult
        if (output != null && row + step < end) {
            u.text(output, left + 6, row, 19f, u.ink.bright, width - 12)
            row += 36f * u.fontScale
        }
        if (row + step + 34 > end) return
        u.text(L10n.text(R.string.console_try), left, row, 16f, u.ink.dim, width)
        row += 30f * u.fontScale
        for (index in examples.indices) {
            if (row + step > end) break
            val example = examples[index]
            u.line(left, row, left + width, row)
            u.text(">", left + 6, row + step / 2 - 10 * u.fontScale, 19f, u.ink.accent)
            u.text(example, left + 34, row + step / 2 - 10 * u.fontScale, 19f, u.ink.fg, width - 40)
            u.hit(example, left, row, width, step, click = exampleActions[index])
            row += step
        }
    }

    fun show() = show("")
    private fun show(initial: String) {
        if (active != null) return
        samples()
        restore()
        lateinit var search: ConsoleSearch
        lateinit var panel: ConsolePanel
        panel = ConsolePanel(host, { submit(panel, search, it) }, { complete(search, it) }) {
            cancelRequest()
            active = null
            history.clear()
            aliases.clear()
            host.redraw()
        }
        search = ConsoleSearch(host, panel)
        active = panel
        panel.show(initial, L10n.text(R.string.console_welcome, L10n.onOff(prefs.getBoolean(REMEMBER, false))))
    }

    fun close() { active?.dismiss() }
    private fun cancelRequest() { pending?.cancel(); pending = null }

    private fun restore() {
        if (prefs.getBoolean(REMEMBER, false)) {
            val items = try { JSONArray(prefs.getString(HISTORY, "[]")) } catch (_: JSONException) { JSONArray() }
            for (i in 0 until minOf(items.length(), HISTORY_LIMIT)) history.add(items.getString(i))
        }
        val stored = try { JSONObject(prefs.getString(ALIASES, "{}")) } catch (_: JSONException) { JSONObject() }
        for (key in stored.keys()) aliases[key] = stored.getString(key)
    }

    private fun complete(search: ConsoleSearch, text: String): List<String> {
        val key = text.trimStart().lowercase()
        val result = linkedSetOf<String>()
        if (key.isEmpty()) {
            result.add(shortcuts.first())
            result.addAll(history.take(2))
            result.addAll(shortcuts)
            result.addAll(aliases.keys)
        } else {
            for (command in aliases.keys) if (command.startsWith(key)) result.add(command)
            for (previous in history) if (previous.startsWith(key, true) && previous != text) {
                result.add(previous)
                if (result.size >= 3) break
            }
            for (item in suggestions) if (item.startsWith(key, true)) result.add(item)
            if (result.size < 8) search.suggest(key, result)
            if (result.size < 8) for (word in CommandParser.keywords) if (word.startsWith(key)) result.add("$word ")
        }
        return if (result.isEmpty()) shortcuts else result.take(10)
    }

    private fun submit(panel: ConsolePanel, search: ConsoleSearch, text: String) {
        val (op, argument) = CommandParser.parse(text, aliases)
        if (op !in setOf(Op.HISTORY, Op.CLEAR, Op.ALIAS, Op.UNALIAS, Op.INVALID, Op.EXIT) && prefs.getBoolean(REMEMBER, false)) {
            history.remove(text)
            history.add(0, text)
            if (history.size > HISTORY_LIMIT) history.removeAt(history.lastIndex)
            prefs.edit().putString(HISTORY, JSONArray(history).toString()).apply()
            panel.refresh()
        }
        when (op) {
            Op.EXIT -> panel.dismiss()
            Op.CLEAR -> { cancelRequest(); panel.clear(); lastResult = null }
            Op.HELP -> panel.line(L10n.text(R.string.console_help))
            Op.INVALID -> panel.line(L10n.text(R.string.console_invalid))
            Op.HISTORY -> history(panel, argument.lowercase())
            Op.ALIAS, Op.UNALIAS -> alias(panel, argument, op == Op.UNALIAS)
            Op.APP, Op.APP_SEARCH, Op.OPEN, Op.MATCH, Op.PAGE, Op.SETTINGS, Op.FIND, Op.TASKS, Op.NOTES -> search.run(op, argument)
            Op.ADD_TASK, Op.ADD_NOTE -> {
                val task = op == Op.ADD_TASK
                if (argument.isBlank()) return search.run(if (task) Op.TASKS else Op.NOTES, "")
                if (task) tools.addTask(argument) else tools.insertVoiceNote(argument)
                result(panel, L10n.text(if (task) R.string.console_task_added else R.string.console_note_added))
            }
            Op.TIMER -> {
                val seconds = CommandParser.timerSeconds(argument)
                if (seconds == null) panel.line(L10n.text(R.string.console_timer_hint))
                else {
                    panel.dismiss()
                    host.open(Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI, false))
                }
            }
            Op.CALC -> calculate(panel, argument)
            Op.CONVERT -> convert(panel, argument)
            Op.TIME -> {
                val answer = ConsoleConversions.time(argument)
                if (answer == null) panel.line(L10n.text(R.string.console_time_hint)) else result(panel, answer)
            }
            Op.WEATHER -> weather(panel, argument)
            Op.RATES -> rates(panel, argument)
        }
    }

    private fun result(panel: ConsolePanel, answer: String) {
        lastResult = answer.lineSequence().first().take(100)
        panel.line(answer)
    }

    private fun history(panel: ConsolePanel, arg: String) {
        when (arg) {
            "on", "вкл", "включить" -> prefs.edit().putBoolean(REMEMBER, true).apply()
            "off", "выкл", "выключить", "clear", "очистить" -> {
                val edit = prefs.edit().remove(HISTORY)
                if (arg != "clear" && arg != "очистить") edit.remove(REMEMBER)
                edit.apply()
                history.clear()
                cancelRequest()
                panel.clear()
                lastResult = null
                panel.line(L10n.text(R.string.console_history_cleared))
            }
            "" -> for (entry in history) panel.line("> $entry") { panel.fill(entry) }
            else -> { panel.line(L10n.text(R.string.console_history_hint)); return }
        }
        panel.line(L10n.text(R.string.console_history_state, L10n.onOff(prefs.getBoolean(REMEMBER, false)), HISTORY_LIMIT))
        panel.line(L10n.text(R.string.console_history_hint))
        panel.refresh()
    }

    private fun alias(panel: ConsolePanel, arg: String, remove: Boolean) {
        if (arg.isBlank() && !remove) {
            for ((key, value) in aliases) panel.line("$key → $value") { panel.fill(key) }
            panel.line(L10n.text(R.string.console_alias_hint))
            return
        }
        val key = arg.takeWhile { it != '=' && !it.isWhitespace() }.lowercase()
        val target = arg.drop(key.length).trimStart().removePrefix("=").trim()
        if (!CommandParser.validAlias(key) || (remove && target.isNotEmpty()) || (!remove && target.isEmpty())) {
            panel.line(L10n.text(R.string.console_alias_hint)); return
        }
        if (remove) {
            if (aliases.remove(key) == null) { panel.line(L10n.text(R.string.console_no_matches)); return }
        } else {
            if (key !in aliases && aliases.size >= ALIAS_LIMIT) { panel.line(L10n.text(R.string.console_alias_limit, ALIAS_LIMIT)); return }
            aliases[key] = target
        }
        prefs.edit().putString(ALIASES, JSONObject(aliases).toString()).apply()
        panel.line(L10n.text(if (remove) R.string.console_alias_removed else R.string.console_alias_saved, key))
        panel.refresh()
    }

    private fun calculate(panel: ConsolePanel, expression: String) {
        try {
            val calculation = DecimalExpression(expression.replace(',', '.')).parse()
            result(panel, (if (calculation.approximate) "≈ " else "= ") + calculation.value.stripTrailingZeros().toPlainString())
        } catch (error: CalculationFailure) {
            panel.line(error.token?.let { L10n.text(error.label, it) } ?: L10n.text(error.label))
        } catch (_: IllegalArgumentException) { panel.line(L10n.text(R.string.tools_expression_error)) }
          catch (_: ArithmeticException) { panel.line(L10n.text(R.string.tools_arithmetic_error)) }
    }

    private fun cachedRates(): ConsoleConversions.Rates? = rates ?: prefs.getString(RATES, null)?.let {
        ConsoleConversions.rates(it)?.also { table -> rates = table }
    }

    private fun convert(panel: ConsolePanel, arg: String) {
        val query = ConsoleConversions.parse(arg)
        if (query == null) { panel.line(L10n.text(R.string.console_conversion_hint)); return }
        val table = if (query.result == null) cachedRates() else null
        if (query.result == null && table == null) { missingRates(panel); return }
        val value = query.result ?: table?.convert(query)
        if (value == null) { panel.line(L10n.text(R.string.console_rate_missing)); return }
        val rounded = value.round(MathContext(12)).stripTrailingZeros()
        val operator = if (value.compareTo(rounded) != 0 || table != null) "≈" else "="
        val source = if (table == null) "" else "\n${L10n.text(R.string.console_rates_source, table.date)}"
        val answer = "${query.amount.toPlainString()} ${query.from} $operator ${rounded.toPlainString()} ${query.to}$source"
        if (table == null) result(panel, answer) else panel.line(answer)
    }

    private fun missingRates(panel: ConsolePanel) {
        panel.line(L10n.text(R.string.console_rates_empty)) { panel.fill(L10n.text(R.string.console_rates_update)) }
    }

    private fun rates(panel: ConsolePanel, arg: String) {
        when (arg.lowercase()) {
            "" -> {
                val table = cachedRates()
                if (table == null) missingRates(panel)
                else panel.line("${L10n.text(R.string.console_rates_source, table.date)}\n${table.summary()}")
            }
            "update", "refresh", "обновить" -> load(panel, R.string.console_rates_error, { request ->
                val raw = request.rates()
                raw to (ConsoleConversions.rates(raw) ?: throw IOException())
            }) { (raw, table) ->
                prefs.edit().putString(RATES, raw).apply()
                rates = table
                "${L10n.text(R.string.console_rates_source, table.date)}\n${table.summary()}"
            }
            else -> convert(panel, "1 $arg RUB")
        }
    }

    private fun weather(panel: ConsolePanel, arg: String) {
        val query = CommandParser.forecast(arg)
        if (query == null) { panel.line(L10n.text(R.string.console_weather_hint)); return }
        val imperial = prefs.getString("units", "c") == "f"
        if (query.city.isEmpty()) {
            val state = host.device.weather
            if (state == null) { panel.line(host.device.weatherStatus); return }
            val reading = ConsoleData.cached(state, query.tomorrow)
            if (reading == null) panel.line(L10n.text(R.string.platform_weather_forecast_unavailable))
            else panel.line("${L10n.text(R.string.platform_weather_cached)}\n${reading.format(imperial)}")
        } else load(panel, R.string.platform_weather_connection_error, { it.weather(query) }) {
            it?.format(imperial) ?: L10n.text(R.string.platform_weather_city_not_found)
        }
    }

    private fun <T> load(panel: ConsolePanel, error: Int, fetch: (ConsoleData) -> T, render: (T) -> String) {
        if (pending != null) { panel.line(L10n.text(R.string.console_busy)); return }
        val request = ConsoleData()
        pending = request
        val row = panel.line(L10n.text(R.string.common_loading))
        fun publish(answer: () -> String) {
            host.runOnUiThread {
                if (pending !== request || active !== panel) return@runOnUiThread
                pending = null
                row.text = answer()
                panel.follow(row)
            }
        }
        Thread({
            try {
                val response = fetch(request)
                publish { render(response) }
            } catch (_: IOException) { publish { L10n.text(error) } }
              catch (_: JSONException) { publish { L10n.text(error) } }
        }, "phosphor-console").start()
    }
}
