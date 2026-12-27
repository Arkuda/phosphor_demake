package dev.phosphor.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import dev.phosphor.launcher.TerminalUi.Companion.withAlpha
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

private const val HOUR = 3_600_000L
private const val DAY = HOUR * 24
private const val TAU = 2 * PI

/** A snapshot, not an integrator. A hidden wallpaper and a newly opened page see the same world. */
internal class LivingConditions(now: Long, weather: WeatherState?, localZone: ZoneId) {
    val day: Boolean
    val arc: Float
    val daylight: Float
    val dusk: Float
    val autumn: Boolean
    val frozen: Boolean
    val snow: Float
    val puddles: Float
    val clouds: Float
    val fog: Boolean
    val raining: Boolean
    val snowing: Boolean
    val wind: Float
    val hour: Int
    val minute: Int

    init {
        val rise = solar(weather?.sunrise)
        val set = solar(weather?.sunset)
        val hours = weather?.hourly.orEmpty()
        val zone = hours.firstOrNull()?.time?.zone ?: rise?.offset ?: set?.offset ?: localZone
        val cityNow = Instant.ofEpochMilli(now).atZone(zone)
        hour = cityNow.hour
        minute = cityNow.minute
        autumn = cityNow.monthValue in 9..11
        val winter = cityNow.monthValue == 12 || cityNow.monthValue <= 2
        val fresh = weather != null && now - weather.updated in 0 until HOUR
        val validSun = rise != null && set != null && rise != set
        // The cache stores one pair of solar times. Reuse its city wall hours across midnight.
        val start = if (validSun) rise!!.atZoneSameInstant(zone).toLocalTime().toSecondOfDay() else 6 * 3600
        val end = if (validSun) set!!.atZoneSameInstant(zone).toLocalTime().toSecondOfDay() else 18 * 3600
        val elapsed = (cityNow.toLocalTime().toSecondOfDay() - start).mod(86400)
        val span = (end - start).mod(86400)
        if ((!validSun || span == 0) && fresh) {
            day = weather!!.isDay
            arc = .5f
            daylight = if (day) 1f else 0f
            dusk = 0f
        } else {
            day = elapsed < span
            arc = if (day) elapsed.toFloat() / span else (elapsed - span).toFloat() / (86400 - span)
            val edge = if (day) min(elapsed, span - elapsed) else -min(elapsed - span, 86400 - elapsed)
            daylight = (.5f + edge / 5400f).coerceIn(0f, 1f)
            dusk = (1f - abs(edge) / 4800f).coerceAtLeast(0f)
        }

        // Don't turn tomorrow's forecast, a missing reading, or an expired cache into precipitation.
        val cadence = if (weather?.source == BackupWeather.SOURCE) HOUR * 3 else HOUR
        var cover = 0f
        var wet = 0f
        var code = -1
        var temperature = Double.NaN
        for (sample in hours) {
            val age = now - sample.epochMillis
            if (age < 0L) break
            if (age >= DAY) continue
            if (age < cadence) {
                code = sample.code
                temperature = sample.temperature
            }
            val duration = min(cadence, age).toFloat() / HOUR
            if (isSnow(sample.code)) cover += .32f * duration * (1f - age.toFloat() / DAY)
            if (sample.temperature > 1) cover -= min(.45f, sample.temperature.toFloat() * .05f) * duration
            cover = cover.coerceIn(0f, 1f)
            if (isRain(sample.code) && age < 4 * HOUR) wet = max(wet, 1f - age.toFloat() / (4 * HOUR))
        }
        if (fresh) {
            code = weather!!.code
            temperature = weather.temperature
        }
        snowing = isSnow(code)
        raining = isRain(code)
        fog = code == 45 || code == 48
        clouds = when {
            fog || raining || snowing || code == 3 -> 1f
            code == 2 -> .55f
            code == 1 -> .25f
            else -> 0f
        }
        wind = if (fresh) (-sin(weather!!.windDirection * PI / 180) * weather.wind / 6).toFloat().coerceIn(-9f, 9f) else 0f
        frozen = if (temperature.isFinite()) temperature <= (if (winter) 0.0 else -5.0) else winter
        val currentSnow = if (fresh && snowing) .18f + .32f * (now - weather!!.updated) / HOUR else 0f
        snow = max(cover, currentSnow)
        puddles = if (raining) 1f else wet
    }

    private fun isSnow(code: Int) = code in 71..77 || code == 85 || code == 86
    private fun isRain(code: Int) = code in 51..57 || code in 61..67 || code in 80..82 || code in 95..99
    private fun solar(value: String?): OffsetDateTime? = if (value.isNullOrEmpty()) null else try {
        OffsetDateTime.parse(value)
    } catch (_: DateTimeParseException) {
        null
    }
}

/** A four-sector cylinder, in 8 × 12 pixel type cells. Only the small moving details are live text. */
internal class LivingWorld {
    fun sectorName(index: Int): String = L10n.text(when (index.mod(4)) {
        0 -> R.string.living_station
        1 -> R.string.living_forest
        2 -> R.string.living_lake
        else -> R.string.living_city
    })

    private val type = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        textSize = 13f
        textScaleX = 8f / measureText("M")
    }
    private val shape = Paint()
    private val image = Paint(Paint.FILTER_BITMAP_FLAG)
    private val stamp = Paint(Paint.FILTER_BITMAP_FLAG)
    // Rasterize each printable glyph once. Cold painting the landscape then only blits masks,
    // instead of asking the platform text shaper to lay out thousands of individual characters.
    private val glyphs = Bitmap.createBitmap(95 * 8, 12, Bitmap.Config.ALPHA_8).also { bitmap ->
        val c = Canvas(bitmap)
        val one = CharArray(1)
        for (i in 0..94) {
            one[0] = (' ' + i)
            c.drawText(one, 0, 1, i * 8f, 10f, type)
        }
    }
    private val source = Rect()
    private val destination = RectF()
    private val gold = halo(0xff9d36)
    private val mint = halo(0x5bfdff)
    private val rose = halo(0xff396e)
    private val silver = halo(0x86baff)
    private val galaxy = Layer(80, 0, 60)
    private val peaks = Layer(160, 28, 60)
    private val land = Layer(320, 18, 100)
    private val verge = Layer(80, 85, 100)
    private var lastMinute = Long.MIN_VALUE
    private var lastWeather: WeatherState? = null
    private var saver = false
    private lateinit var sky: LivingConditions
    private lateinit var lake: LakeSurface
    private val waterMask = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC)
    private var sunX = 0f
    private var sunY = 0f
    private var leaf = 0
    private var snow = 0
    private var water = 0
    private var ground = 0
    private var lamp = 0

    // Every layer tiles exactly after four sectors, including when swiping backwards past zero.
    private inner class Layer(val width: Int, val top: Int, val bottom: Int) {
        private var texture: Bitmap? = null
        fun begin(): Canvas {
            val cell = if (saver) 6 else 8
            val bitmap = texture?.takeIf { it.width == width * cell }
                ?: Bitmap.createBitmap(width * cell, (bottom - top) * cell * 3 / 2, Bitmap.Config.ARGB_8888)
                    .also { texture = it }
            bitmap.eraseColor(0)
            val c = Canvas(bitmap)
            c.scale(cell / 8f, cell / 8f)
            c.translate(0f, -top * 12f)
            return c
        }
        fun draw(c: Canvas, scroll: Float) {
            val bitmap = texture ?: return
            var left = -scroll.mod(width.toFloat()) * 8f
            while (left < 640f) {
                destination.set(left, top * 12f, left + width * 8f, bottom * 12f)
                c.drawBitmap(bitmap, null, destination, image)
                left += width * 8f
            }
        }
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, camera: Float, weather: WeatherState?, saver: Boolean) {
        if (w <= 0f || h <= 0f) return
        val now = System.currentTimeMillis()
        val minute = now / 60_000L
        if (lastMinute != minute || weather !== lastWeather || this.saver != saver) {
            val next = LivingConditions(now, weather, ZoneId.systemDefault())
            val rebuild = lastMinute == Long.MIN_VALUE || this.saver != saver ||
                (sky.daylight * 12).roundToInt() != (next.daylight * 12).roundToInt() ||
                (sky.dusk * 12).roundToInt() != (next.dusk * 12).roundToInt() || sky.clouds != next.clouds ||
                sky.autumn != next.autumn || sky.frozen != next.frozen || sky.hour != next.hour ||
                (sky.snow * 8).roundToInt() != (next.snow * 8).roundToInt() ||
                (sky.puddles * 6).roundToInt() != (next.puddles * 6).roundToInt()
            lastMinute = minute
            lastWeather = weather
            this.saver = saver
            sky = next
            lake = LakeSurface(next.frozen, next.wind)
            if (rebuild) paintLandscape()
        }
        val c = u.canvas
        val saved = c.save()
        c.clipRect(x, y, x + w, y + h)
        c.translate(x, y)
        c.scale(w / 640f, h / 1200f)
        val scroll = camera.mod(4f) * 80f
        val seconds = (now % DAY) / 1000f
        galaxy.draw(c, scroll * .25f)
        c.celestial(scroll, seconds, now)
        c.events(scroll, seconds, now)
        if (sky.clouds > 0) c.clouds(scroll, seconds)
        peaks.draw(c, scroll * .5f)
        val lakeVisible = scroll > 76f && scroll < 247f
        if (lakeVisible) c.reflectMountains(scroll, seconds)
        land.draw(c, scroll)
        if (lakeVisible) c.lakeMotion(scroll, seconds)
        c.movingDetails(scroll, seconds)
        c.train(scroll, now)
        verge.draw(c, scroll * 1.25f)
        if (sky.raining || sky.snowing || sky.fog) c.weather(seconds)
        c.restoreToCount(saved)
    }

    private fun paintLandscape() {
        leaf = if (sky.autumn) tone(0xc97455, 0xfda84c) else tone(0x398e88, 0x78d899)
        snow = tone(0x98ceed, 0xe7fbff)
        water = if (sky.frozen) tone(0x275782, 0x68aac2) else tone(0x09234b, 0x106080)
        ground = mix(tone(0x060f20, 0x11383f), tone(0x28517a, 0x8dbcd0), sky.snow)
        lamp = tone(0xffdb8a, 0xffb147)
        galaxy.begin().paintGalaxy()
        peaks.begin().mountains()
        val c = land.begin()
        c.shores()
        c.town()
        c.wood()
        c.station()
        c.tracks(0, 75)
        c.tracks(247, 319)
        c.boathouse()
        verge.begin().grasses()
    }

    private fun Canvas.paintGalaxy() {
        val cloud = sky.clouds * .58f
        val zenith = mix(mix(tone(0x030619, 0x064279), 0x251854, sky.dusk), tone(0x0b1427, 0x344962), cloud)
        val middle = mix(mix(tone(0x112255, 0x248abb), 0xa64674, sky.dusk), tone(0x29354d, 0x7d939f), cloud)
        val horizon = mix(mix(tone(0x624b89, 0x9be5df), 0xffbd63, sky.dusk), tone(0x384356, 0xa7c8c9), cloud)
        band(0, 34, 80, zenith, middle)
        band(34, 60, 80, middle, horizon)
        val night = (1f - sky.daylight) * (1f - sky.clouds)
        if (night <= 0f) return
        // A diagonal dust lane, wrapped at the edge instead of mirrored on each page.
        for (y in 0..52) {
            val axis = 61f - y * 1.06f + sin(y * .14f) * 4f
            if (y % 5 == 0 && !saver) glow(axis, y.toFloat(), 17f, silver, (night * 36).toInt())
            for (x in 0..79) {
                val d = abs(x - axis + sin(y * .54f + x * .26f) * 1.9f)
                val n = hash(x, y)
                if (n % 100 > (if (saver) 2 else 4) + max(0f, 12 - d) * (if (saver) 2 else 4)) continue
                val tint = when (n % 7) { 0 -> 0xffd4ba; 1, 2 -> 0xb799ff; else -> 0x9edbff }
                mark(x, y, ".,..:'.+*"[(n / 107) % 9], tint, (night * (68 + n % 185)).toInt())
            }
        }
    }

    private fun Canvas.celestial(scroll: Float, t: Float, now: Long) {
        sunX = 15f + 50f * sky.arc + 6f * sin(scroll * TAU / 320).toFloat()
        sunY = 40f - 22f * sin(sky.arc * PI).toFloat()
        val opacity = 1f - sky.clouds * .85f
        val disk = if (sky.day) mix(0xfff9ad, 0xffae68, sky.dusk) else 0xc3e6ff
        val halo = if (sky.day) gold else silver
        glow(sunX, sunY, 24f, halo, (opacity * 196).toInt())
        glow(sunX, sunY, 10f, halo, (opacity * 218).toInt())
        val phase = ((now / DAY.toDouble() - 10962.76) / 29.530588853).mod(1.0)
        val terminator = cos(phase * TAU).toFloat()
        for (row in -4..4) for (col in -6..6) {
            val distance = col * col + 2.25f * row * row
            if (distance > 41f) continue
            val side = if (phase < .5) col else -col
            val lit = sky.day || side > terminator * kotlin.math.sqrt(41f - row * row * 2.25f)
            val ink = if (lit) disk else 0x325287
            val density = if (distance > 31f) "*+=+" else if (sky.day) "#%@@" else "O#%+"
            mark(sunX + col, sunY + row, density[hash(col, row) % 4], ink, (opacity * 246).toInt())
        }
        if (!sky.day && !saver) for (i in 0..16) {
            val sx = (hash(i, 39) % 80 - scroll * .25f).mod(80f)
            val sy = (hash(i, 23) % 38).toFloat()
            val a = ((128 + 116 * sin(t * .81f + i)) * opacity).toInt()
            if (a > 150) glow(sx, sy, 3f, mint, a / 3)
            mark(sx, sy, '+', 0xebffff, a)
        }
    }

    private fun Canvas.events(scroll: Float, t: Float, now: Long) {
        if (!sky.day && sky.clouds < 1f) {
            val satellite = (now % 91_000) / 1000f
            val sx = (satellite * 2.4f - scroll * .25f).mod(218.4f)
            if (sx < 80f) {
                val sy = 32 - sx * .27f
                glow(sx, sy, 3f, silver, 170)
                mark(sx, sy, '*', 0xedffff)
                mark(sx - 1f, sy + .27f, '.', 0x84e8ff)
            }
            if (now % 1_103_000 < 15_000) for (i in 0..8) {
                val age = (now % 1_103_000) / 1000f - i * 1.5f
                if (age !in 0f..2f) continue
                for (j in 0..10) {
                    val d = age * 23f - j
                    mark((i * 43 - scroll * .25f).mod(80f) - d, 4f + d * .58f, if (j == 0) '*' else '/', 0xffecba, 255 - 22 * j)
                }
            }
            val aurora = (now % 3_107_000) / 1000f
            if (aurora < 102f) {
                val a = min(1f, min(aurora, 102f - aurora) * .1f)
                for (x in 0..79 step if (saver) 2 else 1) {
                    val p = (x + .25f * scroll) * TAU / 80
                    val y = 24f + 6f * sin(p * 2 + t * .17).toFloat() + 2f * sin(p * 6 - t * .2).toFloat()
                    val len = 5 + hash(x, 6) % 10
                    for (dy in 0..len) mark(x.toFloat(), y - dy, if (dy == 0) '~' else '|',
                        mix(0x54ffc2, 0xcd77ff, dy.toFloat() / len), (a * 180 * (len - dy) / len).toInt())
                }
            }
        }
        val flight = (now % 1_937_000) / 1000f
        if (flight < 98f) {
            val x = flight * 1.25f - 26f - 4f * sin(scroll * TAU / 320).toFloat()
            val y = 26f + 1.6f * sin(t * .4f)
            text(x, y, "   .-===========-.", 0xf5c583)
            text(x, y + 1, "|=>#%%%%%%%%%%%%%%)", 0xf0966e)
            text(x, y + 2, "   `--._______.--'", 0xe3af84)
            text(x, y + 3, "       [o=o]", 0xffdc8c)
        }
    }

    private fun Canvas.clouds(scroll: Float, t: Float) {
        val count = (sky.clouds * (if (saver) 6 else 13)).roundToInt()
        for (i in 0 until count) {
            val x = (i * 37 + t * sky.wind * .12f - scroll * .375f).mod(120f) - 36f
            val y = 7f + hash(i, 9) % 29
            for (j in 0..4) {
                val length = 2 + hash(i, j) % 5
                val tint = if (j == 4) tone(0x91b3da, 0xc2ded9) else tone(0x364573, 0x607993)
                for (k in 0 until length) text(x + (5 - length) * 3 + k * 5, y + j,
                    if (j == 4) "~-._-" else ":=+==", tint, 158)
            }
        }
    }

    private fun Canvas.mountains() {
        for (layer in 0..1) for (x in 0..159) {
            val p = x * TAU / 160 + layer * 1.8
            val height = 5 + (abs(sin(p * 3 + .7)) * 10 + abs(sin(p * 7)) * 5 + sin(p * 13) * 2).toInt()
            val ridge = 59 - height + layer * 8 + hash(x, layer) % 2
            val rock = if (layer == 0) tone(0x192956, 0x3e799d) else tone(0x0e1e3d, 0x1f586f)
            val edge = mix(snow, 0xffb592, sky.dusk)
            fill(x, ridge, 1, 60 - ridge, rock)
            for (y in ridge..59) {
                val seed = hash(x, y)
                if (y > ridge + 1 && (saver || seed % 4 == 0)) continue
                val shade = sin((p + (y - ridge) * .018) * 12) > .0
                val cap = y < 43 && y - ridge <= seed % 4
                val ch = if (cap) "^+%=\""[seed % 5] else if (shade) "/+::"[seed % 4] else "\\:.'"[seed % 4]
                mark(x, y, ch, edge, if (cap) 195 else if (shade) 84 else 34)
            }
        }
    }

    private fun Canvas.shores() {
        band(60, 100, 320, water, tone(0x07152a, 0x193d58), if (sky.frozen) 255 else 186)
        for (x in 0..319) {
            val shore = if (x in 156..246) 61 + min(29, ((1f - abs(x - 201) / 45f) * 52).toInt()) + hash(x, 3) % 3 else 59
            fill(x, shore, 1, 100 - shore, ground)
            for (y in 60..99) {
                val n = hash(x, y)
                if (y < shore) {
                    if (!sky.frozen || n % (if (saver) 6 else 3) != 0) continue
                    mark(x, y, "_-=/."[n % 5], snow, 46 + n % 72)
                } else if (y == shore || n % (if (saver) 4 else 2) == 0) {
                    val tint = if (n % 100 < sky.snow * 100) snow else leaf
                    mark(x, y, "`.,;:-'"[n % 7], tint, if (y == shore) 201 else 38 + n % 74)
                }
            }
        }
        // Replace rather than overpaint the ice so the moving reflection shows through.
        shape.xfermode = waterMask
        for (row in lake.rows) {
            val left = lake.left(row)
            drawBlock(left.toFloat(), row.toFloat(), (lake.right(row) - left + 1).toFloat(), 1f,
                tone(0x062242, 0x126383), 110 + (row - 60) * 2)
        }
        shape.xfermode = null
        if (sky.frozen) {
            for (x in 175..224) for (y in 66..83) {
                if (lake.open(x,y) || !(lake.open(x-1,y) || lake.open(x+1,y) || lake.open(x,y-1) || lake.open(x,y+1))) continue
                mark(x, y, "-_~="[hash(x,y) % 4], snow, 215)
            }
            for (i in 0..10) {
                val sx = 168 + hash(i, 1) % 52
                val sy = if (i % 2 == 0) 61 else 81
                for (j in 0..8) {
                    val x = sx + j
                    val y = sy + j / 2 + hash(i, j) % 2
                    if (lake.open(x,y) || abs(x-201) * 52 > (90-y+22) * 45) continue
                    mark(x, y, if (j % 2 == 0) '\\' else '_', snow, 180)
                    if (j == 4 && !lake.open(x+1,y-1)) mark(x+1,y-1,'/',snow,160)
                }
            }
        }
        if (sky.puddles > 0f) for (i in 0..41) {
            val x = hash(i, 17) % 309
            if (x in 151..246) continue
            val y = 82 + hash(i, 31) % 10
            val len = 3 + (8 * sky.puddles).toInt()
            fill(x, y, len, 2, water)
            for (j in 0 until len) mark(x + j, y + j % 2, if (j % 3 == 0) '=' else '~', if (j % 4 == 0) lamp else snow, 167)
        }
    }

    private fun Canvas.wood() {
        for (i in 0..55) {
            val x = i * 3
            pine(x, 62 + i % 4, 6 + hash(x, 8) % 13, 0)
        }
        for (i in 0..22) {
            val x = 70 + i * 4
            pine(x, 68 + i % 5, 14 + hash(x, 7) % 25, 1)
        }
        for (i in 0..10) pine(79 + i * 8, 77 + i % 3, 21 + hash(i, 11) % 26, 2)
        cabin(113, 73, 15)
        for (i in 0..4) {
            pine(81 + i * 6, 86 - i % 3, 27 + hash(i, 5) % 29, 3)
            pine(137 + i * 6, 82 + i % 3, 19 + hash(i, 14) % 23, 3)
        }
        // Lamplit path leading out of the trees.
        for (r in 0..21) {
            val x = 118 + (r * .35f + sin(r * .33f) * 5).toInt()
            val radius = 1 + r / 3
            for (d in -radius..radius) mark(x + d, 74 + r, "-~,:"[hash(r, d) % 4], lamp, 157 - abs(d) * 12)
        }
    }

    private fun Canvas.pine(x: Int, base: Int, height: Int, depth: Int) {
        val tint = if (sky.autumn && x % 3 == 0) 0xffce50 else leaf
        val dark = mix(tone(0x132d4f, 0x276277), tone(0x030e19, 0x07252d), depth / 3f)
        val edge = mix(dark, tint, .38f + .18f * depth)
        val trunk = max(1, height / 15)
        fill(x - trunk / 2, base - height, trunk, height, dark)
        for (r in 0 until height) {
            val y = base - height + r
            if (r > height * .84f) {
                mark(x - trunk / 2, y, '|', edge)
                continue
            }
            val tier = max(3, height / 7)
            val width = (r * .24f * (.64f + .45f * (r % tier) / (tier - 1))).roundToInt()
            fill(x - width, y, width * 2 + 1, 1, dark)
            for (dx in -width..width) {
                val n = hash(x + dx, y)
                val outer = abs(dx) == width
                if (!outer && n % (if (saver) 4 else 2) != 0) continue
                val cap = n % 100 < sky.snow * 100 && (outer || r % tier == tier - 1)
                val ch = when {
                    cap -> '*'
                    width == 0 -> '^'
                    outer -> if (dx < 0) '/' else '\\'
                    else -> "%*x+#v"[n % 6]
                }
                mark(x + dx, y, ch, if (cap) snow else edge, if (outer || cap) 242 else 66 + n % 121)
            }
        }
    }

    private fun Canvas.cabin(x: Int, base: Int, width: Int) {
        val height = 5 + width / 5
        val eave = base - height
        val wall = tone(0x351e2b, 0x844337)
        val trim = tone(0xd38c60, 0xffcd86)
        fill(x, eave, width, height, wall)
        for (r in 0 until height) for (col in 0 until width) {
            val post = col == 0 || col == width - 1 || col % 6 == 0
            mark(x + col, eave + r, if (post) '|' else '=', trim, if (post) 204 else 96)
        }
        for (col in 2 until width - 2 step 6) {
            val wx = x + col
            fill(wx, eave + 2, 3, 3, 0x381e20)
            text(wx, eave + 2, "[+]", lamp)
            text(wx, eave + 3, "[+]", lamp)
            text(wx, eave + 4, "===", trim)
            glow(wx + 1f, eave + 3f, 6f, gold, 148)
        }
        val peak = width / 4
        fill(x + 2, eave - peak, 2, peak, wall)
        text(x + 2, eave - peak, "==", trim)
        for (r in 0..peak) {
            val inset = (r * 2 - 1)
            fill(x + inset, eave - r, width - inset * 2, 1, tone(0x15243c, 0x17465c))
            for (j in inset until width - inset) {
                val rim = j == inset || j == width - inset - 1
                val tile = if (j < width / 2) '/' else '\\'
                mark(x + j, eave - r, if (rim) tile else if (r == 0) '=' else '^', if (sky.snow > .1f) snow else trim, if (rim || r == 0) 245 else 112)
            }
        }
    }

    private fun Canvas.station() {
        cabin(20, 72, 39)
        cabin(35, 72, 11)
        fill(35, 48, 11, 12, 0x202237)
        for (j in 0..11) text(35, 48 + j, "|:|:::::|:|", 0xb88772)
        for (j in 0..6) {
            fill(40 - j, 42 + j, 2 * j + 1, 1, 0x101d30)
            mark(40 - j, 42 + j, '/', snow)
            mark(40 + j, 42 + j, '\\', snow)
        }
        text(34, 49, "=============", lamp)
        fill(37, 51, 7, 5, 0x251b22)
        text(37, 51, " .---. ", lamp)
        text(37, 52, "/     \\", lamp)
        text(37, 53, "|  o  |", 0xfff9bd)
        text(37, 54, "\\     /", lamp)
        text(37, 55, " '---' ", lamp)
        glow(40f, 53f, 10f, gold, 132)
        for (j in 0..5) text(39, 67 + j, "|#|#|", lamp)
        text(38, 66, "[=====]", lamp)
        for (col in 12..65) {
            mark(col, 64, '=', snow)
            if (col % 10 == 4) {
                for (j in 65..72) mark(col, j, '|', snow)
                signal(col + 1, 65, false)
            }
            mark(col, 72, '=', lamp)
            mark(col, 73, '#', 0x97737b)
        }
        text(16, 70, "[=====]", lamp)
        text(16, 71, " !   ! ", lamp)
        for (post in 7..71 step 64) {
            for (y in 44..74) mark(post, y, '|', snow)
            text(post - 3, 45, "o==+==o", snow)
            text(post - 2, 47, "o=+=o", snow)
            signal(post, 51, true)
        }
        for (x in 8..70) {
            val d = sin((x - 7) * PI / 64)
            mark(x, 45 + (d * 4).roundToInt(), '_', snow, 150)
            mark(x, 47 + (d * 5).roundToInt(), '-', snow, 110)
        }
    }

    private fun Canvas.tracks(first: Int, last: Int) {
        fill(first, 77, last - first + 1, 4, 0x0b1424)
        for (x in first..last) {
            mark(x, 77, '=', snow)
            mark(x, 78, if (x % 3 == 0) 'H' else '-', 0x7183a5)
            mark(x, 79, '=', 0xbab9af)
            if (x % 3 == 0) mark(x, 80, '/', 0x987054)
        }
    }

    private fun Canvas.boathouse() {
        for (i in 0..9) pine(213 + i * 4, 60, 6 + hash(3, i) % 17, 1)
        for (x in 205..242) {
            mark(x, 66, '=', lamp)
            if (x % 5 == 0) for (y in 67..70) mark(x, y, '|', 0xb28160)
        }
        cabin(222, 66, 14)
        signal(207, 65, false)
        for (y in 60..64) mark(207, y, '|', snow)
        signal(207, 60, false)
    }

    private fun Canvas.town() {
        for (layer in 0..2) {
            val width = 6 + layer * 4
            val base = 62 + layer * 5
            var x = 235 + layer * 5
            while (x < 320) {
                val height = 10 + hash(x, layer) % (25 - layer * 7) + if (layer == 0 && x in 265..300) 5 else 0
                val roof = base - height
                val dark = mix(tone(0x202454, 0x296389), tone(0x080f28, 0x0d2f4d), layer * .5f)
                val neon = when (hash(x, 5) % 3) { 0 -> 0xff719f; 1 -> 0x64efff; else -> 0xb1a3ff }
                fill(x, roof, width, height, dark)
                val antenna = x + width / 2
                for (r in 1..4) mark(antenna, roof - r, '|', neon, 170)
                signal(antenna, roof - 4, true)
                for (i in 0 until width) mark(x + i, roof, '=', neon)
                for (r in 1 until height) {
                    mark(x, roof + r, '|', neon, 125)
                    if (r % 3 == 0) continue
                    for (col in 1 until width - 1 step 2) {
                        val n = hash(x + col, (roof + r) * 31 + sky.hour)
                        val lit = n % 100 < (if (sky.hour in 1..5) 33 else 75) - sky.daylight * 27
                        val tint = if (lit) if (n % 5 < 3) lamp else neon else 0x5285c1
                        mark(x + col, roof + r, if (lit) "#=O"[n % 3] else ':', tint, if (lit) 230 else 132)
                        if (lit && n % 17 == 0 && !saver) glow(x + col.toFloat(), roof + r.toFloat(), 3f, gold, 114)
                    }
                }
                if (layer == 2) {
                    text(x + 1, base - 4, "[<========>]", neon)
                    glow(x + 6f, base - 4f, 9f, if (neon == 0xff719f) rose else mint, 112)
                }
                x += width + if (layer == 0) 0 else 1
            }
        }
        // Lattice radio mast and revolving observation deck.
        for (i in 0..40) {
            val w = if (i < 16) 0 else (i - 16) / 4
            mark(282 - w, 20 + i, '/', 0xff769e)
            mark(282 + w, 20 + i, '\\', snow)
            if (w > 0) mark(282, 20 + i, 'X', 0xff859d)
        }
        signal(282, 20, true)
        fill(275, 34, 15, 3, 0x112036)
        text(275, 34, "<=============>", 0xff69a2)
        text(275, 35, " [#=#=#=#=#=#] ", lamp)
        text(275, 36, "  `---------'  ", 0x62efff)
        glow(282f, 35f, 16f, rose, 143)
        for (x in 248..319) {
            mark(x, 73, '=', snow)
            if (x % 12 == 0) signal(x, 72, false)
        }
    }

    private fun Canvas.grasses() {
        for (x in 0..79) {
            val n = hash(x, 12)
            val top = 94 + (sin(x * TAU / 40) * 2).roundToInt() - n % 3
            fill(x, top, 1, 100 - top, 0x041021)
            val tint = if (n % 100 < sky.snow * 100) snow else leaf
            mark(x, top, "^wY*"[n % 4], tint)
            for (y in top + 1..99) mark(x, y, "V|:/,"[hash(x, y) % 5], tint, 118 - (y - top) * 10)
            if (n % 7 == 0) {
                for (y in top - 4 until top) mark(x, y, '|', tint)
                mark(x, top - 5, '*', if (sky.frozen) snow else lamp)
            }
        }
    }

    private fun Canvas.reflectMountains(scroll: Float, t: Float) {
        val token = save()
        translate(0f, 1440f)
        scale(1f, -1f)
        val step = if (saver) 3 else 1
        for (row in lake.rows step step) {
            val slice = save()
            clipRect(0f, (120-row-step)*12f, 640f, (120-row)*12f)
            peaks.draw(this, scroll * .5f + lake.ripple(t, row) * (row - 58) * .13f)
            restoreToCount(slice)
        }
        restoreToCount(token)
    }

    private fun Canvas.lakeMotion(scroll: Float, t: Float) {
        val token = save()
        translate(-scroll * 8f, 0f)
        val light = if (sky.day) 0xffec9e else 0xc3ebff
        val reflected = (1f - sky.clouds * .85f)
        for (row in lake.rows) {
            val left = max(lake.left(row).toFloat(), scroll - 3)
            val right = min(lake.right(row).toFloat(), scroll + 80)
            if (right <= left) continue
            val y = row.toFloat()
            val shake = lake.ripple(t, row)
            if (!saver || row % 2 == 0) {
                val space = if (row < 70) 8f else 11f
                val wave = lake.drift(t, row) + hash(row,23) % 23
                var x = left + (wave - left).mod(space)
                while (x < right - 2) {
                    if (x < 203 || row >= 71) {
                        val peak = sin(x * .75f + y + t * 1.7f)
                        text(x, y + .24f * shake, if (peak > 0) "~-" else "_~",
                            if (row % 3 == 0) 0x80eaff else snow, (99 + 70 * peak).toInt())
                    }
                    x += space
                }
            }
            val shine = scroll + sunX + shake * (1f + (row - 60) * .24f)
            if (shine >= left && shine + 3 < right && (shine < 202 || row >= 71)) {
                text(shine, y, if (row % 2 == 0) "-=~" else "==", light, ((194f + 48f * shake) * reflected).toInt())
            }
            if (row in 67..82) for (post in 207..227 step 20) {
                val x = post - 1.5f + shake * (row - 65) * .28f
                if (x >= left && x + 3 <= right) {
                    text(x, y, if (shake > 0) "~=-" else "==~", lamp, 247 - (row-67)*12)
                    if (row % 4 == 0 && !saver) glow(x+1, y, 4f, gold, 105 - (row-67)*5)
                }
            }
        }
        if (sky.frozen) for (i in 0 until if (saver) 12 else 35) {
            val y = 61 + hash(i, 9) % 27
            val x = 162 + (hash(i, 3) % 80 + t * (if (sky.wind < 0) -1 else 1) * (4 + abs(sky.wind) + i%5)).mod(78f)
            if (abs(x - 201) * 52 > (112 - y) * 45 || lake.open(x.toInt(), y) || x >= 205 && y <= 71) continue
            mark(x, y + .55f * sin(t*2 + i), ".*+"[i%3], 0xe9fbff, (134 + 111*sin(t+i)).toInt())
        }
        if (sky.raining) for (i in 0 until if (saver) 10 else 30) {
            val age = t * 1.35f + i * .73f
            val cycle = age.toInt()
            val y = lake.rows.first + 1 + hash(i, cycle) % (lake.rows.last - lake.rows.first - 1)
            val x = lake.left(y) + 3 + hash(cycle, i) % (lake.right(y) - lake.left(y) - 6)
            if (x < 202 || y >= 74) rings(x.toFloat(), y.toFloat(), age-cycle)
        }
        if (scroll in 100f..201f) {
            val jump = t % 12f
            if (jump < 2.4f) {
                if (jump < 1f) {
                    val y = 75f - 19f * jump * (1-jump)
                    text(185 + jump*10, y, "><>", 0xb9f9e3)
                    mark(185 + jump*10, y-.7f, '^', snow, 194)
                    rings(186f, 75f, jump)
                } else rings(197f, 75f, (jump-1f)/1.4f)
            }
        }
        if (scroll in 128f..221f) {
            val bob = lake.ripple(t, 72)
            val x = 210f + .7f * sin(t * .93f)
            val y = 71f + .57f * sin(t*2.35f) + bob*.35f
            val boat = save()
            rotate(3.6f * sin(t*1.72f), (x+5)*8, (y+1)*12)
            drawBlock(x+1,y+.5f,8f,1.3f,0x0b1626)
            text(x, y, "\\________/", snow)
            text(x+1, y+1, "`------'", lamp)
            restoreToCount(boat)
            text(x+1+bob, 73.2f, "~-~=--~", lamp, 145)
        }
        restoreToCount(token)
    }

    private fun Canvas.rings(x: Float, y: Float, age: Float) {
        val radius = .6f + age*2.5f
        val alpha = ((1f-age)*220).toInt()
        mark(x-radius, y, '(', snow, alpha)
        mark(x+radius, y, ')', snow, alpha)
        mark(x, y-.33f*radius, '-', snow, alpha)
        mark(x, y+.33f*radius, '_', snow, alpha)
    }

    private fun Canvas.movingDetails(scroll: Float, t: Float) {
        val clock = (40f - scroll).mod(320f)
        if (clock < 83f || clock > 317f) {
            val center = if (clock > 317f) clock - 320f else clock
            val hourAngle = (sky.hour + sky.minute / 60.0) * TAU / 12
            val minuteAngle = sky.minute * TAU / 60
            mark(center + sin(hourAngle).toFloat() * 1.2f, 53f - cos(hourAngle).toFloat(), '+', lamp)
            mark(center + sin(minuteAngle).toFloat() * 1.9f, 53f - cos(minuteAngle).toFloat() * 1.4f, '*', 0xfff9bd)
        }
        val tower = 282 - scroll
        if (tower in -3f..83f) glow(tower, 20f, 6f, rose, (126 + 117 * sin(t * 3f)).toInt())
        if (sky.day || sky.raining || sky.snowing) return
        for (i in 0 until if (saver) 7 else 20) {
            val x = 83 + hash(i, 2) % 78 - scroll + 1.8f * sin(t * .6f + i)
            if (x !in -1f..81f) continue
            val y = 54 + hash(i, 5) % 34 + 1.5f * cos(t * .5f + i)
            val a = (134 + 111 * sin(t * 1.4f + i)).roundToInt()
            glow(x, y, 3f, mint, a / 2)
            mark(x, y, if (sky.frozen) '+' else '*', 0xc0ffb3, a)
        }
    }

    private fun Canvas.train(scroll: Float, now: Long) {
        val head = 247f + (now % 113_000) * .008f
        if (head > 472f) return
        val offset = if (scroll < 80f) scroll + 320 else scroll
        if (offset > head + 8 || offset + 80 < head - 77) return
        val saved = save()
        clipRect((247 - offset) * 8f, 0f, (396 - offset) * 8f, 1200f)
        for (car in 0..4) {
            val x = head - offset - car * 15 - 14
            if (x !in -15f..80f) continue
            val tint = when (car) { 0 -> 0xff6d55; 1, 4 -> 0x64c9de; else -> 0xf59968 }
            drawBlock(x, 71f, 14f, 6f, 0x0e1828)
            text(x, 71f, if (car == 0) "        _____ " else ".------------.", tint)
            text(x, 72f, if (car == 0) "________|###|\\" else "|#|=|=||=|=|#|", if (car == 0) lamp else tint)
            text(x, 73f, if (car == 0) "|=V=V=V======>" else "|X| |[]| | |X|", tint)
            text(x, 74f, "|============|", tint)
            text(x, 75f, "'------------'", snow)
            text(x, 76f, " -(@@)---(@@)-", 0xb3bdd7)
            if (car == 0) {
                glow(x + 13, 73f, 10f, gold, 249)
                mark(x + 13, 73f, '*', 0xfffdcc)
            }
        }
        restoreToCount(saved)
    }

    private fun Canvas.weather(t: Float) {
        if (sky.fog) {
            drawBlock(0f, 36f, 80f, 44f, 0xc5d5e0, 58)
            for (i in 0..23) text((t * .8f + i * 13).mod(96f) - 16, 40f + i * 1.5f, "._-~=~~~~-__..", snow, 96)
            return
        }
        for (i in 0 until if (saver) 42 else 139) {
            val n = hash(i, 91)
            val speed = if (sky.raining) 38f + n % 25 else 4f + n % 6
            val x = (n % 80 + sky.wind * t + if (sky.snowing) 2 * sin(t + i) else 0f).mod(80f)
            val y = (hash(i, 36) % 101 + speed * t).mod(101f) - 1
            val ch = if (sky.snowing) "*.+"[n % 3] else if (sky.wind < -1f) '/' else if (sky.wind > 1f) '\\' else '|'
            mark(x, y, ch, if (sky.snowing) 0xeafeff else 0xaaddff, 100 + n % 156)
        }
    }

    private fun Canvas.signal(x: Int, y: Int, red: Boolean) {
        glow(x.toFloat(), y.toFloat(), if (red) 4f else 7f, if (red) rose else gold, 210)
        mark(x, y, '*', if (red) 0xff505d else 0xfff0ac)
    }

    private fun Canvas.glow(x: Float, y: Float, radius: Float, gradient: Shader, alpha: Int) {
        val save = save()
        translate(x * 8f + 4f, y * 12f + 6f)
        scale(radius * 8, radius * 8)
        shape.shader = gradient
        shape.alpha = alpha
        drawCircle(0f, 0f, 1f, shape)
        shape.shader = null
        restoreToCount(save)
    }

    private fun Canvas.band(y1: Int, y2: Int, w: Int, top: Int, bottom: Int, alpha: Int = 255) {
        shape.shader = LinearGradient(0f, y1 * 12f, 0f, y2 * 12f, withAlpha(top, 255), withAlpha(bottom, 255), Shader.TileMode.CLAMP)
        shape.alpha = alpha
        drawRect(0f, y1 * 12f, w * 8f, y2 * 12f, shape)
        shape.shader = null
    }

    private fun Canvas.fill(x: Int, y: Int, w: Int, h: Int, rgb: Int) = drawBlock(x.toFloat(), y.toFloat(), w.toFloat(), h.toFloat(), rgb)
    private fun Canvas.drawBlock(x: Float, y: Float, w: Float, h: Float, rgb: Int, alpha: Int = 255) {
        shape.color = withAlpha(rgb, alpha)
        drawRect(x * 8, y * 12, (x + w) * 8, (y + h) * 12, shape)
    }

    private fun Canvas.mark(x: Int, y: Int, value: Char, rgb: Int, alpha: Int = 255) = mark(x.toFloat(), y.toFloat(), value, rgb, alpha)
    private fun Canvas.mark(x: Float, y: Float, value: Char, rgb: Int, alpha: Int = 255) {
        val left = (value - ' ') * 8
        source.set(left, 0, left + 8, 12)
        destination.set(x * 8, y * 12, x * 8 + 8, y * 12 + 12)
        stamp.color = withAlpha(rgb, alpha)
        drawBitmap(glyphs, source, destination, stamp)
    }

    private fun Canvas.text(x: Int, y: Int, s: String, rgb: Int, alpha: Int = 255) = text(x.toFloat(), y.toFloat(), s, rgb, alpha)
    private fun Canvas.text(x: Float, y: Float, s: String, rgb: Int, alpha: Int = 255) {
        type.color = withAlpha(rgb, alpha)
        drawText(s, x * 8, y * 12 + 10, type)
    }

    private fun halo(color: Int) = RadialGradient(0f, 0f, 1f, withAlpha(color, 184), withAlpha(color, 0), Shader.TileMode.CLAMP)
    private fun tone(night: Int, day: Int) = mix(night, day, sky.daylight)

    private fun mix(a: Int, b: Int, f: Float): Int {
        fun channel(shift: Int): Int {
            val v = (a ushr shift) and 255
            return (v + (((b ushr shift) and 255) - v) * f).toInt() shl shift
        }
        return channel(16) or channel(8) or channel(0)
    }

    private fun hash(x: Int, y: Int): Int {
        val h = x * 374761393 + y * 668265263
        val n = (h xor (h ushr 13)) * 1274126177
        return (n xor (n ushr 16)) and Int.MAX_VALUE
    }
}
