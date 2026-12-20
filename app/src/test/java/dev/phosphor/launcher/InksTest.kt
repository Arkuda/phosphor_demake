package dev.phosphor.launcher

import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

class InksTest {
    @Test
    fun secondaryLabelsMeetAaOnDefaultAndTintedSurfaces() {
        for (ink in Inks.all) {
            assertContrast(ink, "default", ink.bg)
            assertContrast(ink, "tinted", ink.faint)
        }
    }

    private fun assertContrast(ink: Ink, surface: String, background: Int) {
        val text = luminance(ink.dim) + 0.05
        val bg = luminance(background) + 0.05
        val ratio = max(text, bg) / min(text, bg)
        assertTrue("${ink.name} secondary labels on $surface: $ratio:1", ratio >= 4.5)
    }

    private fun luminance(color: Int): Double {
        fun channel(shift: Int): Double {
            val srgb = ((color ushr shift) and 0xff) / 255.0
            return if (srgb <= 0.04045) srgb / 12.92 else ((srgb + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
