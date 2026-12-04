package dev.phosphor.launcher

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import kotlin.math.*

/** Original ASCII clearing inspired by Koda70's Winter Forest. */
internal object WinterForestRenderer {
    private const val COLS = 128
    private const val CELL = 5f
    private const val LINE = 8.5f
    private const val WIDTH = COLS * CELL
    private const val PLAYBACK_RATE = .5f
    private const val BACKDROP_SCALE = 1.5f
    private const val CENTER = (COLS - 1) * .5f
    private const val BRANCHES = ".:~+*#x%"
    private const val FROST = "-~+*o.=."
    private const val GROUND = "-~=_:."
    private const val FIRE = ".:+*xX#@%&"
    private const val SNOW = ".:+*o*"
    private val farTrees = ramp(0x10232b, 0x345057)
    private val nearTrees = ramp(0x19312e, 0x527775)
    private val treeSnow = ramp(0x3c5869, 0xb9d7e5)
    private val snowbank = ramp(0x293d53, 0x9ab3c9)
    private val litSnow = ramp(0x52332d, 0xe7b27a)
    private val flakes = ramp(0x42617e, 0xe2f3ff)
    private val ember = ramp(0xb44523, 0xffe6a1)
    private val haze = ramp(0x242b3d, 0x54637b)
    private val flame = intArrayOf(0x7d2c19, 0xa43a1b, 0xd2491f, 0xf56c28, 0xff8a30, 0xffad43,
        0xffc963, 0xffdb91, 0xffedb5, 0xfff6d5).map { it or (0xff shl 24) }.toIntArray()
    private val letters = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 9f
        textSize *= CELL / measureText("M")
    }
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val snowLightPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val snowLightBounds = RectF()
    private val snowLightMatrix = Matrix()
    private lateinit var snowLightGradient: RadialGradient
    private var snowMask: Bitmap? = null
    private var reflectionY = 0f
    private val glowBounds = RectF()
    private val sceneBounds = RectF()
    private val one = CharArray(1)
    private val baseline = (LINE - letters.ascent() - letters.descent()) * .5f
    private var scene: Bitmap? = null
    private var rows = 0
    private var horizon = 0
    private var fireBase = 0
    private var fireHeight = 0
    private var fireWidth = 0
    private var grid = CharArray(0)
    private var ink = IntArray(0)
    private var lastTime = -1f
    private var animationTime = 0f
    private val snowStartX = FloatArray(240) { random(it, 50) }
    private val snowStartY = FloatArray(240) { random(it, 51) }
    private val snowSpeed = FloatArray(240) {
        val layer = it % 10
        val jitter = random(it, 52)
        when {
            layer < 5 -> .044f + .042f * jitter
            layer < 8 -> .097f + .071f * jitter
            else -> .18f + .105f * jitter
        }
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        val rowCount = (COLS * CELL * h / (LINE * w)).roundToInt().coerceIn(18, 180)
        if (rowCount != rows) build(rowCount)
        val d = if (lastTime < 0f) 0f else (u.time - lastTime).coerceIn(0f, .3f)
        lastTime = u.time
        animationTime += d * PLAYBACK_RATE
        val t = animationTime
        val c = u.canvas
        val scale = max(w / WIDTH, h / sceneBounds.height())
        val save = c.save()
        c.clipRect(x, y, x + w, y + h)
        c.translate(x + (w - WIDTH * scale) * .5f, y + (h - sceneBounds.height() * scale) * .5f)
        c.scale(scale, scale)
        scene?.let { c.drawBitmap(it, null, sceneBounds, bitmapPaint) }
        val pulse = .70f + .20f * sin(t * 4.7f) + .10f * sin(t * 8.1f + .7f)
        glowPaint.alpha = (106f + 106f * pulse).roundToInt()
        c.drawRect(glowBounds, glowPaint)
        drawSnowLight(c, t, pulse)
        drawSparks(c, t, smoke = true)
        drawFlame(c, t, pulse)
        drawSparks(c, t, smoke = false)
        drawSnow(c, t)
        c.restoreToCount(save)
    }

    private fun build(count: Int) {
        rows = count
        horizon = (rows * .73f).roundToInt()
        fireBase = (rows * .80f).roundToInt()
        fireHeight = (rows * .25f).roundToInt().coerceIn(5, 25)
        fireWidth = (fireHeight * .74f).roundToInt().coerceIn(5, 13)
        val size = COLS * rows
        if (grid.size < size) {
            grid = CharArray(size)
            ink = IntArray(size)
        }
        grid.fill(' ', 0, size)
        stars()
        trees()
        logs()

        val height = rows * LINE
        sceneBounds.set(0f, 0f, WIDTH, height)
        val widthPx = (WIDTH * BACKDROP_SCALE).roundToInt()
        val heightPx = (height * BACKDROP_SCALE).roundToInt()
        val densityX = widthPx / WIDTH
        val densityY = heightPx / height
        buildSnowLight(widthPx, densityX, densityY, height)
        val bitmap = scene?.takeIf { it.width == widthPx && it.height == heightPx }
            ?: Bitmap.createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888).also { scene = it }
        val c = Canvas(bitmap)
        c.scale(densityX, densityY)
        val sky = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, height, rgb(0x04070d), rgb(0x152338), Shader.TileMode.CLAMP)
        }
        c.drawRect(sceneBounds, sky)
        for (r in 0 until rows) {
            val row = r * COLS
            var col = 0
            while (col < COLS) {
                val i = row + col
                if (grid[i] == ' ') { col++; continue }
                val color = ink[i]
                val start = col++
                while (col < COLS && grid[row + col] != ' ' && ink[row + col] == color) col++
                letters.color = color
                c.drawText(grid, row + start, col - start, start * CELL, r * LINE + baseline, letters)
            }
        }

        val gx = (CENTER + .5f) * CELL
        val gy = (fireBase - fireHeight * .18f) * LINE
        val radius = max(83f, fireHeight * LINE * 1.14f)
        glowBounds.set(gx - radius, gy - radius * .70f, gx + radius, gy + radius * .70f)
        glowPaint.shader = RadialGradient(gx, gy, radius, intArrayOf(0x6fff771c, 0x30f58b31, 0x00e57c2c),
            floatArrayOf(0f, .43f, 1f), Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(1f, .70f, gx, gy) })
        }
    }

    private fun stars() {
        for (i in 0 until 68) {
            val x = (random(i, 10) * COLS).toInt()
            val y = (random(i, 11) * horizon).toInt()
            put(x, y, if (i % 9 == 0) '+' else '.', flakes[hash(i, 12) % 4])
        }
    }

    private fun trees() {
        // Two irregular ranks, with a clearing down the centre.
        for (i in 0 until 18) {
            val right = i % 2 == 1
            val j = i / 2
            val x = (j * 5 + hash(i, 13) % 5 - 2).let { if (right) COLS - 1 - it else it }
            val bottom = horizon + hash(i, 14) % 4
            val height = (bottom * (.46f + random(i, 15) * .49f)).roundToInt()
            pine(x, bottom, height, 7 + hash(i, 16) % 7, i, false)
        }
        for (i in 0 until 10) {
            val j = i / 2
            val x = (j * 10 + hash(i, 20) % 6 - 3).let { if (i % 2 == 1) COLS - 1 - it else it }
            val bottom = min(rows - 1, (rows * (.90f - j * .028f)).roundToInt())
            val height = (bottom * (.97f - j * .145f + random(i, 21) * .12f)).roundToInt()
            pine(x, bottom, height, 15 - j * 2 + hash(i, 22) % 3, 60 + i, true)
        }
    }

    private fun pine(center: Int, bottom: Int, height: Int, width: Int, seed: Int, near: Boolean) {
        val top = bottom - height
        val colors = if (near) nearTrees else farTrees
        val tiers = if (near) 6 else 4
        for (y in max(0, top)..bottom) {
            val progress = (y - top).toFloat() / height
            if (progress > .94f) {
                put(center, y, '|', rgb(if (near) 0x62544b else 0x343737))
                continue
            }
            val tier = progress * tiers
            val branch = tier - floor(tier)
            val span = (width * progress.pow(.70f) * (.55f + .45f * branch)).roundToInt()
            for (x in max(0, center - span)..min(COLS - 1, center + span)) {
                val edge = abs(x - center)
                val n = hash(x + seed * 31, y)
                if (span == 0) put(x, y, '^', treeSnow[if (near) 9 else 4])
                else if (edge == span) put(x, y, if (x < center) '/' else '\\', treeSnow[if (near) 8 else 4])
                else if ((branch < .27f && n % 6 < 4) || n % 16 < 2) {
                    put(x, y, FROST[n % FROST.length], treeSnow[n % (if (near) 10 else 6)])
                } else {
                    put(x, y, BRANCHES[n % BRANCHES.length], colors[n % colors.size])
                }
            }
        }
    }

    private fun buildSnowLight(widthPx: Int, densityX: Float, densityY: Float, height: Float) {
        val top = horizon * LINE
        val maskHeight = ceil((height - top) * densityY).toInt()
        val mask = snowMask?.takeIf { it.width == widthPx && it.height == maskHeight }
            ?: Bitmap.createBitmap(widthPx, maskHeight, Bitmap.Config.ARGB_8888).also { snowMask = it }
        mask.eraseColor(Color.TRANSPARENT)
        val c = Canvas(mask)
        c.scale(densityX, densityY)
        c.translate(0f, -top)
        ground(c)
        val glyphMask = BitmapShader(mask, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply {
                setScale(1f / densityX, 1f / densityY)
                postTranslate(0f, top)
            })
        }
        reflectionY = (fireBase + 2.35f) * LINE
        snowLightGradient = RadialGradient(WIDTH * .5f, reflectionY, max(125f, fireHeight * LINE * 1.03f),
            intArrayOf(0xffffd09a.toInt(), 0xf5ffae62.toInt(), 0xa0f77e2c.toInt(), 0x00ff842b),
            floatArrayOf(0f, .38f, .72f, 1f), Shader.TileMode.CLAMP)
        snowLightPaint.shader = ComposeShader(snowLightGradient, glyphMask, PorterDuff.Mode.DST_IN)
        snowLightBounds.set(0f, top, WIDTH, height)
    }

    private fun drawSnowLight(c: Canvas, t: Float, pulse: Float) {
        snowLightMatrix.setScale(.74f + .55f * pulse, .48f + .25f * pulse, WIDTH * .5f, reflectionY)
        snowLightMatrix.postTranslate(sin(t * 2.4f - .46f) * 12f, (pulse - .70f) * LINE)
        snowLightGradient.setLocalMatrix(snowLightMatrix)
        snowLightPaint.alpha = (10f + 243f * pulse).roundToInt()
        c.drawRect(snowLightBounds, snowLightPaint)
    }

    private fun ground(mask: Canvas) {
        val maskRow = CharArray(COLS)
        letters.color = Color.WHITE
        for (y in horizon until rows) {
            val t = (y - horizon).toFloat() / (rows - horizon)
            maskRow.fill(' ')
            for (x in 0 until COLS) {
                val i = y * COLS + x
                if (grid[i] != ' ') continue
                val n = hash(x, y + 230)
                if (n % 16 == 0 || (t < .25f && n % 5 == 0)) continue
                val color = snowbank[(5f + t * 5f + n % 5).toInt()]
                val ch = if (n % 4 == 0) GROUND[n % GROUND.length] else if (t > .25f) '=' else '.'
                put(x, y, ch, color)
                maskRow[x] = ch
            }
            mask.drawText(maskRow, 0, COLS, 0f, y * LINE + baseline, letters)
        }
    }

    private fun logs() {
        val cx = CENTER.roundToInt()
        for (x in -fireWidth..fireWidth) {
            put(cx + x, fireBase + 1, if (abs(x) > fireWidth - 2) 'o' else '=', litSnow[5 + hash(x, 42) % 7])
        }
        for (x in -fireWidth / 2..fireWidth / 2) put(cx + x, fireBase, '#', ember[7 + hash(x, 43) % 7])
    }

    private fun drawFlame(c: Canvas, t: Float, pulse: Float) {
        val h = fireHeight * (.56f + .46f * pulse)
        for (row in 0..ceil(h).toInt()) {
            val v = row / h
            if (v >= 1f) break
            val bend = sin(t * 2.4f - v * 3.8f) * v * fireWidth * .30f
            val spread = (1 - v).pow(.70f) * fireWidth * (.85f + .12f * sin(t * 5.2f - v * 5f))
            val limit = ceil(spread + abs(bend) + 2f).toInt()
            for (dx in -limit..limit) {
                val flicker = sin(dx * 1.33f + v * 8f - t * 8f) * .11f + sin(dx * .69f - t * 4f + row) * .13f
                val hot = (1f - abs(dx - bend) / (spread + .7f)) * (1.08f - .66f * v) + flicker
                if (hot < .12f) continue
                val tone = (hot * FIRE.length).toInt().coerceIn(0, FIRE.lastIndex)
                mark(c, CENTER + dx, (fireBase - row).toFloat(), FIRE[tone], flame[tone])
            }
        }
    }

    private fun drawSparks(c: Canvas, t: Float, smoke: Boolean) {
        val count = if (smoke) 12 else 18
        for (i in 0 until count) {
            val span = if (smoke) 4.2f + random(i, 60) * 2f else 2f + random(i, 61) * 1.8f
            val phase = t / span + i.toFloat() / count
            val age = wrap(phase)
            val seed = i + floor(phase).toInt() * count
            val rate = if (smoke) .055f else .10f
            val up = rows * span * rate * age
            val y = fireBase - fireHeight * (if (smoke) .70f else .20f) - up
            val x = CENTER + (random(seed, 62) - .5f) * fireWidth +
                sin(t * 1.4f + i) * (1f + age * 2f) + age * age * (if (smoke) 9f else 4f)
            val tone = ((1f - age) * 15f).roundToInt()
            val ch = if (smoke) '.' else if (i % 5 == 0) '+' else '.'
            mark(c, x, y, ch, if (smoke) haze[tone] else ember[tone])
        }
    }

    private fun drawSnow(c: Canvas, t: Float) {
        val count = (rows * 3).coerceIn(88, snowSpeed.size)
        for (i in 0 until count) {
            val depth = i % 10
            val wind = .020f + .0013f * depth
            val x = COLS * wrap(snowStartX[i] + t * wind + sin(t * .87f + i) * (.010f + depth * .001f))
            val y = rows * wrap(snowStartY[i] + t * snowSpeed[i])
            val lit = abs(x - CENTER) < fireWidth * 1.5f && abs(y - fireBase + 1f) < fireHeight * .85f
            val tint = if (lit) litSnow[7 + depth / 2] else flakes[4 + depth]
            mark(c, x, y, SNOW[if (depth < 5) depth % 3 else 3 + depth % 3], tint)
        }
    }

    private fun mark(c: Canvas, x: Float, y: Float, ch: Char, color: Int) {
        one[0] = ch
        letters.color = color
        c.drawText(one, 0, 1, x * CELL, y * LINE + baseline, letters)
    }

    private fun put(x: Int, y: Int, ch: Char, color: Int) {
        if (x !in 0 until COLS || y !in 0 until rows) return
        val i = y * COLS + x
        grid[i] = ch
        ink[i] = color
    }

    private fun ramp(a: Int, b: Int) = IntArray(16) { i ->
        fun channel(shift: Int): Int {
            val start = (a shr shift) and 255
            val end = (b shr shift) and 255
            return start + (end - start) * i / 15
        }
        Color.rgb(channel(16), channel(8), channel(0))
    }

    private fun wrap(value: Float) = value - floor(value)
    private fun rgb(value: Int) = value or (0xff shl 24)
    private fun random(x: Int, y: Int) = (hash(x, y) % 65536) / 65536f
    private fun hash(x: Int, y: Int): Int {
        var n = x * 1597334677 + y * 3812015801L.toInt()
        n = (n xor (n ushr 16)) * 0x45d9f3b
        return (n xor (n ushr 16)) and Int.MAX_VALUE
    }
}
