package dev.phosphor.launcher

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.*

internal class Observer private constructor(val latitude: Double, val longitude: Double) {
    private val sinLat = sin(Math.toRadians(latitude))
    private val cosLat = cos(Math.toRadians(latitude))
    private val normal = 6378.137 / sqrt(1 - 0.00669438 * sinLat * sinLat)
    private val xy = normal * cosLat
    private val z = normal * (1 - 0.00669438) * sinLat

    // Rotate the equatorial position into the observer's WGS84 east/north/up frame.
    fun look(time: Long, x: Double, y: Double, height: Double): Look {
        val days = (time - 946728000000L) / 86400000.0
        val sidereal = Math.toRadians((280.46061837 + 360.98564736629 * days + longitude) % 360)
        val c = cos(sidereal)
        val s = sin(sidereal)
        val east = y * c - x * s
        val dx = x * c + y * s - xy
        val dz = height - z
        val north = cosLat * dz - sinLat * dx
        val up = sinLat * dz + cosLat * dx
        val horizontal = hypot(north, east)
        return Look((Math.toDegrees(atan2(east, north)) + 360) % 360,
            Math.toDegrees(atan2(up, horizontal)), hypot(horizontal, up))
    }

    companion object {
        fun parse(text: String): Observer? {
            val coords = text.trim().split(Regex("[,;\\s]+"))
            if (coords.size != 2) return null
            val lat = coords[0].toDoubleOrNull() ?: return null
            val lon = coords[1].toDoubleOrNull() ?: return null
            return if (lat in -90.0..90.0 && lon in -180.0..180.0) Observer(lat, lon) else null
        }
    }
}

internal data class Look(val azimuth: Double, val elevation: Double, val range: Double)
internal data class Overflight(val rise: Long, val set: Long, val peak: Double)

/** Short-term, low-eccentricity LEO estimate. Secular J2 precession and the GP
 * mean-motion derivative, not a precision SGP4 or optical visibility forecast. */
internal class Orbit private constructor(
    val id: Int, val name: String, val epoch: Long, private val motion: Double,
    private val eccentricity: Double, inclination: Double, private val node: Double,
    private val perigee: Double, private val mean: Double, private val drift: Double,
) {
    private val ci = cos(inclination)
    private val si = sin(inclination)
    private val beta = sqrt(1 - eccentricity * eccentricity)
    private val keplerRadius = Math.cbrt(398600.8 / (motion * motion))
    private val j2 = 1.5 * 0.001082616 * (6378.135 / (keplerRadius * beta * beta)).pow(2)
    private val correction = j2 * beta * (3 * ci * ci - 1) / 2
    private val radius = keplerRadius * (1 + 2 * correction / 3)
    private val precession = j2 * motion / (1 + correction)

    fun look(site: Observer, time: Long): Look {
        val dt = (time - epoch) / 1000.0
        val ascending = node - precession * ci * dt
        val omega = perigee + precession * (5 * ci * ci - 1) * dt / 2
        val anomaly = (mean + (motion + drift * dt) * dt) % (2 * PI)
        var e = anomaly
        repeat(4) { e = anomaly + eccentricity * sin(e) }
        val x = radius * (cos(e) - eccentricity)
        val y = radius * beta * sin(e)
        val p = x * cos(omega) - y * sin(omega)
        val q = x * sin(omega) + y * cos(omega)
        return site.look(time, p * cos(ascending) - q * ci * sin(ascending),
            p * sin(ascending) + q * ci * cos(ascending), q * si)
    }

    fun passes(site: Observer, now: Long): List<Overflight> {
        fun above(t: Long) = look(site, t).elevation >= 0
        fun crossing(t: Long, rising: Boolean): Long {
            var lo = t - STEP
            var hi = t
            while (hi - lo > 1000) {
                val mid = (lo + hi) / 2
                if (above(mid) == rising) hi = mid else lo = mid
            }
            return hi
        }
        val result = ArrayList<Overflight>(3)
        var time = now
        // Include the complete track if the observer opened the page mid-pass.
        while (above(time) && time > now - 3600000L) time -= STEP
        var rise = 0L
        var peak = 0.0
        while (time <= now + DAY + 3600000L && result.size < 3) {
            if (rise == 0L && time > now + DAY) break
            val el = look(site, time).elevation
            if (el >= 0) {
                if (rise == 0L) rise = crossing(time, true)
                peak = max(peak, el)
            } else if (rise != 0L) {
                result.add(Overflight(rise, crossing(time, false), peak))
                rise = 0L
                peak = 0.0
            }
            time += STEP
        }
        return result
    }

    companion object {
        const val DAY = 86400000L
        private const val STEP = 15000L
        private const val RATE = 2 * PI / 86400

        fun catalog(csv: String): List<Orbit> {
            val lines = csv.lineSequence().iterator()
            val columns = lines.next().trimStart('\uFEFF').split(',').map { it.trim('"') }
            val indices = listOf("NORAD_CAT_ID", "OBJECT_NAME", "EPOCH", "MEAN_MOTION", "ECCENTRICITY",
                "INCLINATION", "RA_OF_ASC_NODE", "ARG_OF_PERICENTER", "MEAN_ANOMALY", "MEAN_MOTION_DOT")
                .map { columns.indexOf(it).also { i -> require(i >= 0) } }
            val orbits = mutableListOf<Orbit>()
            for (line in lines) {
                val row = line.split(',')
                if (row.size != columns.size) continue
                fun field(i: Int) = row[indices[i]].trim(' ', '"')
                fun angle(i: Int) = Math.toRadians(field(i).toDouble().also { require(it in 0.0..360.0) })
                val orbit = try {
                    val id = field(0).toInt()
                    val name = field(1)
                    val epoch = LocalDateTime.parse(field(2).removeSuffix("Z")).toInstant(ZoneOffset.UTC).toEpochMilli()
                    val rate = field(3).toDouble()
                    val ecc = field(4).toDouble()
                    val drift = field(9).toDouble()
                    if (id <= 0 || name.isEmpty() || rate !in 12.0..16.5 || ecc !in 0.0..0.03 ||
                        abs(drift) !in 0.0..0.01 || angle(5) > PI) continue
                    Orbit(id, name, epoch, rate * RATE, ecc, angle(5), angle(6), angle(7), angle(8), drift * RATE / 86400)
                } catch (_: IllegalArgumentException) { continue }
                  catch (_: java.time.DateTimeException) { continue }
                orbits.add(orbit)
            }
            require(orbits.any { it.id == 25544 })
            return orbits.sortedWith(compareBy<Orbit> { when (it.id) { 25544 -> 0; 48274 -> 1; 20580 -> 2; else -> 3 } }.thenBy { it.name })
        }
    }
}
