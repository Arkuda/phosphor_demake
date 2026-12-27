package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneOffset

class LivingWorldTest {
    private val zone = ZoneOffset.ofHoursMinutes(5, 45)
    private val noon = Instant.parse("2026-12-26T06:15:00Z")
    private val hour = 3_600_000L
    private val weather = WeatherState(
        city = "", temperature = -3.0, feels = -3.0, humidity = 80, code = 0, wind = 0.0,
        windDirection = 0.0, isDay = true, dailyDates = emptyList(), dailyHigh = emptyList(),
        dailyLow = emptyList(), dailyCodes = emptyList(), sunrise = "2026-12-26T08:00+05:45",
        sunset = "2026-12-26T16:00+05:45", updated = noon.toEpochMilli(), source = "Open-Meteo", hourly = emptyList()
    )

    private fun sample(offset: Int, code: Int, celsius: Double = -3.0) =
        WeatherHour(noon.plusSeconds(offset * 3600L).atZone(zone), celsius, code)

    private fun at(offset: Long, forecast: WeatherState? = weather) =
        LivingConditions(noon.toEpochMilli() + offset, forecast, ZoneOffset.UTC)

    @Test fun iceLeavesMovingWaterAroundBoatAndFishButNotAlongTheBanks() {
        val frozen = LakeSurface(true, 0f)
        val summer = LakeSurface(false, 0f)
        assertTrue(summer.open(170, 65))
        assertFalse(frozen.open(170, 65))
        assertFalse(frozen.open(201, 88))
        for (x in 210..219) assertTrue(frozen.open(x, 72))
        for (x in 185..200) assertTrue(frozen.open(x, 75))
        for (lake in listOf(summer, frozen)) {
            for (row in lake.rows) {
                assertTrue(lake.right(row) - lake.left(row) > 6)
                assertFalse(lake.open(150, row))
                assertFalse(lake.open(247, row))
            }
            assertTrue(lake.drift(1f, 75) > lake.drift(0f, 75))
            assertTrue(lake.ripple(1f, 75) != lake.ripple(0f, 75))
        }
    }

    @Test fun oppositeWindsReverseWavesAndStrongerWindIncreasesSwell() {
        val west = LakeSurface(false, at(0, weather.copy(wind = 35.0, windDirection = 270.0)).wind)
        val east = LakeSurface(false, at(0, weather.copy(wind = 35.0, windDirection = 90.0)).wind)
        assertTrue(west.drift(1f, 70) > 0)
        assertEquals(-east.drift(1f, 70), west.drift(1f, 70), .01f)
        assertTrue(west.swell > LakeSurface(false, 0f).swell)
    }

    @Test fun followsCitySunriseAndSunsetRatherThanDeviceTimeOrStaleDayFlag() {
        assertFalse(at(-4 * hour - 1).day)
        assertTrue(at(-4 * hour).day)
        assertEquals(.5f, at(0).arc, .001f)
        assertFalse(at(4 * hour).day)
        assertEquals(.5f, at(12 * hour).arc, .001f)
        assertTrue(at(20 * hour).day)
        assertEquals(12, at(0).hour)
    }

    @Test fun polarNightUsesProviderFlagAndMissingWeatherNeverCreatesPrecipitation() {
        val polar = weather.copy(sunrise = "", sunset = "", isDay = false, hourly = listOf(sample(0, 0)))
        assertFalse(at(0, polar).day)
        val offline = at(0, null)
        assertFalse(offline.snowing || offline.raining)
        assertEquals(0f, offline.snow, 0f)
        assertEquals(0f, offline.puddles, 0f)
        assertTrue(offline.frozen)
        assertFalse(at(0, weather.copy(temperature = 11.0)).frozen)
    }

    @Test fun snowAccumulatesWhileHiddenAndMeltsWithoutShowingFuturePrecipitation() {
        val forecast = weather.copy(hourly = listOf(sample(0, 0), sample(1, 73), sample(2, 75), sample(3, 0, 12.0), sample(4, 0, 12.0)))
        assertFalse(at(0, forecast).snowing)
        assertTrue(at(hour, forecast).snowing)
        val cover = at(hour * 3, forecast)
        assertFalse(cover.snowing)
        assertTrue(cover.snow > at(hour * 2, forecast).snow)
        assertEquals(0f, at(hour * 5, forecast).snow, .001f)
    }

    @Test fun backupShowersExpireAtThreeHoursAndPuddlesDryAfterwards() {
        val forecast = weather.copy(source = BackupWeather.SOURCE, hourly = listOf(sample(0, 81, 5.0)))
        assertFalse(at(0, forecast).raining) // Current conditions win while fresh.
        assertTrue(at(hour * 3 - 1, forecast).raining)
        val stopped = at(hour * 3, forecast)
        assertFalse(stopped.raining)
        assertTrue(stopped.puddles > 0f)
        assertEquals(0f, at(hour * 4, forecast).puddles, 0f)
        assertFalse(at(hour, forecast.copy(source = "Open-Meteo")).raining)
    }
}
