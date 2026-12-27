package dev.phosphor.launcher

/** Parsing is local. Only a submitted, explicit city or rates update can request the network. */
internal object CommandParser {
    const val MAX_INPUT = 512
    enum class Op {
        HELP, CLEAR, EXIT, HISTORY, ALIAS, UNALIAS, APP, APP_SEARCH, OPEN, PAGE, SETTINGS, FIND,
        ADD_TASK, ADD_NOTE, TASKS, NOTES, TIMER, WEATHER, RATES, CALC, CONVERT, TIME, MATCH, INVALID
    }
    data class Command(val op: Op, val argument: String = "")
    data class Forecast(val city: String, val country: String?, val tomorrow: Boolean)

    private val words = buildMap<String, Op> {
        fun names(op: Op, vararg labels: String) { for (label in labels) put(label, op) }
        names(Op.HELP, "help", "?", "помощь", "справка")
        names(Op.CLEAR, "clear", "cls", "очистить")
        names(Op.EXIT, "exit", "quit", "выход", "закрыть")
        names(Op.HISTORY, "history", "история")
        names(Op.ALIAS, "alias", "aliases", "алиас", "псевдоним", "псевдонимы")
        names(Op.UNALIAS, "unalias", "удалить-алиас")
        names(Op.OPEN, "open", "открой", "открыть")
        names(Op.APP, "app", "launch", "run", "запусти", "запустить", "приложение")
        names(Op.PAGE, "page", "go", "страница", "перейти")
        names(Op.SETTINGS, "settings", "setting", "set", "настройки", "настройка")
        names(Op.FIND, "find", "search", "найти", "найди", "поиск")
        names(Op.ADD_TASK, "task", "задача", "дело")
        names(Op.ADD_NOTE, "note", "заметка", "запиши")
        names(Op.TASKS, "tasks", "todo", "задачи", "дела")
        names(Op.NOTES, "notes", "заметки")
        names(Op.TIMER, "timer", "таймер")
        names(Op.WEATHER, "weather", "wx", "погода")
        names(Op.RATES, "rates", "курсы", "курс")
        names(Op.CALC, "calc", "=", "считай", "посчитай")
        names(Op.CONVERT, "convert", "конвертировать", "переведи")
        names(Op.TIME, "time", "время")
    }
    val keywords: Set<String> get() = words.keys
    private val aliasName = Regex("[\\p{L}][\\p{L}0-9_-]{0,23}")
    private val expression = Regex("[0-9.,()\\s+−*/%×÷-]+")
    private val duration = Regex("([0-9]{1,5})\\s*(hours?|hrs?|h|час(?:а|ов)?|ч|minutes?|mins?|m|минут(?:а|ы)?|мин|м|seconds?|secs?|s|секунд(?:а|ы)?|сек|с)\\s*")
    private val cityName = Regex("[\\p{L}][\\p{L}\\p{M} .’'-]{0,78}[\\p{L}\\p{M}.]")
    private val countryCode = Regex("[a-zA-Z]{2}")
    private val whitespace = Regex("\\s+")

    fun appName(query: String): String = when (query.lowercase()) {
        "tg", "тг", "телега", "телеграм", "телеграмм" -> "Telegram"
        "yt", "ютуб" -> "YouTube"
        else -> query
    }

    /** Exact, one-step aliases cannot interpolate text, recurse, or replace control commands. */
    fun validAlias(key: String) = aliasName.matches(key) && key.lowercase() !in words

    fun parse(input: String, aliases: Map<String, String> = emptyMap()): Command {
        val raw = input.trim()
        val text = aliases[raw.lowercase()] ?: raw
        if (text.isEmpty() || text.length > MAX_INPUT || text.any { it.isISOControl() }) return Command(Op.INVALID)
        if (text.startsWith('=')) return Command(Op.CALC, text.drop(1).trim())
        if (expression.matches(text)) return Command(Op.CALC, text)
        val head = text.takeWhile { !it.isWhitespace() }
        val arg = text.substring(head.length).trimStart()
        val op = words[head.lowercase()] ?: return when {
            text.first() in "0123456789-+−.," -> Command(if (':' in text) Op.TIME else Op.CONVERT, text)
            else -> Command(Op.MATCH, text)
        }
        if (op == Op.FIND && arg.isNotEmpty()) {
            val scope = arg.takeWhile { !it.isWhitespace() }
            val query = arg.substring(scope.length).trimStart()
            val target = when (words[scope.lowercase()]) {
                Op.ADD_TASK, Op.TASKS -> Op.TASKS
                Op.ADD_NOTE, Op.NOTES -> Op.NOTES
                Op.APP -> Op.APP_SEARCH
                Op.SETTINGS -> Op.SETTINGS
                Op.PAGE -> Op.PAGE
                else -> Op.FIND
            }
            if (target != Op.FIND && query.isNotEmpty()) return Command(target, query)
        }
        return Command(op, arg)
    }

    /** AlarmClock.EXTRA_LENGTH is expressed in whole seconds (1 second to 24 hours). */
    fun timerSeconds(value: String): Int? {
        val text = value.lowercase().trim()
        var total = 0
        var index = 0
        while (index < text.length) {
            val part = duration.matchAt(text, index) ?: return null
            val factor = when (part.groupValues[2].first()) {
                'ч', 'h' -> 3600
                'м', 'm' -> 60
                else -> 1
            }
            total += part.groupValues[1].toInt() * factor
            if (total > 86400) return null
            index = part.range.last + 1
        }
        return total.takeIf { it > 0 }
    }

    fun forecast(value: String): Forecast? {
        val tokens = value.trim().split(whitespace).toMutableList()
        var tomorrow = false
        for (index in intArrayOf(tokens.lastIndex, 0)) {
            when (tokens[index].lowercase()) {
                "tomorrow", "завтра" -> tomorrow = true
                "today", "сегодня", "now", "сейчас" -> Unit
                else -> continue
            }
            tokens.removeAt(index)
            break
        }
        val location = tokens.joinToString(" ")
        if (location.isBlank()) return Forecast("", null, tomorrow)
        val city = location.substringBefore(',').trim()
        if (!cityName.matches(city)) return null
        val country = if (',' in location) {
            val code = location.substringAfter(',').trim()
            if (!countryCode.matches(code) && !code.equals("рф", true)) return null
            if (code.equals("рф", true)) "RU" else code.uppercase()
        } else null
        return Forecast(city, country, tomorrow)
    }
}
