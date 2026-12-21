package dev.phosphor.launcher

import android.animation.ValueAnimator
import android.content.SharedPreferences
import dev.phosphor.launcher.TerminalUi.Companion.withAlpha
import kotlin.math.sin

internal object WinterAtmosphere {
    fun active(ink: Ink) = ink.name == "polar_night" || ink.name == "soviet_winter"

    fun moves(ink: Ink, prefs: SharedPreferences): Boolean =
        active(ink) && ValueAnimator.areAnimatorsEnabled() &&
            (prefs.getInt("winterSnow", 2) > 0 ||
                (ink.name == "polar_night" && prefs.getInt("winterLight", 2) > 0))

    fun draw(u: TerminalUi, prefs: SharedPreferences, saver: Boolean) {
        val polar = u.ink.name == "polar_night"
        val time = if (saver || !ValueAnimator.areAnimatorsEnabled()) 0f else u.time
        val light = prefs.getInt("winterLight", 2)
        if (light > 0) {
            if (polar) aurora(u, time, light) else lamps(u, light)
        }
        val frost = prefs.getInt("winterFrost", 2)
        if (frost > 0) crystals(u, frost)
        val snow = prefs.getInt("winterSnow", 2)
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
