package com.asciibaker.player

/** KEY/DELTA frame stream reader. Byte layout is the stage 05 contract:
 *  magic "ASL1", u32 w, u32 h, u32 frameCount, (frameCount+1) u64 offsets
 *  relative to payload start; KEY = w*h cells (u16 glyph LE + r,g,b,a);
 *  DELTA = u32 count + count * (u32 index + 6-byte cell), strictly
 *  increasing. Each playback cursor reuses its own decode buffer.
 */
class LayerStream(val data: ByteArray, width: Int, height: Int, frameCount: Int) {
    val width: Int = width
    val height: Int = height
    val frameCount: Int = frameCount

    private val cellCount: Int = width * height
    private val payloadStart: Int
    private val offsets: LongArray
    private val defaultCursor by lazy { Cursor() }

    init {
        require(data.size >= 16) { "stream too short" }
        require(String(data, 0, 4, Charsets.US_ASCII) == MAGIC) { "bad stream magic" }
        val w = le32(4)
        val h = le32(8)
        val fc = le32(12)
        require(w == width && h == height && fc == frameCount) {
            "stream header $w x $h x $fc != manifest $width x $height x $frameCount"
        }
        val need = 16 + (fc + 1) * 8
        require(data.size >= need) { "offset table truncated" }
        offsets = LongArray(fc + 1) { le64(16 + it * 8) }
        payloadStart = need
        require(offsets[fc].toInt() + payloadStart == data.size) {
            "final offset ${offsets[fc]} != payload ${data.size - payloadStart}"
        }
    }

    fun frame(index: Int): ByteArray {
        defaultCursor.update(index)
        return checkNotNull(defaultCursor.cells)
    }

    internal inner class Cursor {
        private val buffer = ByteArray(cellCount * CELL)
        private var cachedIndex = -1

        val cells: ByteArray? get() = if (cachedIndex >= 0) buffer else null

        fun update(index: Int): Boolean {
            if (index < 0 || index >= frameCount) throw IndexError("frame $index outside 0..${frameCount - 1}")
            val previous = cachedIndex
            if (index == previous) return false
            // A malformed frame must not leave the partially written buffer marked valid.
            cachedIndex = -1
            if (previous >= 0 && index == previous + 1 && typeAt(index) == TYPE_DELTA) {
                applyDelta(index, buffer)
            } else {
                val k = nearestKey(index)
                readKey(k, buffer)
                for (i in k + 1..index) applyDelta(i, buffer)
            }
            cachedIndex = index
            return true
        }
    }

    fun snapshot(index: Int): ByteArray = frame(index).copyOf()

    private fun typeAt(index: Int): Int = data[payloadStart + offsets[index].toInt()].toInt()

    private val keyPositions: IntArray by lazy {
        val keys = ArrayList<Int>(frameCount / 8 + 2)
        for (i in 0 until frameCount) {
            if (typeAt(i) == TYPE_KEY) keys.add(i)
        }
        keys.toIntArray()
    }

    private fun nearestKey(index: Int): Int {
        var lo = 0
        var hi = keyPositions.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) / 2
            if (keyPositions[mid] <= index) {
                found = mid
                lo = mid + 1
            } else hi = mid - 1
        }
        require(found >= 0) { "layer has no KEY frame at or before $index" }
        return keyPositions[found]
    }

    private fun readKey(index: Int, buffer: ByteArray) {
        val start = payloadStart + offsets[index].toInt() + 1
        if (start + buffer.size > data.size) throw ValueError("KEY record truncated")
        System.arraycopy(data, start, buffer, 0, buffer.size)
    }

    private fun applyDelta(index: Int, buffer: ByteArray) {
        val start = payloadStart + offsets[index].toInt() + 1
        if (start + 4 > data.size) throw ValueError("DELTA header truncated")
        val count = le32At(start)
        var pos = start + 4
        var last = -1
        repeat(count) {
            if (pos + 4 + CELL > data.size) throw ValueError("DELTA entry truncated")
            val idx = le32At(pos)
            if (idx <= last || idx >= cellCount) {
                throw ValueError("delta index $idx not strictly increasing/valid")
            }
            last = idx
            System.arraycopy(data, pos + 4, buffer, idx * CELL, CELL)
            pos += 4 + CELL
        }
    }

    private fun le32(at: Int): Int = le32At(at)
    private fun le64(at: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (data[at + i].toLong() and 0xFF)
        return v
    }

    private fun le32At(at: Int): Int =
        (data[at].toInt() and 0xFF) or
            (data[at + 1].toInt() and 0xFF shl 8) or
            (data[at + 2].toInt() and 0xFF shl 16) or
            (data[at + 3].toInt() and 0xFF shl 24)

    companion object {
        const val MAGIC = "ASL1"
        const val TYPE_KEY = 0
        const val TYPE_DELTA = 1
        const val CELL = 6
    }
}

class IndexError(message: String) : Exception(message)