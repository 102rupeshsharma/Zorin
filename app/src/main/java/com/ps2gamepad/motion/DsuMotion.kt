package com.ps2gamepad.motion

/**
 * 3.16.0 "Motion sensor": one motion sample in the DSU (cemuhook) convention that emulators read (Cemu, Dolphin,
 * Ryujinx and the yuzu forks, the Citra forks): acceleration in g, rotation speed in °/s, time in microseconds.
 * [DsuProtocol.data] copies these numbers into the DSU packet unchanged.
 */
data class MotionPacket(
    val timestampUs: Long,
    val accelX: Float,
    val accelY: Float,
    val accelZ: Float,
    val pitch: Float,
    val yaw: Float,
    val roll: Float,
)

/**
 * Turns the phone's raw sensor samples into [MotionPacket]s.
 *
 * The phone counts as a controller held in front of you: held in landscape with the screen towards the player, like a
 * Wii U GamePad. SDL defines phones and game controllers with the same axes (x right, y top, z towards the player), so
 * the screen's axes ([ScreenRemap]: x right, y up, z out of the screen, in both landscapes) are the controller's axes.
 *
 * DSU against those axes, from the emulators' own source (Cemu: the DSU and the SDL motion paths end in the same
 * motion sample; yuzu's udp client and SDL driver agree):
 *  - acceleration: DSU = -(acceleration in m/s²) / g on every axis. Android reports +g "up" at rest, DSU the opposite,
 *    so a phone held upright reads (0, -1, 0), like a controller lying flat.
 *  - rotation: pitch = +x, yaw = -y, roll = -z, rad/s → °/s (Android counts counter-clockwise as positive, like SDL).
 *
 * One packet per gyroscope sample (at most one every [MIN_INTERVAL_NS]) with the newest accelerometer sample, and
 * nothing until the accelerometer has been read once (a game must never see "no gravity"). The gyroscope's small
 * leftover bias is learned while the phone is held still, like [GyroAimEngine] does, so a phone at rest does not turn
 * the game's view by itself.
 *
 * Used on the sensor thread only.
 */
class DsuMotionConverter {
    private var accel: Vec3? = null
    private var lastSentNs = 0L
    private var bias = Vec3(0f, 0f, 0f)

    // automatic bias learning: average of samples while the phone is still
    private var stillSinceNs = 0L
    private var stillSum = Vec3(0f, 0f, 0f)
    private var stillN = 0

    /** Bias currently removed (°/s), for tests. */
    val biasDps: Float get() = Math.toDegrees(bias.length.toDouble()).toFloat()

    /** The packet to send for [s], or null (accelerometer sample, too soon after the last one, nothing known yet). */
    fun onSample(s: MotionSample): MotionPacket? {
        val raw = Vec3(s.x, s.y, s.z)
        if (!raw.isFinite) return null
        if (s.kind == SensorKind.ACCELEROMETER) {
            accel = ScreenRemap.toScreen(raw, s.rotation)
            return null
        }
        learnBias(raw, s.timestampNs)
        val a = accel ?: return null
        if (lastSentNs != 0L && s.timestampNs - lastSentNs < MIN_INTERVAL_NS) return null
        lastSentNs = s.timestampNs
        return toPacket(s.timestampNs, a, ScreenRemap.toScreen(raw - bias, s.rotation))
    }

    private fun learnBias(raw: Vec3, tNs: Long) {
        if ((raw - bias).length < STILL_RAD_S) {
            if (stillSinceNs == 0L) { stillSinceNs = tNs; stillSum = Vec3(0f, 0f, 0f); stillN = 0 }
            stillSum += raw; stillN++
            if (tNs - stillSinceNs >= STILL_NS && stillN > 0) {
                bias = bias * 0.5f + stillSum * (1f / stillN) * 0.5f // converge smoothly
                stillSinceNs = tNs; stillSum = Vec3(0f, 0f, 0f); stillN = 0
            }
        } else {
            stillSinceNs = 0L
        }
    }

    companion object {
        /** At most 250 packets a second (the gyroscope runs at 200 Hz; some phones deliver faster than asked). */
        const val MIN_INTERVAL_NS = 4_000_000L
        /** Same "held still" rule as [GyroAimEngine]: within ~0.6 °/s of the current bias for 0.6 s. */
        const val STILL_RAD_S = 0.0105f
        const val STILL_NS = 600_000_000L
        private const val DEG = (180.0 / Math.PI).toFloat()

        /**
         * [accel] (m/s²) and [gyro] (rad/s) in screen coordinates → DSU. Pure, for tests.
         */
        fun toPacket(timestampNs: Long, accel: Vec3, gyro: Vec3): MotionPacket {
            val g = GravityFusion.EARTH_G
            return MotionPacket(
                timestampUs = timestampNs / 1_000,
                accelX = -accel.x / g, accelY = -accel.y / g, accelZ = -accel.z / g,
                pitch = gyro.x * DEG, yaw = -gyro.y * DEG, roll = -gyro.z * DEG,
            )
        }
    }
}
