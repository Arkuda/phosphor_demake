package com.asciibaker.player

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class AsciiPlayerTest {
    @Test
    fun frameVersionTracksDecodedCellsAcrossBoundaryAndLoop() {
        val clock = object : Clock {
            var time = 0L
            override fun nowNanos(): Long = time++
        }
        val player = AsciiPlayer(animation(), clock)
        player.setComposition(null)
        player.play() // Playback starts at 1 ns.

        // The next clock read is exactly on the frame boundary.
        clock.time = 500_000_000L
        val meta = player.update().single()
        val before = player.frameVersion
        assertEquals(17, player.cells(meta)!![2].toInt())

        player.update()
        val after = player.frameVersion
        assertEquals(34, player.cells(meta)!![2].toInt())
        assertNotEquals(before, after)

        player.update()
        assertEquals(after, player.frameVersion)

        clock.time = 1_000_000_001L
        player.update()
        assertEquals(17, player.cells(meta)!![2].toInt())
        assertNotEquals(after, player.frameVersion)
    }

    @Test
    fun playersSharingAnAnimationDoNotOverwriteEachOthersFrames() {
        val anim = animation()
        val first = AsciiPlayer(anim).apply { setComposition(null) }
        val second = AsciiPlayer(anim).apply { setComposition(null); seek(0.5) }
        val meta = first.update().single()
        second.update()

        assertEquals(17, first.cells(meta)!![2].toInt())
        assertEquals(34, second.cells(meta)!![2].toInt())
    }

    private fun animation(): AsciiAnim {
        val path = "layers/weather.bin"
        val stream = ByteBuffer.allocate(16 + 24 + 7 + 15).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("ASL1".toByteArray(Charsets.US_ASCII))
            putInt(1) // Width
            putInt(1) // Height
            putInt(2) // Frame count
            putLong(0)
            putLong(7)
            putLong(22)
            put(LayerStream.TYPE_KEY.toByte())
            put(byteArrayOf(0, 0, 17, 0, 0, -1))
            put(LayerStream.TYPE_DELTA.toByte())
            putInt(1) // One delta entry
            putInt(0) // First cell
            put(byteArrayOf(0, 0, 34, 0, 0, -1))
        }.array()
        return AsciiAnim.fromManifest(
            mapOf(
                "version" to 1,
                "canvas" to mapOf("width" to 1, "height" to 1),
                "glyphs" to listOf("#"),
                "layers" to listOf(
                    mapOf(
                        "id" to "weather", "path" to path, "width" to 1, "height" to 1,
                        "rect" to listOf(0, 0, 1, 1), "fpsNum" to 2, "frameCount" to 2,
                    )
                ),
            ),
            mapOf(path to stream),
        )
    }
}
