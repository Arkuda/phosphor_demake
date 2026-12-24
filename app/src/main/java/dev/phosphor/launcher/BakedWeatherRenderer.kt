package dev.phosphor.launcher

import android.content.res.AssetManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import com.asciibaker.player.AsciiAnim
import com.asciibaker.player.AsciiPlayer
import com.asciibaker.player.Compositor
import com.asciibaker.player.GlyphRaster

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
    private const val CELL_H = 6

    private val scenes = HashMap<String, Scene>()
    private val dst = RectF()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private var pixels = IntArray(0)
    private var assetManager: AssetManager? = null

    private class Scene(val player: AsciiPlayer) {
        val bitmap: Bitmap = Bitmap.createBitmap(
            player.anim.canvasW * CELL_W, player.anim.canvasH * CELL_H, Bitmap.Config.ARGB_8888
        )
        val cellsOf = player::cells
        var renderedVersion = -1L
    }

    fun draw(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, weather: WeatherState?, style: WeatherArtStyle) {
        if (w <= 0f || h <= 0f) return
        val station = style == WeatherArtStyle.WINTER_STATION
        val state = if (station) "winter-station" else stateFor(weather)
        val scene = sceneFor(state) ?: return
        val player = scene.player
        val metas = try {
            player.update()
        } catch (e: Exception) {
            android.util.Log.e("BakedWeather", "update failed for $state", e)
            return
        }
        if (metas.isEmpty()) return
        val bmp = scene.bitmap
        val version = player.frameVersion
        if (scene.renderedVersion != version) {
            val bmpW = bmp.width
            val bmpH = bmp.height
            val needed = bmpW * bmpH
            if (pixels.size < needed) pixels = IntArray(needed)
            Compositor.compose(player.anim, metas, scene.cellsOf, MonoRaster, CELL_W, CELL_H, out = pixels)
            bmp.setPixels(pixels, 0, bmpW, 0, 0, bmpW, bmpH)
            scene.renderedVersion = version
        }
        // Keep the entire panoramic railway visible even on the portrait weather page.
        val scale = if (station) minOf(w / bmp.width, h / bmp.height) else maxOf(w / bmp.width, h / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = x + (w - dw) / 2f
        val top = y + (h - dh) / 2f
        dst.set(left, top, left + dw, top + dh)
        u.weatherRasterBounds = RectF(maxOf(x, dst.left), maxOf(y, dst.top),
            minOf(x + w, dst.right), minOf(y + h, dst.bottom))
        val save = u.canvas.save()
        u.canvas.clipRect(x, y, x + w, y + h)
        if (station) u.canvas.drawColor(Color.BLACK)
        u.canvas.drawBitmap(bmp, null, dst, paint)
        u.canvas.restoreToCount(save)
    }

    private fun sceneFor(state: String): Scene? {
        scenes[state]?.let { return it }
        val assets = assetManager ?: return null
        val anim = try {
            // Close only the stream, not the host AssetManager.
            val bytes = assets.open("weather_anim/$state.asciianim").use { it.readBytes() }
            AsciiAnim.open(bytes)
        } catch (e: Exception) {
            android.util.Log.e("BakedWeather", "cannot open weather_anim/$state.asciianim", e)
            return null
        }
        val player = AsciiPlayer(anim).apply {
            setComposition(null)
            play()
        }
        return Scene(player).also { scenes[state] = it }
    }

    /** Installed by the launcher host at startup; without it baked art is skipped. */
    fun init(assetManager: AssetManager) {
        this.assetManager = assetManager
    }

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
    // Weather composition always uses one cell size, so the manifest glyph is the key.
    private val cache = HashMap<String, IntArray?>()

    override fun mask(glyph: String, cellW: Int, cellH: Int): IntArray? {
        val cached = cache[glyph]
        if (cached != null || cache.containsKey(glyph)) return cached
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
        val bmp = Bitmap.createBitmap(cellW, cellH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val dx = maxOf(0f, (cellW - paint.measureText(glyph)) / 2f)
        // Keep the glyph's natural size unless its ink would exceed the row.
        val bounds = Rect()
        paint.getTextBounds(glyph, 0, glyph.length, bounds)
        val glyphTop = bounds.top
        val glyphBottom = bounds.bottom
        val glyphHeight = bounds.height()
        if (glyph != "#" && glyph != "%" && glyph != "@") {
            paint.getTextBounds(fallbackGlyph, 0, fallbackGlyph.length, bounds)
        }
        val rasterHeight = maxOf(bounds.height(), glyphHeight)
        val glyphBaseline = (-bounds.top).coerceIn(-glyphTop, rasterHeight - glyphBottom)
        val scaleY = minOf(1f, cellH.toFloat() / rasterHeight)
        canvas.translate(0f, (cellH - rasterHeight * scaleY) / 2f)
        canvas.scale(1f, scaleY)
        canvas.drawText(glyph, dx, glyphBaseline.toFloat(), paint)
        val pixels = IntArray(cellW * cellH)
        bmp.getPixels(pixels, 0, cellW, 0, 0, cellW, cellH)
        bmp.recycle()
        var coverage = 0
        for (i in pixels.indices) {
            val m = pixels[i] ushr 24
            pixels[i] = m
            coverage += m
        }
        val result = if (coverage == 0 && glyph != " ") null else pixels
        cache[glyph] = result
        return result
    }
}