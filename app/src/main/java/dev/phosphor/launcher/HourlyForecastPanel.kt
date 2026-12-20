package dev.phosphor.launcher

import android.graphics.RectF
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

internal class HourlyForecastPanel {
    private var displayedHours = emptyList<WeatherHour>()
    private var first = -1
    private var imperial = false
    private var clock24 = true
    private var locale: Locale? = null
    private var labels = emptyList<Labels>()

    private data class Labels(val hour: String, val temperature: String, val condition: String) {
        val inline = "$hour $temperature"
        val spoken = "$hour · $temperature · $condition"
    }

    fun draw(
        u: TerminalUi, x: Float, y: Float, w: Float, h: Float,
        weather: WeatherState?, imperial: Boolean, clock24: Boolean, vertical: Boolean = false,
    ) {
        val title = L10n.text(R.string.term_weather_hourly)
        val caption = if (vertical) L10n.text(R.string.term_weather_hourly_short) else title
        u.panel(caption, x, y, w, h, titleSize = if (vertical) 15f else 17f)
        val top = y + min(29 * u.fontScale, h * .55f)
        u.accessText.add(TerminalText(RectF(x, y, x + w, top), title))
        val hours = weather?.hourly.orEmpty()
        val start = HourlyWeather.firstUpcoming(hours, System.currentTimeMillis())
        if (start >= hours.size) {
            val unavailable = L10n.text(R.string.term_weather_hourly_unavailable)
            val message = if (vertical) L10n.text(R.string.common_unavailable) else unavailable
            u.text(message, x + 12, top, 16f, maxWidth = w - 24)
            u.accessText.add(TerminalText(RectF(x + 12, top, x + w - 12, y + h), unavailable))
            return
        }
        val language = L10n.locale
        if (hours !== displayedHours || start != first || imperial != this.imperial ||
            clock24 != this.clock24 || language != locale
        ) {
            val formatter = DateTimeFormatter.ofPattern(if (clock24) "HH:mm" else "h:mm a", language)
            val unit = if (imperial) "°F" else "°C"
            labels = List(min(6, hours.size - start)) { i ->
                val entry = hours[start + i]
                val temperature = if (imperial) entry.temperature * 1.8 + 32 else entry.temperature
                Labels(formatter.format(entry.time), "${temperature.roundToInt()}$unit", SkyRenderer.description(entry.code))
            }
            displayedHours = hours
            first = start
            this.imperial = imperial
            this.clock24 = clock24
            locale = language
        }
        if (vertical) {
            val rowHeight = min(23f * u.fontScale, y + h - top - 8f)
            if (rowHeight <= 0f) return
            val count = min(labels.size, ((y + h - top - 8f) / rowHeight).toInt())
            val left = x + 12f
            val room = w - 24f
            for (i in 0 until count) {
                val label = labels[i]
                val row = top + rowHeight * i
                val size = min(16f, (rowHeight - 3f) / u.fontScale).coerceAtLeast(1f)
                val fit = size * min(1f, (room - 3f) / u.textWidth(label.inline, size))
                u.text(label.inline, left, row, fit, u.ink.fg, room)
                u.accessText.add(TerminalText(RectF(left, row, left + room, row + rowHeight), label.spoken))
            }
            return
        }
        val inline = h < 70 * u.fontScale
        val minColumn = (if (inline) 154 else if (clock24) 78 else 90) * u.fontScale
        val count = min(labels.size, ((w - 24) / minColumn).toInt().coerceAtLeast(1))
        val column = (w - 24) / count
        for (i in 0 until count) {
            val item = labels[i]
            val left = x + 12 + column * i
            if (inline) {
                u.text(item.inline, left, top, 16f, u.ink.fg, column - 6)
            } else {
                u.text(item.hour, left, top, 14f, u.ink.dim, column - 6)
                u.text(item.temperature, left, top + 18 * u.fontScale, 20f, u.ink.fg, column - 6)
                if (h >= 85 * u.fontScale) {
                    u.text(item.condition, left, top + 43 * u.fontScale, 13f, u.ink.dim, column - 6)
                }
            }
            u.accessText.add(TerminalText(RectF(left, top, left + column, y + h), item.spoken))
        }
    }
}
