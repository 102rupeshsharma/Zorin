package com.ps2gamepad.motion

import com.ps2gamepad.controller.StickVector
import com.ps2gamepad.model.TiltSteering
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.sign

/**
 * 3.12.0 tilt steering: the phone is a steering wheel. Turning it (rolling it around the axis that points at the
 * player) moves the LEFT stick left/right, for racing games. Only X moves; the stick's up/down stays at 0.
 *
 * The tilt is measured against gravity ([GravityFusion]: gyroscope for smoothness, accelerometer against drift),
 * in screen coordinates, so it works whether the phone is held upright or leaning back, and in both landscapes.
 * Turning left (the right end of the phone goes up) steers left.
 *
 * Output: inside [TiltSteering.deadZone] = exactly 0 (drives straight); then linear up to full lock at
 * [TiltSteering.maxAngle].
 */
class TiltSteerEngine {
    @Volatile var settings: TiltSteering = TiltSteering()
    private val fusion = GravityFusion(accelTauS = 0.25f)

    /** The current tilt in degrees (+ = turned left), before the centre and dead zone; NaN until known. */
    @Volatile var angleDeg: Float = Float.NaN
        private set

    /** Returns the left stick vector (x only), or null when nothing new is known yet. */
    fun onSample(s: MotionSample): StickVector? {
        when (s.kind) {
            SensorKind.GYROSCOPE -> { fusion.onGyro(s.x, s.y, s.z, s.timestampNs); return null } // the accelerometer drives the output
            SensorKind.ACCELEROMETER -> fusion.onAccel(s.x, s.y, s.z, s.timestampNs)
        }
        val up = fusion.up ?: return null
        val screenUp = ScreenRemap.toScreen(up, s.rotation)
        val angle = Math.toDegrees(asin(screenUp.x.coerceIn(-1f, 1f).toDouble())).toFloat()
        angleDeg = angle
        return StickVector(steer(angle, settings), 0f)
    }

    companion object {
        /** Tilt (degrees, + = turned left) → stick x in [-1, 1] (- = left). Pure, for tests. */
        fun steer(angleDeg: Float, t: TiltSteering): Float {
            if (!angleDeg.isFinite()) return 0f
            val a = -(angleDeg - t.centerAngle) // turned left → negative = steer left
            val mag = abs(a)
            if (mag <= t.deadZone) return 0f
            val range = (t.maxAngle - t.deadZone).coerceAtLeast(1f)
            val v = ((mag - t.deadZone) / range).coerceIn(0f, 1f) * sign(a)
            return if (t.invert) -v else v
        }
    }
}
