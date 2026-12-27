package dev.phosphor.launcher

import dev.phosphor.launcher.CommandParser.Command
import dev.phosphor.launcher.CommandParser.Forecast
import dev.phosphor.launcher.CommandParser.Op
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class CommandParserTest {
    @Test fun freeTextDoesNotTurnIntoNestedCommands() {
        assertEquals(Command(Op.ADD_TASK, "Купить  Кофе"), CommandParser.parse("  ЗАДАЧА  Купить  Кофе "))
        assertEquals(Command(Op.ADD_NOTE, "weather Samara tomorrow"), CommandParser.parse("note weather Samara tomorrow"))
        assertEquals(Command(Op.FIND, "weather Samara"), CommandParser.parse("найди weather Samara"))
        assertEquals(Command(Op.TASKS, "Кофе"), CommandParser.parse("поиск задача Кофе"))
        assertEquals(Command(Op.APP_SEARCH, "tg"), CommandParser.parse("find app tg"))
        assertEquals(Op.INVALID, CommandParser.parse("note hello\nweather elsewhere").op)
        assertEquals(Op.INVALID, CommandParser.parse("weather " + "a".repeat(512)).op)
        assertEquals(Op.MATCH, CommandParser.parse("https://example.org").op)
    }

    @Test fun aliasesAreSingleStepAndDoNotConsumeArguments() {
        val aliases = mapOf("утро" to "page briefing", "here" to "weather", "a" to "b", "b" to "a")
        assertEquals(Command(Op.PAGE, "briefing"), CommandParser.parse("Утро", aliases))
        assertEquals(Command(Op.MATCH, "here address"), CommandParser.parse("here address", aliases))
        assertEquals(Command(Op.MATCH, "b"), CommandParser.parse("a", aliases))
        assertFalse(CommandParser.validAlias("history"))
        assertFalse(CommandParser.validAlias("помощь"))
        assertEquals("Telegram", CommandParser.appName("ТГ"))
    }

    @Test fun timerRejectsPartialNegativeAndOutOfBoundsValues() {
        assertEquals(900, CommandParser.timerSeconds("15м"))
        assertEquals(5401, CommandParser.timerSeconds("1ч 30 мин 1с"))
        assertEquals(86400, CommandParser.timerSeconds("24 hours"))
        for (invalid in listOf("0s", "-1m", "10m soon", "1.5h", "1hr30", "24h1s", "99999999999m")) {
            assertNull(invalid, CommandParser.timerSeconds(invalid))
        }
    }

    @Test fun forecastSeparatesDateAndCountryAndRejectsNonCityInput() {
        assertEquals(Forecast("", null, false), CommandParser.forecast(""))
        assertEquals(Forecast("", null, true), CommandParser.forecast("завтра"))
        assertEquals(Forecast("Самара", "RU", true), CommandParser.forecast("Самара, РФ завтра"))
        assertEquals(Forecast("New York", "US", true), CommandParser.forecast("tomorrow New York, us"))
        assertNull(CommandParser.forecast("office@example.org"))
        assertNull(CommandParser.forecast("Samara&count=30"))
        assertNull(CommandParser.forecast("London, not a country code"))
    }

    @Test fun directArithmeticIsNotMistakenForConversions() {
        assertEquals(Op.CALC, CommandParser.parse("12500 * 0.87").op)
        assertEquals(Op.CALC, CommandParser.parse("(2,5 − .5) × 2").op)
        assertEquals(Op.CONVERT, CommandParser.parse("-40 °C in °F").op)
        assertEquals(Op.TIME, CommandParser.parse("15:00 МСК в UTC").op)
    }
}
