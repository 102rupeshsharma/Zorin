package com.ps2gamepad.bluetooth

import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.GamepadState

/** Pure report encoding/decoding for the layout documented in [HidDescriptor]. No Android dependencies. */
object HidReportManager {

    private const val BUTTON_BITS_MASK = (1 shl HidDescriptor.BUTTON_COUNT) - 1

    /**
     * [extended]: append the diagonal-buttons byte (3.9.0 opt-in descriptor).
     * [advanced]: append the two analog trigger bytes (3.12.0 opt-in descriptor), after the diagonal byte.
     * With both false this is exactly the report of earlier versions.
     */
    fun encode(state: GamepadState, extended: Boolean = false, advanced: Boolean = false): ByteArray {
        val buttons = state.buttons and BUTTON_BITS_MASK
        val hat = state.dpad.hat.value and 0x0F
        val base = byteArrayOf(
            (buttons and 0xFF).toByte(),
            (((buttons shr 8) and 0x0F) or (hat shl 4)).toByte(),
            GamepadState.clampAxis(state.leftX).toByte(),
            GamepadState.clampAxis(state.leftY).toByte(),
            GamepadState.clampAxis(state.rightX).toByte(),
            GamepadState.clampAxis(state.rightY).toByte(),
        )
        var out = if (extended) base + (state.diagonals and 0xFF).toByte() else base
        if (advanced) out += byteArrayOf(
            GamepadState.clampTrigger(state.leftTrigger).toByte(),
            GamepadState.clampTrigger(state.rightTrigger).toByte(),
        )
        return out
    }

    /** Index of the diagonal byte in a report of this length, or -1 (lengths 7 and 9 carry it). */
    fun diagonalIndex(length: Int): Int = if (length == HidDescriptor.REPORT_LENGTH + 1 || length == HidDescriptor.REPORT_LENGTH + 3) 6 else -1

    /** Index of the first (L2) trigger byte in a report of this length, or -1 (lengths 8 and 9 carry them). */
    fun triggerIndex(length: Int): Int = when (length) {
        HidDescriptor.REPORT_LENGTH + 2 -> 6
        HidDescriptor.REPORT_LENGTH + 3 -> 7
        else -> -1
    }

    /**
     * [report] in exactly the layout the registered descriptor expects: drops or adds the diagonal byte and the
     * trigger bytes (a missing byte = nothing pressed). The setting may change before the PC pairs again.
     */
    fun fit(report: ByteArray, extended: Boolean, advanced: Boolean = false): ByteArray {
        val want = HidDescriptor.reportLength(extended, advanced)
        if (report.size == want) return report
        if (report.size !in HidDescriptor.REPORT_LENGTH..HidDescriptor.REPORT_LENGTH + 3) {
            return report.copyOf(want) // unknown layout: keep the old pad / cut behaviour
        }
        val d = decode(report)
        val base = report.copyOf(HidDescriptor.REPORT_LENGTH)
        var out = if (extended) base + d.diagonals.toByte() else base
        if (advanced) out += byteArrayOf(d.leftTrigger.toByte(), d.rightTrigger.toByte())
        return out
    }

    val NEUTRAL_REPORT: ByteArray get() = encode(GamepadState.NEUTRAL)

    /** Decoded view of a report, used by tests and the diagnostic screen. */
    data class Decoded(
        val buttons: Int, val hat: Int, val x: Int, val y: Int, val z: Int, val rz: Int, val diagonals: Int = 0,
        val leftTrigger: Int = 0, val rightTrigger: Int = 0,
    ) {
        fun isPressed(b: ControllerButton) = (buttons and b.mask) != 0
    }

    fun decode(report: ByteArray): Decoded {
        require(report.size in HidDescriptor.REPORT_LENGTH..HidDescriptor.REPORT_LENGTH + 3) {
            "Report must be ${HidDescriptor.REPORT_LENGTH}..${HidDescriptor.REPORT_LENGTH + 3} bytes, was ${report.size}"
        }
        val b0 = report[0].toInt() and 0xFF
        val b1 = report[1].toInt() and 0xFF
        val di = diagonalIndex(report.size)
        val ti = triggerIndex(report.size)
        return Decoded(
            buttons = b0 or ((b1 and 0x0F) shl 8),
            hat = (b1 shr 4) and 0x0F,
            x = report[2].toInt(), y = report[3].toInt(), z = report[4].toInt(), rz = report[5].toInt(),
            diagonals = if (di >= 0) report[di].toInt() and 0xFF else 0,
            leftTrigger = if (ti >= 0) report[ti].toInt() and 0xFF else 0,
            rightTrigger = if (ti >= 0) report[ti + 1].toInt() and 0xFF else 0,
        )
    }

    private fun diagonalsOf(r: ByteArray): Byte = diagonalIndex(r.size).let { if (it >= 0) r[it] else 0 }

    /** True when two reports carry the same buttons and hat (they may differ only in analog axes and triggers). */
    fun sameDigitalState(a: ByteArray, b: ByteArray): Boolean =
        a[0] == b[0] && a[1] == b[1] && diagonalsOf(a) == diagonalsOf(b) // diagonal buttons are digital too

    /** True when both sticks are centred and both analog triggers (if any) are released. */
    fun analogCentred(r: ByteArray): Boolean {
        if (r[2].toInt() != 0 || r[3].toInt() != 0 || r[4].toInt() != 0 || r[5].toInt() != 0) return false
        val ti = triggerIndex(r.size)
        return ti < 0 || (r[ti].toInt() == 0 && r[ti + 1].toInt() == 0)
    }

    /**
     * 3.12.0: a rumble output report from ZorinBridge → (strong, weak) 0..255, or null for anything else.
     * Android hands the report ID separately; some stacks leave it in front of the data as well.
     */
    fun parseRumble(reportId: Int, data: ByteArray?): Pair<Int, Int>? {
        if (data == null) return null
        return when {
            reportId == HidDescriptor.RUMBLE_REPORT_ID && data.size == HidDescriptor.RUMBLE_REPORT_LENGTH ->
                (data[0].toInt() and 0xFF) to (data[1].toInt() and 0xFF)
            data.size == HidDescriptor.RUMBLE_REPORT_LENGTH + 1 && data[0].toInt() == HidDescriptor.RUMBLE_REPORT_ID &&
                (reportId == 0 || reportId == HidDescriptor.RUMBLE_REPORT_ID) ->
                (data[1].toInt() and 0xFF) to (data[2].toInt() and 0xFF)
            reportId == HidDescriptor.RUMBLE_REPORT_ID && data.size > HidDescriptor.RUMBLE_REPORT_LENGTH ->
                (data[0].toInt() and 0xFF) to (data[1].toInt() and 0xFF)
            else -> null
        }
    }

    fun toHex(report: ByteArray): String = report.joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    fun describe(state: GamepadState): String {
        val pressed = ControllerButton.entries.filter { state.isPressed(it) }.joinToString("+") { it.label }
        val triggers = if (state.leftTrigger > 0 || state.rightTrigger > 0) " LT=${state.leftTrigger} RT=${state.rightTrigger}" else ""
        return "buttons=[${pressed.ifEmpty { "none" }}] dpad=${state.dpad.hat.label} " +
            "L=(${state.leftX},${state.leftY}) R=(${state.rightX},${state.rightY})$triggers"
    }
}
