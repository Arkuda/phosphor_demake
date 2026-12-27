package dev.phosphor.launcher

import android.animation.ValueAnimator
import android.content.SharedPreferences
import dev.phosphor.launcher.TerminalUi.Companion.withAlpha
import kotlin.math.sin

internal object WinterAtmosphere {
    fun active(ink: Ink) = when (ink.name) {
        "polar_night", "soviet_winter", "fir_tree", "midnight_eve" -> true
        else -> false
    }

    fun controls(ink: Ink) = listOf(
        "winterSnow" to R.string.value_snow,
        "winterFrost" to if (ink.name == "midnight_eve") R.string.menus_carpet else R.string.menus_frost,
        "winterLight" to when (ink.name) {
            "polar_night" -> R.string.menus_aurora
            "soviet_winter" -> R.string.menus_lamps
            else -> R.string.menus_garland
        }
    )

    fun moves(ink: Ink, prefs: SharedPreferences): Boolean =
        active(ink) && ValueAnimator.areAnimatorsEnabled() &&
            (prefs.getInt("winterSnow", 2) > 0 ||
                (ink.name != "soviet_winter" && prefs.getInt("winterLight", 2) > 0))

    fun draw(u: TerminalUi, prefs: SharedPreferences, saver: Boolean) =
        draw(u, saver, prefs.getInt("winterLight", 2), prefs.getInt("winterFrost", 2), prefs.getInt("winterSnow", 2))

    fun draw(u: TerminalUi, saver: Boolean, light: Int, frost: Int, snow: Int) {
        val polar = u.ink.name == "polar_night"
        val time = if (saver || !ValueAnimator.areAnimatorsEnabled()) 0f else u.time
        if (u.ink.name == "midnight_eve") {
            room(u, time, light, frost, snow)
            return
        }
        when (u.ink.name) {
            "fir_tree" -> {
                tree(u, u.width - 64, u.height * .12f, time, light)
                if (light > 0) garland(u, time, light)
            }
            "polar_night" -> if (light > 0) aurora(u, time, light)
            else -> if (light > 0) lamps(u, light)
        }
        if (frost > 0) crystals(u, frost)
        val count = snow * (if (polar) 35 else 52) / (if (saver) 2 else 1)
        for (i in 0 until count) {
            val depth = i % 3
            val drift = if (polar) 3f else -24f
            val x = (137.29f * i + drift * (depth + 1) * time + 12 * sin(time * .65f + i)).mod(u.width + 16) - 8
            val y = (73.17f * i + time * (10 + 9 * depth)).mod(u.height + 16) - 8
            val color = withAlpha(u.ink.fg, 46 + depth * 22)
            if (depth == 0) u.dot(x, y, .9f, color)
            else u.text(if (depth == 2) "*" else "+", x, y, (6f + depth * 3) / u.fontScale, color)
        }
    }

    private val bulbs = intArrayOf(0xfffc5046.toInt(), 0xffffce58.toInt(), 0xff62e8bd.toInt(),
        0xffffa239.toInt(), 0xff93baff.toInt())

    private fun bulb(u: TerminalUi, x: Float, y: Float, i: Int, time: Float, level: Int) {
        val color = bulbs[i % bulbs.size]
        val power = (level * (46 + 18 * sin(time * 1.7f + i * 2.4f))).toInt()
        u.dot(x, y, 10f, withAlpha(color, power / 8))
        u.dot(x, y, 5f, withAlpha(color, power / 4))
        u.rect(x - 1.5f, y - 2, 3f, 4f, withAlpha(color, power))
        u.dot(x, y, 1f, withAlpha(u.ink.bright, power))
    }

    private fun garland(u: TerminalUi, time: Float, level: Int) {
        var last = 33f
        for (i in 0..30) {
            val x = u.width * i / 30
            val t = (i % 10) / 10f
            val y = 33 + 100 * t * (1 - t)
            if (i > 0) u.line(x - u.width / 30, last, x, y, withAlpha(u.ink.dim, level * 24))
            bulb(u, x, y + 3, i, time, level)
            last = y
        }
    }

    private fun tree(u: TerminalUi, x: Float, top: Float, time: Float, light: Int) {
        val green = 0xff339363.toInt()
        u.rect(x - 4, top + 161, 8f, 20f, withAlpha(u.ink.dim, 54))
        for (tier in 0..4) {
            val y = top + tier * 29
            val radius = 23 + tier * 11f
            for (row in 0..11) {
                val span = radius * (row + 1) / 12
                u.rect(x - span, y + row * 4, span * 2, 4f, withAlpha(green, 24 + row * 3))
            }
            if (light > 0) for (j in 0..tier + 2) {
                val t = 2f * j / (tier + 2) - 1
                bulb(u, x + radius * .62f * t, y + 40 - 10 * t * t, tier * 7 + j, time, light)
            }
        }
        u.dot(x, top, 19f, withAlpha(bulbs[0], light * 12))
        u.text("★", x - 11, top - 12, 24f / u.fontScale, withAlpha(bulbs[0], 95 + light * 40))
    }

    private fun room(u: TerminalUi, time: Float, light: Int, weave: Int, snow: Int) {
        val y = u.height * .11f
        val x = u.width - 168
        val frame = withAlpha(u.ink.dim, 60)
        u.rect(x, y, 128f, 160f, withAlpha(0xff81b5da.toInt(), 39))
        for (i in 0 until snow * 12) {
            u.dot(x + 4 + (i * 43.7f + 3 * sin(time + i)).mod(120f),
                y + 3 + (i * 71f + time * (8 + i % 9)).mod(154f), 1.2f, withAlpha(u.ink.bright, 90))
        }
        for (i in 0..2) u.rect(x + i * 64 - 2, y, 4f, 160f, frame)
        u.rect(x, y + 46, 128f, 4f, frame)
        u.rect(x - 9, y + 160, 146f, 6f, frame)
        for (i in 0..6) {
            u.rect(x - 20 + i * 4, y - 7, 4f, 175f, withAlpha(0xffa53824.toInt(), 60 + i % 2 * 40))
            u.rect(x + 120 + i * 4, y - 7, 4f, 175f, withAlpha(0xffa53824.toInt(), 60 + i % 2 * 40))
        }
        for (i in 1..8) u.dot(76f, y + 110, i * 16f, withAlpha(u.ink.accent, light * 3))
        tree(u, 76f, y + 9, time, light)
        if (weave == 0) return
        val thread = withAlpha(u.ink.accent, weave * 35)
        for (side in 0..1) {
            val edge = if (side == 0) 9f else u.width - 9
            u.rect(edge - 9, 30f, 18f, u.height - 30, withAlpha(0xffac2019.toInt(), weave * 28))
            for (i in 0 until ((u.height - 30) / 28).toInt()) {
                val cy = 44f + i * 28
                for (j in -3..3) {
                    val dx = (3 - kotlin.math.abs(j)) * 2f
                    u.rect(edge - dx - 1, cy + j * 3, 2f, 3f, thread)
                    if (dx > 0) u.rect(edge + dx - 1, cy + j * 3, 2f, 3f, thread)
                }
                u.dot(edge, cy + 1, 2f, thread)
            }
        }
    }

    private fun aurora(u: TerminalUi, time: Float, level: Int) {
        val phase = time * .24f
        for (i in 0..107) {
            val x = i * 5f
            val wave = sin(phase + i * .073f)
            val bottom = u.height * (.19f + .065f * wave + .018f * sin(i * .15f - phase))
            val length = u.height * (.085f + .022f * sin(i * .37f + phase))
            for (j in 0..5) {
                val y = bottom - j * length / 6
                val tint = if (j < 4) u.ink.accent else 0xff918aff.toInt()
                u.rect(x, y - length / 6, 4f, length / 6, withAlpha(tint, level * (17 - 3 * j)))
            }
        }
    }

    private fun lamps(u: TerminalUi, level: Int) {
        val y = u.height * .17f
        for (side in 0..1) {
            val x = if (side == 0) 38f else u.width - 38f
            val post = if (side == 0) 8f else u.width - 8f
            val metal = withAlpha(u.ink.dim, 26 * level)
            u.line(post, y + 100, post, y - 10, metal, 2f)
            u.line(post, y - 10, x, y - 10, metal, 2f)
            u.line(x, y - 10, x, y, metal)
            for (i in 0..15) {
                val radius = 7 + i * 3f
                u.rect(x - radius, y + i * 6f, radius * 2, 6f, withAlpha(u.ink.accent, (16 - i) * level))
            }
            for (i in 1..6) u.dot(x, y, i * 5f, withAlpha(u.ink.accent, 7 * level))
            u.rect(x - 7, y, 14f, 3f, withAlpha(u.ink.bright, 72 * level))
        }
    }

    private fun crystals(u: TerminalUi, level: Int) {
        val color = withAlpha(u.ink.dim, 31 * level)
        for (corner in 0..3) {
            val left = corner % 2 == 0
            val top = corner < 2
            val x = if (left) 3f else u.width - 3f
            val y = if (top) 33f else u.height - 4f
            val dx = if (left) 1f else -1f
            val dy = if (top) 1f else -1f
            for (i in 0 until level * 4) {
                val start = y + dy * i * 7f
                val span = 6f + (i * 13 + corner * 5) % 17
                u.line(x, start, x + dx * span, start + dy * span, color)
                val mid = x + dx * span * .55f
                val branch = start + dy * span * .55f
                u.line(mid, branch, mid, branch + dy * 6, color)
                u.line(mid, branch, mid + dx * 6, branch, color)
            }
        }
    }
}
