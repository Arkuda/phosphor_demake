package com.asciibaker.player

import kotlin.math.min
import kotlin.math.roundToInt

/** Composites layer cell buffers into an ARGB_8888 row-major buffer using
 *  the stage 06 contract: (z, manifest order), integer source-over in
 *  sRGB888, glyph centered in the cell and clipped to it. Pure Kotlin:
 *  shared by the Android adapter and the desktop still test. */
object Compositor {
    fun compose(
        anim: AsciiAnim,
        metas: List<LayerMeta>,
        cellsOf: (LayerMeta) -> ByteArray?,
        raster: GlyphRaster,
        cellW: Int,
        cellH: Int,
        background: Int = 0xFF000000.toInt(),
        out: IntArray? = null,
    ): IntArray {
        val w = anim.canvasW * cellW
        val h = anim.canvasH * cellH
        val pixelCount = w * h
        val dst = out?.takeIf { it.size >= pixelCount } ?: IntArray(pixelCount)
        dst.fill(background, toIndex = pixelCount)
        for (i in metas.indices) {
            val meta = metas[i]
            val cells = cellsOf(meta) ?: continue
            val opacity = meta.opacity
            if (opacity <= 0.0) continue
            val ox = (meta.rect[0] * anim.canvasW).toInt() * cellW
            val oy = (meta.rect[1] * anim.canvasH).toInt() * cellH
            for (y in 0 until meta.height) {
                val py0 = oy + y * cellH
                if (py0 < 0 || py0 >= h) continue
                val py1 = min(py0 + cellH, h)
                for (x in 0 until meta.width) {
                    val px0 = ox + x * cellW
                    if (px0 < 0 || px0 >= w) continue
                    val px1 = min(px0 + cellW, w)
                    val off = (y * meta.width + x) * LayerStream.CELL
                    val glyphIdx = (cells[off].toInt() and 0xFF) or
                        ((cells[off + 1].toInt() and 0xFF) shl 8)
                    val r = cells[off + 2].toInt() and 0xFF
                    val g = cells[off + 3].toInt() and 0xFF
                    val b = cells[off + 4].toInt() and 0xFF
                    val ca = (cells[off + 5].toInt() and 0xFF) * opacity
                    if (ca <= 0.0) continue
                    if (glyphIdx >= anim.glyphs.size) continue
                    var mask = raster.mask(anim.glyphs[glyphIdx], cellW, cellH)
                    if (mask == null) mask = raster.mask(raster.fallbackGlyph, cellW, cellH)
                    if (mask == null) continue
                    for (yy in py0 until py1) {
                        val my = yy - py0
                        for (xx in px0 until px1) {
                            val m = mask[my * cellW + (xx - px0)]
                            if (m == 0) continue
                            val a = (m * ca / 255.0).roundToInt()
                            if (a <= 0) continue
                            val p = yy * w + xx
                            val d = dst[p]
                            val dr = (d ushr 16) and 0xFF
                            val dg = (d ushr 8) and 0xFF
                            val db = d and 0xFF
                            val nr = (r * a + dr * (255 - a) + 127) / 255
                            val ng = (g * a + dg * (255 - a) + 127) / 255
                            val nb = (b * a + db * (255 - a) + 127) / 255
                            dst[p] = (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
                        }
                    }
                }
            }
        }
        return dst
    }
}