package dev.phosphor.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.*

/** Weather reef with the swimming ASCII fish adapted from SysAdminDoc/ascii-reef. */
internal object ClownfishReefRenderer {
    private const val COLS = 104
    private const val MAX_ROWS = 140
    private const val CELL = 6f
    private const val LINE = 8f
    private const val WATER = 0
    private const val SAND = 1
    private const val ROCK = 2
    private const val FAN = 3
    private const val TENT = 4
    private const val SNOW = 5
    private const val GLOW = 6
    private val glyphs = CharArray(COLS * MAX_ROWS)
    private val shades = ByteArray(glyphs.size)
    private val colors = IntArray(7 * 16)
    private val surfGlyphs = CharArray(COLS)
    private val surfShades = ByteArray(COLS)
    private val fish = ReefFishMotion()
    private val mesh = ReefFishMesh()
    private val fishRaster = ReefFishRaster()
    private val ringX = FloatArray(16) { cos(it * (2 * PI / 16)).toFloat() }
    private val ringY = FloatArray(16) { sin(it * (2 * PI / 16)).toFloat() }
    private val vents = floatArrayOf(COLS * .30f, COLS * .62f, COLS * .85f)
    private val one = CharArray(1)
    private var scene: Bitmap? = null
    private val sceneBounds = RectF()
    private val scenePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var rows = 0
    private var sandTop = 0
    private var mode = -1
    private var day = false
    private var known = false
    private var cloudy = false
    private var snow = false
    private var lastTime = -1f

    private fun hash(x: Int, y: Int = 0): Int {
        var h = x * 374761393 + y * 668265263
        h = (h xor (h ushr 13)) * 1274126177
        return (h xor (h ushr 16)) and 0x7fffffff
    }

    private fun random(x: Int, y: Int = 0): Float = (hash(x, y) % 100000) / 100000f

    private fun noise(x: Float, seed: Int = 0): Float {
        val i = floor(x).toInt(); val f = x - i
        val a = random(i, seed).toFloat(); val b = random(i + 1, seed).toFloat()
        val t = f * f * (3 - 2 * f)
        return a + (b - a) * t
    }

    private fun blend(a: Int, b: Int, t: Float): Int {
        val q = t.coerceIn(0f, 1f)
        return Color.rgb(
            (Color.red(a) * (1 - q) + Color.red(b) * q).roundToInt(),
            (Color.green(a) * (1 - q) + Color.green(b) * q).roundToInt(),
            (Color.blue(a) * (1 - q) + Color.blue(b) * q).roundToInt(),
        )
    }

    private fun ramp(material: Int, low: Int, high: Int) {
        for (i in 0 until 16) colors[material * 16 + i] = blend(low, high, i / 15f)
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, weather: WeatherState?) {
        draw(u, x, y, w, h, weather, 0f, 0f)
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, weather: WeatherState?,
             topInset: Float, bottomInset: Float) {
        if (w <= 0 || h <= 0) return
        val count = (COLS * CELL * h / (w * LINE)).roundToInt().coerceIn(34, MAX_ROWS)
        val c0 = weather?.code
        val snowy = c0 in 71..77 || c0 in 85..86
        val rainy = c0 in 51..67 || c0 in 80..82 || c0 in 95..99
        val foggy = c0 == 45 || c0 == 48
        val overcast = c0 == 3 || rainy || snowy || foggy
        val next = (if (weather != null) 1 else 0) or (if (weather?.isDay == true) 2 else 0) or
            (if (snowy) 4 else 0) or (if (overcast) 8 else 0)
        val paletteChanged = mode != next
        val fontChanged = paint.typeface != u.paint.typeface
        if (paletteChanged) {
            mode = next; known = weather != null
            day = weather?.isDay == true; cloudy = overcast; snow = snowy
            palette()
        }
        if (rows != count || paletteChanged || fontChanged) {
            rows = count
            paint.typeface = u.paint.typeface
            paint.textSize = 10f
            paint.isFakeBoldText = true
            build()
            record()
        }
        val canvas = u.canvas
        val save = canvas.save()
        canvas.clipRect(x, y, x + w, y + h)
        val scale = max(w / (COLS * CELL), h / (rows * LINE))
        canvas.translate(x + (w - COLS * CELL * scale) / 2, y + (h - rows * LINE * scale) / 2)
        canvas.scale(scale, scale)
        scene?.let { canvas.drawBitmap(it, null, sceneBounds, scenePaint) }
        val time = u.time
        val wind = weather?.wind?.toFloat() ?: 0f
        val dt = if (lastTime < 0) 0f else (time - lastTime).coerceIn(0f, .25f)
        lastTime = time
        val swimHeight = (h - topInset - bottomInset) / scale
        val fishVisible = swimHeight > 0f
        var fx = -COLS.toFloat()
        var fy = -rows.toFloat()
        if (fishVisible) {
            val viewW = w / scale
            fishRaster.begin((COLS * CELL - viewW) * .5f,
                (rows * LINE - h / scale) * .5f + topInset / scale, viewW, swimHeight, fish.time)
            fish.advance(dt, fishRaster.halfWidth, fishRaster.top, fishRaster.eyeX, fishRaster.eyeY)
            fx = fishRaster.canvasX(fish.x, fish.z) / CELL
            fy = fishRaster.canvasY(fish.y, fish.z) / LINE
        }
        rays(canvas, time)
        drift(canvas, time, wind)
        anemone(canvas, time, wind, fx, fy)
        bubbles(canvas, time, wind)
        surface(canvas, time, wind, rainy)
        if (snowy) marineSnow(canvas, time)
        if (rainy) surfaceRain(canvas, time, wind, c0 in 51..57)
        if (foggy) murk(canvas, time)
        if (fishVisible) {
            mesh.draw(fish, fishRaster)
            fishRaster.draw(canvas)
        }
        if (c0 in 95..99 && sin(time * 1.9f) > .993f) flash(canvas)
        canvas.restoreToCount(save)
    }

    private fun palette() {
        when {
            !known || cloudy -> {
                ramp(WATER, 0x0d2733, 0x3d6472)
                ramp(SAND, 0x3a3c36, 0x77786a)
                ramp(ROCK, 0x24313a, 0x5d707a)
                ramp(FAN, 0x2c2438, 0x5c4a66)
                ramp(TENT, 0x4a3050, 0x9a6a8c)
                ramp(SNOW, 0x8c98a0, 0xc8d2d8)
                ramp(GLOW, 0x3a5a6a, 0x9ab8c4)
            }
            day -> {
                ramp(WATER, 0x0a3346, 0x1b6f8c)
                ramp(SAND, 0x6a5638, 0xd9b98a)
                ramp(ROCK, 0x33454e, 0x7c8d94)
                ramp(FAN, 0x4a2440, 0x9a4a78)
                ramp(TENT, 0x7a2f52, 0xe890b4)
                ramp(SNOW, 0xb8c4cc, 0xf4f8fa)
                ramp(GLOW, 0x2a6a8a, 0xbfeaff)
            }
            else -> {
                ramp(WATER, 0x04101e, 0x0a2438)
                ramp(SAND, 0x1c1a16, 0x4c4436)
                ramp(ROCK, 0x101a24, 0x33454e)
                ramp(FAN, 0x241430, 0x4a2c50)
                ramp(TENT, 0x14443c, 0x4a9a84)
                ramp(SNOW, 0x6a7880, 0xaab8c0)
                ramp(GLOW, 0x1a4a5e, 0x7ce0f0)
            }
        }
        if (snow) ramp(SAND, 0x39434e, 0x8fa0ac)
    }

    private fun build() {
        glyphs.fill(' ')
        sandTop = rows - max(4, (rows * .16f).roundToInt())
        water()
        floor()
        rocks()
        fans()
        grass()
    }

    private fun water() {
        for (y in 0 until sandTop) {
            val depth = y.toFloat() / sandTop
            val tone = (11 - depth * 8).toInt()
            for (x in 0 until COLS) {
                val n = random(x, y)
                if (n < .055f) put(x, y, ".,:;'"[hash(x, y) % 5], WATER, tone + 2 + hash(x, y) % 2)
                else if (y < 5 && n < .3f) put(x, y, '~', WATER, 13)
            }
        }
    }

    private fun floor() {
        for (y in sandTop until rows) for (x in 0 until COLS) {
            val d = (y - sandTop).toFloat() / max(1, rows - sandTop - 1)
            val n = hash(x, y)
            val ripple = sin(x * .45f + noise(x * .09f, 7) * 6 + y * .2f) > .55f
            val ch = if (y == sandTop) "_~=,"[n % 4] else if (ripple && n % 3 != 0) '_' else ",:;.'^"[n % 6]
            put(x, y, ch, SAND, if (y == sandTop) 12 else (4 + (1 - d) * 8 + n % 3).toInt())
        }
    }

    private fun rocks() {
        boulder((COLS * .72f).roundToInt(), sandTop + 2, 8, 3, 31)
        boulder((COLS * .89f).roundToInt(), sandTop + 1, 5, 2, 32)
        boulder((COLS * .09f).roundToInt(), sandTop + 3, 6, 2, 33)
    }

    private fun boulder(cx: Int, cy: Int, rx: Int, ry: Int, seed: Int) {
        for (dy in -ry..ry) for (dx in -rx..rx) {
            val sphere = dx * dx / (rx * rx.toFloat()) + dy * dy / (ry * ry.toFloat())
            if (sphere > 1 + random(dx + seed, dy) * .12f) continue
            val light = (-dy / ry.toFloat() * .6f + dx / rx.toFloat() * .25f + .45f).coerceIn(0f, 1f)
            put(cx + dx, cy + dy, if (dy <= -ry + 1) "_~=,"[hash(dx, seed) % 4] else ";:.,'"[hash(dx, dy) % 5], ROCK, (2 + light * 11).toInt())
        }
    }

    private fun fans() {
        fan((COLS * .55f).roundToInt(), sandTop, (rows * .24f).roundToInt(), 41, 4)
        fan((COLS * .95f).roundToInt(), sandTop, (rows * .15f).roundToInt(), 42, 3)
        fan((COLS * .44f).roundToInt(), sandTop, (rows * .12f).roundToInt(), 43, 2)
    }

    private fun fan(cx: Int, base: Int, height: Int, seed: Int, tone0: Int) {
        var x = cx.toFloat(); var y = base - 1f
        val lean = (random(seed, 1) - .5f) * .5f
        for (k in 0 until height) {
            val t = k.toFloat() / height
            x += lean + sin(k * .45f + seed) * .18f
            y -= 1
            put(x.roundToInt(), y.roundToInt(), if (k % 4 == 0) '.' else '|', FAN, tone0 + (t * 6).toInt())
            if (k > 2 && k % 4 == 2) for (side in -1..1 step 2) {
                val len = 2 + hash(seed, k) % 4
                for (s in 1..len) {
                    val bx = (x + side * s * .8f).roundToInt()
                    val by = (y - s * .65f + s * s * .05f).roundToInt()
                    put(bx, by, ".:*"[s % 3], FAN, tone0 + 2 + s % 4)
                }
            }
        }
        put(x.roundToInt(), (y - 1).roundToInt(), '*', FAN, min(15, tone0 + 8))
    }

    private fun grass() {
        for (i in 0..7) {
            val gx = 4 + hash(i, 61) % (COLS - 8)
            val hgt = 2 + hash(i, 62) % 4
            for (k in 0 until hgt) {
                val bend = if (k > hgt / 2) (hash(i, k) % 2 * 2 - 1) else 0
                put(gx + bend, sandTop - 1 - k, "/|\\"[hash(i, k + 70) % 3], FAN, 3 + k)
            }
        }
    }

    private fun put(x: Int, y: Int, ch: Char, material: Int, tone: Int) {
        if (x < 0 || x >= COLS || y < 0 || y >= rows) return
        val i = y * COLS + x
        glyphs[i] = ch
        shades[i] = (material * 16 + tone.coerceIn(0, 15)).toByte()
    }

    private fun record() {
        val width = (COLS * CELL / 2).toInt()
        val height = (rows * LINE / 2).toInt()
        val old = scene
        val bitmap = if (old != null && old.width == width && old.height == height) old
            else Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { scene = it }
        bitmap.eraseColor(Color.BLACK)
        sceneBounds.set(0f, 0f, COLS * CELL, rows * LINE)
        val c = Canvas(bitmap)
        c.scale(.5f, .5f)
        for (y in 0 until rows) {
            var x = 0
            while (x < COLS) {
                val i = y * COLS + x
                if (glyphs[i] == ' ') { x++; continue }
                val shade = shades[i]
                val start = x++
                while (x < COLS && glyphs[y * COLS + x] != ' ' && shades[y * COLS + x] == shade) x++
                paint.color = colors[shade.toInt() and 255]
                c.drawText(glyphs, y * COLS + start, x - start, start * CELL, y * LINE + 7f, paint)
            }
        }
    }

    private fun mark(c: Canvas, x: Float, y: Float, ch: Char, color: Int) {
        one[0] = ch; paint.color = color
        c.drawText(one, 0, 1, x * CELL, y * LINE + 7f, paint)
    }

    private fun rays(c: Canvas, time: Float) {
        if (!known || !day || cloudy) return
        paint.setShadowLayer(7f, 0f, 0f, 0x66bfeaff)
        for (i in 0..4) {
            val top = COLS * (.12f + random(i, 71) * .76f) + sin(time * .11f + i * 2.1f) * 3
            val slant = (random(i, 72) - .5f) * 14
            val len = rows * (.5f + random(i, 73) * .35f)
            val shimmer = (sin(time * (.5f + i % 3 * .2f) + i * 1.7f) + 1) * .5f
            for (k in 0 until len.toInt()) {
                val t = k / len
                val x = top + slant * t
                if (x < 0 || x >= COLS || hash(i * 31 + k, 74) % 7 == 0) continue
                mark(c, x, k.toFloat(), if (shimmer > .55f) '=' else '-', colors[GLOW * 16 + (4 + shimmer * 7 + (1 - t) * 3).toInt()])
            }
        }
        paint.clearShadowLayer()
    }

    private fun drift(c: Canvas, time: Float, wind: Float) {
        val bio = known && !day && !cloudy
        val push = 1 + min(wind, 40f) * .05f
        if (bio) paint.setShadowLayer(8f, 0f, 0f, 0x777ce0f0)
        for (i in 0 until if (bio) 46 else 30) {
            val x = (random(i, 81) * COLS + time * (.5f + i % 5 * .2f) * push) % COLS
            val y = random(i, 83) * (sandTop - 2) + 1 + sin(time * (.4f + random(i, 84) * .5f) + i) * 1.6f
            if (bio) {
                if (sin(time * (1f + i % 4 * .35f) + i * 2.2f) < .55f) continue
                mark(c, x, y, if (i % 6 == 0) '+' else '.', colors[GLOW * 16 + 11 + i % 5])
            } else mark(c, x, y, ".,:'"[i % 4], colors[WATER * 16 + 9 + i % 4])
        }
        paint.clearShadowLayer()
    }

    private fun anemone(c: Canvas, time: Float, wind: Float, fx: Float, fy: Float) {
        val bx = COLS * .30f
        val by = sandTop.toFloat()
        paint.setShadowLayer(6f, 0f, 0f, if (day) 0x55e890b4 else 0x557ce0f0)
        for (a in 0 until 11) {
            val spread = (a / 10f - .5f) * 2.3f
            val len = 6 + hash(a, 91) % 5
            val base = -PI.toFloat() / 2f + spread * .55f
            var ax = bx + spread * 1.6f
            var ay = by - 1f
            for (k in 0 until len) {
                val t = k.toFloat() / len
                val sway = sin(time * (1.05f + a % 4 * .17f) + t * 2.6f + a * 1.1f) * (.3f + t * 1.15f) * (1 + min(wind, 30f) * .02f)
                val ang = base + sway * .35f
                val dx = ax - fx; val dy = (ay - fy) * 2.2f
                val dist = sqrt(dx * dx + dy * dy)
                val rep = if (dist < 8f && dist > .01f) (8f - dist) / 8f * 1.6f else 0f
                ax += cos(ang) + (if (rep > 0f) dx / dist * rep else 0f)
                ay += sin(ang) * .9f + (if (rep > 0f) dy / dist * rep * .4f else 0f)
                val tip = k == len - 1
                mark(c, ax, ay, if (tip) "*o@"[a % 3] else ".:;io08"[hash(a * 17 + k, 92) % 7],
                    colors[TENT * 16 + (3 + t * 11).toInt()])
            }
        }
        for (dx in -2..2) mark(c, bx + dx, by, '=', colors[TENT * 16 + 4])
        paint.clearShadowLayer()
    }

    private fun bubbles(c: Canvas, time: Float, wind: Float) {
        paint.setShadowLayer(4f, 0f, 0f, 0x55bfeaff)
        for (i in 0..9) {
            val period = 5.5f + random(i, 101) * 5f
            val phase = (time / period + random(i, 102)) % 1f
            val y = sandTop - 1 - phase * (sandTop - 2.5f)
            val x = vents[i % 3] + sin(phase * 8f + i * 2.4f) * 1.4f + phase * min(wind, 30f) * .12f
            val ch = if (phase > .9f) 'O' else if (phase > .55f) 'o' else if (i % 3 == 0) 'O' else 'o'
            mark(c, x, y, ch, colors[GLOW * 16 + (8 + phase * 7).toInt()])
        }
        paint.clearShadowLayer()
    }

    private fun surface(c: Canvas, time: Float, wind: Float, rainy: Boolean) {
        val speed = .8f + min(wind, 45f) * .03f
        val agit = min(wind, 40f) * .04f + (if (rainy) 1.2f else 0f)
        for (y in 0 until 3) {
            for (x in 0 until COLS) {
                val wave = sin(x * .31f + y * 1.7f + time * speed * 2f) + sin(x * .13f - time * speed) * .6f
                surfShades[x] = ((if (y == 0) 13 else if (y == 1) 10 else 7) + wave * (2 + agit)).roundToInt().coerceIn(3, 15).toByte()
                surfGlyphs[x] = when {
                    wave > 1.1f + agit * .3f -> if (rainy) '≈' else '~'
                    wave > .2f -> '~'
                    wave < -.9f - agit * .3f -> '-'
                    else -> if (hash(x, y + 200) % 4 == 0) '-' else '~'
                }
            }
            var x = 0
            while (x < COLS) {
                val start = x; val shade = surfShades[x].toInt() and 255
                while (x < COLS && (surfShades[x].toInt() and 255) == shade) x++
                paint.color = colors[GLOW * 16 + shade]
                c.drawText(surfGlyphs, start, x - start, start * CELL, y * LINE + 7f, paint)
            }
        }
    }

    private fun marineSnow(c: Canvas, time: Float) {
        for (i in 0..39) {
            val depth = .3f + random(i, 240)
            val y = (random(i, 241) * (rows + 3) + time * (1.2f + depth * 2f)) % (rows + 3)
            val x = (random(i, 242) * COLS + sin(time * .6f + i) * (1f + depth * 2f) + COLS) % COLS
            mark(c, x, y, if (i % 4 == 0) '*' else if (i % 7 == 0) '+' else '.', colors[SNOW * 16 + if (depth > .9f) 15 else 11])
        }
    }

    private fun surfaceRain(c: Canvas, time: Float, wind: Float, drizzle: Boolean) {
        for (i in 0 until (if (drizzle) 10 else 22)) {
            val phase = (time / (if (drizzle) 2.6f else 1.9f) + random(i, 261)) % 1f
            val hitX = random(i, 262) * COLS
            if (phase < .55f) {
                val travel = phase / .55f
                mark(c, hitX + (1 - travel) * (4 + min(wind, 30f) * .2f), -1f + 3.5f * travel, if (drizzle) '.' else '/', colors[GLOW * 16 + 11])
            } else {
                val age = (phase - .55f) / .45f
                val rx = .5f + age * 4.5f; val ry = .12f + age * .5f
                for (j in ringX.indices) {
                    val x = hitX + ringX[j] * rx
                    if (x < 0 || x >= COLS) continue
                    mark(c, x, 1.6f + ringY[j] * ry, if (j % 8 in 2..5) '_' else '-', colors[GLOW * 16 + (13 - age * 8).toInt()])
                }
            }
        }
    }

    private fun murk(c: Canvas, time: Float) {
        for (i in 0..3) {
            val y = rows * (.42f + i * .06f)
            for (k in 0..40) {
                if (hash(k + i * 41, 281) % 5 == 0) continue
                val x = (k * 2.6f + i * 17 + time * .5f) % COLS
                mark(c, x, y + sin(k * .4f + time) * .3f, if (k % 3 == 0) '=' else '-', colors[WATER * 16 + 8 + i % 3])
            }
        }
    }

    private fun flash(c: Canvas) {
        paint.color = Color.argb(42, 0xbf, 0xe8, 0xff)
        c.drawRect(0f, 0f, COLS * CELL, rows * LINE, paint)
    }
}