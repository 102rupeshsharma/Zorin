package com.ps2gamepad

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.GamepadState
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.motion.DsuMotionConverter
import com.ps2gamepad.motion.DsuProtocol
import com.ps2gamepad.motion.DsuSessions
import com.ps2gamepad.motion.GravityFusion
import com.ps2gamepad.motion.MotionPacket
import com.ps2gamepad.motion.MotionSample
import com.ps2gamepad.motion.MotionServer
import com.ps2gamepad.motion.MotionStatus
import com.ps2gamepad.motion.SensorKind
import com.ps2gamepad.motion.UdpDsuServer
import com.ps2gamepad.motion.Vec3
import com.ps2gamepad.settings.DefaultProfiles
import com.ps2gamepad.settings.InMemoryTextStorage
import com.ps2gamepad.settings.ProfileCodec
import com.ps2gamepad.settings.SettingsRepository
import com.ps2gamepad.ui.App
import com.ps2gamepad.ui.AppActions
import com.ps2gamepad.ui.MainViewModel
import com.ps2gamepad.ui.Screen
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/*
 * 3.16.0 "Motion sensor": the phone answers emulators on the same network with its motion (DSU / cemuhook).
 * Bluetooth and the sensors are MOCKS in the view model and UI tests; the server tests use a real UDP socket on this
 * computer's loopback. Nothing here checks a real phone, PC or emulator.
 */

/** Android's raw (device) values for a vector given in screen coordinates, for the display [rotation]. */
private fun deviceFromScreen(s: Vec3, rotation: Int) = when (rotation and 3) {
    1 -> Vec3(s.y, -s.x, s.z)
    2 -> Vec3(-s.x, -s.y, s.z)
    3 -> Vec3(-s.y, s.x, s.z)
    else -> s
}

private const val G = GravityFusion.EARTH_G

private fun accel(screen: Vec3, tNs: Long, rotation: Int): MotionSample {
    val d = deviceFromScreen(screen, rotation)
    return MotionSample(SensorKind.ACCELEROMETER, d.x, d.y, d.z, tNs, rotation)
}

private fun gyro(screen: Vec3, tNs: Long, rotation: Int): MotionSample {
    val d = deviceFromScreen(screen, rotation)
    return MotionSample(SensorKind.GYROSCOPE, d.x, d.y, d.z, tNs, rotation)
}

/** Upright in landscape, screen towards the player: gravity's reaction points up the screen. */
private val UPRIGHT = Vec3(0f, G, 0f)

/** A pretend emulator's requests, built the way a DSU client builds them. */
private object Emulator {
    fun request(type: Int, vararg payload: Byte): ByteArray {
        val a = ByteArray(DsuProtocol.HEADER + 4 + payload.size)
        a[0] = 'D'.code.toByte(); a[1] = 'S'.code.toByte(); a[2] = 'U'.code.toByte(); a[3] = 'C'.code.toByte()
        val b = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        b.putShort(4, 1001); b.putShort(6, (4 + payload.size).toShort()); b.putInt(12, 0x11223344); b.putInt(16, type)
        payload.copyInto(a, 20)
        b.putInt(8, DsuProtocol.crc32(a).toInt())
        return a
    }
    fun version() = request(DsuProtocol.TYPE_VERSION)
    fun info(vararg slots: Int) = request(DsuProtocol.TYPE_INFO, *(le32(slots.size) + slots.map { it.toByte() }.toByteArray()))
    /** flags: 0 = every controller, 1 = by slot, 2 = by MAC. */
    fun subscribe(flags: Int, slot: Int = 0, mac: ByteArray = ByteArray(6)) =
        request(DsuProtocol.TYPE_DATA, *(byteArrayOf(flags.toByte(), slot.toByte()) + mac))
    private fun le32(v: Int) = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
}

private fun ByteArray.u16(at: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getShort(at).toInt() and 0xFFFF
private fun ByteArray.u32(at: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getInt(at).toLong() and 0xFFFFFFFFL
private fun ByteArray.f32(at: Int) = ByteBuffer.wrap(this).order(ByteOrder.LITTLE_ENDIAN).getFloat(at)

private val SAMPLE = MotionPacket(2_000_000L, 0f, -1f, 0f, 1f, 2f, 3f)

// ------------------------------------------------------------------ the numbers (no Android needed)

class DsuMotionConverterTest {

    /** The emulators' convention, as their source turns DSU and SDL motion into the same sample (see DsuMotion.kt). */
    @Test fun screenAxesBecomeDsuUnitsAndSigns() {
        val p = DsuMotionConverter.toPacket(1_234_567_890L, Vec3(1f, 2f, G), Vec3(1f, 2f, 3f))
        assertEquals("nanoseconds → microseconds", 1_234_567L, p.timestampUs)
        assertEquals(-1f / G, p.accelX, 1e-5f)
        assertEquals(-2f / G, p.accelY, 1e-5f)
        assertEquals(-1f, p.accelZ, 1e-5f)
        assertEquals("pitch = +x", 57.29578f, p.pitch, 1e-3f)
        assertEquals("yaw = -y", -114.59156f, p.yaw, 1e-3f)
        assertEquals("roll = -z", -171.88734f, p.roll, 1e-3f)
    }

    @Test fun aPhoneHeldUprightReadsLikeAControllerLyingFlatInEveryOrientation() {
        for (rot in listOf(0, 1, 3)) {
            val c = DsuMotionConverter()
            assertNull(c.onSample(accel(UPRIGHT, 1_000_000L, rot)))
            val p = c.onSample(gyro(Vec3(0f, 0f, 0f), 6_000_000L, rot))!!
            assertEquals("rotation $rot x", 0f, p.accelX, 1e-4f)
            assertEquals("rotation $rot y", -1f, p.accelY, 1e-4f)
            assertEquals("rotation $rot z", 0f, p.accelZ, 1e-4f)
        }
    }

    @Test fun turningRightIsTheSameYawInBothLandscapes() {
        for (rot in listOf(1, 3)) {
            val c = DsuMotionConverter()
            c.onSample(accel(UPRIGHT, 1_000_000L, rot))
            // turning right = clockwise seen from above = negative rotation about the screen's up axis
            val p = c.onSample(gyro(Vec3(0f, -1f, 0f), 6_000_000L, rot))!!
            assertEquals("rotation $rot yaw", 57.29578f, p.yaw, 1e-3f)
            assertEquals("rotation $rot pitch", 0f, p.pitch, 1e-3f)
            assertEquals("rotation $rot roll", 0f, p.roll, 1e-3f)
        }
    }

    @Test fun nothingIsSentBeforeTheAccelerometerIsKnown() {
        val c = DsuMotionConverter()
        assertNull("no gravity known yet", c.onSample(gyro(Vec3(0f, 1f, 0f), 1_000_000L, 1)))
        assertNull("the accelerometer alone sends nothing", c.onSample(accel(UPRIGHT, 2_000_000L, 1)))
        assertTrue(c.onSample(gyro(Vec3(0f, 1f, 0f), 7_000_000L, 1)) != null)
    }

    @Test fun atMostOnePacketEveryFourMilliseconds() {
        val c = DsuMotionConverter()
        c.onSample(accel(UPRIGHT, 1_000_000L, 1))
        val sent = (1..10).count { i -> c.onSample(gyro(Vec3(0f, 0.5f, 0f), i * 2_000_000L, 1)) != null }
        assertEquals("2, 6, 10, 14, 18 ms", 5, sent)
    }

    @Test fun aPhoneHeldStillLearnsTheGyroscopeBias() {
        val c = DsuMotionConverter()
        val bias = Vec3(0.004f, 0f, 0f) // 0.23 °/s, a typical leftover
        var last: MotionPacket? = null
        var t = 0L
        repeat(600) { // 3 s at 200 Hz
            t += 5_000_000L
            c.onSample(accel(UPRIGHT, t, 0))
            c.onSample(gyro(bias, t, 0))?.let { last = it }
        }
        assertEquals(0.229f, c.biasDps, 0.02f)
        assertTrue("a phone at rest does not turn the view: pitch ${last!!.pitch}", abs(last!!.pitch) < 0.02f)
    }

    @Test fun brokenSamplesAreIgnored() {
        val c = DsuMotionConverter()
        c.onSample(accel(UPRIGHT, 1_000_000L, 0))
        assertNull(c.onSample(MotionSample(SensorKind.GYROSCOPE, Float.NaN, 0f, 0f, 6_000_000L, 0)))
        assertNull(c.onSample(MotionSample(SensorKind.ACCELEROMETER, Float.POSITIVE_INFINITY, 0f, 0f, 7_000_000L, 0)))
        assertEquals("the good accelerometer sample is kept", -1f, c.onSample(gyro(Vec3(0f, 0f, 0f), 12_000_000L, 0))!!.accelY, 1e-4f)
    }
}

/** The DSU packets, byte by byte, against https://v1993.github.io/cemuhook-protocol/. */
class DsuProtocolTest {
    @Test fun crc32IsTheStandardOne() = assertEquals(0xCBF43926L, DsuProtocol.crc32("123456789".toByteArray()))

    @Test fun padDataHasTheDocumentedLayout() {
        val b = DsuProtocol.data(0x7ABBCCDD, 42, MotionPacket(123_456_789L, 0.1f, -1f, 0.2f, 10f, -20f, 30f))
        assertEquals(DsuProtocol.DATA_PACKET, b.size)
        assertEquals(100, b.size)
        assertEquals("DSUS", String(b, 0, 4))
        assertEquals(1001, b.u16(4))
        assertEquals("everything after the header, type included", 84, b.u16(6))
        assertEquals(0x7ABBCCDDL, b.u32(12))
        assertEquals(0x100002L, b.u32(16))
        val zeroed = b.copyOf().also { for (i in 8..11) it[i] = 0 }
        assertEquals(DsuProtocol.crc32(zeroed), b.u32(8))
        // shared beginning: slot 0, connected, full gyro, made-up MAC
        assertEquals(listOf(0, 2, 2), listOf(b[20].toInt(), b[21].toInt(), b[22].toInt()))
        assertArrayEquals(DsuProtocol.MAC, b.copyOfRange(24, 30))
        assertEquals("connected", 1, b[31].toInt())
        assertEquals("packet number", 42L, b.u32(32))
        assertTrue("no button, home or touch pressed", b.copyOfRange(36, 40).all { it == 0.toByte() })
        assertTrue("sticks centred", b.copyOfRange(40, 44).all { it == 128.toByte() })
        assertTrue("analog buttons, touches", b.copyOfRange(44, 68).all { it == 0.toByte() })
        assertEquals(123_456_789L, ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).getLong(68))
        assertEquals(listOf(0.1f, -1f, 0.2f, 10f, -20f, 30f), listOf(76, 80, 84, 88, 92, 96).map { b.f32(it) })
    }

    @Test fun onlySlotZeroExists() {
        val one = DsuProtocol.info(1, 0)
        assertEquals(DsuProtocol.INFO_PACKET, one.size)
        assertEquals(listOf(0, 2), listOf(one[20].toInt(), one[21].toInt()))
        val two = DsuProtocol.info(1, 1)
        assertEquals(listOf(1, 0), listOf(two[20].toInt(), two[21].toInt()))
        assertTrue("not connected: all 0 but the slot", two.copyOfRange(21, 32).all { it == 0.toByte() })
    }

    @Test fun theMadeUpMacIsUnicastAndLocal() {
        assertEquals(0, DsuProtocol.MAC[0].toInt() and 1)
        assertEquals(2, DsuProtocol.MAC[0].toInt() and 2)
    }

    @Test fun clientPacketsWithAWrongCrcOrMagicAreIgnored() {
        val ok = Emulator.version()
        assertEquals(DsuProtocol.TYPE_VERSION, DsuProtocol.readRequest(ok)!!.type)
        assertNull(DsuProtocol.readRequest(ok.copyOf().also { it[8] = (it[8].toInt() xor 1).toByte() }))
        assertNull("from a server, not an emulator", DsuProtocol.readRequest(ok.copyOf().also { it[3] = 'S'.code.toByte() }))
        assertNull(DsuProtocol.readRequest(ok, 19))
        assertNotNull("longer than its length: the rest is ignored", DsuProtocol.readRequest(ok + byteArrayOf(-1, -1)))
    }

    @Test fun theSettingIsOffByDefaultAndSurvivesSaving() {
        assertFalse(DefaultProfiles.store().motionSensor)
        assertFalse("saved by an earlier version", ProfileCodec.decode("""{"activeId":"standard","profiles":[]}""").motionSensor)
        assertTrue(ProfileCodec.decode(ProfileCodec.encode(DefaultProfiles.store().copy(motionSensor = true))).motionSensor)
    }
}

/** What the server does with emulators, without a network. */
class DsuSessionsTest {
    private val sent = mutableListOf<Pair<String, ByteArray>>()
    private var now = 1_000L
    private val dsu = DsuSessions<String>({ to, d -> sent += to to d }, 0x12345678, { now })
    private fun sentTo(who: String) = sent.filter { it.first == who }.map { it.second }

    @Test fun theVersionIsAnswered() {
        dsu.handle("cemu", Emulator.version())
        val b = sentTo("cemu").single()
        assertEquals(DsuProtocol.VERSION_PACKET, b.size)
        assertEquals(DsuProtocol.TYPE_VERSION.toLong(), b.u32(16))
        assertEquals(1001, b.u16(20))
    }

    @Test fun theEmulatorSeesOneControllerInSlotZero() {
        dsu.handle("cemu", Emulator.info(0, 1, 2, 3))
        val answers = sentTo("cemu")
        assertEquals(4, answers.size)
        assertEquals(listOf(0, 1, 2, 3), answers.map { it[20].toInt() })
        assertEquals(listOf(2, 0, 0, 0), answers.map { it[21].toInt() })
        assertEquals("asking is not listening", 0, dsu.listeners)
    }

    @Test fun motionGoesToEveryEmulatorThatAskedForThisPhone() {
        dsu.handle("cemu", Emulator.subscribe(1, 0))                 // slot 0
        dsu.handle("dolphin", Emulator.subscribe(0))                 // every controller
        dsu.handle("yuzu", Emulator.subscribe(2, 0, DsuProtocol.MAC)) // this phone's MAC
        dsu.handle("other", Emulator.subscribe(1, 2))                // slot 2: not this phone
        assertTrue("subscribing gets no answer of its own", sent.isEmpty())
        assertEquals(3, dsu.listeners)
        dsu.onMotion(SAMPLE); dsu.onMotion(SAMPLE.copy(yaw = 9f))
        assertEquals(listOf(1L, 2L), sentTo("cemu").map { it.u32(32) })
        assertEquals(9f, sentTo("dolphin").last().f32(92))
        assertEquals(2, sentTo("yuzu").size)
        assertTrue(sentTo("other").isEmpty())
    }

    @Test fun emulatorsThatStopAskingAreForgotten() {
        dsu.handle("cemu", Emulator.subscribe(0))
        now += 4_000
        dsu.handle("cemu", Emulator.subscribe(0)) // still there
        now += 4_000
        dsu.tick()
        assertEquals(1, dsu.listeners)
        now += DsuSessions.CLIENT_TIMEOUT_MS
        dsu.tick()
        assertEquals(0, dsu.listeners)
        dsu.onMotion(SAMPLE)
        assertTrue(sent.isEmpty())
    }

    @Test fun brokenRequestsAreIgnored() {
        dsu.handle("cemu", byteArrayOf(1, 2, 3))
        dsu.handle("cemu", Emulator.request(DsuProtocol.TYPE_INFO, 1))             // count without slots
        dsu.handle("cemu", Emulator.request(DsuProtocol.TYPE_INFO, 1, 0, 0, 0, 7)) // slot 7 does not exist
        dsu.handle("cemu", Emulator.request(DsuProtocol.TYPE_DATA))                // no flags
        dsu.handle("cemu", Emulator.request(0x999999))
        assertTrue(sent.isEmpty())
        assertEquals(0, dsu.listeners)
    }
}

/** The real server on this computer's loopback, with a pretend emulator. */
class UdpDsuServerTest {
    private fun freePort() = DatagramSocket(0, InetAddress.getLoopbackAddress()).use { it.localPort }

    private val log = mutableListOf<String>()

    private fun waitFor(what: String, ok: () -> Boolean) {
        val until = System.currentTimeMillis() + 3_000
        while (!ok() && System.currentTimeMillis() < until) Thread.sleep(5)
        assertTrue("$what (server log: ${synchronized(log) { log.toList() }})", ok())
    }

    private fun DatagramSocket.receivePacket(): ByteArray {
        val p = DatagramPacket(ByteArray(1500), 1500)
        receive(p)
        return p.data.copyOf(p.length)
    }

    @Test fun anEmulatorAsksThePhoneAndGetsItsMotion() {
        val port = freePort()
        val server = UdpDsuServer({ synchronized(log) { log += it } }, port)
        try {
            server.start()
            waitFor("ready") { synchronized(log) { log.any { "ready" in it } } }
            assertNull("no error: $log", server.error.value)
            DatagramSocket(0, InetAddress.getLoopbackAddress()).use { emulator ->
                emulator.soTimeout = 3_000
                val phone = InetSocketAddress(InetAddress.getLoopbackAddress(), port)
                fun ask(b: ByteArray) = emulator.send(DatagramPacket(b, b.size, phone))

                ask(Emulator.version())
                assertEquals(DsuProtocol.TYPE_VERSION.toLong(), emulator.receivePacket().u32(16))
                ask(Emulator.info(0))
                assertEquals("slot 0 connected", 2, emulator.receivePacket()[21].toInt())

                server.send(SAMPLE) // nobody listens yet: nothing goes out
                ask(Emulator.subscribe(1, 0))
                waitFor("the emulator listens") { server.listeners.value == 1 }
                server.send(SAMPLE.copy(yaw = 42f))
                val b = emulator.receivePacket()
                assertEquals(DsuProtocol.DATA_PACKET, b.size)
                assertEquals(42f, b.f32(92))
                assertEquals(-1f, b.f32(80))

                server.stop()
                waitFor("closed") { synchronized(log) { log.any { "closed" in it } } }
                assertEquals(0, server.listeners.value)
                ask(Emulator.version())
                // nothing comes back: a timeout, or on some systems "port unreachable"
                assertTrue("nobody answers after closing", runCatching { emulator.receivePacket() }.isFailure)
            }
        } finally {
            server.close()
        }
    }

    @Test fun aPortInUseIsReportedNotThrown() {
        DatagramSocket(null).use { other ->
            other.bind(InetSocketAddress(0)) // another app on the phone holds the port
            val server = UdpDsuServer({}, other.localPort)
            try {
                server.start()
                waitFor("error shown") { server.error.value != null }
                assertTrue(server.error.value!!.contains("in use"))
            } finally {
                server.close()
            }
        }
    }

    @Test fun addressesAreIpv4OnlyAndNeverLoopback() {
        for (a in UdpDsuServer.localAddresses()) {
            assertTrue(a, Regex("""\d+\.\d+\.\d+\.\d+""").matches(a))
            assertFalse(a, a.startsWith("127."))
        }
    }
}

/** MOCK server: tests decide when an emulator listens. */
class FakeMotionServer(var addrs: List<String> = listOf("192.168.1.23")) : MotionServer {
    override val port = DsuProtocol.PORT
    override val listeners = MutableStateFlow(0)
    override val error = MutableStateFlow<String?>(null)
    var running = false
    var starts = 0
    val sent = mutableListOf<MotionPacket>()
    override fun start() { if (!running) { running = true; starts++ } }
    override fun stop() { running = false; listeners.value = 0 }
    override fun send(motion: MotionPacket) { if (running && listeners.value > 0) sent += motion }
    override fun addresses() = addrs
    fun emulatorListens() { check(running) { "an emulator can only find a running server" }; listeners.value = 1 }
}

// ------------------------------------------------------------------ view model (MOCK Bluetooth, MOCK sensors, MOCK server)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionSensorViewModelTest {
    private val hid = FakeHid312()
    private val link = FakePcLink()
    private val motion = FakeMotionSource()
    private val server = FakeMotionServer()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            motionSource = motion, pcLink = link, motionServer = server)
        vm.onPermissionsChanged(true); vm.onForeground()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun connectBluetooth() {
        vm.register()
        hid.inner.emit(HidEvent.AppStatusChanged(true))
        hid.inner.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
    }

    private fun emulatorListens() { server.emulatorListens(); idle() }

    private var t = 0L
    /** The phone turning right while held upright in landscape. */
    private fun turnRight(n: Int) = repeat(n) {
        t += 5_000_000L
        motion.listener?.invoke(accel(UPRIGHT, t, 1))
        motion.listener?.invoke(gyro(Vec3(0f, -0.5f, 0f), t, 1))
    }

    @Test fun offByDefaultNothingNewRuns() {
        vm.navigate(Screen.CONTROLLER)
        assertFalse(vm.profiles.value.motionSensor)
        assertFalse("no server", server.running)
        assertFalse("no sensors", motion.running)
    }

    @Test fun switchingItOnOpensTheServerAndNothingElse() {
        vm.setMotionSensor(true)
        assertTrue(vm.profiles.value.motionSensor)
        assertTrue(server.running)
        assertEquals("no Wi-Fi link to ZorinBridge", 0, link.starts)
        assertFalse(vm.wifiController)
        assertFalse("no emulator yet: no sensors", motion.running)
    }

    @Test fun motionIsSentOnlyOnTheControllerWhileAnEmulatorListens() {
        vm.setMotionSensor(true)
        emulatorListens()
        assertFalse("not on the home screen", motion.running)
        vm.navigate(Screen.CONTROLLER)
        assertTrue(motion.running)
        turnRight(20)
        assertEquals(20, server.sent.size)
        assertEquals("turning right", 28.6f, server.sent.last().yaw, 0.1f)
        assertEquals("held upright", -1f, server.sent.last().accelY, 1e-3f)
        server.listeners.value = 0; idle()
        assertFalse("the emulator went away: sensors off", motion.running)
        emulatorListens()
        assertTrue(motion.running)
        vm.navigate(Screen.HOME)
        assertFalse(motion.running)
    }

    @Test fun buttonsAndSticksAreNotTouchedAndStillGoOverBluetooth() {
        connectBluetooth()
        vm.setMotionSensor(true)
        emulatorListens()
        vm.navigate(Screen.CONTROLLER)
        val sent = hid.inner.sent.size
        turnRight(40)
        assertTrue(server.sent.isNotEmpty())
        assertEquals("no report from the motion", sent, hid.inner.sent.size)
        assertEquals(GamepadState.NEUTRAL, vm.gamepad.value)
        vm.input.setButton(ControllerButton.CROSS, true)
        assertTrue("presses still go over Bluetooth", hid.inner.sent.size > sent)
        assertTrue("nothing over Wi-Fi", link.reports.isEmpty())
    }

    @Test fun gyroAimKeepsItsSensorsWhenMotionIsSwitchedOffAndTheOtherWayRound() {
        vm.setGyroEnabled(true)
        vm.setMotionSensor(true)
        emulatorListens()
        vm.navigate(Screen.CONTROLLER)
        assertTrue(motion.running)
        vm.setMotionSensor(false)
        assertFalse("server closed", server.running)
        assertTrue("gyro aim still runs", motion.running)
        assertTrue(vm.gyroRunning.value)
        vm.setMotionSensor(true)
        emulatorListens()
        vm.setGyroEnabled(false)
        assertTrue("motion still runs", motion.running)
        val before = server.sent.size
        turnRight(10)
        assertTrue(server.sent.size > before)
        assertEquals("gyro aim off: the right stick stays centred", 0, vm.gamepad.value.rightX)
    }

    @Test fun theAppInTheBackgroundClosesTheServerAndStopsTheSensors() {
        vm.setMotionSensor(true)
        emulatorListens()
        vm.navigate(Screen.CONTROLLER)
        vm.onBackground()
        assertFalse(server.running)
        assertFalse(motion.running)
        vm.onForeground()
        assertTrue("back: the server opens again", server.running)
    }

    @Test fun aPhoneWithoutGyroscopeNeverOpensTheServer() {
        val noGyro = FakeMotionSource(MotionStatus(hasGyroscope = false, hasAccelerometer = true))
        val s = FakeMotionServer()
        val vm2 = MainViewModel(FakeHid312(), MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            motionSource = noGyro, motionServer = s)
        vm2.onPermissionsChanged(true); vm2.onForeground()
        vm2.setMotionSensor(true)
        vm2.navigate(Screen.CONTROLLER)
        assertFalse(s.running)
        assertEquals(0, noGyro.starts)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MotionSensorSavedTest {
    private val disk = CoroutineScope(Dispatchers.Unconfined)
    @After fun tearDown() = disk.cancel()

    @Test fun theSavedChoiceOpensTheServerWhenTheAppStarts() {
        val server = FakeMotionServer()
        val saved = ProfileCodec.encode(DefaultProfiles.store().copy(motionSensor = true))
        val vm = MainViewModel(FakeHid312(), MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = SettingsRepository(InMemoryTextStorage(saved), disk), motionSource = FakeMotionSource(), motionServer = server)
        assertFalse("not before the app is visible", server.running)
        vm.onPermissionsChanged(true); vm.onForeground()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(vm.profiles.value.motionSensor)
        assertTrue(server.running)
    }
}

// ------------------------------------------------------------------ real UI (landscape), MOCK Bluetooth and server

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class MotionSensorSwitchUiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private lateinit var server: FakeMotionServer
    private lateinit var vm: MainViewModel

    private fun start(motion: FakeMotionSource = FakeMotionSource(), s: FakeMotionServer = FakeMotionServer()) {
        server = s
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            motionSource = motion, motionServer = s)
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle {
            vm.onPermissionsChanged(true); vm.onForeground(); vm.register()
            hid.emit(HidEvent.AppStatusChanged(true)); hid.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
            vm.navigate(Screen.CONTROLLER)
        }
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Settings").performClick()
        rule.onNodeWithTag("controllerSettings").assertIsDisplayed()
    }

    @Test fun theSwitchIsInSettingsAndChangesOnlyItself() {
        start()
        val before = rule.runOnIdle { vm.profiles.value }
        rule.onNodeWithTag("set_motion").performScrollTo().assertIsOff()
        rule.onNodeWithText("Motion sensor").assertIsDisplayed()
        rule.onNodeWithTag("set_motion").performClick()
        rule.onNodeWithTag("set_motion").assertIsOn()
        rule.runOnIdle { assertEquals("only the Motion sensor changed", before.copy(motionSensor = true), vm.profiles.value) }
        rule.onNodeWithTag("set_motion").performClick()
        rule.runOnIdle { assertEquals(before, vm.profiles.value) }
    }

    @Test fun itShowsTheAddressToTypeAndWhenTheEmulatorIsConnected() {
        start()
        rule.onNodeWithTag("set_motion").performScrollTo().performClick()
        rule.onNodeWithTag("motionAddress").assertTextContains("192.168.1.23", substring = true)
        rule.onNodeWithTag("motionAddress").assertTextContains("26760", substring = true)
        rule.onNodeWithTag("motionHint").assertTextContains("DSU", substring = true)
        rule.runOnIdle { server.emulatorListens() }
        rule.onNodeWithTag("motionHint").assertTextContains("Connected", substring = true)
    }

    @Test fun withoutWifiItSaysSo() {
        start(s = FakeMotionServer(addrs = emptyList()))
        rule.onNodeWithTag("set_motion").performScrollTo().performClick()
        rule.onNodeWithTag("motionHint").assertTextContains("same Wi-Fi", substring = true)
        rule.onNodeWithTag("motionAddress").assertDoesNotExist()
    }

    @Test fun aPhoneWithoutGyroscopeCannotSwitchItOn() {
        start(FakeMotionSource(MotionStatus(hasGyroscope = false, hasAccelerometer = true)))
        rule.onNodeWithTag("set_motion").performScrollTo().assertIsNotEnabled()
        rule.onNodeWithTag("motionHint").assertTextContains("no gyroscope", substring = true)
    }
}
