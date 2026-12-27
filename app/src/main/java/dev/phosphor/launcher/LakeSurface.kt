package dev.phosphor.launcher

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Cell coordinates shared by the shore mask, reflected skyline and moving glyphs. */
internal class LakeSurface(frozen: Boolean, wind: Float) {
    val rows = if (frozen) 67..82 else 60..89
    private val west = IntArray(rows.count())
    private val east = IntArray(rows.count())
    private val speed = (if (wind < 0f) -1 else 1) * (1.55f + abs(wind) * .48f)
    val swell = .38f + abs(wind) * .075f

    init {
        for (row in rows) {
            val i = row - rows.first
            // Leave a spring-fed channel open under the moored boat, even in winter.
            if (frozen) {
                val dy = (row - 74.5f) / 8.2f
                val radius = (23f * sqrt(1f - dy * dy)).roundToInt()
                west[i] = 200 - radius + row % 3
                east[i] = min(shoreEdge(row), 200 + radius - row % 2)
            } else {
                east[i] = shoreEdge(row)
                west[i] = 402 - east[i]
            }
        }
    }

    private fun shoreEdge(row: Int) = 246 - ((row - 60) * 45 + 51) / 52
    fun left(row: Int) = west[row - rows.first]
    fun right(row: Int) = east[row - rows.first]
    fun open(x: Int, row: Int) = row in rows && x in left(row)..right(row)
    fun drift(t: Float, y: Int) = t * speed * (1f + (y - 60) * .026f)
    fun ripple(t: Float, y: Int): Float {
        val phase = drift(t, y) * .85f
        return swell * (sin(phase + y * .92f) + .55f * sin(y * 2.4f - phase * .6f))
    }
}
