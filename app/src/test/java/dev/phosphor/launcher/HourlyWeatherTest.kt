package dev.phosphor.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class HourlyWeatherTest {
    @Test
    fun openMeteoRelabelsBothRepeatedHoursAndSkipsElapsedCacheSamples() {
        val cache = JSONObject("""
            {
              "timezone": "America/New_York", "utc_offset_seconds": -14400,
              "hourly": {
                "time": ["2026-11-01T00:00", "2026-11-01T01:00", "2026-11-01T02:00", "2026-11-01T03:00"],
                "temperature_2m": [3, 2, 1, 0], "weather_code": [0, 3, 61, 71]
              }
            }
        """)
        val hours = parse(cache)
        assertEquals(listOf(0, 1, 1, 2), hours.map { it.time.hour })
        assertEquals(ZoneOffset.ofHours(-4), hours[1].time.offset)
        assertEquals(ZoneOffset.ofHours(-5), hours[2].time.offset)
        val secondOneAm = Instant.parse("2026-11-01T06:00:00Z").toEpochMilli()
        assertEquals(2, HourlyWeather.firstUpcoming(hours, secondOneAm))
        assertEquals(3, HourlyWeather.firstUpcoming(hours, secondOneAm + 1))
        assertEquals(4, HourlyWeather.firstUpcoming(hours, secondOneAm + 3_600_001))
        assertEquals(1.0, hours[2].temperature, 0.0)
        assertEquals(61, hours[2].code)
    }

    @Test
    fun legacyAndPartialCachesDoNotInventHourlyReadings() {
        val cache = JSONObject("""{"timezone":"Asia/Kathmandu","utc_offset_seconds":20700}""")
        assertTrue(parse(cache).isEmpty())
        cache.put("hourly", JSONObject("""
            {
              "time":["2026-12-20T13:00", "bad", "2026-12-20T15:00", "2026-12-20T16:00"],
              "temperature_2m":[null, 8, 0], "weather_code":[0, 0]
            }
        """))
        val hour = parse(cache).single()
        assertEquals(15, hour.time.hour)
        assertEquals(Instant.parse("2026-12-20T09:15:00Z"), hour.time.toInstant())
        assertEquals(0.0, hour.temperature, 0.0)
        assertEquals(-1, hour.code)
    }

    @Test
    fun backupPreservesRealThreeHourSamplesAcrossMidnightAndDst() {
        val raw = JSONObject("""
            {
              "current_condition":[{"temp_C":"-3","FeelsLikeC":"-6","humidity":"92",
                                    "weatherCode":"116","windspeedKmph":"6","winddirDegree":"11"}],
              "weather":[
                {"date":"2026-03-28","maxtempC":"1","mintempC":"-4",
                 "astronomy":[{"sunrise":"06:00 AM","sunset":"06:45 PM"}],
                 "hourly":[{"time":"1200","tempC":"1","weatherCode":"122"},
                           {"time":"2100","tempC":"-3","weatherCode":"116"}]},
                {"date":"2026-03-29","maxtempC":"4","mintempC":"-4",
                 "hourly":[{"time":"0","tempC":"-4","weatherCode":"113"},
                           {"time":"300","tempC":"-2","weatherCode":"116"},
                           {"time":"600","tempC":"2","weatherCode":"326"}]},
                {"date":"2026-03-30","maxtempC":"5","mintempC":"0"}
              ]
            }
        """)
        val update = Instant.parse("2026-03-28T15:00:00Z").toEpochMilli()
        val cache = BackupWeather.normalize(raw, 60.17, 24.94, ZoneId.of("Europe/Helsinki"), update)
        val hours = parse(JSONObject(cache.toString()))
        val upcoming = hours.drop(HourlyWeather.firstUpcoming(hours, update))
        assertEquals(listOf(21, 0, 6), upcoming.map { it.time.hour })
        assertEquals(listOf(28, 29, 29), upcoming.map { it.time.dayOfMonth })
        assertEquals(Instant.parse("2026-03-29T03:00:00Z"), upcoming.last().time.toInstant())
        assertEquals(listOf(-3.0, -4.0, 2.0), upcoming.map { it.temperature })
        assertEquals(listOf(2, 0, 71), upcoming.map { it.code })
        assertEquals(3, cache.getJSONObject("daily").getJSONArray("weather_code").getInt(0))
    }

    private fun parse(cache: JSONObject): List<WeatherHour> =
        HourlyWeather.parse(cache, ZoneOffset.ofTotalSeconds(cache.getInt("utc_offset_seconds")))
}
