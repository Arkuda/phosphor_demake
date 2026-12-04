package dev.phosphor.launcher

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Body and fin geometry adapted from SysAdminDoc/ascii-reef (MIT), src/fish.rs. */
internal class ReefFishMesh {
    private val spine = FloatArray(SLICES)
    private val px = FloatArray(VERTICES)
    private val py = FloatArray(VERTICES)
    private val pz = FloatArray(VERTICES)
    private val light = FloatArray(VERTICES)
    private val root = Point()
    private val middle = Point()
    private val tip = Point()
    private var phase = 0f
    private var amplitude = 0f
    private var turn = 0f

    fun draw(fish: ReefFishMotion, raster: ReefFishRaster) {
        phase = fish.phase
        amplitude = 0.04f + 0.075f * fish.effort
        turn = fish.bend * 0.2f
        drawBody(fish, raster)
        drawEyeHighlights(fish, raster)
        drawMedianFins(fish, raster)
        drawPairedFins(fish, raster)
        drawTail(fish, raster)
    }

    private fun lateral(s: Float, envelope: Float = waveEnvelope(s)): Float {
        val curl = s - 0.4f
        return amplitude * envelope * sin(phase - TAU * 0.85f * s) + turn * curl * curl
    }

    private fun drawBody(fish: ReefFishMotion, raster: ReefFishRaster) {
        val shape = BodyShape
        for (i in 0 until SLICES) {
            spine[i] = lateral(shape.distance[i * SIDES], shape.envelope[i])
        }

        // The basis is orthonormal: take the bent surface normal and shade it in
        // fish space, transforming the eye and light only once per frame.
        val ex = (raster.eyeX - fish.x) / LENGTH
        val ey = (raster.eyeY - fish.y) / LENGTH
        val ez = (EYE_DEPTH - fish.z) / LENGTH
        val eyeAlong = ex * fish.forwardX + ey * fish.forwardY + ez * fish.forwardZ
        val eyeUp = ex * fish.upX + ey * fish.upY + ez * fish.upZ
        val eyeSide = ex * fish.sideX + ey * fish.sideY + ez * fish.sideZ
        val litAlong = (LIGHT_X * fish.forwardX + LIGHT_Y * fish.forwardY + LIGHT_Z * fish.forwardZ) * LIGHT_NORM
        val litUp = (LIGHT_X * fish.upX + LIGHT_Y * fish.upY + LIGHT_Z * fish.upZ) * LIGHT_NORM
        val litSide = (LIGHT_X * fish.sideX + LIGHT_Y * fish.sideY + LIGHT_Z * fish.sideZ) * LIGHT_NORM
        val timeX = fish.time * 0.9f
        val timeY = fish.time * 0.6f
        val vertex = root
        for (i in 0 until SLICES) {
            val lx = shape.x[i]
            val bend = spine[i]
            val bendDelta = spine[minOf(i + 1, SLICES - 1)] - spine[maxOf(i - 1, 0)]
            val tx = eyeAlong - lx
            val dsX = shape.alongX[i]
            val row = i * SIDES
            for (j in 0 until SIDES) {
                val k = row + j
                val ly = shape.y[k]
                val lz = shape.z[k] + bend
                var nx = 1f
                var ny = 0f
                var nz = 0f
                if (i != 0) {
                    // Cross the angular and longitudinal tangents. The spine
                    // adds only a z component to the longitudinal tangent.
                    val daY = shape.aroundY[k]
                    val daZ = shape.aroundZ[k]
                    nx = daY * (shape.alongZ[k] + bendDelta) - daZ * shape.alongY[k]
                    ny = daZ * dsX
                    nz = -daY * dsX
                    val length = sqrt(nx * nx + ny * ny + nz * nz)
                    val inv = if (ny * ly + nz * shape.z[k] < 0f) -1f / length else 1f / length
                    nx *= inv
                    ny *= inv
                    nz *= inv
                }
                val ty = eyeUp - ly
                val tz = eyeSide - lz
                val diff = maxOf(0f, nx * litAlong + ny * litUp + nz * litSide)
                val head = maxOf(0f, (nx * tx + ny * ty + nz * tz) / sqrt(tx * tx + ty * ty + tz * tz))
                val shade = 0.3f + 0.5f * diff + 0.3f * head * head
                vertex.world(fish, lx, ly, lz)
                val ripple = reefNoise(vertex.x * 3.1f + timeX, vertex.y * 2.2f + vertex.z * 3.1f - timeY)
                val depth = depth(vertex.z)
                val scale = raster.focal / depth
                px[k] = screenX(raster, vertex.x, scale)
                py[k] = screenY(raster, vertex.y, scale)
                pz[k] = depth
                light[k] = minOf(shade * (0.82f + 0.36f * ripple), 1f) * waterLight(depth)
            }
        }
        for (i in 0 until SLICES - 1) {
            val row = i * SIDES
            for (j in 0 until SIDES) {
                val a = row + j
                val b = a + SIDES
                val c = row + nextSide(j)
                val d = c + SIDES
                raster.triangle(a, b, c, px, py, pz, shape.distance, shape.y, light)
                raster.triangle(c, b, d, px, py, pz, shape.distance, shape.y, light)
            }
        }
    }

    private fun drawEyeHighlights(fish: ReefFishMotion, raster: ReefFishRaster) {
        val bend = lateral(EYE_S)
        for (sign in -1..1 step 2) {
            root.world(fish, EYE_X, EYE_Y, EYE_SIDE * sign + bend)
            val offset = sign * 0.004f
            val depth = depth(root.z + fish.sideZ * offset)
            if (EYE_RADIUS * LENGTH * raster.focal * raster.aspect / depth > 1.2f) continue
            val scale = raster.focal / depth
            raster.plot(
                screenX(raster, root.x + fish.sideX * offset, scale),
                screenY(raster, root.y + fish.sideY * offset, scale),
                depth - 0.012f, '@', EYE_TINT,
            )
        }
    }

    // About one ray per column of the fin's projected span.
    private fun rayCount(fish: ReefFishMotion, raster: ReefFishRaster, from: Float, to: Float, y: Float): Int {
        root.world(fish, 0.5f - from, y, lateral(from))
        tip.world(fish, 0.5f - to, y, lateral(to))
        val rootScale = raster.focal / depth(root.z)
        val tipScale = raster.focal / depth(tip.z)
        val dx = screenX(raster, tip.x, tipScale) - screenX(raster, root.x, rootScale)
        val dy = screenY(raster, tip.y, tipScale) - screenY(raster, root.y, rootScale)
        return ((maxOf(abs(dx), abs(dy) * 1.5f) * 0.92f).toInt() + 1).coerceIn(5, 72)
    }

    private fun drawMedianFins(fish: ReefFishMotion, raster: ReefFishRaster) {
        val dorsal = rayCount(fish, raster, 0.24f, 0.81f, 0.2f)
        for (i in 0 until dorsal) {
            val u = i.toFloat() / (dorsal - 1)
            val s = 0.24f + 0.57f * u
            // Overlapping lobes leave the characteristic notch in the dorsal fin.
            val first = if (u < 0.52f) sin(PI * u / 0.52f).pow(0.55f) * 0.12f else 0f
            val second = if (u > 0.42f) maxOf(0f, sin(PI * (u - 0.42f) / 0.58f)).pow(0.6f) * 0.15f else 0f
            val h = maxOf(first, second, 0.03f)
            val lean = 0.03f + 0.2f * u * u
            val y = reefHalfHeight(s) * 0.9f
            val end = s + h * lean
            val flutter = 0.012f * sin(phase * 1.3f - 9f * u)
            root.world(fish, 0.5f - s, y, lateral(s))
            tip.world(fish, 0.5f - end, y + h, lateral(end + 0.04f) + flutter)
            strokeRay(raster, root, tip, FIN_LIGHT)
        }

        val anal = rayCount(fish, raster, 0.60f, 0.83f, -0.15f)
        for (i in 0 until anal) {
            val u = i.toFloat() / (anal - 1)
            val s = 0.60f + 0.23f * u
            val h = 0.03f + 0.1f * sin(PI * u).pow(0.6f)
            val y = -reefHalfHeight(s) * 0.9f
            val end = s + h * 0.45f
            root.world(fish, 0.5f - s, y, lateral(s))
            tip.world(fish, 0.5f - end, y - h, lateral(end + 0.04f))
            strokeRay(raster, root, tip, FIN_LIGHT * 0.8f)
        }
    }

    private fun drawPairedFins(fish: ReefFishMotion, raster: ReefFishRaster) {
        val pelvicBend = lateral(PELVIC_S)
        val pectoralBend = lateral(PECTORAL_S)
        for (side in -1..1 step 2) {
            val pelvicZ = PELVIC_Z * side
            root.world(fish, 0.5f - PELVIC_S, PELVIC_Y, pelvicZ + pelvicBend)
            for (k in 0 until PELVIC_RAYS) {
                val i = k * 3
                val x = PELVIC_TIPS[i]
                tip.world(fish, x, PELVIC_TIPS[i + 1], pelvicZ + side * PELVIC_TIPS[i + 2] + lateral(0.5f - x))
                strokeRay(raster, root, tip, FIN_LIGHT * 0.8f)
            }

            val hingeX = 0.5f - PECTORAL_S
            val hingeZ = PECTORAL_Z * side
            val beat = fish.pect + if (side > 0) 0f else 2.2f
            val open = 0.62f + 0.36f * sin(beat) - 0.25f * fish.effort
            val back = cos(open) * PECTORAL_BACK_NORM
            val out = sin(open) * PECTORAL_OUT_NORM
            val axisX = -back
            val axisY = -0.18f * back - 0.25f * out
            val axisZ = side * out
            root.world(fish, hingeX, PECTORAL_Y, hingeZ + pectoralBend)
            for (k in 0 until 10) {
                val a = k.toFloat() / 9f * 2f - 1f
                val phi = 0.8f * a + 0.22f * sin(beat - 1.3f * a)
                val len = 0.2f * (1f - 0.3f * a * a)
                val sweep = cos(phi)
                val rise = sin(phi) * PECTORAL_UP_NORM
                tip.world(
                    fish,
                    hingeX + (axisX * sweep + 0.2f * rise) * len,
                    PECTORAL_Y + (axisY * sweep + rise) * len,
                    hingeZ + axisZ * sweep * len + pectoralBend,
                )
                strokeRay(raster, root, tip, FIN_LIGHT)
            }
        }
    }

    private fun drawTail(fish: ReefFishMotion, raster: ReefFishRaster) {
        val base = lateral(0.98f)
        for (k in 0 until TAIL_RAYS) {
            val i = k * 3
            val y = TAIL_FAN[i]
            val dx = TAIL_FAN[i + 1]
            val dy = TAIL_FAN[i + 2]
            root.world(fish, -0.48f, y, base)
            middle.world(fish, -0.48f - dx * 0.5f, y + dy * 0.5f, lateral(0.98f + dx * 0.5f + 0.03f))
            tip.world(fish, -0.48f - dx, y + dy, lateral(0.98f + dx + 0.08f))
            strokeRay(raster, root, tip, FIN_LIGHT, middle)
        }
    }

    // Subdivide in 3D before projecting, so the curved tail and line depths
    // follow the perspective of the body. The raster picks the stroke glyph.
    private fun strokeRay(raster: ReefFishRaster, a: Point, b: Point, bright: Float, m: Point? = null) {
        var z = depth(a.z)
        var scale = raster.focal / z
        var x = screenX(raster, a.x, scale)
        var y = screenY(raster, a.y, scale)
        for (i in 0 until RAY_SEGMENTS) {
            val q = SEGMENT_ENDS[i]
            val wx: Float
            val wy: Float
            val wz: Float
            if (m == null) {
                wx = lerp(a.x, b.x, q)
                wy = lerp(a.y, b.y, q)
                wz = lerp(a.z, b.z, q)
            } else {
                wx = quadratic(a.x, m.x, b.x, q)
                wy = quadratic(a.y, m.y, b.y, q)
                wz = quadratic(a.z, m.z, b.z, q)
            }
            val nextZ = depth(wz)
            scale = raster.focal / nextZ
            val nextX = screenX(raster, wx, scale)
            val nextY = screenY(raster, wy, scale)
            val gain = bright * waterLight(nextZ)
            val c = i * 3
            val color = (0xff shl 24) or
                ((FIN_COLORS[c] * gain).roundToInt() shl 16) or
                ((FIN_COLORS[c + 1] * gain).roundToInt() shl 8) or
                (FIN_COLORS[c + 2] * gain).roundToInt()
            raster.stroke(x, y, z, nextX, nextY, nextZ, color)
            x = nextX
            y = nextY
            z = nextZ
        }
    }

    private class Point {
        var x = 0f
            private set
        var y = 0f
            private set
        var z = 0f
            private set

        fun world(fish: ReefFishMotion, lx: Float, ly: Float, lz: Float) {
            x = fish.x + (fish.forwardX * lx + fish.upX * ly + fish.sideX * lz) * LENGTH
            y = fish.y + (fish.forwardY * lx + fish.upY * ly + fish.sideY * lz) * LENGTH
            z = fish.z + (fish.forwardZ * lx + fish.upZ * ly + fish.sideZ * lz) * LENGTH
        }
    }

    /** Immutable unbent section profiles and their finite differences. */
    private object BodyShape {
        val distance = FloatArray(VERTICES)
        val x = FloatArray(SLICES)
        val y = FloatArray(VERTICES)
        val z = FloatArray(VERTICES)
        val envelope = FloatArray(SLICES)
        val alongX = FloatArray(SLICES)
        val alongY = FloatArray(VERTICES)
        val alongZ = FloatArray(VERTICES)
        val aroundY = FloatArray(VERTICES)
        val aroundZ = FloatArray(VERTICES)

        init {
            val ringY = FloatArray(SIDES)
            val ringZ = FloatArray(SIDES)
            val eyeSign = FloatArray(SIDES)
            for (j in 0 until SIDES) {
                val angle = j.toFloat() / SIDES * TAU
                val cosine = cos(angle)
                val sign = if (cosine < 0f) -1f else 1f
                ringY[j] = sin(angle)
                ringZ[j] = sign * abs(cosine).pow(1.25f)
                eyeSign[j] = if (abs(cosine) > 0.3f) sign else 0f
            }
            val eyeReach = EYE_RADIUS * 1.7f
            for (i in 0 until SLICES) {
                val s = (i.toFloat() / (SLICES - 1)).pow(1.25f)
                x[i] = 0.5f - s
                envelope[i] = waveEnvelope(s)
                val height = reefHalfHeight(s)
                val width = halfWidth(s, height)
                val ex = x[i] - EYE_X
                for (j in 0 until SIDES) {
                    val k = i * SIDES + j
                    val ly = height * ringY[j]
                    val ey = ly - EYE_Y
                    val eyeDist2 = ex * ex + ey * ey
                    val bulge = if (eyeDist2 < eyeReach * eyeReach && eyeSign[j] != 0f) {
                        val ed = sqrt(eyeDist2) / eyeReach
                        val q = 1f - ed * ed
                        eyeSign[j] * 0.026f * q * q
                    } else {
                        0f
                    }
                    distance[k] = s
                    y[k] = ly
                    z[k] = width * ringZ[j] + bulge
                }
            }
            for (i in 0 until SLICES) {
                val before = maxOf(i - 1, 0)
                val after = minOf(i + 1, SLICES - 1)
                alongX[i] = x[after] - x[before]
                val row = i * SIDES
                for (j in 0 until SIDES) {
                    val k = row + j
                    val a = before * SIDES + j
                    val b = after * SIDES + j
                    val c = row + if (j == 0) SIDES - 1 else j - 1
                    val d = row + nextSide(j)
                    alongY[k] = y[b] - y[a]
                    alongZ[k] = z[b] - z[a]
                    aroundY[k] = y[d] - y[c]
                    aroundZ[k] = z[d] - z[c]
                }
            }
        }
    }

    private companion object {
        const val SLICES = 34
        const val SIDES = 22
        const val VERTICES = SLICES * SIDES
        // The reference uses Swift's Float.pi, one ulp below the usual f32 pi.
        const val PI = 3.1415925f
        const val TAU = 2f * PI
        const val LENGTH = 1.2f
        const val EYE_DEPTH = 5.6f
        const val EYE_RADIUS = 0.044f
        const val EYE_X = 0.5f - 0.09f
        const val EYE_Y = 0.055f
        const val EYE_S = 0.5f - EYE_X
        const val EYE_TINT = 0xffffecaa.toInt()
        const val FIN_LIGHT = 0.95f
        const val LIGHT_X = -0.3f
        const val LIGHT_Y = 0.9f
        const val LIGHT_Z = 0.35f
        val LIGHT_NORM = 1f / sqrt(LIGHT_X * LIGHT_X + LIGHT_Y * LIGHT_Y + LIGHT_Z * LIGHT_Z)
        val EYE_SIDE = reefHalfHeight(EYE_S).let { h ->
            halfWidth(EYE_S, h) * sqrt(1f - (EYE_Y * EYE_Y) / (h * h))
        }

        const val PELVIC_S = 0.37f
        const val PELVIC_RAYS = 6
        val PELVIC_Y = -reefHalfHeight(PELVIC_S) * 0.88f
        val PELVIC_Z = halfWidth(PELVIC_S, reefHalfHeight(PELVIC_S)) * 0.45f
        val PELVIC_TIPS = FloatArray(PELVIC_RAYS * 3).also { tips ->
            for (k in 0 until PELVIC_RAYS) {
                val u = k.toFloat() / (PELVIC_RAYS - 1)
                val angle = 0.3f + 0.75f * u
                val len = 0.15f * (1f - 0.35f * abs(u - 0.45f) * 2f)
                val i = k * 3
                tips[i] = 0.5f - PELVIC_S - sin(angle) * len
                tips[i + 1] = PELVIC_Y - cos(angle) * len
                tips[i + 2] = 0.28f * len
            }
        }
        const val PECTORAL_S = 0.31f
        val PECTORAL_Y = -0.22f * reefHalfHeight(PECTORAL_S)
        val PECTORAL_Z = halfWidth(PECTORAL_S, reefHalfHeight(PECTORAL_S)) * 0.9f
        val PECTORAL_BACK_NORM = 1f / sqrt(1f + 0.18f * 0.18f)
        val PECTORAL_OUT_NORM = 1f / sqrt(1f + 0.25f * 0.25f)
        val PECTORAL_UP_NORM = 1f / sqrt(1f + 0.2f * 0.2f)

        const val TAIL_RAYS = 21
        val TAIL_FAN = FloatArray(TAIL_RAYS * 3).also { fan ->
            val h = reefHalfHeight(1f) * 0.9f
            for (k in 0 until TAIL_RAYS) {
                val a = k.toFloat() / (TAIL_RAYS - 1) * 2f - 1f
                val phi = 0.82f * a
                val len = 0.23f * (1f - 0.12f * a * a)
                val i = k * 3
                fan[i] = h * a
                fan[i + 1] = len * cos(phi)
                fan[i + 2] = len * sin(phi)
            }
        }

        const val RAY_SEGMENTS = 7
        val SEGMENT_ENDS = FloatArray(RAY_SEGMENTS) { (it + 1).toFloat() / RAY_SEGMENTS }
        val FIN_COLORS = FloatArray(RAY_SEGMENTS * 3).also { colors ->
            for (i in 0 until RAY_SEGMENTS) {
                val q = SEGMENT_ENDS[i] - 0.5f / RAY_SEGMENTS
                val c = i * 3
                when {
                    q < 0.5f -> {
                        colors[c] = lerp(230f, 255f, q * 2f)
                        colors[c + 1] = lerp(72f, 126f, q * 2f)
                        colors[c + 2] = lerp(20f, 26f, q * 2f)
                    }
                    q < 0.62f -> {
                        val t = (q - 0.5f) / 0.12f
                        colors[c] = lerp(255f, 104f, t)
                        colors[c + 1] = lerp(126f, 80f, t)
                        colors[c + 2] = lerp(26f, 148f, t)
                    }
                    q < 0.84f -> {
                        colors[c] = 104f
                        colors[c + 1] = 80f
                        colors[c + 2] = 148f
                    }
                    else -> {
                        colors[c] = 208f
                        colors[c + 1] = 224f
                        colors[c + 2] = 255f
                    }
                }
            }
        }

        fun nextSide(j: Int): Int = if (j + 1 == SIDES) 0 else j + 1
        fun halfWidth(s: Float, height: Float): Float = height * (0.68f - 0.38f * minOf(s, 1f))
        fun waveEnvelope(s: Float): Float = 0.08f + 0.92f * maxOf(s, 0f).pow(1.8f)
        fun depth(worldZ: Float): Float = maxOf(EYE_DEPTH - worldZ, 0.05f)
        fun screenX(raster: ReefFishRaster, x: Float, scale: Float): Float = raster.cx + (x - raster.eyeX) * scale * raster.aspect
        fun screenY(raster: ReefFishRaster, y: Float, scale: Float): Float = raster.cy - (y - raster.eyeY) * scale
        fun waterLight(depth: Float): Float = 0.45f + 0.55f * reefFog(depth)
        fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
        fun quadratic(a: Float, m: Float, b: Float, t: Float): Float = lerp(lerp(a, m, t), lerp(m, b, t), t)
    }
}
