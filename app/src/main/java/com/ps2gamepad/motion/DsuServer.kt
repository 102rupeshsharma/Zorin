package com.ps2gamepad.motion

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.CRC32

/**
 * 3.16.0: the DSU ("cemuhook") protocol. Emulators read motion from another device through it: Cemu, Dolphin, Ryujinx
 * and the yuzu forks, the Citra forks. The phone is the server (the "Motion sensor"), the emulator is the client: it
 * asks the phone (its address typed once in the emulator) and the phone answers. Nothing is needed on the PC.
 * Reference: https://v1993.github.io/cemuhook-protocol/ (protocol version 1001).
 *
 * Every packet: magic "DSUS" (server) / "DSUC" (client), version u16, length u16 (everything after the 16-byte header,
 * so the message type counts), CRC32 u32 of the whole packet with this field zeroed, sender id u32, then the message
 * type u32 and its payload. Numbers are little-endian.
 */
object DsuProtocol {
    /** The port every emulator suggests. */
    const val PORT = 26760
    const val VERSION = 1001
    const val TYPE_VERSION = 0x100000
    const val TYPE_INFO = 0x100001
    const val TYPE_DATA = 0x100002
    const val HEADER = 16
    /** This phone is DSU controller 1 (slot 0): the one emulators use unless told otherwise. */
    const val SLOT = 0
    const val VERSION_PACKET = HEADER + 4 + 2
    const val INFO_PACKET = HEADER + 4 + 12
    const val DATA_PACKET = HEADER + 4 + 80

    /** Made-up MAC "ZORIN" + 1: locally administered and unicast, so never a real device's address. */
    val MAC: ByteArray = byteArrayOf(0x5A, 0x4F, 0x52, 0x49, 0x4E, 0x01)

    fun crc32(b: ByteArray, length: Int = b.size): Long = CRC32().apply { update(b, 0, length) }.value

    /** A client (emulator) packet: its message type and the payload after the type. */
    class Request(val type: Int, val payload: ByteArray)

    /** The client packet in the first [length] bytes of [d], or null when it is not one (magic, length or CRC wrong). */
    fun readRequest(d: ByteArray, length: Int = d.size): Request? {
        if (length < HEADER + 4 || d[0] != 'D'.code.toByte() || d[1] != 'S'.code.toByte() || d[2] != 'U'.code.toByte() || d[3] != 'C'.code.toByte()) return null
        val len = le(d).getShort(6).toInt() and 0xFFFF
        if (len < 4 || length < HEADER + len) return null // too short: dropped; longer: the rest is ignored
        val p = d.copyOf(HEADER + len)
        val crc = le(p).getInt(8).toLong() and 0xFFFFFFFFL
        for (i in 8..11) p[i] = 0
        if (crc32(p) != crc) return null
        return Request(le(p).getInt(HEADER), p.copyOfRange(HEADER + 4, p.size))
    }

    /** The protocol version answer. */
    fun version(serverId: Int): ByteArray = packet(serverId, TYPE_VERSION, 2) { it.putShort(20, VERSION.toShort()) }

    /** The answer to "which controllers are there" for [slot]. Only [SLOT] exists. */
    fun info(serverId: Int, slot: Int): ByteArray = packet(serverId, TYPE_INFO, 12) { writeSlot(it, slot, slot == SLOT) }

    /**
     * One motion sample, as the [packetNumber]th packet to this emulator. Buttons and sticks are at rest: they reach the
     * PC over Bluetooth exactly as before, never twice. Only the motion fields carry data.
     */
    fun data(serverId: Int, packetNumber: Int, m: MotionPacket): ByteArray = packet(serverId, TYPE_DATA, 80) { b ->
        writeSlot(b, SLOT, true)
        b.put(31, 1)                                  // connected
        b.putInt(32, packetNumber)
        // 36-39: buttons, PS / home, touch button: none pressed
        for (i in 40..43) b.put(i, 128.toByte())     // both sticks centred
        // 44-55: analog buttons 0, 56-67: two touches, not active
        b.putLong(68, m.timestampUs)
        b.putFloat(76, m.accelX); b.putFloat(80, m.accelY); b.putFloat(84, m.accelZ)
        b.putFloat(88, m.pitch); b.putFloat(92, m.yaw); b.putFloat(96, m.roll)
    }

    /** The 11 bytes every controller answer starts with (at packet offset 20). Not connected: all 0 but the slot. */
    private fun writeSlot(b: ByteBuffer, slot: Int, connected: Boolean) {
        b.put(20, slot.toByte())
        if (!connected) return
        b.put(21, 2)                                  // slot state: connected
        b.put(22, 2)                                  // device model: full gyro
        b.put(23, 2)                                  // connection type: Bluetooth (the closest of USB / Bluetooth)
        for (i in MAC.indices) b.put(24 + i, MAC[i])
        b.put(30, 0)                                  // battery: not applicable
    }

    private inline fun packet(serverId: Int, type: Int, payload: Int, fill: (ByteBuffer) -> Unit): ByteArray {
        val a = ByteArray(HEADER + 4 + payload)
        a[0] = 'D'.code.toByte(); a[1] = 'S'.code.toByte(); a[2] = 'U'.code.toByte(); a[3] = 'S'.code.toByte()
        val b = le(a)
        b.putShort(4, VERSION.toShort())
        b.putShort(6, (4 + payload).toShort())
        b.putInt(12, serverId)
        b.putInt(16, type)
        fill(b)
        b.putInt(8, crc32(a).toInt())
        return a
    }

    private fun le(a: ByteArray): ByteBuffer = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
}

/**
 * 3.16.0: what the DSU server does, without the socket (tested without a network). [K] = an emulator's address.
 *  - "Which controllers are there?" and "protocol version?" are answered at once.
 *  - An emulator subscribes to this phone's motion (every controller, slot 0, or this phone's MAC) and repeats that
 *    while it wants data. After [CLIENT_TIMEOUT_MS] without a repeat it is forgotten.
 *  - Every motion sample goes to each subscribed emulator.
 * Not thread-safe: [UdpDsuServer] uses it on one thread.
 */
class DsuSessions<K : Any>(private val send: (K, ByteArray) -> Unit, private val serverId: Int, private val clockMs: () -> Long) {
    private class Client(var lastRequestMs: Long) { var packets = 0 }

    private val clients = LinkedHashMap<K, Client>()

    /** Emulators that want this phone's motion right now. */
    val listeners: Int get() = clients.size

    fun handle(from: K, d: ByteArray, length: Int = d.size) {
        val r = DsuProtocol.readRequest(d, length) ?: return
        val p = r.payload
        when (r.type) {
            DsuProtocol.TYPE_VERSION -> send(from, DsuProtocol.version(serverId))
            DsuProtocol.TYPE_INFO -> {
                // i32 number of slots asked about (at most 4), then that many slot numbers
                if (p.size < 4) return
                val n = ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN).getInt(0).coerceIn(0, 4)
                for (i in 0 until n) {
                    if (4 + i >= p.size) break
                    val slot = p[4 + i].toInt() and 0xFF
                    if (slot < 4) send(from, DsuProtocol.info(serverId, slot))
                }
            }
            DsuProtocol.TYPE_DATA -> {
                // flags u8 (0 = every controller, bit 0 = by slot, bit 1 = by MAC), slot u8, MAC 6 bytes
                if (p.isEmpty()) return
                val flags = p[0].toInt() and 0xFF
                val wantsThisPhone = flags == 0 ||
                    (flags and 1 != 0 && p.size >= 2 && (p[1].toInt() and 0xFF) == DsuProtocol.SLOT) ||
                    (flags and 2 != 0 && p.size >= 8 && p.copyOfRange(2, 8).contentEquals(DsuProtocol.MAC))
                if (wantsThisPhone) clients.getOrPut(from) { Client(0) }.lastRequestMs = clockMs()
            }
        }
    }

    /** One motion sample to every subscribed emulator. */
    fun onMotion(m: MotionPacket) {
        for ((to, c) in clients) send(to, DsuProtocol.data(serverId, ++c.packets, m))
    }

    /** Forgets emulators that stopped asking (called about once a second). */
    fun tick() {
        val now = clockMs()
        clients.entries.removeAll { now - it.value.lastRequestMs > CLIENT_TIMEOUT_MS }
    }

    companion object {
        /** An emulator that has not asked for data this long is gone. */
        const val CLIENT_TIMEOUT_MS = 5_000L
    }
}

/** 3.16.0: the phone's motion for emulators on the same network (the "Motion sensor"). */
interface MotionServer {
    val port: Int
    /** Emulators that want this phone's motion right now (the sensors only run while there is one). */
    val listeners: StateFlow<Int>
    /** Why the server could not start (null = fine). */
    val error: StateFlow<String?>
    /** Opens the port; nothing happens when it is open already. Any thread, never blocks. */
    fun start()
    /** Closes the port. Any thread, never blocks. */
    fun stop()
    /** One motion sample for every listening emulator. Any thread, never blocks. */
    fun send(motion: MotionPacket)
    /** This phone's addresses an emulator on the same network can use (Wi-Fi, hotspot, USB / Bluetooth tethering). */
    fun addresses(): List<String>
    fun close() = stop()
}

/**
 * The real server: one UDP socket on [port] (all of the phone's networks), a receive thread, and one worker thread that
 * does everything else (answers, motion, forgetting silent emulators), so [DsuSessions] needs no locks and nothing here
 * can slow down the sensor thread or the touch screen. The emulator sends first and the phone answers it, so nothing
 * has to be allowed in the PC's firewall.
 */
class UdpDsuServer(private val log: (String) -> Unit, override val port: Int = DsuProtocol.PORT) : MotionServer {
    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "dsu").apply { isDaemon = true } }
    private val _listeners = MutableStateFlow(0)
    private val _error = MutableStateFlow<String?>(null)
    override val listeners: StateFlow<Int> = _listeners.asStateFlow()
    override val error: StateFlow<String?> = _error.asStateFlow()
    @Volatile private var closed = false

    // ---- worker-thread state
    private var socket: DatagramSocket? = null
    private var sessions: DsuSessions<SocketAddress>? = null
    private var tick: ScheduledFuture<*>? = null

    // ---- newest motion sample (a stream: older samples are never sent late)
    @Volatile private var latest: MotionPacket? = null
    private val pending = AtomicBoolean(false)

    private fun post(block: () -> Unit) {
        if (closed) return
        try { exec.execute { runCatching(block).onFailure { log("Motion sensor: ${it.message}") } } } catch (_: RejectedExecutionException) {}
    }

    override fun start() = post {
        if (socket != null) return@post
        val listenOn = InetSocketAddress(port) // outside apply {}: in there "port" is the socket's own (-1 until connected)
        val s = try {
            DatagramSocket(null).apply { reuseAddress = false; bind(listenOn) }
        } catch (e: Exception) {
            _error.value = "port $port is in use on this phone"
            log("Motion sensor: could not open port $port (${e.message})")
            return@post
        }
        val sess = DsuSessions<SocketAddress>(
            send = { to, data -> runCatching { s.send(DatagramPacket(data, data.size, to)) } },
            serverId = kotlin.random.Random.nextInt(),
            clockMs = { System.nanoTime() / 1_000_000 },
        )
        socket = s; sessions = sess
        _error.value = null
        Thread({ receiveLoop(s, sess) }, "dsu-rx").apply { isDaemon = true; start() }
        tick = exec.scheduleAtFixedRate({ runCatching { if (sessions === sess) { sess.tick(); _listeners.value = sess.listeners } } }, 1, 1, TimeUnit.SECONDS)
        log("Motion sensor: ready for emulators on port $port")
    }

    private fun receiveLoop(s: DatagramSocket, sess: DsuSessions<SocketAddress>) {
        val buf = ByteArray(1500)
        while (!s.isClosed) {
            val p = DatagramPacket(buf, buf.size)
            try { s.receive(p) } catch (_: Exception) { break }
            val from = p.socketAddress
            val data = p.data.copyOf(p.length)
            post { if (sessions === sess) { sess.handle(from, data); _listeners.value = sess.listeners } }
        }
    }

    override fun stop() = post {
        val s = socket ?: return@post
        tick?.cancel(false); tick = null
        socket = null; sessions = null
        runCatching { s.close() } // ends the receive thread
        _listeners.value = 0
        log("Motion sensor: closed")
    }

    override fun send(motion: MotionPacket) {
        if (_listeners.value == 0) return
        latest = motion
        if (pending.compareAndSet(false, true)) post {
            pending.set(false)
            latest?.let { sessions?.onMotion(it) }
        }
    }

    override fun addresses(): List<String> = localAddresses()

    override fun close() {
        stop()
        post { closed = true }
        exec.shutdown()
    }

    companion object {
        /** Networks a PC can share with the phone, best first: Wi-Fi, hotspot, Ethernet, USB and Bluetooth tethering. */
        private val SHARED_NETWORKS = listOf("wlan", "swlan", "softap", "ap", "eth", "rndis", "usb", "bt-pan", "bnep")

        /** This phone's IPv4 addresses on those networks (never the mobile network: a PC cannot reach that one). */
        fun localAddresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { ni -> ni.isUp && !ni.isLoopback && SHARED_NETWORKS.any { ni.name.startsWith(it) } }
                .sortedBy { ni -> SHARED_NETWORKS.indexOfFirst { ni.name.startsWith(it) } }
                .flatMap { ni -> ni.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { !it.isLoopbackAddress && !it.isLinkLocalAddress } }
                .mapNotNull { it.hostAddress }
                .distinct()
        }.getOrDefault(emptyList())
    }
}
