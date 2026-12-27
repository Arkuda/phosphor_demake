package dev.phosphor.launcher

import android.Manifest
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONException
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.min
import kotlin.math.roundToInt

private const val HOUR = 3_600_000L

internal enum class BriefingMode(val caption: Int, val title: Int, val hours: Int) {
    PLAN(R.string.briefing_morning, R.string.briefing_plan, 12),
    OUT(R.string.briefing_out, R.string.briefing_departure, 6),
    REVIEW(R.string.briefing_evening, R.string.briefing_review, 12);

    companion object {
        fun at(hour: Int) = when (hour) {
            in 0..11 -> PLAN
            in 12..17 -> OUT
            else -> REVIEW
        }
    }
}

/** CalendarProvider uses UTC dates for all-day entries, but instants for appointments. */
internal class BriefingAgenda(events: List<AgendaEvent>, now: ZonedDateTime) {
    var today = 0; private set
    var ended = 0; private set
    var allDay = 0; private set
    var firstAllDay: AgendaEvent? = null; private set
    var ongoing: AgendaEvent? = null; private set
    var next: AgendaEvent? = null; private set

    init {
        val date = now.toLocalDate()
        val midnight = date.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val tomorrow = date.plusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val utc = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val time = now.toInstant().toEpochMilli()
        for (event in events) {
            if (event.allDay) {
                val end = if (event.end > event.start) event.end else event.start + 24 * HOUR
                if (event.start < utc + 24 * HOUR && end > utc) {
                    today++
                    allDay++
                    if (firstAllDay == null) firstAllDay = event
                }
                continue
            }
            if (event.start > time && event.start < (next?.start ?: Long.MAX_VALUE)) next = event
            // A zero-duration reminder still belongs to the date it starts on.
            if (event.start >= tomorrow || (event.start < midnight && event.end <= midnight)) continue
            today++
            if (event.start <= time) {
                if (event.end <= time) ended++
                else if (event.start > (ongoing?.start ?: Long.MIN_VALUE)) ongoing = event
            }
        }
    }
}

internal data class BriefingTasks(val open: Int, val done: Int, val firstOpen: String?, val firstDone: String?) {
    companion object {
        fun read(raw: String): BriefingTasks? = try {
            val list = JSONArray(raw)
            var open = 0
            var firstOpen: String? = null
            var firstDone: String? = null
            for (i in 0 until list.length()) {
                val task = list.getJSONObject(i)
                val text = task.getString("text")
                if (task.getBoolean("done")) {
                    if (firstDone == null) firstDone = text
                } else {
                    open++
                    if (firstOpen == null) firstOpen = text
                }
            }
            BriefingTasks(open, list.length() - open, firstOpen, firstDone)
        } catch (_: JSONException) {
            null // A damaged list is not an empty or completed list.
        }
    }
}

internal data class BriefingForecast(val precipitation: WeatherHour?, val complete: Boolean) {
    companion object {
        fun fresh(updated: Long, now: Long) = updated > 0 && now - updated in 0L..HOUR

        fun wet(code: Int) = when (code) {
            51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99 -> true
            else -> false
        }

        fun upcoming(hours: List<WeatherHour>, now: Long, horizon: Int): BriefingForecast {
            val until = now + horizon * HOUR
            var previous = now
            var complete = true
            for (i in HourlyWeather.firstUpcoming(hours, now) until hours.size) {
                val hour = hours[i]
                if (hour.epochMillis > until) break
                if (wet(hour.code)) return BriefingForecast(hour, false)
                // A missing WMO code or a sparse backup forecast cannot promise dry weather.
                val known = hour.code in 0..3 || hour.code == 45 || hour.code == 48
                if (!known || hour.epochMillis - previous > HOUR) complete = false
                previous = hour.epochMillis
            }
            return BriefingForecast(null, complete && until - previous < HOUR)
        }
    }
}

internal class DayBriefing(private val host: MainActivity) {
    private val device get() = host.device
    private val prefs get() = host.prefs
    private var selected: BriefingMode? = null
    private var cached: Report? = null
    private var taskSource: String? = null
    private var tasks: BriefingTasks? = null
    private val choices = arrayOf(null, BriefingMode.PLAN, BriefingMode.OUT, BriefingMode.REVIEW)
    private val select = Array(choices.size) { i -> { selected = choices[i]; host.redraw() } }
    private val openDate: () -> Unit = { host.openPage("today") }
    private fun calendarAccess() = host.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private inner class Row(
        val page: String, val side: String, val main: String, val detail: String = "", val advice: String = "",
        val caution: Boolean = false, val level: Int = -1,
    ) {
        val title = L10n.pageName(page)
        val label = buildString {
            append(title)
            if (side.isNotEmpty()) append(" · ").append(side)
            append(" · ").append(main)
            if (detail.isNotEmpty()) append(" · ").append(detail)
            if (advice.isNotEmpty()) append(" · ").append(advice)
        }
        val lines = 2 + (if (detail.isEmpty()) 0 else 1) + (if (advice.isEmpty()) 0 else 1)
        val open: () -> Unit = { host.openPage(page) }
    }

    /** Immutable display data. Reformat only at a minute boundary, or when an input changes. */
    private inner class Report(val stamp: Long) {
        private val locale = L10n.locale
        private val selection = selected
        private val weather = device.weather
        private val refreshing = device.weatherRefreshing
        private val failed = device.weatherHasError
        private val status = device.weatherStatus
        private val offline = device.offline
        private val events = device.events
        private val ready = device.calendarReady
        private val granted = calendarAccess()
        private var lastCheck = stamp
        private val battery = device.batteryLevel
        private val charging = device.charging
        private val imperial = prefs.getString("units", "c") == "f"
        private val clock24 = prefs.getBoolean("clock24", true)
        private val zone = ZoneId.systemDefault()
        private val now = Instant.ofEpochMilli(stamp).atZone(zone)
        private val mode = selection ?: BriefingMode.at(now.hour)
        private val clock = DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", locale)
        private val shortDate = DateTimeFormatter.ofPattern("d MMM", locale)
        private val weekday = now.dayOfWeek.value
        private val weekend = when (weekday) {
            6, 7 -> L10n.text(R.string.briefing_weekend)
            5 -> L10n.text(R.string.briefing_weekend_tomorrow)
            else -> L10n.text(R.string.briefing_weekend_days, 6 - weekday)
        }
        val heading = L10n.text(mode.title)
        val date = now.format(DateTimeFormatter.ofPattern("EEE, d MMM", locale)).lowercase(locale) + " · " + weekend
        val digits = now.format(DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "hh:mm", locale))
        val amPm = if (clock24) "" else L10n.text(if (now.hour < 12) R.string.term_am else R.string.term_pm)
        val dateLabel = "${L10n.pageName("today")} · $heading · ${now.format(clock)} · $date"
        val tabs = Array(choices.size) { L10n.text(choices[it]?.caption ?: R.string.briefing_auto) }
        val active = choices.indexOf(selection)
        val activeLabel = L10n.text(R.string.briefing_selected, tabs[active], heading)
        val rows = when (mode) {
            BriefingMode.PLAN -> arrayOf(agendaRow(), weatherRow(), taskRow(), batteryRow())
            BriefingMode.OUT -> arrayOf(weatherRow(), agendaRow(), batteryRow(), taskRow())
            BriefingMode.REVIEW -> arrayOf(taskRow(), agendaRow(), weatherRow(), batteryRow())
        }
        val lineCount = rows.sumOf { it.lines }

        fun valid(time: Long): Boolean {
            if (time < lastCheck || stamp / 60_000 != time / 60_000 || selection != selected ||
                locale != L10n.locale || weather !== device.weather || refreshing != device.weatherRefreshing ||
                failed != device.weatherHasError || offline != device.offline || events !== device.events ||
                ready != device.calendarReady || battery != device.batteryLevel || charging != device.charging ||
                imperial != (prefs.getString("units", "c") == "f") || clock24 != prefs.getBoolean("clock24", true)
            ) return false
            // Permission and time-zone lookups are not frame work. A grant need not change
            // the list identity, e.g. while the first calendar query is still running.
            if (time - lastCheck < 1000L) return true
            lastCheck = time
            return granted == calendarAccess() && zone == ZoneId.systemDefault() &&
                (weather != null || status == device.weatherStatus)
        }

        private fun whenLocal(millis: Long): String {
            val date = Instant.ofEpochMilli(millis).atZone(zone)
            val prefix = when (date.toLocalDate()) {
                now.toLocalDate() -> ""
                now.toLocalDate().plusDays(1) -> L10n.text(R.string.tools_tomorrow) + " "
                else -> date.format(shortDate) + " "
            }
            return prefix + date.format(clock)
        }

        private fun agendaRow(): Row {
            if (!granted) {
                return Row("agenda", "", L10n.text(R.string.tools_calendar_access_off), L10n.text(R.string.briefing_access))
            }
            if (!ready) return Row("agenda", "", L10n.text(R.string.briefing_calendar_wait))
            val agenda = BriefingAgenda(events, now)
            val summary = when {
                mode == BriefingMode.REVIEW -> L10n.text(R.string.briefing_recap, agenda.today, agenda.ended)
                agenda.ongoing != null && agenda.allDay > 0 -> L10n.text(R.string.briefing_today_all_day, agenda.today, agenda.allDay)
                else -> L10n.text(R.string.briefing_today, agenda.today)
            }
            val meeting = agenda.next
            val current = agenda.ongoing
            val allDay = agenda.firstAllDay
            val main = if (meeting != null) {
                val minutes = (meeting.start - stamp + 59_999) / 60_000
                val countdown = when {
                    minutes < 60 -> L10n.text(R.string.briefing_in_minutes, minutes)
                    minutes < 1440 -> L10n.text(R.string.briefing_in_hours, minutes / 60, minutes % 60)
                    else -> L10n.text(R.string.briefing_in_days, minutes / 1440, minutes / 60 % 24, minutes % 60)
                }
                "${whenLocal(meeting.start)} · $countdown"
            } else L10n.text(R.string.briefing_no_meetings)
            val detail = meeting?.let { title(it) }.orEmpty()
            val extra = when {
                current != null -> L10n.text(R.string.briefing_ongoing, title(current))
                allDay != null -> L10n.text(R.string.briefing_all_day, agenda.allDay, title(allDay))
                else -> ""
            }
            return Row("agenda", summary, main, detail, extra, meeting != null && meeting.start - stamp <= 15 * 60_000L)
        }

        private fun title(event: AgendaEvent) = event.title.ifBlank { L10n.text(R.string.tools_untitled_event) }

        private fun weatherRow(): Row {
            val network = if (offline) L10n.text(R.string.platform_network_offline) else ""
            val w = weather ?: return Row("weather", network, status, L10n.text(R.string.term_configure_weather))
            val fresh = BriefingForecast.fresh(w.updated, stamp)
            val cached = offline || failed || !fresh
            val update = if (w.updated in 1..stamp) whenLocal(w.updated) else "—"
            val side = when {
                offline -> "$network · $update"
                refreshing -> L10n.text(R.string.term_weather_refreshing)
                cached -> L10n.text(R.string.term_weather_cached, update)
                else -> update
            }
            val sky = if (w.code in 0..3 || w.code == 45 || w.code == 48 || BriefingForecast.wet(w.code)) SkyRenderer.description(w.code)
                else L10n.text(R.string.common_unknown)
            val temp = if (imperial) "${(w.temperature * 1.8 + 32).roundToInt()}°F" else "${w.temperature.roundToInt()}°C"
            val wind = if (imperial) L10n.text(R.string.briefing_mph, (w.wind * .621371).roundToInt())
                else L10n.text(R.string.briefing_kmh, w.wind.roundToInt())
            val reading = "$temp · $sky · $wind"
            val source = "$side · ${w.city}"
            if (!fresh) return Row("weather", source, reading, L10n.text(R.string.briefing_stale), caution = true)
            val forecast = BriefingForecast.upcoming(w.hourly, stamp, mode.hours)
            val precip = forecast.precipitation
            val detail = when {
                precip != null -> "${whenLocal(precip.epochMillis)} · ${SkyRenderer.description(precip.code)}"
                forecast.complete -> L10n.text(R.string.briefing_dry, mode.hours)
                else -> L10n.text(R.string.briefing_partial)
            }
            val clothes = L10n.text(when {
                w.feels <= -10 -> R.string.briefing_winter
                w.feels < 6 -> R.string.briefing_coat
                w.feels < 16 -> R.string.briefing_jacket
                w.feels < 27 -> R.string.briefing_light
                else -> R.string.briefing_heat
            })
            val wet = BriefingForecast.wet(w.code) || precip != null
            val upcoming = precip?.code ?: -1
            fun freezing(code: Int) = code == 56 || code == 57 || code == 66 || code == 67
            fun snow(code: Int) = code in 71..77 || code == 85 || code == 86
            val gear = when {
                w.code in 95..99 || upcoming in 95..99 -> R.string.briefing_storm
                freezing(w.code) || freezing(upcoming) -> R.string.briefing_ice
                w.wind >= 30 && wet -> R.string.briefing_raincoat
                w.wind >= 30 -> R.string.briefing_wind
                snow(w.code) || snow(upcoming) -> R.string.briefing_boots
                wet -> R.string.briefing_umbrella
                else -> null
            }
            val advice = if (gear == null) clothes else "$clothes · ${L10n.text(gear)}"
            return Row("weather", source, reading, detail, advice, cached || w.wind >= 30 || wet)
        }

        private fun taskRow(): Row {
            val list = tasks ?: return Row("todo", "", L10n.text(R.string.common_unavailable))
            if (list.open + list.done == 0) return Row("todo", "", L10n.text(R.string.tools_todo_empty), L10n.text(R.string.tools_todo_hint))
            // Tasks have no creation/completion timestamps. Neither count is a daily total.
            val summary = L10n.text(R.string.briefing_tasks, list.open, list.done)
            val detail = list.firstOpen?.let { "[ ] $it" }.orEmpty()
            val done = if (mode == BriefingMode.REVIEW || list.open == 0) list.firstDone?.let { "[x] $it" }.orEmpty() else ""
            val hint = if (mode == BriefingMode.REVIEW && list.open > 0) L10n.text(R.string.briefing_tomorrow) else ""
            return Row("todo", hint, summary, detail, done)
        }

        private fun batteryRow(): Row {
            if (battery !in 0..100) return Row("battery", "", L10n.text(R.string.common_unavailable))
            val low = !charging && battery <= (if (mode == BriefingMode.OUT) 35 else 20)
            val state = when {
                charging -> R.string.tools_charging
                low && mode == BriefingMode.OUT -> R.string.briefing_powerbank
                low -> R.string.briefing_charge
                else -> R.string.platform_lock_on_battery
            }
            return Row("battery", "", "$battery% · ${L10n.text(state)}", caution = low, level = battery)
        }
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        if (w <= 0f || h <= 0f) return
        val now = System.currentTimeMillis()
        val raw = prefs.getString("tools_todo", "[]") ?: "[]"
        if (raw != taskSource) {
            taskSource = raw
            tasks = BriefingTasks.read(raw)
            cached = null
        }
        val report = cached?.takeIf { it.valid(now) } ?: Report(now).also { cached = it }
        val headH = min(116f, h * .14f)
        val tabH = min(78f, h * .11f)
        val clockW = w * .31f
        val leftW = w - clockW - 20f
        val titleH = headH * .53f
        line(u, report.heading, x + 8, y, leftW, titleH, 30f, u.ink.bright)
        line(u, report.date, x + 8, y + titleH, leftW, headH * .38f, 18f, u.ink.fg)
        val clockH = min(headH * .60f, clockW / 3.4f)
        val cy = y + (headH - clockH) * if (report.amPm.isEmpty()) .45f else .15f
        u.clock(report.digits, x + w - clockW, cy, clockW, clockH, u.ink.accent, glow = false)
        if (report.amPm.isNotEmpty()) line(u, report.amPm, x + w - 45, cy + clockH, 45f, headH * .27f, 15f, u.ink.fg)
        u.hit(report.dateLabel, x, y, w, headH, click = openDate)

        val tabW = w / choices.size
        for (i in choices.indices) {
            val left = x + tabW * i
            val active = i == report.active
            val text = report.tabs[i]
            val size = min(19f, min(tabH * .55f / u.fontScale, 19f * (tabW - 12) / u.textWidth(text, 19f)))
            u.rect(left + 2, y + headH + 3, tabW - 4, tabH - 6, if (active) u.ink.fg else u.ink.faint)
            if (active) u.rect(left + 2, y + headH + tabH - 6, tabW - 4, 3f, u.ink.accent)
            u.text(text, left + (tabW - u.textWidth(text, size)) / 2, y + headH + (tabH - size * u.fontScale) / 2,
                size, if (active) u.ink.bg else u.ink.fg)
            u.hit(if (active) report.activeLabel else text, left, y + headH, tabW, tabH, click = select[i])
        }

        val body = h - headH - tabH
        val step = min(39f * u.fontScale, body / (report.lineCount + 3f))
        val pad = (body - step * report.lineCount) / (report.rows.size * 2)
        var top = y + headH + tabH
        for (row in report.rows) {
            val height = step * row.lines + pad * 2
            val left = x + 10
            val width = w - 20
            val accent = if (row.caution) u.ink.warn else u.ink.accent
            if (u.frames) u.line(x, top + 1, x + w, top + 1)
            val titleW = min(width * .32f, u.textWidth(row.title, 19f) + 10f)
            line(u, row.title, left, top + pad, titleW, step, 19f, accent)
            val available = width - titleW - 26f
            if (row.level >= 0) {
                val bar = available / 16
                val filled = row.level * .16f
                for (i in 0..15) {
                    val segment = left + titleW + bar * i
                    val barY = top + pad + step * .39f
                    if (i + 1 > filled) u.rect(segment, barY, bar - 3, step * .22f, u.ink.faint)
                    if (i < filled) u.rect(segment, barY, (bar - 3) * min(1f, filled - i), step * .22f, accent)
                }
            } else if (row.side.isNotEmpty()) {
                val sideW = min(available, u.textWidth(row.side, 17f))
                line(u, row.side, left + width - 26f - sideW, top + pad, sideW, step, 17f, u.ink.fg)
            }
            line(u, "›", left + width - 16f, top + pad, 16f, step, 23f, u.ink.fg)
            line(u, row.main, left, top + pad + step, width, step, 24f, u.ink.bright)
            var extra = top + pad + 2 * step
            if (row.detail.isNotEmpty()) {
                line(u, row.detail, left, extra, width, step, 20f, u.ink.fg)
                extra += step
            }
            if (row.advice.isNotEmpty()) line(u, row.advice, left, extra, width, step, 19f, u.ink.fg)
            u.hit(row.label, x, top, w, height, click = row.open)
            top += height
        }
    }

    private fun line(u: TerminalUi, text: String, x: Float, y: Float, width: Float, height: Float, base: Float, color: Int) {
        if (text.isEmpty() || width <= 0) return
        val size = min(base, height * .77f / u.fontScale)
        val fitted = size * (width / u.textWidth(text, size)).coerceIn(.75f, 1f)
        u.text(text, x, y + (height - fitted * u.fontScale) / 2, fitted, color, width)
    }
}
