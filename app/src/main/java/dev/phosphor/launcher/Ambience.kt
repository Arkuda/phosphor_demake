package dev.phosphor.launcher

import dev.phosphor.launcher.TerminalUi.Companion.withAlpha
import kotlin.math.sin

private val rainGlyphs = "01ｱｲｳｴｵ:<>".map { it.toString() }

internal fun drawAmbience(u: TerminalUi, ambience: String?) {
    if (ambience == "off") return
    if (ambience == "rain") {
        for (i in 0..34) {
            val x = i * 137.7f % u.width
            val top = (u.time * (16 + i % 7 * 6) + i * 79.3f) % (u.height + 120) - 120
            for (j in 0..5) {
                val ch = rainGlyphs[(i + j * 3) % rainGlyphs.size]
                u.text(ch, x, top + j * 19, 14f / u.fontScale, withAlpha(u.ink.border, 20 + j * 6))
            }
        }
        return
    }
    for (i in 0..65) {
        val x = (i * 137.17f + if (ambience == "snow") sin(u.time + i) * 12 else 0f).mod(u.width)
        val y = when (ambience) {
            "embers" -> u.height - ((i * 73.1f + u.time * (10 + i % 6 * 3)) % u.height)
            "snow" -> (i * 73.1f + u.time * (12 + i % 5 * 3)) % u.height
            else -> i * 97.7f % u.height
        }
        val alpha = if (ambience == "stars") (55 + 45 * sin(u.time + i)).toInt() else 70
        u.dot(x, y, if (ambience == "snow") 1.6f else 1f, withAlpha(u.ink.border, alpha))
    }
}
