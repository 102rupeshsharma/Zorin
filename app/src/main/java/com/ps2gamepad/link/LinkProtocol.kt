package com.ps2gamepad.link

/**
 * 3.12.0: the Wi-Fi link between ZORIN (phone) and ZorinBridge (PC). UDP, one small datagram per message.
 * The same format is implemented in ZorinBridge (LinkProtocol.cs); keep both in step.
 *
 * Every datagram: 'P' 'L' [VERSION] [type] payload. Numbers are big-endian.
 *
 * Phone → PC
 *  - DISCOVER   (broadcast)                          "is a ZorinBridge here?"
 *  - HELLO      player u8, flags u8, name utf-8      flags bit 0 = the controller goes over Wi-Fi
 *  - REPORT     seq u16, gamepad report (6-9 bytes, the HID layout without the report ID)
 *  - PING       time i64
 *  - MOUSE      seq u16, dx i16, dy i16, wheel i8, buttons u8 (bit 0 left, 1 right, 2 middle)
 *  - KEYS       seq u16, count u8, count × key u16 (Windows virtual-key codes held right now)
 *  - TEXT       seq u16, utf-8 text to type
 *  - BYE
 * PC → phone
 *  - OFFER      PC name utf-8 (answer to DISCOVER)
 *  - WELCOME    player u8
 *  - PONG       time i64 (echo of PING)
 *  - RUMBLE     strong u8, weak u8
 *
 * UDP may drop or reorder datagrams, so REPORT, MOUSE (buttons) and KEYS always carry the COMPLETE current state
 * and are repeated a few times a second; the PC ignores anything older than what it already has (seq). When the PC
 * hears nothing from a phone for [TIMEOUT_MS] it releases everything that phone held.
 */
object LinkProtocol {
    const val PORT = 47820
    const val VERSION = 1
    private const val M0 = 'P'.code
    private const val M1 = 'L'.code

    const val DISCOVER = 0x10
    const val HELLO = 0x01
    const val REPORT = 0x02
    const val PING = 0x03
    const val MOUSE = 0x04
    const val KEYS = 0x05
    const val TEXT = 0x06
    const val BYE = 0x07
    const val OFFER = 0x90
    const val WELCOME = 0x81
    const val RUMBLE = 0x82
    const val PONG = 0x83

    const val FLAG_CONTROLLER = 0x01
    /** Silence after which either side treats the other as gone. */
    const val TIMEOUT_MS = 3_000L
    const val MAX_KEYS = 8
    const val MAX_TEXT_BYTES = 400

    private fun header(type: Int, payload: Int) = ByteArray(4 + payload).also {
        it[0] = M0.toByte(); it[1] = M1.toByte(); it[2] = VERSION.toByte(); it[3] = type.toByte()
    }

    private fun ByteArray.u16(at: Int, v: Int) { this[at] = (v shr 8).toByte(); this[at + 1] = v.toByte() }
    private fun ByteArray.i64(at: Int, v: Long) { for (i in 0 until 8) this[at + i] = (v shr (56 - 8 * i)).toByte() }
    private fun ByteArray.readI64(at: Int): Long { var v = 0L; for (i in 0 until 8) v = (v shl 8) or (this[at + i].toLong() and 0xFF); return v }

    fun discover(): ByteArray = header(DISCOVER, 0)

    fun hello(player: Int, controller: Boolean, name: String): ByteArray {
        val n = name.toByteArray(Charsets.UTF_8).take(64).toByteArray()
        return header(HELLO, 2 + n.size).also {
            it[4] = player.coerceIn(1, 4).toByte(); it[5] = (if (controller) FLAG_CONTROLLER else 0).toByte()
            n.copyInto(it, 6)
        }
    }

    fun report(seq: Int, report: ByteArray): ByteArray = header(REPORT, 2 + report.size).also {
        it.u16(4, seq); report.copyInto(it, 6)
    }

    fun ping(time: Long): ByteArray = header(PING, 8).also { it.i64(4, time) }

    fun mouse(seq: Int, dx: Int, dy: Int, wheel: Int, buttons: Int): ByteArray = header(MOUSE, 8).also {
        it.u16(4, seq); it.u16(6, dx.coerceIn(-32768, 32767)); it.u16(8, dy.coerceIn(-32768, 32767))
        it[10] = wheel.coerceIn(-127, 127).toByte(); it[11] = (buttons and 0x07).toByte()
    }

    fun keys(seq: Int, held: Collection<Int>): ByteArray {
        val k = held.filter { it in 1..254 }.distinct().take(MAX_KEYS)
        return header(KEYS, 3 + 2 * k.size).also {
            it.u16(4, seq); it[6] = k.size.toByte()
            k.forEachIndexed { i, vk -> it.u16(7 + 2 * i, vk) }
        }
    }

    fun text(seq: Int, text: String): ByteArray {
        val t = text.toByteArray(Charsets.UTF_8).let { if (it.size > MAX_TEXT_BYTES) it.copyOf(MAX_TEXT_BYTES) else it }
        return header(TEXT, 2 + t.size).also { it.u16(4, seq); t.copyInto(it, 6) }
    }

    fun bye(): ByteArray = header(BYE, 0)

    /** What the PC sent. */
    sealed interface Incoming {
        data class Offer(val pcName: String) : Incoming
        data class Welcome(val player: Int) : Incoming
        data class Pong(val time: Long) : Incoming
        data class Rumble(val strong: Int, val weak: Int) : Incoming
    }

    /** Parses a datagram from the PC; null for anything that is not a valid ZorinBridge message. */
    fun parse(data: ByteArray, length: Int = data.size): Incoming? {
        if (length < 4 || data[0].toInt() != M0 || data[1].toInt() != M1 || data[2].toInt() != VERSION) return null
        return when (data[3].toInt() and 0xFF) {
            OFFER -> Incoming.Offer(String(data, 4, length - 4, Charsets.UTF_8).take(64))
            WELCOME -> if (length >= 5) Incoming.Welcome(data[4].toInt() and 0xFF) else null
            PONG -> if (length >= 12) Incoming.Pong(data.readI64(4)) else null
            RUMBLE -> if (length >= 6) Incoming.Rumble(data[4].toInt() and 0xFF, data[5].toInt() and 0xFF) else null
            else -> null
        }
    }

    /** Sequence numbers wrap at 65536: true when [seq] is newer than [last]. */
    fun isNewer(seq: Int, last: Int): Boolean {
        val d = (seq - last) and 0xFFFF
        return d in 1..0x7FFF
    }
}
