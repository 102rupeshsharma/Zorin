package com.ps2gamepad.link

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

enum class LinkPhase { OFF, SEARCHING, CONNECTED }

/** What the app shows about the Wi-Fi link. [pingMs] = round trip to the PC and back, -1 = not measured yet. */
data class LinkState(
    val phase: LinkPhase = LinkPhase.OFF,
    val pcName: String? = null,
    val pcAddress: String? = null,
    val pingMs: Int = -1,
) {
    val connected: Boolean get() = phase == LinkPhase.CONNECTED
}

/** How to connect. [address] blank = find ZorinBridge on the network by itself. */
data class LinkConfig(val address: String, val player: Int, val controller: Boolean, val name: String)

/** 3.12.0: the Wi-Fi link to ZorinBridge. Every method is safe to call from any thread and never blocks. */
interface PcLink {
    val state: StateFlow<LinkState>
    /** Starts (or restarts with a new [config]) the link. Same config again = nothing happens. */
    fun start(config: LinkConfig)
    fun stop()
    /** A gamepad report for the PC (only with the controller over Wi-Fi). False when it could not be sent. */
    fun sendReport(report: ByteArray): Boolean
    /** Mouse movement (pixels) and wheel steps; added up and sent as one message. */
    fun moveMouse(dx: Int, dy: Int, wheel: Int = 0)
    /** Mouse buttons held right now (bit 0 left, 1 right, 2 middle). */
    fun setMouseButtons(buttons: Int)
    /** PC keys held right now (Windows virtual-key codes). */
    fun setKeys(held: Set<Int>)
    fun sendText(text: String)
    /** Called with (strong, weak) 0..255 when the PC sends game rumble ((0, 0) also when the link is lost). */
    fun setRumbleListener(listener: ((strong: Int, weak: Int) -> Unit)?)
    fun close() = stop()
}

/**
 * The real link: one UDP socket, a receive thread and one worker thread that does all sending and timing
 * (Android forbids network calls on the main thread). Nothing here can slow down the touch screen.
 *
 * Searching: DISCOVER is broadcast once a second (or HELLO sent straight to the address the user typed); the first
 * ZorinBridge that answers is used. Connected: PING once a second (gives the ping time and proves the PC is
 * there); the full controller state is repeated every [REPEAT_MS] while idle, so a lost datagram is corrected at
 * once. When the PC is silent for [LinkProtocol.TIMEOUT_MS] the link goes back to searching.
 */
class UdpPcLink(
    private val log: (String) -> Unit,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : PcLink {
    private val _state = MutableStateFlow(LinkState())
    override val state: StateFlow<LinkState> = _state.asStateFlow()

    private val exec = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "pc-link").apply { isDaemon = true } }
    @Volatile private var closed = false

    // ---- worker-thread state
    private var socket: DatagramSocket? = null
    private var config: LinkConfig? = null
    private var target: InetAddress? = null
    private var tick: ScheduledFuture<*>? = null
    private var lastHeard = 0L
    private var lastSearch = 0L
    private var lastPing = 0L
    private var lastReportSent = 0L
    private var lastInputRepeat = 0L
    private var seq = 0

    // ---- shared with callers
    @Volatile private var latestReport: ByteArray? = null
    private val reportPending = AtomicBoolean(false)
    private val mouseLock = Any()
    private var mouseDx = 0
    private var mouseDy = 0
    private var mouseWheel = 0
    private val mousePending = AtomicBoolean(false)
    @Volatile private var mouseButtons = 0
    @Volatile private var heldKeys: List<Int> = emptyList()
    @Volatile private var rumble: ((Int, Int) -> Unit)? = null

    private fun post(block: () -> Unit) {
        if (closed) return
        try { exec.execute { runCatching(block).onFailure { log("PC link: ${it.message}") } } } catch (_: java.util.concurrent.RejectedExecutionException) {}
    }

    override fun setRumbleListener(listener: ((strong: Int, weak: Int) -> Unit)?) { rumble = listener }

    override fun start(config: LinkConfig) = post {
        if (this.config == config && socket != null) return@post
        stopInternal()
        open(config)
    }

    override fun stop() = post { stopInternal() }

    override fun close() {
        stop()
        post { closed = true }
        exec.shutdown()
    }

    private fun open(cfg: LinkConfig) {
        val s = try {
            DatagramSocket().apply { broadcast = true }
        } catch (e: Exception) {
            log("PC link: could not open a network socket (${e.message})"); return
        }
        socket = s
        config = cfg
        target = null
        lastHeard = 0L; lastSearch = 0L; lastPing = 0L
        _state.value = LinkState(LinkPhase.SEARCHING, pcAddress = cfg.address.ifBlank { null })
        log(if (cfg.address.isBlank()) "PC link: looking for ZorinBridge on the Wi-Fi network" else "PC link: connecting to ${cfg.address}")
        Thread({ receiveLoop(s) }, "pc-link-rx").apply { isDaemon = true; start() }
        tick = exec.scheduleAtFixedRate({ runCatching { onTick() } }, 0, TICK_MS, TimeUnit.MILLISECONDS)
    }

    private fun stopInternal() {
        val s = socket ?: return
        if (_state.value.connected) send(LinkProtocol.bye())
        tick?.cancel(false); tick = null
        socket = null
        config = null
        target = null
        runCatching { s.close() } // ends the receive thread
        val wasConnected = _state.value.connected
        _state.value = LinkState()
        if (wasConnected) runCatching { rumble?.invoke(0, 0) }
        log("PC link: off")
    }

    private fun receiveLoop(s: DatagramSocket) {
        val buf = ByteArray(1500)
        while (!s.isClosed) {
            val p = DatagramPacket(buf, buf.size)
            try { s.receive(p) } catch (_: Exception) { break }
            val msg = LinkProtocol.parse(p.data, p.length) ?: continue
            val from = p.address
            post { if (socket === s) onIncoming(msg, from) }
        }
    }

    private fun onIncoming(msg: LinkProtocol.Incoming, from: InetAddress) {
        val cfg = config ?: return
        val now = clock()
        when (msg) {
            is LinkProtocol.Incoming.Offer -> {
                if (_state.value.phase != LinkPhase.SEARCHING) return
                if (cfg.address.isNotBlank() && target != from) return
                if (target == null) target = from
                if (target != from) return
                _state.value = _state.value.copy(pcName = msg.pcName.ifBlank { null }, pcAddress = from.hostAddress)
                sendHello(cfg)
            }
            is LinkProtocol.Incoming.Welcome -> {
                if (target != null && target != from) return
                target = from
                lastHeard = now
                if (_state.value.phase != LinkPhase.CONNECTED) {
                    _state.value = _state.value.copy(phase = LinkPhase.CONNECTED, pcAddress = from.hostAddress, pingMs = -1)
                    log("PC link: connected to ${_state.value.pcName ?: from.hostAddress} (player ${msg.player})")
                    lastPing = 0L // measure the ping at once
                    latestReport?.takeIf { cfg.controller }?.let { sendReportNow(it) }
                }
            }
            is LinkProtocol.Incoming.Pong -> {
                if (from != target) return
                lastHeard = now
                val rtt = (now - msg.time).coerceIn(0L, 9_999L).toInt()
                if (_state.value.connected) _state.value = _state.value.copy(pingMs = rtt)
            }
            is LinkProtocol.Incoming.Rumble -> {
                if (from != target) return
                lastHeard = now
                runCatching { rumble?.invoke(msg.strong, msg.weak) }
            }
        }
    }

    private fun sendHello(cfg: LinkConfig) = send(LinkProtocol.hello(cfg.player, cfg.controller, cfg.name))

    private fun onTick() {
        val cfg = config ?: return
        val now = clock()
        when (_state.value.phase) {
            LinkPhase.SEARCHING -> if (now - lastSearch >= SEARCH_MS || lastSearch == 0L) {
                lastSearch = now
                if (cfg.address.isNotBlank()) {
                    if (target == null) target = runCatching { InetAddress.getByName(cfg.address.trim()) }.getOrNull()
                    if (target == null) { log("PC link: \"${cfg.address}\" is not a valid PC address"); return }
                    sendHello(cfg)
                } else {
                    target = null
                    val d = LinkProtocol.discover()
                    for (b in broadcastAddresses()) sendTo(d, b)
                }
            }
            LinkPhase.CONNECTED -> {
                if (now - lastHeard > LinkProtocol.TIMEOUT_MS) {
                    log("PC link: ZorinBridge stopped answering, looking again")
                    _state.value = LinkState(LinkPhase.SEARCHING, pcAddress = cfg.address.ifBlank { null })
                    if (cfg.address.isBlank()) target = null
                    lastSearch = 0L
                    runCatching { rumble?.invoke(0, 0) }
                    return
                }
                if (now - lastPing >= PING_MS) { lastPing = now; send(LinkProtocol.ping(now)) }
                if (cfg.controller && now - lastReportSent >= REPEAT_MS) latestReport?.let { sendReportNow(it) }
                if (now - lastInputRepeat >= REPEAT_MS) {
                    lastInputRepeat = now
                    if (heldKeys.isNotEmpty()) send(LinkProtocol.keys(nextSeq(), heldKeys))
                    if (mouseButtons != 0) send(LinkProtocol.mouse(nextSeq(), 0, 0, 0, mouseButtons))
                }
            }
            LinkPhase.OFF -> Unit
        }
    }

    private fun nextSeq(): Int { seq = (seq + 1) and 0xFFFF; return seq }

    private fun sendReportNow(report: ByteArray) {
        lastReportSent = clock()
        send(LinkProtocol.report(nextSeq(), report))
    }

    override fun sendReport(report: ByteArray): Boolean {
        latestReport = report
        if (!_state.value.connected || config?.controller == false) return false
        if (reportPending.compareAndSet(false, true)) post {
            reportPending.set(false)
            if (_state.value.connected && config?.controller == true) latestReport?.let { sendReportNow(it) }
        }
        return true
    }

    override fun moveMouse(dx: Int, dy: Int, wheel: Int) {
        synchronized(mouseLock) { mouseDx += dx; mouseDy += dy; mouseWheel += wheel }
        if (mousePending.compareAndSet(false, true)) post {
            mousePending.set(false)
            val (x, y, w) = synchronized(mouseLock) { Triple(mouseDx, mouseDy, mouseWheel).also { mouseDx = 0; mouseDy = 0; mouseWheel = 0 } }
            if (_state.value.connected && (x != 0 || y != 0 || w != 0)) send(LinkProtocol.mouse(nextSeq(), x, y, w, mouseButtons))
        }
    }

    override fun setMouseButtons(buttons: Int) {
        mouseButtons = buttons and 0x07
        post {
            // twice: a lost "button up" would leave the button held until the next repeat
            if (_state.value.connected) repeat(2) { send(LinkProtocol.mouse(nextSeq(), 0, 0, 0, mouseButtons)) }
        }
    }

    override fun setKeys(held: Set<Int>) {
        heldKeys = held.toList()
        post { if (_state.value.connected) repeat(2) { send(LinkProtocol.keys(nextSeq(), heldKeys)) } }
    }

    override fun sendText(text: String) {
        if (text.isEmpty()) return
        post { if (_state.value.connected) send(LinkProtocol.text(nextSeq(), text)) }
    }

    private fun send(bytes: ByteArray) { target?.let { sendTo(bytes, it) } }

    private fun sendTo(bytes: ByteArray, to: InetAddress) {
        val s = socket ?: return
        try { s.send(DatagramPacket(bytes, bytes.size, to, LinkProtocol.PORT)) } catch (_: Exception) { /* no network right now */ }
    }

    /** Broadcast address of every active IPv4 network, plus the all-networks broadcast. */
    private fun broadcastAddresses(): List<InetAddress> {
        val list = ArrayList<InetAddress>()
        runCatching {
            for (ni in NetworkInterface.getNetworkInterfaces()) {
                if (!ni.isUp || ni.isLoopback) continue
                for (ia in ni.interfaceAddresses) if (ia.address is Inet4Address) ia.broadcast?.let { list += it }
            }
        }
        runCatching { list += InetAddress.getByName("255.255.255.255") }
        return list.distinct()
    }

    companion object {
        const val TICK_MS = 50L
        const val SEARCH_MS = 1_000L
        const val PING_MS = 1_000L
        /** Idle repeat of the complete state (corrects a lost datagram). */
        const val REPEAT_MS = 250L
    }
}
