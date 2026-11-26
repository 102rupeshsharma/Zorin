package com.ps2gamepad.feedback

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.ps2gamepad.model.HapticLevel

/** 3.12.0: what a button press feels and sounds like (when the user picked more than the phone's default click). */
interface PressFeedback {
    /** A short vibration of [level] (not [HapticLevel.SYSTEM]: that one is the view's own key click). */
    fun vibrate(level: HapticLevel)
    /** A short click sound. */
    fun click()
}

/** 3.12.0: game rumble from the PC on the phone's vibration motor. */
interface Rumble {
    /** [strong] / [weak] motor 0..255 from the game, [strength] = the user's setting 0..1. (0, 0) stops. */
    fun play(strong: Int, weak: Int, strength: Float)
    fun stop()
}

/** Pure part of [Rumble]: the two game motors and the user's strength → one phone motor amplitude (0 = off). */
object RumbleMix {
    fun amplitude(strong: Int, weak: Int, strength: Float): Int {
        val s = if (strength.isFinite()) strength.coerceIn(0f, 1f) else 1f
        // the phone has one motor: the big (strong) motor counts fully, the small one a bit less
        val raw = maxOf(strong.coerceIn(0, 255).toFloat(), weak.coerceIn(0, 255) * 0.7f)
        if (raw <= 0f || s <= 0f) return 0
        return (raw * s).toInt().coerceIn(1, 255)
    }
}

private fun vibratorOf(context: Context): Vibrator? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)

class AndroidPressFeedback(context: Context) : PressFeedback {
    private val vibrator = vibratorOf(context.applicationContext)
    private val tone: ToneGenerator? by lazy { runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 45) }.getOrNull() }

    override fun vibrate(level: HapticLevel) {
        val v = vibrator ?: return
        val (ms, amp) = when (level) {
            HapticLevel.SYSTEM -> return
            HapticLevel.LIGHT -> 10L to 60
            HapticLevel.MEDIUM -> 16L to 150
            HapticLevel.STRONG -> 24L to 255
        }
        runCatching { v.vibrate(VibrationEffect.createOneShot(ms, if (v.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    override fun click() { runCatching { tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 25) } }
}

/**
 * Rumble on the phone motor. A game holds rumble for as long as it wants, so the vibration repeats until the next
 * change; as a safety net it also stops by itself [SAFETY_MS] after the last message (ZorinBridge repeats a
 * running rumble every second, so a real one never stops early).
 */
class AndroidRumble(context: Context) : Rumble {
    private val vibrator = vibratorOf(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private var current = 0
    private val safety = Runnable { stop() }

    override fun play(strong: Int, weak: Int, strength: Float) {
        val amp = RumbleMix.amplitude(strong, weak, strength)
        main.post {
            main.removeCallbacks(safety)
            if (amp == 0) { stopNow(); return@post }
            main.postDelayed(safety, SAFETY_MS)
            if (amp == current) return@post
            current = amp
            val v = vibrator ?: return@post
            val a = if (v.hasAmplitudeControl()) amp else VibrationEffect.DEFAULT_AMPLITUDE
            // a 1 s segment repeated until cancelled
            runCatching { v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 1_000), intArrayOf(0, a), 1)) }
        }
    }

    override fun stop() { main.post { stopNow() } }

    private fun stopNow() {
        main.removeCallbacks(safety)
        if (current == 0) return
        current = 0
        runCatching { vibrator?.cancel() }
    }

    companion object { const val SAFETY_MS = 3_000L }
}
