package dev.phosphor.launcher

import org.json.JSONObject
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

internal object HourlyWeather {
    fun parse(cache: JSONObject, offset: ZoneOffset): List<WeatherHour> {
        val hourly = cache.optJSONObject("hourly") ?: return emptyList()
        val times = hourly.optJSONArray("time") ?: return emptyList()
        val temperatures = hourly.optJSONArray("temperature_2m") ?: return emptyList()
        val count = minOf(times.length(), temperatures.length())
        if (count == 0) return emptyList()
        val codes = hourly.optJSONArray("weather_code")
        val zone = try {
            ZoneId.of(cache.optString("timezone"))
        } catch (_: DateTimeException) {
            offset
        }
        val backupRules = if (cache.optString("phosphor_source") == BackupWeather.SOURCE) zone.rules else null
        val hours = ArrayList<WeatherHour>(count)
        for (i in 0 until count) {
            val temperature = temperatures.optDouble(i)
            if (!temperature.isFinite()) continue
            val label = times.opt(i) as? String ?: continue
            val local = try {
                LocalDateTime.parse(label)
            } catch (_: DateTimeParseException) {
                continue
            }
            val time = if (backupRules != null) {
                // wttr.in uses the location's wall time; do not shift a nonexistent hour forward.
                val validOffset = backupRules.getValidOffsets(local).firstOrNull() ?: continue
                ZonedDateTime.ofStrict(local, validOffset, zone)
            } else {
                // Open-Meteo's ISO timestamps use its response-wide offset even across DST.
                local.atOffset(offset).atZoneSameInstant(zone)
            }
            hours.add(WeatherHour(time, temperature, codes?.optInt(i, -1) ?: -1))
        }
        hours.sortBy { it.epochMillis }
        return hours
    }

    /** Skip elapsed samples at display time, including after an offline cache restore. */
    fun firstUpcoming(hours: List<WeatherHour>, nowMillis: Long): Int {
        var start = 0
        var end = hours.size
        while (start < end) {
            val middle = (start + end) ushr 1
            if (hours[middle].epochMillis < nowMillis) start = middle + 1 else end = middle
        }
        return start
    }
}
