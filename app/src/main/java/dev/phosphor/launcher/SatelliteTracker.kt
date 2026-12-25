package dev.phosphor.launcher

import android.graphics.Paint
import android.graphics.RectF
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.*

internal class SatelliteTracker(private val host: MainActivity) {
    private val worker = Executors.newSingleThreadExecutor()
    private val prefs = host.prefs
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
    private var site = Observer.parse(prefs.getString("orbit_site", "").orEmpty()) ?: weatherSite()
    private var catalog = emptyList<Orbit>()
    private var orbit: Orbit? = null
    private var passes = emptyList<Overflight>()
    private var path = emptyList<Look>()
    private var generation = 0
    private var nextScan = Long.MAX_VALUE
    private var loading = false
    private var computing = false
    private var failed = false
    private var lastSecond = -1L
    private var current: Look? = null
    private var position = ""
    private var siteLabel = ""
    private var title = ""
    private var info = ""
    private var passLabels = emptyList<String>()
    private var zone = ZoneId.systemDefault()
    private var language = L10n.language
    private val clock = DateTimeFormatter.ofPattern("dd.MM HH:mm", Locale.ROOT)
    private val hm = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

    init {
        prefs.getString("orbit_csv", null)?.let { csv ->
            loading = true
            worker.execute {
                val saved = runCatching { Orbit.catalog(csv) }.getOrNull()
                publish { loaded(saved) }
            }
        }
    }

    fun close() { worker.shutdownNow() }

    private fun publish(action: () -> Unit) = host.runOnUiThread {
        if (!worker.isShutdown) { action(); host.redraw() }
    }

    private fun weatherSite(): Observer? {
        if (host.device.weather == null) return null
        val raw = prefs.getString("weather_cache", null) ?: return null
        return runCatching {
            val json = JSONObject(raw)
            Observer.parse("${json.getDouble("latitude")} ${json.getDouble("longitude")}")
        }.getOrNull()
    }

    private fun pickSite() {
        val weather = weatherSite()
        val manual = L10n.text(R.string.sat_coordinates)
        fun set(value: Observer) {
            site = value
            prefs.edit().putString("orbit_site", "${value.latitude} ${value.longitude}").apply()
            predict()
        }
        fun input() {
            host.inputLine(manual, site?.let { "${it.latitude} ${it.longitude}" }.orEmpty(), "53.20 50.15") { text ->
                val value = Observer.parse(text)
                if (value == null) host.toast(L10n.text(R.string.sat_bad_coordinates)) else set(value)
            }
        }
        if (weather == null) input() else host.choose(L10n.text(R.string.sat_site),
            listOf(host.device.weather!!.city, manual)) { if (it == 0) set(weather) else input() }
    }

    private fun refresh() {
        if (loading) return
        val now = System.currentTimeMillis()
        val until = prefs.getLong("orbit_retry", 0L)
        if (until - now in 1..7200000L) {
            host.toast(L10n.text(R.string.sat_wait, format(until, hm)))
            return
        }
        loading = true
        failed = false
        worker.execute {
            val connection = URL("https://celestrak.org/NORAD/elements/gp.php?GROUP=visual&FORMAT=csv")
                .openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 10000
                connection.readTimeout = 12000
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", "PhosphorDemake (+https://github.com/Arkuda/phosphor_demake)")
                val status = connection.responseCode
                prefs.edit().putLong("orbit_retry", now + if (status == 200) 7200000L else 900000L).apply()
                if (status != 200) throw IOException("HTTP $status")
                val csv = connection.inputStream.bufferedReader().use { reader ->
                    val body = StringBuilder()
                    val buffer = CharArray(4096)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        require(body.length + count <= 256 * 1024)
                        body.append(buffer, 0, count)
                    }
                    body.toString()
                }
                val updated = Orbit.catalog(csv)
                prefs.edit().putString("orbit_csv", csv).apply()
                publish { loaded(updated) }
            } catch (_: IOException) { publish { loaded(null) } }
              catch (_: IllegalArgumentException) { publish { loaded(null) } }
            finally { connection.disconnect() }
        }
    }

    private fun loaded(updated: List<Orbit>?) {
        loading = false
        failed = updated == null
        if (updated == null) return
        catalog = updated
        val selected = prefs.getInt("orbit_id", 25544)
        orbit = catalog.find { it.id == selected } ?: catalog.first()
        if (site == null) site = weatherSite()
        predict()
    }

    private fun pickSatellite() {
        if (catalog.isEmpty()) { refresh(); return }
        host.choose(L10n.text(R.string.page_satellites), catalog.map { "${it.name} · ${it.id}" }) { index ->
            orbit = catalog[index]
            prefs.edit().putInt("orbit_id", catalog[index].id).apply()
            predict()
        }
    }

    private fun predict() {
        val request = ++generation
        computing = false
        lastSecond = -1
        current = null
        passes = emptyList()
        path = emptyList()
        passLabels = emptyList()
        nextScan = Long.MAX_VALUE
        val observer = site ?: return
        val sat = orbit ?: return
        val now = System.currentTimeMillis()
        if (abs(now - sat.epoch) > 7 * Orbit.DAY) return
        computing = true
        worker.execute {
            val result = sat.passes(observer, now)
            val arc = result.firstOrNull()?.let { pass ->
                List(61) { sat.look(observer, pass.rise + (pass.set - pass.rise) * it / 60) }
            }.orEmpty()
            publish {
                if (generation == request) {
                    computing = false
                    passes = result
                    path = arc
                    nextScan = result.firstOrNull()?.set ?: now + 3600000L
                    updateLabels()
                }
            }
        }
    }

    private fun format(t: Long, formatter: DateTimeFormatter) = formatter.format(Instant.ofEpochMilli(t).atZone(zone))

    private fun updateLabels() {
        passLabels = passes.map { "${format(it.rise, clock)} — ${format(it.set, hm)}    ↑ ${it.peak.roundToInt()}°" }
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        val now = System.currentTimeMillis()
        val sat = orbit
        val observer = site
        val age = sat?.let { abs(now - it.epoch) } ?: 0L
        val expired = age > 7 * Orbit.DAY
        if (now / 1000 != lastSecond || language != L10n.language) {
            val local = ZoneId.systemDefault()
            if (zone != local) { zone = local; updateLabels() }
            if (now >= nextScan || lastSecond > now / 1000 || computing.not() && nextScan == Long.MAX_VALUE &&
                observer != null && sat != null && !expired) predict()
            lastSecond = now / 1000
            language = L10n.language
            siteLabel = observer?.let { String.format(Locale.US, "%.2f°  %.2f°", it.latitude, it.longitude) }
                ?: L10n.text(R.string.sat_site)
            title = if (sat == null) L10n.text(R.string.sat_load)
                else (if (sat.id == 25544) L10n.text(R.string.sat_iss) else sat.name) + "  ▾"
            info = if (sat == null) L10n.text(R.string.sat_private) else
                "CelesTrak · ${format(sat.epoch, clock)}" + if (age > 2 * Orbit.DAY) " · ${L10n.text(R.string.sat_old)}" else ""
            current = if (sat == null || observer == null || expired) null else sat.look(observer, now)
            position = current?.let { L10n.text(R.string.sat_position, it.azimuth.roundToInt() % 360,
                it.elevation.roundToInt(), it.range.roundToInt()) }.orEmpty()
        }
        val ink = u.ink
        val compact = h < 450f
        val button = min(if (compact) 46f else 68f, h * .22f)
        val gap = 6f
        val inner = w - 24f
        val left = x + 12f
        val bottom = y + h - button - 10f
        val top = y + if (compact) 4f else 39f
        if (!compact) u.panel(L10n.text(R.string.page_satellites), x, y, w, h,
            if (sat == null) "CelesTrak" else "NORAD ${sat.id}")
        u.button(title, left, top, inner, button, ::pickSatellite)
        val siteW = inner * .62f
        u.button(siteLabel, left, bottom, siteW, button, ::pickSite)
        u.button(L10n.text(if (loading) R.string.sat_busy else R.string.sat_update),
            left + siteW + gap, bottom, inner - siteW - gap, button, ::refresh)
        val content = top + button + 6f
        val size = min(18f, 22f / u.fontScale)
        val line = min(size * u.fontScale + 10f, (bottom - content) / 2.2f)
        fun caption(text: String, at: Float, color: Int = ink.fg) {
            val font = min(size, line * .82f / u.fontScale)
            u.text(text, left, at, font, color, inner)
            u.accessText.add(TerminalText(RectF(left, at, left + inner, at + line), text))
        }
        val status = when {
            failed -> R.string.sat_error
            loading || computing -> R.string.sat_busy
            expired -> R.string.sat_expired
            sat == null -> R.string.sat_initial
            observer == null -> R.string.sat_need_site
            passes.isEmpty() -> R.string.sat_no_pass
            now >= passes.first().rise -> R.string.sat_above
            else -> R.string.sat_next
        }
        val statusText = L10n.text(status)
        val rows = if (expired) 0 else min(passes.size, max(0, ((bottom - content) / line).toInt() - 3))
        val showPosition = current != null && bottom - content >= 4 * line
        val showHint = bottom - content >= (rows + 5) * line
        val details = bottom - (2 + rows + (if (showHint) 1 else 0)) * line
        val mapTop = content + if (showPosition) line else 0f
        if (showPosition) caption(position, content, ink.bright)
        if (details - mapTop >= 100f) sky(u, x + w / 2, (mapTop + details) / 2,
            min(inner, details - mapTop) / 2 - 22f, expired)
        caption(statusText, details, if (failed || expired) ink.warn else ink.bright)
        for (i in 0 until rows) caption(passLabels[i], details + (i + 1) * line, if (i == 0) ink.fg else ink.dim)
        if (showHint) caption(L10n.text(if (sat == null) R.string.sat_hint else R.string.sat_local), bottom - 2 * line, ink.dim)
        caption(info, bottom - line, if (age > 2 * Orbit.DAY) ink.warn else ink.dim)
    }

    private fun sky(u: TerminalUi, cx: Float, cy: Float, radius: Float, expired: Boolean) {
        val ink = u.ink
        ring.color = ink.border
        for (i in 1..3) u.canvas.drawCircle(cx, cy, radius * i / 3, ring)
        for (i in 0 until 72) {
            val a = i * PI / 36
            val dx = sin(a).toFloat()
            val dy = cos(a).toFloat()
            val r = if (i % 18 == 0) 0f else if (i % 6 == 0) radius * .92f else radius * .975f
            u.line(cx + dx*r, cy + dy*r, cx + dx*radius, cy + dy*radius, ink.border)
        }
        val letters = L10n.text(R.string.sat_cardinal)
        for (i in 0..3) {
            val a = i * PI / 2
            u.text(letters[i].toString(), cx + sin(a).toFloat() * (radius + 12f) - 5f,
                cy - cos(a).toFloat() * (radius + 12f) - 8f, 16f / u.fontScale, ink.fg)
        }
        if (expired) return
        fun point(look: Look, dot: Float, color: Int) {
            val a = Math.toRadians(look.azimuth)
            val r = radius * (1 - look.elevation.toFloat() / 90)
            u.dot(cx + sin(a).toFloat()*r, cy - cos(a).toFloat()*r, dot, color)
        }
        for (i in path.indices) point(path[i], if (i == 0) 5f else 2f, if (i == 0) ink.bright else ink.fg)
        current?.takeIf { it.elevation >= 0 }?.let {
            point(it, 9f + 2f * sin(u.time * 3f), TerminalUi.withAlpha(ink.accent, 125))
            point(it, 5f, ink.bright)
        }
    }
}
