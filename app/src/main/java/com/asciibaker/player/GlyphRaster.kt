package com.asciibaker.player

/** Glyph alpha masks per cell size. [mask] returns null when the font has
 *  no coverage; the compositor then retries with [fallbackGlyph].
 *
 *  Pure Kotlin: the Android adapter supplies a Typeface-based
 *  implementation, the desktop tests an AWT one. */
interface GlyphRaster {
    val fallbackGlyph: String
    fun mask(glyph: String, cellW: Int, cellH: Int): IntArray?
}