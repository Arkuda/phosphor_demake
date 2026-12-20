package dev.phosphor.launcher

import kotlin.math.*

/** Animated eye-candy pages: a spinning torus, a fire simulation, Conway's life
 *  and streaming pipes. Each frame is cheap: the simulations advance only on a
 *  throttle, while the rendering is frame-rate driven. */
class EyeCandy {
    private val FIRE_COLS = 26
    private val FIRE_ROWS = 20
    private val fireGrid = FloatArray(FIRE_COLS * FIRE_ROWS)
    private var fireNext = 0f

    private val LIFE_COLS = 25
    private val LIFE_ROWS = 25
    private val lifeGrid = BooleanArray(LIFE_COLS * LIFE_ROWS)
    private var lifeNext = 0f
    private var lifeSeeded = false

    private val random = java.util.Random()

    fun draw(page: String, u: TerminalUi, x: Float, y: Float, w: Float, h: Float) {
        when (page) {
            "donut" -> donut(u, x, y, w, h, u.time)
            "fire" -> fire(u, x, y, w, h, u.time)
            "life" -> life(u, x, y, w, h, u.time)
            "pipes" -> pipes(u, x, y, w, h, u.time)
        }
    }

    /** Rotating torus via per-cell ray marching against a torus field. */
    private fun donut(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, t: Float) {
        val cols = 36
        val rows = 20
        val cw = w / cols
        val ch = h / rows
        val angle = t * 0.85f
        val tilt = t * 0.55f
        val cosY = cos(angle); val sinY = sin(angle)
        val cosX = cos(tilt); val sinX = sin(tilt)
        val glyphs = " .:-=+*#%@"
        for (i in 0 until rows) {
            for (j in 0 until cols) {
                val nx = (j + 0.5f) / cols * 2f - 1f
                val ny = (0.5f - (i + 0.5f) / rows) * 2f
                val gx = nx * 1.55f
                val gy = ny * 1.55f
                val gz = 3.1f
                var hit = -1f
                for (s in 1..26) {
                    val f = s / 26f
                    val wx = gx * f
                    val wy = gy * f
                    val wz = gz * (1f - f)
                    val rx = wx * cosY - wz * sinY
                    val rz = wx * sinY + wz * cosY
                    val dy = wy * cosX - rz * sinX
                    val dz = wy * sinX + rz * cosX
                    val rr = sqrt(rx * rx + dz * dz)
                    val d = sqrt((rr - 1.12f) * (rr - 1.12f) + dy * dy) - 0.46f
                    if (d <= 0.05f) { hit = (1f - d / 0.05f).coerceIn(0f, 1f); break }
                }
                if (hit <= 0f) continue
                val idx = (hit * 9f).toInt().coerceIn(0, glyphs.length - 1)
                val shade = idx / 9f
                val color = when {
                    shade > 0.72f -> u.ink.bright
                    shade > 0.45f -> u.ink.accent
                    shade > 0.2f -> u.ink.fg
                    else -> u.ink.border
                }
                u.text(glyphs[idx].toString(), x + (j + 0.5f) * cw - cw * 0.42f, y + (i + 0.5f) * ch - ch * 0.32f, 34f, color)
            }
        }
    }

    /** Classic cellular fire: hot bottom row, each cell fed by the row beneath it. */
    private fun fire(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, t: Float) {
        if (t >= fireNext) {
            fireNext = t + 0.09f
            stepFire(u.time)
        }
        val cw = w / FIRE_COLS
        val ch = h / FIRE_ROWS
        val glyphs = " .:-=+*#%@"
        for (r in 0 until FIRE_ROWS) {
            for (c in 0 until FIRE_COLS) {
                val v = fireGrid[r * FIRE_COLS + c]
                if (v <= 0.025f) continue
                val idx = (v * (glyphs.length - 1)).toInt().coerceIn(0, glyphs.length - 1)
                val color = when {
                    idx >= 8 -> u.ink.bright
                    idx >= 6 -> u.ink.accent
                    idx >= 4 -> u.ink.fg
                    else -> u.ink.border
                }
                val alpha = (60 + v * 195).toInt().coerceIn(0, 255)
                u.text(glyphs[idx].toString(), x + (c + 0.5f) * cw - cw * 0.36f, y + (r + 0.5f) * ch - ch * 0.30f, 44f, TerminalUi.withAlpha(color, alpha))
            }
        }
    }

    private fun stepFire(t: Float) {
        val next = FloatArray(FIRE_COLS * FIRE_ROWS)
        for (c in 0 until FIRE_COLS) {
            val heat = 0.75f + random.nextFloat() * 0.25f
            next[(FIRE_ROWS - 1) * FIRE_COLS + c] = heat
        }
        for (r in FIRE_ROWS - 2 downTo 0) {
            for (c in 0 until FIRE_COLS) {
                val left = if (c == 0) FIRE_COLS - 1 else c - 1
                val right = (c + 1) % FIRE_COLS
                val below = (r + 1) * FIRE_COLS
                val cell = (fireGrid[below + left] + fireGrid[below + c] + fireGrid[below + right]) / 3f
                next[r * FIRE_COLS + c] = max(0f, cell - random.nextFloat() * 0.11f)
            }
        }
        for (i in next.indices) fireGrid[i] = next[i]
    }

    /** Conway's life on 25x25 cells. */
    private fun life(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, t: Float) {
        if (!lifeSeeded) seedLife()
        if (t >= lifeNext) {
            lifeNext = t + 0.14f
            stepLife()
        }
        val cw = w / LIFE_COLS
        val ch = h / LIFE_ROWS
        for (r in 0 until LIFE_ROWS) {
            for (c in 0 until LIFE_COLS) {
                if (!lifeGrid[r * LIFE_COLS + c]) continue
                u.rect(x + c * cw + cw * 0.18f, y + r * ch + ch * 0.18f, cw * 0.64f, ch * 0.64f, u.ink.accent)
            }
        }
    }

    private fun seedLife() {
        for (i in lifeGrid.indices) lifeGrid[i] = random.nextFloat() < 0.26f
        lifeSeeded = true
    }

    private fun stepLife() {
        val next = BooleanArray(LIFE_COLS * LIFE_ROWS)
        for (r in 0 until LIFE_ROWS) {
            for (c in 0 until LIFE_COLS) {
                var neighbors = 0
                for (dr in -1..1) for (dc in -1..1) {
                    if (dr == 0 && dc == 0) continue
                    val rr = r + dr; val cc = c + dc
                    if (rr in 0 until LIFE_ROWS && cc in 0 until LIFE_COLS && lifeGrid[rr * LIFE_COLS + cc]) neighbors++
                }
                val alive = lifeGrid[r * LIFE_COLS + c]
                next[r * LIFE_COLS + c] = when {
                    alive && (neighbors == 2 || neighbors == 3) -> true
                    !alive && neighbors == 3 -> true
                    else -> false
                }
            }
        }
        lifeGrid.copyInto(next)
        // keep the maze alive: restart if it dies
        val live = lifeGrid.count { it }
        if (live < 6) seedLife()
    }

    /** Streaming data in pipes: two rails per column, a bright pulse and a fading tail. */
    private fun pipes(u: TerminalUi, x: Float, y: Float, w: Float, h: Float, t: Float) {
        val cols = 9
        val gap = w / cols
        val pipeW = gap * 0.42f
        for (i in 0 until cols) {
            val left = x + i * gap + (gap - pipeW) / 2
            u.line(left, y, left, y + h, stroke=1.4f)
            u.line(left + pipeW, y, left + pipeW, y + h, stroke=1.4f)
            val speed = 0.32f + (i % 7) * 0.14f
            val phase = i * 0.37f
            val progress = ((t * speed + phase) % 1f)
            val pulseY = y + progress * h
            val inner = left + 2f
            val tailLen = 6 + i % 3
            for (k in 0 until tailLen) {
                val ty = pulseY - 30f - k * 26f
                if (ty < y) continue
                val alpha = (150 - k * 20).coerceIn(0, 255)
                u.dot(inner + pipeW / 2f, ty, 2.4f - k * 0.28f, TerminalUi.withAlpha(u.ink.fg, alpha))
            }
            // the main pulse
            u.dot(inner + pipeW / 2f, pulseY, 4.6f, TerminalUi.withAlpha(u.ink.bright, 70))
            u.dot(inner + pipeW / 2f, pulseY, 3.0f, u.ink.bright)
            // faint static dots along the pipe
            for (k in 0 until 6) {
                val sy = y + (k * h / 6f + t * 8f % (h / 6f)) % h
                u.dot(inner + pipeW / 2f, sy, 1f, TerminalUi.withAlpha(u.ink.border, 40))
            }
        }
    }
}
