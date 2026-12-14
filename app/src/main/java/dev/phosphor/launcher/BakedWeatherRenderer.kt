package dev.phosphor.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.RectF
import com.asciibaker.player.AsciiAnim
import com.asciibaker.player.AsciiPlayer
import com.asciibaker.player.Compositor
import com.asciibaker.player.GlyphRaster
import com.asciibaker.player.layerFrameIndex

/**
 * Plays the baked .asciianim weather animations (ascii_baker output) as the
 * weather artwork. Each weather state maps to one packed animation; frames
 * are decoded + composited at a fixed low resolution and cached per frame
 * index, then scaled into the target rectangle. Compositing happens on the
 * calling (UI) thread only when the frame index changes (~12 fps), so the
 * steady-state draw is a single bitmap blit.
 */
object BakedWeatherRenderer {
    // Fixed composite resolution; independent of the target rect so the
    // frame cache is shared across views and sizes.
    private const val CELL_W = 4
    private const val CELL_H = 8

    private val anims = HashMap<String, AsciiAnim>()
    private val players = HashMap<String, AsciiPlayer>()
    private val raster = MonoRaster

    // One cached frame per state; recomposited when the frame index changes.
    private class Cache(var frameKey: String = "", var bitmap: Bitmap? = null)
    private val cache = HashMap<String, Cache>()

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, weather: WeatherState?) {
        if (w <= 0f || h <= 0f) return
        val state = stateFor(weather)
        val player = playerFor(state) ?: return
        val metas = try {
            player.update()
        } catch (e: Exception) {
            android.util.Log.e("BakedWeather", "update failed for $state", e)
            return
        }
        if (metas.isEmpty()) return
        val frameKey = metas.joinToString(",") { "${it.id}:${layerFrameIndex(it, player.elapsedNanos() / 1_000_000_000.0)}" }
        val slot = cache.getOrPut(state) { Cache() }
        if (slot.frameKey != frameKey || slot.bitmap == null) {
            val anim = player.anim
            val bmpW = anim.canvasW * CELL_W
            val bmpH = anim.canvasH * CELL_H
            val pixels = Compositor.compose(anim, metas, { m -> player.cells(m) }, raster, CELL_W, CELL_H, 0xFF000000.toInt())
            val old = slot.bitmap
            val bmp = Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888)
            bmp.setPixels(pixels, 0, bmpW, 0, 0, bmpW, bmpH)
            slot.frameKey = frameKey
            slot.bitmap = bmp
            old?.recycle()
        }
        val bmp = slot.bitmap ?: return
        // Cover-fill the target rectangle: scale up to cover both axes and clip the
        // overflow, so the scene always spans the whole viewport instead of letterboxing.
        val scale = maxOf(w / bmp.width, h / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val dst = RectF(x + (w - dw) / 2f, y + (h - dh) / 2f, x + (w - dw) / 2f + dw, y + (h - dh) / 2f + dh)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val save = u.canvas.save()
        u.canvas.clipRect(x, y, x + w, y + h)
        u.canvas.drawBitmap(bmp, null, dst, paint)
        u.canvas.restoreToCount(save)
    }

    private fun playerFor(state: String): AsciiPlayer? {
        players[state]?.let { return it }
        val anim = try {
            // Only the stream is closed: the host AssetManager must stay open for the
            // whole process, closing it breaks every later asset load.
            anims.getOrPut(state) {
                val bytes = activity_assets().open("weather_anim/$state.asciianim").use { it.readBytes() }
                AsciiAnim.open(bytes)
            }
        } catch (e: Exception) {
            android.util.Log.e("BakedWeather", "cannot open weather_anim/$state.asciianim", e)
            return null
        }
        return AsciiPlayer(anim).also { p ->
            // A fresh player has no layers: without a composition and
            // play(), update() stays empty forever and the rect stays black.
            p.setComposition(null)
            p.play()
            players[state] = p
        }
    }

    private var assetProvider: (() -> android.content.res.AssetManager)? = null

    /** Installed by the launcher host at startup; without it baked art is skipped. */
    fun init(assetManager: android.content.res.AssetManager) {
        assetProvider = { assetManager }
    }

    private fun activity_assets(): android.content.res.AssetManager =
        assetProvider?.invoke() ?: throw IllegalStateException("BakedWeatherRenderer not initialized")

    /** Weather state -> baked animation name. */
    private fun stateFor(weather: WeatherState?): String = when {
        weather == null -> "sun"
        !weather.isDay -> "night"
        weather.code in SNOW_CODES -> "snow"
        weather.code in RAIN_CODES -> "rain"
        weather.code in CLOUD_CODES -> "cloud"
        else -> "sun"
    }

    private val SNOW_CODES = setOf(71, 73, 75, 77, 85, 86)
    private val RAIN_CODES = setOf(51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82, 95, 96, 99)
    private val CLOUD_CODES = setOf(1, 2, 3, 45, 48)
}

/** System-monospace glyph masks, mirroring the ascii_baker Android raster
 *  (same cache and fallback contract) without a bundled font asset. */
private object MonoRaster : GlyphRaster {
    override val fallbackGlyph: String = "#"
    private val tf = Typeface.MONOSPACE
    private val cache = HashMap<String, IntArray?>()

    override fun mask(glyph: String, cellW: Int, cellH: Int): IntArray? {
        val key = "$glyph@${cellW}x${cellH}"
        cache[key]?.let { return it }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = tf
            color = Color.WHITE
            textAlign = Paint.Align.LEFT
        }
        var size = maxOf(8, (cellH * 0.8).toInt())
        while (size > 6 &&
            (paint.measureText("M") > cellW ||
                paint.fontMetricsInt.let { it.descent - it.ascent } > cellH)) {
            size--
            paint.textSize = size.toFloat()
        }
        paint.textSize = size.toFloat()
        val fm = paint.fontMetricsInt
        val bmp = Bitmap.createBitmap(cellW, cellH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val dx = maxOf(0, (cellW - paint.measureText(glyph)).toInt() / 2)
        val dy = maxOf(0, (cellH - (fm.descent - fm.ascent)) / 2)
        canvas.drawText(glyph, dx.toFloat(), (dy - fm.ascent).toFloat(), paint)
        val pixels = IntArray(cellW * cellH)
        bmp.getPixels(pixels, 0, cellW, 0, 0, cellW, cellH)
        bmp.recycle()
        var any = false
        val out = IntArray(cellW * cellH)
        for (i in pixels.indices) {
            val m = (pixels[i] ushr 24) and 0xFF
            out[i] = m
            if (m != 0) any = true
        }
        val result = if (!any && glyph != " ") null else out
        cache[key] = result
        return result
    }
}