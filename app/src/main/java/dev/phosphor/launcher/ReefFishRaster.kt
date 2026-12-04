package dev.phosphor.launcher

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import kotlin.math.*

// Fish skin and cell rasterization adapted from SysAdminDoc/ascii-reef (see assets/ascii-reef/LICENSE).
private val profileS = floatArrayOf(0f, .02f, .06f, .12f, .20f, .30f, .42f, .55f, .68f, .80f, .90f, 1f)
private val profileH = floatArrayOf(0f, .074f, .124f, .168f, .206f, .236f, .248f, .236f, .194f, .132f, .086f, .070f)

internal fun reefHalfHeight(s: Float): Float {
    if (s <= 0f) return 0f
    if (s >= 1f) return profileH.last()
    var i = 1
    while (profileS[i] < s) i++
    return lerp(profileH[i - 1], profileH[i], (s - profileS[i - 1]) / (profileS[i] - profileS[i - 1]))
}

internal fun reefFog(z: Float): Float = (1f - (z - 4.7f) * .3f).coerceIn(.3f, 1f)

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
private fun ease(t: Float) = t * t * (3f - 2f * t)
private fun smooth(a: Float, b: Float, x: Float) = ease(((x - a) / (b - a)).coerceIn(0f, 1f))

private fun hash01(x: Int, y: Int): Float {
    var h = x * 0x85ebca6b.toInt() xor (y * 0xc2b2ae35.toInt())
    h = (h xor (h ushr 15)) * 0x2c1b3c6d
    h = (h xor (h ushr 12)) * 0x297a2d39
    return ((h xor (h ushr 15)) ushr 8) / 16777216f
}

internal fun reefNoise(x: Float, y: Float): Float {
    val ix = floor(x).toInt(); val iy = floor(y).toInt()
    val u = ease(x - ix); val v = ease(y - iy)
    return lerp(lerp(hash01(ix, iy), hash01(ix + 1, iy), u), lerp(hash01(ix, iy + 1), hash01(ix + 1, iy + 1), u), v)
}

internal class ReefFishRaster {
    private companion object {
        const val EMPTY: Byte = 0
        const val DIRECT: Byte = 1
        const val BODY: Byte = 2
        const val RAMP = "-=+#@&%8BQ$"
        const val DARK = 0x685094
        const val GLOW = 0x68ff9c4a
    }

    var cx = 0f; private set
    var cy = 0f; private set
    var focal = 0f; private set
    var aspect = 0f; private set
    var eyeX = 0f; private set
    var eyeY = 0f; private set
    var halfWidth = 0f; private set
    var top = 0f; private set
    private var columns = 0
    private var rows = 0
    private var cellW = 0f
    private var cellH = 0f
    private var gridW = 0f
    private var gridH = 0f
    private var left = 0f
    private var upper = 0f
    private var baseline = 0f
    private var depth = FloatArray(0)
    private var material = ByteArray(0)
    private var along = FloatArray(0)
    private var height = FloatArray(0)
    private var light = FloatArray(0)
    private var glyph = CharArray(0)
    private var color = IntArray(0)
    private var minCol = 0
    private var maxCol = -1
    private var minRow = 0
    private var maxRow = -1
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { typeface = Typeface.MONOSPACE }

    fun begin(left: Float, top: Float, width: Float, height: Float, time: Float) {
        this.left = left
        upper = top
        val cols = ceil(width / 4.4f).toInt().coerceAtLeast(1)
        val lines = ceil(height / 8.2f).toInt().coerceAtLeast(1)
        if (width != gridW || height != gridH) {
            gridW = width; gridH = height
            columns = cols; rows = lines
            cellW = width / cols; cellH = height / lines
            paint.textSize = cellH
            paint.textSize *= cellW / paint.measureText("M")
            baseline = (cellH - paint.ascent() - paint.descent()) * .5f
        }
        val count = cols * lines
        if (depth.size < count) {
            depth = FloatArray(count); material = ByteArray(count)
            along = FloatArray(count); this.height = FloatArray(count); light = FloatArray(count)
            glyph = CharArray(count); color = IntArray(count)
        }
        depth.fill(Float.POSITIVE_INFINITY, 0, count)
        material.fill(EMPTY, 0, count)
        minCol = cols; maxCol = -1; minRow = lines; maxRow = -1
        val worldH = max(2.15f, 3.2f * height / width)
        aspect = cellH / cellW
        focal = lines * 5.6f / worldH
        cx = cols * .5f
        cy = lines * .86f
        eyeX = .22f * sin(time * .045f)
        eyeY = .45f + .03f * sin(time * .037f)
        halfWidth = min(3.8f, worldH * width / height * .5f)
        this.top = min(3.6f, .45f + .86f * worldH)
    }

    fun projectX(x: Float, z: Float) = cx + (x - eyeX) * focal * aspect / max(5.6f - z, .05f)
    fun projectY(y: Float, z: Float) = cy - (y - eyeY) * focal / max(5.6f - z, .05f)
    fun canvasX(x: Float, z: Float) = left + projectX(x, z) * cellW
    fun canvasY(y: Float, z: Float) = upper + projectY(y, z) * cellH

    private fun cover(x: Int, y: Int) {
        minCol = min(minCol, x); maxCol = max(maxCol, x)
        minRow = min(minRow, y); maxRow = max(maxRow, y)
    }

    fun plot(x: Float, y: Float, z: Float, glyph: Char, color: Int) {
        if (x < 0f || y < 0f || x >= columns || y >= rows) return
        val col = x.toInt(); val row = y.toInt(); val i = row * columns + col
        if (z >= depth[i]) return
        depth[i] = z; material[i] = DIRECT
        this.glyph[i] = glyph; this.color[i] = color
        cover(col, row)
    }

    fun stroke(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float, color: Int) {
        val dx = bx - ax; val dy = by - ay
        val axd = abs(dx); val ayd = abs(dy)
        val n = ceil(max(axd, ayd)).toInt().coerceAtLeast(1)
        val mark = when {
            ayd < .42f * axd -> '-'
            axd < .42f * ayd -> '|'
            dx * dy < 0f -> '/'
            else -> '\\'
        }
        for (k in 0..n) {
            val t = k.toFloat() / n
            plot(ax + dx * t, ay + dy * t, lerp(az, bz, t), mark, color)
        }
    }

    fun triangle(a: Int, b: Int, c: Int, px: FloatArray, py: FloatArray, pz: FloatArray,
                 s: FloatArray, localY: FloatArray, light: FloatArray) {
        val x0 = px[a]; val x1 = px[b]; val x2 = px[c]
        val y0 = py[a]; val y1 = py[b]; val y2 = py[c]
        val area = (x1 - x0) * (y2 - y0) - (x2 - x0) * (y1 - y0)
        if (abs(area) <= 1e-5f) return
        val c0 = max(0, ceil(minOf(x0, x1, x2) - .5f).toInt())
        val c1 = min(columns - 1, floor(maxOf(x0, x1, x2) - .5f).toInt())
        val r0 = max(0, ceil(minOf(y0, y1, y2) - .5f).toInt())
        val r1 = min(rows - 1, floor(maxOf(y0, y1, y2) - .5f).toInt())
        if (c0 > c1 || r0 > r1) return
        val inv = 1f / area
        for (y in r0..r1) {
            val sy = y + .5f
            for (x in c0..c1) {
                val sx = x + .5f
                val wa = ((x1 - sx) * (y2 - sy) - (x2 - sx) * (y1 - sy)) * inv
                val wb = ((x2 - sx) * (y0 - sy) - (x0 - sx) * (y2 - sy)) * inv
                val wc = 1f - wa - wb
                if (wa < -1e-4f || wb < -1e-4f || wc < -1e-4f) continue
                val z = wa * pz[a] + wb * pz[b] + wc * pz[c]
                val i = y * columns + x
                if (z >= depth[i]) continue
                depth[i] = z; material[i] = BODY
                along[i] = wa * s[a] + wb * s[b] + wc * s[c]
                height[i] = wa * localY[a] + wb * localY[b] + wc * localY[c]
                this.light[i] = wa * light[a] + wb * light[b] + wc * light[c]
                cover(x, y)
            }
        }
    }

    private fun inside(x: Int, y: Int, z: Float): Int {
        if (x !in 0 until columns || y !in 0 until rows) return 1
        val i = y * columns + x
        return if (material[i] == BODY || depth[i] < z - .02f) 1 else 0
    }

    private fun rim(x: Int, y: Int, z: Float): Char {
        val l = inside(x - 1, y, z); val r = inside(x + 1, y, z)
        val u = inside(x, y - 1, z); val d = inside(x, y + 1, z)
        if (l != 0 && r != 0) {
            if (u == 0 && d == 0) return '\u0000'
            if (!(u == 0 && inside(x, y + 2, z) == 1 && inside(x, y + 3, z) == 1) &&
                !(d == 0 && inside(x, y - 2, z) == 1 && inside(x, y - 3, z) == 1)) return '\u0000'
        }
        val ul = inside(x - 1, y - 1, z); val ur = inside(x + 1, y - 1, z)
        val dl = inside(x - 1, y + 1, z); val dr = inside(x + 1, y + 1, z)
        val gx = ur + 2 * r + dr - ul - 2 * l - dl
        val gy = dl + 2 * d + dr - ul - 2 * u - ur
        return when {
            abs(gx) < .42f * abs(gy) -> if (gy > 0) '-' else '_'
            abs(gy) < .42f * abs(gx) -> if (gx > 0) '(' else ')'
            gx * gy > 0 -> '/'
            else -> '\\'
        }
    }

    private fun tint(rgb: Int, brightness: Float) = Color.rgb(
        (((rgb shr 16) and 255) * brightness).toInt().coerceIn(0, 255),
        (((rgb shr 8) and 255) * brightness).toInt().coerceIn(0, 255),
        ((rgb and 255) * brightness).toInt().coerceIn(0, 255),
    )

    private fun skin(i: Int, x: Int, y: Int) {
        val s = along[i]; val ly = height[i]; val l = light[i]
        val v = (ly / max(reefHalfHeight(s), .001f)).coerceIn(-1f, 1f)
        val ex = s - .09f; val ey = ly - .055f
        val eye = ex * ex + ey * ey
        val d1 = abs(s - (.222f - .03f * v)) - .046f
        val d2 = abs(s - (.535f - .045f * (1f - v * v))) - (.058f + .012f * v)
        val d3 = abs(s - .885f) - .03f
        val bar = minOf(d1, d2, d3)
        when {
            eye < .022f * .022f -> { glyph[i] = '@'; color[i] = 0xff4a407c.toInt() }
            eye < .044f * .044f -> { glyph[i] = '0'; color[i] = tint(0xffecaa, min(1f, .6f + .6f * l)) }
            s < .036f && abs(ly + .010f + .35f * s) < .010f -> { glyph[i] = '_'; color[i] = tint(DARK, .5f + .5f * l) }
            bar >= 0f && bar < .011f -> { glyph[i] = '|'; color[i] = tint(DARK, .45f + .5f * l) }
            else -> {
                val edge = if (l < .5f) rim(x, y, depth[i]) else '\u0000'
                val k = if (edge != '\u0000') .3f + .6f * l else .36f + .7f * l
                glyph[i] = if (edge != '\u0000') edge else RAMP[(l.pow(.85f) * RAMP.length).toInt().coerceIn(0, RAMP.lastIndex)]
                color[i] = if (bar < 0f) tint(0xfaf8f0, k) else {
                    val body = smooth(-1.4f, .2f, v)
                    val face = .8f * smooth(.17f, .02f, s)
                    Color.rgb(
                        (lerp(lerp(230f, 255f, body), 255f, face) * k).toInt().coerceAtMost(255),
                        (lerp(lerp(72f, 126f, body), 172f, face) * k).toInt().coerceAtMost(255),
                        (lerp(lerp(20f, 26f, body), 62f, face) * k).toInt().coerceAtMost(255),
                    )
                }
            }
        }
    }

    fun draw(canvas: Canvas) {
        if (minCol > maxCol) return
        // The reef shows through unoccupied cells, not through the gaps in a fish glyph.
        paint.color = Color.BLACK
        for (y in minRow..maxRow) {
            val base = y * columns
            val top = upper + y * cellH
            val bottom = upper + (y + 1) * cellH
            var x = minCol
            while (x <= maxCol) {
                if (material[base + x] == EMPTY) { x++; continue }
                val start = x
                while (x <= maxCol && material[base + x] != EMPTY) x++
                canvas.drawRect(left + start * cellW, top, left + x * cellW, bottom, paint)
            }
        }
        paint.setShadowLayer(cellW * 1.8f, 0f, 0f, GLOW)
        for (y in minRow..maxRow) {
            val base = y * columns
            for (x in minCol..maxCol) if (material[base + x] == BODY) skin(base + x, x, y)
            var x = minCol
            while (x <= maxCol) {
                if (material[base + x] == EMPTY) { x++; continue }
                val ink = color[base + x]; val first = x++
                while (x <= maxCol && material[base + x] != EMPTY && color[base + x] == ink) x++
                paint.color = ink
                canvas.drawText(glyph, base + first, x - first, left + first * cellW, upper + y * cellH + baseline, paint)
            }
        }
        paint.clearShadowLayer()
    }
}
