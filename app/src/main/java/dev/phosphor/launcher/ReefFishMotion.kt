package dev.phosphor.launcher

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Steering adapted from SysAdminDoc/ascii-reef (MIT).
internal class ReefFishMotion(seed: Long = System.nanoTime()) {
    var x = 0f
        private set
    var y = 1.5f
        private set
    var z = 0.6f
        private set
    var forwardX = -1f
        private set
    var forwardY = 0f
        private set
    var forwardZ = 0f
        private set
    var upX = 0f
        private set
    var upY = 1f
        private set
    var upZ = 0f
        private set
    var sideX = 0f
        private set
    var sideY = 0f
        private set
    var sideZ = -1f
        private set
    var phase = 0f
        private set
    var pect = 0f
        private set
    var effort = 0.4f
        private set
    var bend = 0f
        private set
    var time = 0f
        private set

    private enum class Leg { CRUISE, TO_REST, RESTING, APPROACH, GAZING }

    private var yaw = PI
    private var pitch = 0f
    private var roll = 0f
    private var yawRate = 0f
    private var speed = 0.25f
    private var leg = Leg.CRUISE
    private var legCount = 0
    private var sinceApproach = 0
    private var restLeft = 0f
    private var legEffort = 0.6f
    private var legTime = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var targetZ = 0f
    private var halfWidth = 0f
    private var top = 0f
    private var eyeX = 0f
    private var eyeY = 0f
    private var pendingSteps = 0.0
    private var rng = (seed + 0x9E37_79B9_7F4A_7C15uL.toLong()) or 1L

    init {
        repeat(8) { nextRandomBits() }
    }

    /** The viewport bounds are measured in world units on the anemone plane (z = 0). */
    fun advance(dt: Float, halfWidth: Float, top: Float, eyeX: Float, eyeY: Float) {
        this.eyeX = eyeX
        this.eyeY = eyeY
        // The camera can drift each frame; refit the current destination only on a viewport resize.
        if (this.halfWidth != halfWidth || this.top != top) {
            val firstView = this.halfWidth == 0f
            this.halfWidth = halfWidth
            this.top = top
            if (firstView) {
                val homeX = -0.4f * halfWidth
                fitTarget(homeX + 0.9f * homeRadius(), y, z, CRUISE_MARGIN)
                x = targetX
                y = targetY
                z = targetZ
                fitTarget(homeX - 0.8f, 1.2f, 0.3f, CRUISE_MARGIN)
            } else if (leg == Leg.APPROACH || leg == Leg.GAZING) {
                fitTarget(targetX, targetY, approachDepth(targetZ), APPROACH_MARGIN)
            } else {
                fitTarget(targetX, targetY, targetZ, CRUISE_MARGIN)
            }
        }

        pendingSteps += dt.coerceIn(0f, 0.1f).toDouble() * 60.0
        while (pendingSteps >= 1.0) {
            pendingSteps -= 1.0
            step()
        }
    }

    private fun step() {
        time += STEP
        legTime += STEP
        var dx = targetX - x
        var dy = targetY - y
        var dz = targetZ - z
        var distanceSq = dx * dx + dy * dy + dz * dz

        val chooseTarget = when (leg) {
            Leg.RESTING, Leg.GAZING -> {
                restLeft -= STEP
                restLeft <= 0f
            }
            Leg.TO_REST -> {
                if (distanceSq < 0.26f * 0.26f) {
                    leg = Leg.RESTING
                    false
                } else {
                    legTime > 24f
                }
            }
            Leg.APPROACH -> {
                if (distanceSq < 0.3f * 0.3f || legTime > 20f) {
                    leg = Leg.GAZING
                    restLeft = range(3.5f, 6f)
                }
                false
            }
            Leg.CRUISE -> distanceSq < 0.34f * 0.34f || legTime > 22f
        }
        if (chooseTarget) {
            pickTarget()
            dx = targetX - x
            dy = targetY - y
            dz = targetZ - z
            distanceSq = dx * dx + dy * dy + dz * dz
        }

        val resting = leg == Leg.RESTING || leg == Leg.GAZING
        val wantYaw: Float
        val wantPitch: Float
        val wantEffort: Float
        when (leg) {
            Leg.RESTING -> {
                val look = 0.3f * sin(time * 0.23f) + 0.12f * sin(time * 0.61f)
                wantYaw = if (forwardX >= 0f) look else PI + look
                wantPitch = 0.07f * sin(time * 0.47f)
                wantEffort = 0.05f
            }
            Leg.GAZING -> {
                wantYaw = atan2(EYE_Z - z, eyeX - x) + 0.2f * sin(time * 0.8f) + 0.06f * sin(time * 1.9f)
                wantPitch = -0.05f + 0.05f * sin(time * 0.47f)
                wantEffort = 0.05f
            }
            else -> {
                val horizontal = max(sqrt(dx * dx + dz * dz), 1e-4f)
                val distance = sqrt(distanceSq)
                wantYaw = atan2(dz, dx)
                wantPitch = atan2(dy, horizontal).coerceIn(-0.42f, 0.42f) * 0.7f
                wantEffort = if (leg == Leg.APPROACH) {
                    (0.08f + distance * 0.32f).coerceIn(0.08f, legEffort)
                } else {
                    (0.3f + distance * 0.22f).coerceIn(0.3f, legEffort)
                }
            }
        }

        val yawError = wrapAngle(wantYaw - yaw)
        val maxTurn = if (resting) 0.5f else 0.6f + 1.1f * effort + if (distanceSq < 0.81f) 0.8f else 0f
        val wantRate = (yawError * 1.8f).coerceIn(-maxTurn, maxTurn)
        yawRate += (wantRate - yawRate) * (STEP * 2.5f)
        yaw = wrapAngle(yaw + yawRate * STEP)
        pitch += (wantPitch - pitch) * (STEP * 1.3f)
        roll += ((yawRate * 0.2f).coerceIn(-0.28f, 0.28f) - roll) * (STEP * 2f)
        bend += (yawRate - bend) * (STEP * 4f)
        effort += (wantEffort - effort) * (STEP * 1.4f)

        phase += TAU * (0.75f + 1.5f * effort) * STEP
        if (phase > PHASE_LIMIT) phase -= PHASE_LIMIT
        pect += TAU * (0.8f + 0.6f * (1f - effort)) * STEP
        if (pect > PHASE_LIMIT) pect -= PHASE_LIMIT

        // Each sweep gives a push, twice per beat. Slow down while turning.
        val wantSpeed = if (resting) 0f else {
            (0.12f + 0.8f * effort) * (1f - 0.55f * min(1f, abs(yawError) / 2.2f)) *
                (1f + 0.22f * sin(2f * phase))
        }
        speed += (wantSpeed - speed) * (STEP * 1.3f)

        updateBasis()
        val stride = speed * STEP
        x += forwardX * stride
        y += forwardY * stride
        z += forwardZ * stride
        if (resting) {
            x += (targetX - x) * (STEP * 0.2f)
            y += (targetY - y) * (STEP * 0.2f) + 0.03f * sin(time * 0.9f) * STEP
            z += (targetZ - z) * (STEP * 0.2f)
        }
        y = max(y, Y_LO - 0.15f)
    }

    private fun pickTarget() {
        legCount++
        sinceApproach++
        legTime = 0f
        restLeft = range(3.5f, 9f)

        val homeX = -0.4f * halfWidth
        val home = homeRadius()
        if (leg == Leg.GAZING) {
            // Look over, turn away from the glass and return to the anemone.
            val side = if (x > homeX) -1f else 1f
            fitTarget(homeX + side * range(0.1f, 0.6f) * home, range(1.1f, 1.5f), range(0.2f, 0.8f), CRUISE_MARGIN)
            leg = Leg.CRUISE
            legEffort = range(0.45f, 0.6f)
            return
        }

        if (legCount == 1 || (sinceApproach > 4 && nextUnit() < 0.25f)) {
            sinceApproach = 0
            val tx = eyeX + range(-0.22f, 0.22f)
            val tz = approachDepth(range(2f, 2.35f))
            // A third of the way from eye level to the projected top keeps the face in view.
            val ty = eyeY + (top - eyeY) * ((EYE_Z - tz) / EYE_Z) * range(0.3f, 0.4f)
            fitTarget(tx, ty, tz, APPROACH_MARGIN)
            leg = Leg.APPROACH
            legEffort = range(0.4f, 0.55f)
            return
        }

        val swimHalfWidth = min(halfWidth, 3.8f)
        val swimTop = min(top, 3.6f)
        var rest = false
        for (attempt in 0 until 14) {
            val r = nextUnit()
            rest = r < 0.2f
            when {
                rest -> fitTarget(homeX + range(-0.6f, 0.6f) * home, range(1.05f, 1.35f), range(0.35f, 0.85f), CRUISE_MARGIN)
                r < 0.68f -> fitTarget(homeX + range(-1.2f, 1.2f) * home, range(1.1f, 1.9f), range(0f, 1.05f), CRUISE_MARGIN)
                else -> fitTarget(eyeX + range(-swimHalfWidth, swimHalfWidth), range(Y_LO + 0.35f, swimTop), range(Z_LO, 1.1f), CRUISE_MARGIN)
            }
            val dx = targetX - x
            val dy = targetY - y
            val dz = targetZ - z
            val horizontalSq = dx * dx + dz * dz
            if (horizontalSq + dy * dy > 0.8f * 0.8f && dx * dx > 0.6f * 0.6f * horizontalSq) break
        }
        leg = if (rest) Leg.TO_REST else Leg.CRUISE
        legEffort = if (rest) range(0.35f, 0.5f) else range(0.42f, 0.85f)
    }

    private fun homeRadius() = (halfWidth * 0.48f).coerceIn(0.7f, 1.1f)

    private fun fitTarget(tx: Float, ty: Float, tz: Float, side: Float) {
        val k = max(EYE_Z - tz, 1f) / EYE_Z
        val xr = max(halfWidth * k - side, 0.3f)
        val yHi = max(eyeY + (top - eyeY) * k - 0.66f, Y_LO + 0.2f)
        targetX = tx.coerceIn(eyeX - xr, eyeX + xr)
        targetY = ty.coerceIn(Y_LO, yHi)
        targetZ = tz
    }

    private fun approachDepth(preferred: Float): Float {
        // Leave room for forward drift while settling and for the turn out of a gaze.
        val sideLimit = EYE_Z * (1f - 0.86f / halfWidth)
        val topLimit = EYE_Z * (1f - (Y_LO + 0.5f - eyeY) / (top - eyeY))
        return min(preferred, min(sideLimit, topLimit) - 0.35f).coerceAtLeast(Z_LO)
    }

    private fun updateBasis() {
        val cp = cos(pitch)
        val cy = cos(yaw)
        val sy = sin(yaw)
        forwardX = cp * cy
        forwardY = sin(pitch)
        forwardZ = cp * sy

        // The pitch limit keeps cos(pitch) positive, so this is the normalized forward × world-up.
        val side0X = -sy
        val side0Z = cy
        val up0X = -cy * forwardY
        val up0Z = -sy * forwardY
        val cr = cos(roll)
        val sr = sin(roll)
        upX = up0X * cr + side0X * sr
        upY = cp * cr
        upZ = up0Z * cr + side0Z * sr
        sideX = side0X * cr - up0X * sr
        sideY = -cp * sr
        sideZ = side0Z * cr - up0Z * sr
    }

    private fun nextRandomBits(): Long {
        rng = rng xor (rng ushr 12)
        rng = rng xor (rng shl 25)
        rng = rng xor (rng ushr 27)
        return rng * 2_685_821_657_736_338_717L
    }

    private fun nextUnit() = (nextRandomBits() ushr 40).toFloat() / 16_777_216f

    private fun range(a: Float, b: Float) = a + (b - a) * nextUnit()

    private fun wrapAngle(angle: Float): Float = when {
        angle > PI -> angle - TAU
        angle < -PI -> angle + TAU
        else -> angle
    }

    private companion object {
        const val PI = 3.1415925f
        const val TAU = 2f * PI
        const val PHASE_LIMIT = 1000f * TAU
        const val STEP = 1f / 60f
        const val EYE_Z = 5.6f
        const val Y_LO = 0.75f
        const val Z_LO = -0.7f
        const val CRUISE_MARGIN = 0.9f
        const val APPROACH_MARGIN = 0.5f
    }
}
