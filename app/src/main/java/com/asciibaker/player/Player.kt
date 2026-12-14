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
    if (tSeconds < 0) return 0
    val fps = meta.fpsNum.toDouble() / meta.fpsDen.toDouble()
    val i = floor(tSeconds * fps).toLong()
    return if (meta.loop) ((i % meta.frameCount) + meta.frameCount).toInt() % meta.frameCount
    else minOf(i, (meta.frameCount - 1).toLong()).toInt()
}

/** Playback controller: per-layer deadlines derived from elapsed time, so
 *  overdue frames are skipped by seek/replay instead of accumulating a
 *  backlog; static layers keep one cached snapshot; composition swaps are
 *  atomic and cancel stale work via a generation token.
 *
 *  Decode happens inline here (caller decides the thread); the Android
 *  adapter drives [update] from its own worker and renders the published
 *  snapshots on the UI thread.
 */
class AsciiPlayer(val anim: AsciiAnim, val clock: Clock = SystemClock) {
    private var metas: List<LayerMeta> = emptyList()
    private var generation = 0
    private var playing = false
    private var pausedNanos = 0L
    private var segmentStartNanos = 0L
    private val snapshots = HashMap<String, ByteArray>()
    private val snapshotIndex = HashMap<String, Int>()

    val composition: String? get() = currentComposition
    private var currentComposition: String? = null

    fun setComposition(id: String?) {
        generation++
        metas = anim.activeMeta(id)
        snapshots.clear()
        snapshotIndex.clear()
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
        snapshots.clear()
        snapshotIndex.clear()
        metas = emptyList()
    }

    /** Refresh snapshots for the current time; returns the metas drawn.
     *  Overdue layers are seeked straight to their current frame (no
     *  backlog); unchanged indices reuse the cached snapshot. */
    fun update(): List<LayerMeta> {
        val t = elapsedNanos() / 1_000_000_000.0
        val gen = generation
        for (meta in metas) {
            val idx = layerFrameIndex(meta, t)
            if (snapshotIndex[meta.id] != idx || !snapshots.containsKey(meta.id)) {
                if (generation != gen) return emptyList() // stale composition
                snapshots[meta.id] = anim.layer(meta.id).snapshot(idx)
                snapshotIndex[meta.id] = idx
            }
        }
        return metas
    }

    fun cells(meta: LayerMeta): ByteArray? = snapshots[meta.id]
}