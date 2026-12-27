package dev.phosphor.launcher

import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** A single submitted request, owned and cancelled by its console session. */
internal class ConsoleData {
    @Volatile private var connection: HttpURLConnection? = null
    @Volatile private var cancelled = false

    fun cancel() {
        cancelled = true
        connection?.disconnect()
    }

    private fun get(address: String): String {
        val http = URL(address).openConnection() as HttpURLConnection
        connection = http
        try {
            if (cancelled) throw InterruptedIOException()
            http.connectTimeout = 7000
            http.readTimeout = 9000
            http.instanceFollowRedirects = false
            http.useCaches = false
            if (http.responseCode != HttpURLConnection.HTTP_OK) throw IOException()
            return http.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val buffer = CharArray(4096)
                val result = StringBuilder()
                while (true) {
                    if (cancelled) throw InterruptedIOException()
                    val count = reader.read(buffer)
                    if (count < 0) break
                    if (result.length + count > 128 * 1024) throw IOException()
                    result.append(buffer, 0, count)
                }
                result.toString()
            }
        } finally {
            connection = null
            http.disconnect()
        }
    }

    fun rates(): String = get("https://www.cbr-xml-daily.ru/daily_json.js")

    /** Query only a validated place name; never the command line, preferences or GPS. */
    fun weather(query: CommandParser.Forecast): Reading? {
        val name = URLEncoder.encode(query.city, "UTF-8")
        val language = if (query.city.any { it in 'А'..'я' || it == 'ё' || it == 'Ё' }) "ru" else "en"
        val filter = query.country?.let { "&countryCode=$it" }.orEmpty()
        val geo = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$name&count=1&language=$language&format=json$filter"))
        val place = geo.optJSONArray("results")?.optJSONObject(0) ?: return null
        val city = listOf(place.getString("name"), place.optString("country_code")).filter { it.isNotBlank() }.joinToString(", ")
        val lat = place.getDouble("latitude")
        val lon = place.getDouble("longitude")
        val fields = if (query.tomorrow) "daily=temperature_2m_min,temperature_2m_max,weather_code,wind_speed_10m_max&forecast_days=2"
            else "current=temperature_2m,weather_code,wind_speed_10m"
        val data = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&$fields&timezone=auto&wind_speed_unit=kmh"))
        if (query.tomorrow) {
            val day = data.getJSONObject("daily")
            return Reading(city, day.getJSONArray("time").getString(1), day.getJSONArray("weather_code").getInt(1),
                day.getJSONArray("temperature_2m_min").getDouble(1), day.getJSONArray("temperature_2m_max").getDouble(1),
                day.getJSONArray("wind_speed_10m_max").getDouble(1), "Open-Meteo")
        }
        val current = data.getJSONObject("current")
        return Reading(city, current.getString("time").replace('T', ' '), current.getInt("weather_code"),
            current.getDouble("temperature_2m"), null, current.getDouble("wind_speed_10m"), "Open-Meteo")
    }

    data class Reading(val city: String, val date: String, val code: Int, val low: Double, val high: Double?,
                       val wind: Double?, val source: String) {
        fun format(imperial: Boolean): String {
            fun temp(value: Double) = if (imperial) "${(value * 1.8 + 32).roundToInt()}°F" else "${value.roundToInt()}°C"
            val range = if (high == null) temp(low) else "${temp(low)} … ${temp(high)}"
            val speed = if (wind == null) "" else {
                val value = if (imperial) L10n.text(R.string.console_mph, (wind * .621371).roundToInt())
                    else L10n.text(R.string.console_mps, (wind / 3.6).roundToInt())
                " · " + L10n.text(if (high == null) R.string.console_wind else R.string.console_wind_max, value)
            }
            return "$city · $date\n$range · ${SkyRenderer.description(code)}$speed\n$source"
        }
    }

    companion object {
        private val timestamp = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
        fun cached(state: WeatherState, tomorrow: Boolean, now: Instant = Instant.now()): Reading? {
            val zone = state.hourly.firstOrNull()?.time?.zone ?: ZoneId.systemDefault()
            val updated = timestamp.format(Instant.ofEpochMilli(state.updated).atZone(zone))
            if (!tomorrow) return Reading(state.city, updated, state.code, state.temperature, null, state.wind, state.source)
            // An offline cache may start yesterday or earlier; index 1 is not necessarily tomorrow.
            val date = now.atZone(zone).toLocalDate().plusDays(1).toString()
            val i = state.dailyDates.indexOf(date)
            return Reading(state.city, date, state.dailyCodes.getOrNull(i) ?: return null,
                state.dailyLow.getOrNull(i) ?: return null, state.dailyHigh.getOrNull(i) ?: return null,
                null, "${state.source} · $updated")
        }
    }
}
