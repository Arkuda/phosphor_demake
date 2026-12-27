package dev.phosphor.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

class DayBriefingTest {
    private val date = LocalDate.of(2026, 3, 8)
    private val zone = ZoneId.of("America/Los_Angeles")
    private fun ZonedDateTime.ms() = toInstant().toEpochMilli()
    private fun allDay(id: Long, first: Int, end: Int) = AgendaEvent(id, "",
        date.plusDays(first.toLong()).atStartOfDay(ZoneOffset.UTC).ms(),
        date.plusDays(end.toLong()).atStartOfDay(ZoneOffset.UTC).ms(), true)

    @Test fun allDayUsesUtcDatesButAppearsForTheWholeLocalDay() {
        val today = allDay(1, 0, 1)
        val events = listOf(allDay(2, -1, 0), today, allDay(3, 1, 2), allDay(4, -2, 1))
        for (z in listOf(zone, ZoneId.of("Asia/Tokyo"))) {
            for (hour in listOf(0, 23)) {
                val agenda = BriefingAgenda(events, date.atTime(hour, 30).atZone(z))
                assertEquals(2, agenda.today)
                assertEquals(2, agenda.allDay)
                assertEquals(today, agenda.firstAllDay)
                assertNull(agenda.next)
                assertEquals(0, agenda.ended)
            }
        }
    }

    @Test fun localDayEndsAtMidnightEvenWhenShortenedByDst() {
        val start = date.atStartOfDay(zone)
        val tomorrow = date.plusDays(1).atStartOfDay(zone)
        val now = start.plusMinutes(30)
        val current = AgendaEvent(1, "", start.minusHours(1).ms(), start.plusHours(1).ms(), false)
        val next = AgendaEvent(2, "", tomorrow.ms(), tomorrow.plusMinutes(15).ms(), false)
        val events = listOf(next, current,
            AgendaEvent(3, "", start.minusHours(2).ms(), start.ms(), false),
            AgendaEvent(4, "", start.ms(), now.ms(), false),
            AgendaEvent(5, "", start.ms(), start.ms(), false))
        val agenda = BriefingAgenda(events, now)
        assertEquals(3, agenda.today)
        assertEquals(2, agenda.ended)
        assertEquals(current, agenda.ongoing)
        assertEquals(next, agenda.next)
        val afterMidnight = BriefingAgenda(events, tomorrow)
        assertEquals(1, afterMidnight.today)
        assertEquals(next, afterMidnight.ongoing)
        assertNull(afterMidnight.next)
    }

    @Test fun nextAppointmentIsNotReplacedByAnAllDayItemOrAnOngoingEvent() {
        val now = date.atTime(19, 50).atZone(zone)
        val later = AgendaEvent(1, "", now.plusHours(2).ms(), now.plusHours(3).ms(), false)
        val next = AgendaEvent(2, "", now.plusMinutes(10).ms(), now.plusHours(1).ms(), false)
        val ongoing = AgendaEvent(3, "", now.ms(), now.plusMinutes(30).ms(), false)
        val agenda = BriefingAgenda(listOf(allDay(4, 0, 1), later, next, ongoing), now)
        assertEquals(4, agenda.today)
        assertEquals(ongoing, agenda.ongoing)
        assertEquals(next, agenda.next)
    }

    @Test fun upcomingPrecipitationUsesInstantsAndStopsAtTheHorizon() {
        val now = date.atTime(23, 45).atZone(zone)
        fun hour(offset: Long, code: Int) = WeatherHour(now.plusHours(offset).withZoneSameInstant(ZoneOffset.UTC), 3.0, code)
        val snow = hour(3, 85)
        val hours = listOf(hour(-1, 61), hour(1, -1), snow, hour(4, 95))
        assertEquals(snow, BriefingForecast.upcoming(hours, now.ms(), 3).precipitation)
        assertNull(BriefingForecast.upcoming(hours, now.ms(), 2).precipitation)
    }

    @Test fun unknownOrSparseCodesDoNotTurnIntoADryForecast() {
        val now = date.atStartOfDay(zone)
        fun sample(offset: Long, code: Int) = WeatherHour(now.plusHours(offset), 8.0, code)
        val clear = sample(1, 0)
        val cloudy = sample(2, 3)
        val fog = sample(3, 45)
        fun complete(vararg samples: WeatherHour) = BriefingForecast.upcoming(samples.toList(), now.ms(), 3).complete
        assertTrue(complete(clear, cloudy, fog))
        assertFalse(complete(clear, sample(2, -1), fog))
        assertFalse(complete(clear, fog))
        assertFalse(complete(clear, cloudy))
        assertFalse(complete())
    }

    @Test fun readingsFromTheFutureOrOldCacheDoNotDriveAdvice() {
        val now = date.atStartOfDay(zone).ms()
        assertFalse(BriefingForecast.fresh(0, now))
        assertFalse(BriefingForecast.fresh(now + 1, now))
        assertFalse(BriefingForecast.fresh(now - 3_600_001, now))
        assertTrue(BriefingForecast.fresh(now - 60_000, now))
    }

    @Test fun taskSummarySeparatesListStatesAndRejectsUnreadableLists() {
        val raw = """[{"text":"done","done":true},{"text":"next","done":false},{"text":"later","done":false}]"""
        assertEquals(BriefingTasks(2, 1, "next", "done"), BriefingTasks.read(raw))
        assertEquals(BriefingTasks(0, 0, null, null), BriefingTasks.read("[]"))
        assertNull(BriefingTasks.read("""[{"text":"missing status"}]"""))
        assertNull(BriefingTasks.read("["))
    }
}
