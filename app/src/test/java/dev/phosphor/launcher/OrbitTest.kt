package dev.phosphor.launcher

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class OrbitTest {
    private val data = """OBJECT_NAME,OBJECT_ID,EPOCH,MEAN_MOTION,ECCENTRICITY,INCLINATION,RA_OF_ASC_NODE,ARG_OF_PERICENTER,MEAN_ANOMALY,NORAD_CAT_ID,MEAN_MOTION_DOT
ISS (ZARYA),1998-067A,2026-12-25T04:28:58.967040,15.499865,0.0006737,51.6324,74.7365,165.0456,195.0733,25544,0.00006108"""
    private val site = Observer.parse("53.20 50.15")!!
    private fun time(iso: String) = Instant.parse("2026-12-25T${iso}Z").toEpochMilli()

    @Test fun samaraComparedToIndependentSgp4() {
        // SGP4 2.27, NORAD 25544 element set 999, WGS84 sea-level observer.
        val iss = Orbit.catalog(data).single()
        val now = time("12:00:00")
        val look = iss.look(site, now)
        assertEquals(126.88, look.azimuth, 0.3)
        assertEquals(-53.57, look.elevation, 0.3)
        assertEquals(10762.6, look.range, 25.0)
        val pass = iss.passes(site, now).first()
        assertEquals(time("21:41:46").toDouble(), pass.rise.toDouble(), 30000.0)
        assertEquals(time("21:50:52").toDouble(), pass.set.toDouble(), 30000.0)
        assertEquals(12.65, pass.peak, 1.0)
        val ongoing = iss.passes(site, time("21:45:00")).first()
        assertTrue(ongoing.rise < time("21:45:00") && ongoing.set > time("21:45:00"))
        assertTrue(iss.passes(Observer.parse("90, 0")!!, now).isEmpty())
    }

    @Test fun invalidDataCannotReplaceTheCatalog() {
        for (bad in listOf("<html>403</html>", data.replace("0.0006737", "NaN"), data.replace("2026-12", "2026-15"))) {
            assertThrows(IllegalArgumentException::class.java) { Orbit.catalog(bad) }
        }
        for (bad in listOf("NaN 2", "0 -181", "91 1", "", "22 1 4")) assertNull(Observer.parse(bad))
    }
}
