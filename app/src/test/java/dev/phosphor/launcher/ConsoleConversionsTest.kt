package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime

class ConsoleConversionsTest {
    @Test fun conversionRespectsDimensionsOffsetsAndDecimalComma() {
        fun result(source: String) = ConsoleConversions.parse(source)?.result?.stripTrailingZeros()?.toPlainString()
        assertEquals("-40", result("-40 °F to °C"))
        assertEquals("0", result("273.15 K in C"))
        assertEquals("2500", result("2,5 км в м"))
        assertEquals("1.5", result("90 мин в часы"))
        assertEquals("1", result("60 с в мин"))
        assertEquals("2.54", result("1 in in cm"))
        assertNull(ConsoleConversions.parse("1 kg to km"))
        assertNull(ConsoleConversions.parse("3 min to USD"))
    }

    @Test fun ratesUseNominalAndPublishedDateNotDeviceDate() {
        val table = ConsoleConversions.rates("""{
            "Date":"2025-01-03T11:30:00+03:00",
            "Valute":{"USD":{"Value":90.0,"Nominal":1},"EUR":{"Value":100,"Nominal":1},
                      "JPY":{"Value":60,"Nominal":100}}
        }""")!!
        assertEquals(LocalDate.of(2025, 1, 3), table.date)
        fun result(query: String) = table.convert(ConsoleConversions.parse(query)!!)?.stripTrailingZeros()?.toPlainString()
        assertEquals("60", result("100 JPY в руб"))
        assertEquals("9", result("10 usd to EUR"))
        assertEquals("150", result("90 RUB to JPY"))
        assertNull(result("10 XYZ to USD"))
        assertNull(ConsoleConversions.rates("{}"))
        assertNull(ConsoleConversions.rates("""{"Date":"2025-01-01T00:00:00Z","Valute":{}}"""))
    }

    @Test fun timeConversionRollsDatesAndRejectsInvalidOrAmbiguousWallTime() {
        val now = Instant.parse("2025-03-09T14:00:00Z")
        assertEquals("2025-03-09 01:15 Europe/Moscow → 2025-03-08 22:15 UTC",
            ConsoleConversions.time("1:15 МСК в UTC", now))
        assertNull(ConsoleConversions.time("02:30 America/New_York to UTC", now))
        assertNull(ConsoleConversions.time("01:30 America/New_York to UTC", Instant.parse("2025-11-02T18:00:00Z")))
        assertNull(ConsoleConversions.time("24:10 UTC to Tokyo", now))
    }

    @Test fun offlineTomorrowUsesCityDateEvenAfterCacheRollover() {
        val hour = WeatherHour(ZonedDateTime.parse("2025-03-01T07:00:00+09:00[Asia/Tokyo]"), 4.0, 3)
        val state = WeatherState("Tokyo", 5.0, 4.0, 75, 1, 20.0, 0.0, true,
            listOf("2025-03-01", "2025-03-02", "2025-03-03"), listOf(8.0, 9.0, 4.0), listOf(2.0, 3.0, -3.0),
            listOf(1, 2, 71), "", "", hour.epochMillis, "Open-Meteo", listOf(hour))
        val forecast = ConsoleData.cached(state, true, Instant.parse("2025-03-01T23:00:00Z"))!!
        assertEquals("2025-03-03", forecast.date)
        assertEquals(-3.0, forecast.low, 0.0)
        assertEquals(71, forecast.code)
        assertNull(ConsoleData.cached(state, true, Instant.parse("2025-03-02T23:00:00Z")))
    }
}
