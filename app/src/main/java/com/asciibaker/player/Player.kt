package com.asciibaker.player

import kotlin.math.floor

/** Monotonic time source; injectable for tests. Elapsed playback time is
 *  computed by differences of nowNanos(), so it survives Long wrap of the
 *  underlying clock as long as single pauses stay under ~292 years. */
interface Clock {
    fun nowNanos(): Long
}

object SystemClock : Clock {
    override fun nowNanos(): Long = System.nanoTime()
}

class FakeClock(start: Long = 0L) : Clock {
    var now: Long = start
        private set

    override fun nowNanos(): Long = now

    fun advance(millis: Long) {
        now += millis * 1_000_000L
    }
}

fun layerFrameIndex(meta: LayerMeta, tSeconds: Double): Int {
    if (tSeconds < 0 || meta.frameCount == 1) return 0
    val fps = meta.fpsNum.toDouble() / meta.fpsDen.toDouble()
    val i = floor(tSeconds * fps).toLong()
    return if (meta.loop) ((i % meta.frameCount) + meta.frameCount).toInt() % meta.frameCount
    else minOf(i, (meta.frameCount - 1).toLong()).toInt()
}

/** Inline playback controller; call [update] and consume its decoded cells
 *  on the same thread. Overdue frames are skipped by seeking, and unchanged
 *  layers keep their decoded cells. */
class AsciiPlayer(val anim: AsciiAnim, val clock: Clock = SystemClock) {
    private var metas: List<LayerMeta> = emptyList()
    private var generation = 0
    private var playing = false
    private var pausedNanos = 0L
    private var segmentStartNanos = 0L
    private var cursors: Map<String, LayerStream.Cursor> = emptyMap()

    /** Changes when the decoded cells or active composition change. */
    var frameVersion: Long = 0L
        private set

    val composition: String? get() = currentComposition
    private var currentComposition: String? = null

    fun setComposition(id: String?) {
        generation++
        metas = anim.activeMeta(id)
        cursors = metas.associate { it.id to anim.layer(it.id).Cursor() }
        frameVersion++
        currentComposition = id
        pausedNanos = 0L
        segmentStartNanos = clock.nowNanos()
    }

    fun play() {
        if (!playing) {
            playing = true
            segmentStartNanos = clock.nowNanos()
        }
    }

    fun pause() {
        if (playing) {
            pausedNanos = elapsedNanos()
            playing = false
        }
    }

    fun isPlaying(): Boolean = playing

    fun elapsedNanos(): Long =
        if (playing) pausedNanos + (clock.nowNanos() - segmentStartNanos) else pausedNanos

    fun seek(seconds: Double) {
        pausedNanos = (seconds * 1_000_000_000.0).toLong()
        if (playing) segmentStartNanos = clock.nowNanos()
    }

    fun close() {
        playing = false
        cursors = emptyMap()
        metas = emptyList()
        frameVersion++
    }

    /** Sample the clock once, decode the corresponding layer frames, and
     *  return the active layers in compositing order. */
    fun update(): List<LayerMeta> {
        val t = elapsedNanos() / 1_000_000_000.0
        val gen = generation
        for (i in metas.indices) {
            val meta = metas[i]
            if (generation != gen) return emptyList() // stale composition
            val idx = layerFrameIndex(meta, t)
            if (cursors.getValue(meta.id).update(idx)) frameVersion++
        }
        return metas
    }

    /** Borrowed cells, valid until the next update or composition change. */
    fun cells(meta: LayerMeta): ByteArray? = cursors[meta.id]?.cells
}