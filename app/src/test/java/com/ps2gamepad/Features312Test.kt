package com.ps2gamepad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.ps2gamepad.bluetooth.HidDescriptor
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidReportManager
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.controller.ControllerInputManager
import com.ps2gamepad.controller.ReportSink
import com.ps2gamepad.controller.StickVector
import com.ps2gamepad.feedback.Rumble
import com.ps2gamepad.feedback.RumbleMix
import com.ps2gamepad.link.LinkPhase
import com.ps2gamepad.link.LinkProtocol
import com.ps2gamepad.link.LinkState
import com.ps2gamepad.link.PcLink
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ButtonMode
import com.ps2gamepad.model.ControlId
import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.ExtraButton
import com.ps2gamepad.model.GamepadState
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.PlayExtras
import com.ps2gamepad.model.Stick
import com.ps2gamepad.model.TiltSteering
import com.ps2gamepad.motion.TiltSteerEngine
import com.ps2gamepad.settings.ProfileCodec
import com.ps2gamepad.ui.App
import com.ps2gamepad.ui.AppActions
import com.ps2gamepad.ui.MainViewModel
import com.ps2gamepad.ui.Screen
import com.ps2gamepad.ui.controller.analogTriggerDepth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** MOCK Wi-Fi link: tests decide when ZorinBridge answers. */
class FakePcLink : PcLink {
    val s = MutableStateFlow(LinkState())
    override val state: StateFlow<LinkState> = s
    var config: com.ps2gamepad.link.LinkConfig? = null
    var starts = 0; var stops = 0
    val reports = mutableListOf<ByteArray>()
    val keys = mutableListOf<Set<Int>>()
    var rumble: ((Int, Int) -> Unit)? = null
    /** Like the real link: starting again with the same config while running does nothing. */
    override fun start(config: com.ps2gamepad.link.LinkConfig) {
        if (s.value.phase != LinkPhase.OFF && this.config == config) return
        this.config = config; starts++
        if (s.value.phase == LinkPhase.OFF) s.value = LinkState(LinkPhase.SEARCHING)
    }
    override fun stop() { stops++; s.value = LinkState() }
    fun bridgeAnswers() { s.value = LinkState(LinkPhase.CONNECTED, "GAMING-PC", "192.168.1.20", 12) }
    override fun sendReport(report: ByteArray): Boolean { if (!s.value.connected) return false; reports += report; return true }
    override fun moveMouse(dx: Int, dy: Int, wheel: Int) {}
    override fun setMouseButtons(buttons: Int) {}
    override fun setKeys(held: Set<Int>) { keys += held }
    override fun sendText(text: String) {}
    override fun setRumbleListener(listener: ((strong: Int, weak: Int) -> Unit)?) { rumble = listener }
}

class FakeRumble : Rumble {
    val played = mutableListOf<Triple<Int, Int, Float>>()
    var stops = 0
    override fun play(strong: Int, weak: Int, strength: Float) { played += Triple(strong, weak, strength) }
    override fun stop() { stops++ }
}

/** FakeHid that also records the 3.12.0 descriptor choice and lets tests send rumble. */
class FakeHid312 : com.ps2gamepad.bluetooth.HidController {
    val inner = FakeHid()
    var advanced = false
    val registeredAdvanced = mutableListOf<Boolean>()
    var rumbleFromPc: ((Int, Int) -> Unit)? = null
    override val state get() = inner.state
    override val stats get() = inner.stats
    override fun setAdvancedReports(on: Boolean) { advanced = on }
    override fun setRumbleListener(listener: ((strong: Int, weak: Int) -> Unit)?) { rumbleFromPc = listener }
    override fun setExtendedReports(on: Boolean) = inner.setExtendedReports(on)
    override fun setControllerName(name: String) = inner.setControllerName(name)
    override fun register(autoConnectPlugged: Boolean) { registeredAdvanced += advanced; inner.register(autoConnectPlugged) }
    override fun unregister() = inner.unregister()
    override fun connect(address: String) = inner.connect(address)
    override fun disconnect() = inner.disconnect()
    override fun sendReport(report: ByteArray, eventUptimeMs: Long) = inner.sendReport(report, eventUptimeMs)
    override fun onBluetoothOff() = inner.onBluetoothOff()
    override fun close() = inner.close()
    override fun setPowerSaving(on: Boolean) = inner.setPowerSaving(on)
}

// ------------------------------------------------------------------ pure logic

class AdvancedDescriptorTest {
    @Test fun withoutTheOptionTheDescriptorIsByteForByteTheOldOne() {
        assertArrayEquals(HidDescriptor.REPORT_DESCRIPTOR, HidDescriptor.descriptor(extended = false, advanced = false))
        assertArrayEquals(HidDescriptor.REPORT_DESCRIPTOR_EXTENDED, HidDescriptor.descriptor(extended = true, advanced = false))
    }

    @Test fun theAdvancedDescriptorOnlyAppends() {
        for (ext in listOf(false, true)) {
            val old = HidDescriptor.descriptor(ext)
            val adv = HidDescriptor.descriptor(ext, advanced = true)
            // everything before the old End Collection is unchanged: buttons, hat and X/Y/Z/Rz keep their numbers
            assertArrayEquals(old.copyOfRange(0, old.size - 1), adv.copyOfRange(0, old.size - 1))
            assertEquals(0xC0.toByte(), adv.last())
            val tail = adv.copyOfRange(old.size - 1, adv.size).map { it.toInt() and 0xFF }
            assertTrue("Slider", tail.windowed(2).contains(listOf(0x09, 0x36)))
            assertTrue("Dial", tail.windowed(2).contains(listOf(0x09, 0x37)))
            assertTrue("rumble output report id 2", tail.windowed(2).contains(listOf(0x85, 2)))
            assertTrue("an Output item", tail.windowed(2).contains(listOf(0x91, 0x02)))
        }
    }

    @Test fun everyLayoutHasItsOwnLength() {
        assertEquals(listOf(6, 7, 8, 9), listOf(false to false, true to false, false to true, true to true).map { (e, a) -> HidDescriptor.reportLength(e, a) })
    }
}

class AdvancedReportTest {
    private val s = GamepadState(buttons = ControllerButton.L2.mask, leftX = 10, diagonals = 0b1000_0001, leftTrigger = 120, rightTrigger = 255)

    @Test fun oldReportsAreUnchanged() {
        assertArrayEquals(HidReportManager.encode(s.copy(leftTrigger = 0, rightTrigger = 0)), HidReportManager.encode(s))
        assertEquals(6, HidReportManager.encode(s).size)
        assertEquals(7, HidReportManager.encode(s, extended = true).size)
    }

    @Test fun triggersAreAppendedAndDecoded() {
        val t = HidReportManager.encode(s, advanced = true)
        assertEquals(8, t.size)
        val d = HidReportManager.decode(t)
        assertEquals(120, d.leftTrigger); assertEquals(255, d.rightTrigger); assertEquals(0, d.diagonals)
        val all = HidReportManager.decode(HidReportManager.encode(s, extended = true, advanced = true))
        assertEquals(0b1000_0001, all.diagonals); assertEquals(120, all.leftTrigger)
    }

    @Test fun fitMovesBytesToTheRegisteredLayout() {
        val all = HidReportManager.encode(s, extended = true, advanced = true)
        // registered without triggers: the diagonal byte stays, the triggers go
        assertArrayEquals(HidReportManager.encode(s, extended = true), HidReportManager.fit(all, extended = true))
        // registered with triggers only: the trigger bytes move into the diagonal byte's place
        assertArrayEquals(HidReportManager.encode(s, advanced = true), HidReportManager.fit(all, extended = false, advanced = true))
        // growing: nothing pressed in the new bytes
        val grown = HidReportManager.decode(HidReportManager.fit(HidReportManager.encode(s), extended = true, advanced = true))
        assertEquals(0, grown.diagonals); assertEquals(0, grown.leftTrigger)
    }

    @Test fun triggerMovementIsNotADigitalChange() {
        val a = HidReportManager.encode(s, advanced = true)
        val b = HidReportManager.encode(s.copy(leftTrigger = 30), advanced = true)
        assertTrue(HidReportManager.sameDigitalState(a, b)) // coalesced like stick movement
        assertFalse(HidReportManager.analogCentred(HidReportManager.encode(GamepadState(leftTrigger = 1), advanced = true)))
        assertTrue(HidReportManager.analogCentred(HidReportManager.encode(GamepadState(), advanced = true)))
    }

    @Test fun rumbleReportsAreRecognised() {
        assertEquals(200 to 30, HidReportManager.parseRumble(2, byteArrayOf(200.toByte(), 30)))
        assertEquals(200 to 30, HidReportManager.parseRumble(0, byteArrayOf(2, 200.toByte(), 30)))
        assertNull(HidReportManager.parseRumble(1, byteArrayOf(1, 2)))
        assertNull(HidReportManager.parseRumble(2, null))
    }

    @Test fun rumbleMix() {
        assertEquals(0, RumbleMix.amplitude(0, 0, 1f))
        assertEquals(255, RumbleMix.amplitude(255, 0, 1f))
        assertEquals(0, RumbleMix.amplitude(255, 255, 0f))
        assertEquals(127, RumbleMix.amplitude(255, 0, 0.5f))
        assertTrue(RumbleMix.amplitude(0, 100, 1f) in 1..100) // the small motor alone still vibrates, a bit less
    }
}

class TriggerAndTiltInputTest {
    private val sent = mutableListOf<ByteArray>()
    private val input = ControllerInputManager(ReportSink { r, _ -> sent += r; true }, clock = { 0L })

    @Test fun analogTriggersOnlyGoOutWithTheAdvancedReport() {
        input.setTriggerFrom("L2", ControllerButton.L2, 100)
        assertEquals(6, sent.last().size) // the option is off: the report is the old one
        input.advancedReports = true
        input.setTriggerFrom("L2", ControllerButton.L2, 150)
        assertEquals(150, HidReportManager.decode(sent.last()).leftTrigger)
    }

    @Test fun theDeepestHolderCountsAndReleaseAllClears() {
        input.advancedReports = true
        input.setTriggerFrom("a", ControllerButton.R2, 80)
        input.setTriggerFrom("b", ControllerButton.R2, 200)
        assertEquals(200, input.state.value.rightTrigger)
        input.setTriggerFrom("b", ControllerButton.R2, null)
        assertEquals(80, input.state.value.rightTrigger)
        input.releaseAll()
        assertEquals(0, input.state.value.rightTrigger)
    }

    @Test fun tiltSteersTheLeftStickButTheThumbWins() {
        input.setTiltStick(StickVector(-1f, 0f))
        assertEquals(-127, input.state.value.leftX)
        input.setStick(Stick.LEFT, StickVector(0.5f, 0f))
        assertTrue(input.state.value.leftX > 0) // thumb on the stick
        input.setStick(Stick.LEFT, StickVector.ZERO)
        assertEquals(-127, input.state.value.leftX) // thumb off: back to the tilt
        input.releaseAll()
        assertEquals(0, input.state.value.leftX)
    }

    @Test fun withoutTiltTheLeftStickIsUnchanged() {
        input.setStick(Stick.LEFT, StickVector(0.3f, -0.4f))
        val a = input.state.value
        input.setStick(Stick.LEFT, StickVector.ZERO)
        assertEquals(0, input.state.value.leftX); assertEquals(0, input.state.value.leftY)
        assertTrue(a.leftX > 0 && a.leftY < 0)
    }
}

class TiltSteerTest {
    private val t = TiltSteering(enabled = true, maxAngle = 30f, deadZone = 2f)

    @Test fun deadZoneLockAndDirection() {
        assertEquals(0f, TiltSteerEngine.steer(1.5f, t), 0f)
        assertEquals(-1f, TiltSteerEngine.steer(30f, t), 1e-4f)   // turned left (right end up) = full left
        assertEquals(1f, TiltSteerEngine.steer(-45f, t), 1e-4f)   // beyond full lock: saturates
        assertEquals(-0.5f, TiltSteerEngine.steer(16f, t), 1e-4f) // linear after the dead zone
    }

    @Test fun centreAndInvert() {
        val c = t.copy(centerAngle = 10f)
        assertEquals(0f, TiltSteerEngine.steer(10f, c), 0f)
        assertEquals(1f, TiltSteerEngine.steer(30f, t.copy(invert = true)), 1e-4f)
        assertEquals(0f, TiltSteerEngine.steer(Float.NaN, t), 0f)
    }
}

class TurboTriggerFeelTest {
    @Test fun triggerDepthFromFingerHeight() {
        assertTrue(analogTriggerDepth(0f) in 40..60)  // the top edge: a light press
        assertEquals(255, analogTriggerDepth(0.7f))   // the lower 30 %: full
        assertEquals(255, analogTriggerDepth(1f))
        assertTrue(analogTriggerDepth(0.35f) in 130..170)
    }

    @Test fun extrasAreSanitizedAndOldSavesLoad() {
        val messy = PlayExtras(turboHz = 500, ghostOpacity = 0f, buttonModes = mapOf(ControlId.DPAD to ButtonMode.TURBO, ControlId.L1 to ButtonMode.NORMAL, ControlId.R1 to ButtonMode.TOGGLE))
        val s = messy.sanitized()
        assertEquals(PlayExtras.MAX_TURBO_HZ, s.turboHz)
        assertEquals(PlayExtras.MIN_GHOST_OPACITY, s.ghostOpacity, 0f)
        assertEquals(mapOf(ControlId.R1 to ButtonMode.TOGGLE), s.buttonModes) // D-pad cannot turbo; Normal is not stored
        // a save from 3.11 has none of the new fields: everything new is off
        val old = ProfileCodec.decode("""{"activeId":"default","profiles":[{"id":"default","name":"Default"}]}""")
        assertEquals(PlayExtras(), old.active.extras)
        assertFalse(old.advancedController); assertFalse(old.pcLink.enabled); assertEquals(1f, old.rumbleStrength, 0f)
    }

    @Test fun pcKeyButtonsSurviveSaving() {
        val e = ExtraButton("k", ControllerButton.CROSS, pcKey = 0x51, mode = ButtonMode.NORMAL)
        assertTrue(e.isPcKey)
        assertEquals(null, ExtraButton("x", ControllerButton.CROSS, pcKey = 999).sanitized().pcKey)
    }
}

class LinkProtocolTest {
    @Test fun messagesHaveTheSharedLayout() {
        assertArrayEquals(byteArrayOf('P'.code.toByte(), 'L'.code.toByte(), 1, 0x10), LinkProtocol.discover())
        val h = LinkProtocol.hello(2, controller = true, name = "ZORIN Wi-Fi P2")
        assertEquals(0x01, h[3].toInt()); assertEquals(2, h[4].toInt()); assertEquals(1, h[5].toInt())
        assertEquals("ZORIN Wi-Fi P2", String(h, 6, h.size - 6))
        val r = LinkProtocol.report(0x1234, byteArrayOf(1, 2, 3, 4, 5, 6))
        assertEquals(0x12, r[4].toInt()); assertEquals(0x34, r[5].toInt()); assertEquals(12, r.size)
        val m = LinkProtocol.mouse(1, -5, 300, -1, 1)
        assertEquals(12, m.size); assertEquals(1, m[11].toInt()); assertEquals(-1, m[10].toInt())
        val k = LinkProtocol.keys(9, listOf(0x57, 0x10, 0x57, 999))
        assertEquals(2, k[6].toInt()) // duplicates and invalid keys dropped
    }

    @Test fun pcMessagesParse() {
        fun msg(type: Int, vararg p: Int) = byteArrayOf('P'.code.toByte(), 'L'.code.toByte(), 1, type.toByte()) + p.map { it.toByte() }.toByteArray()
        assertEquals(LinkProtocol.Incoming.Welcome(3), LinkProtocol.parse(msg(0x81, 3)))
        assertEquals(LinkProtocol.Incoming.Rumble(255, 7), LinkProtocol.parse(msg(0x82, 255, 7)))
        val ping = LinkProtocol.ping(987654321L)
        val pong = ping.copyOf().also { it[3] = 0x83.toByte() }
        assertEquals(LinkProtocol.Incoming.Pong(987654321L), LinkProtocol.parse(pong))
        assertEquals(LinkProtocol.Incoming.Offer("PC"), LinkProtocol.parse(msg(0x90, 'P'.code, 'C'.code)))
        assertNull(LinkProtocol.parse(byteArrayOf(1, 2, 3, 4)))
        assertNull(LinkProtocol.parse(msg(0x82, 1))) // too short
    }

    @Test fun sequenceNumbersWrap() {
        assertTrue(LinkProtocol.isNewer(1, 0)); assertFalse(LinkProtocol.isNewer(0, 1)); assertTrue(LinkProtocol.isNewer(0, 65535))
    }
}

// ------------------------------------------------------------------ view model (MOCK Bluetooth, MOCK Wi-Fi)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Features312ViewModelTest {
    private val hid = FakeHid312()
    private val link = FakePcLink()
    private val rumble = FakeRumble()
    private val motion = FakeMotionSource()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            motionSource = motion, pcLink = link, rumble = rumble)
        vm.onPermissionsChanged(true); vm.onForeground()
    }

    private fun connectBluetooth() {
        vm.register()
        hid.inner.emit(HidEvent.AppStatusChanged(true))
        hid.inner.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
    }

    @Test fun nothingNewRunsByDefault() {
        assertEquals(0, link.starts)
        assertFalse(hid.advanced)
        connectBluetooth()
        assertEquals(listOf(false), hid.registeredAdvanced)
        vm.input.setButton(ControllerButton.CROSS, true)
        assertEquals(6, hid.inner.sent.last().size) // the same report as 3.11
    }

    @Test fun advancedControllerRegistersAgainWithTheNewDescriptor() {
        connectBluetooth()
        vm.setAdvancedController(true)
        assertTrue(hid.advanced)
        assertEquals("the running gamepad is stopped (pair again once)", 1, hid.inner.unregisterCalls)
        vm.register()
        assertEquals(listOf(false, true), hid.registeredAdvanced)
        assertTrue(vm.input.advancedReports)
    }

    @Test fun rumbleFromTheBridgeVibratesWithTheChosenStrength() {
        connectBluetooth()
        vm.setRumbleStrength(0.5f)
        hid.rumbleFromPc!!.invoke(200, 10)
        assertEquals(Triple(200, 10, 0.5f), rumble.played.last())
        hid.rumbleFromPc!!.invoke(0, 0)
        assertTrue(rumble.stops > 0)
        val stops = rumble.stops
        hid.inner.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_DISCONNECTED))
        assertTrue("disconnect stops the rumble", rumble.stops > stops)
    }

    @Test fun wifiLinkStartsOnlyWhenTurnedOnAndStopsInTheBackground() {
        vm.updatePcLink { it.copy(enabled = true) }
        assertEquals(1, link.starts)
        assertEquals(false, link.config?.controller)
        vm.onBackground()
        assertEquals(LinkPhase.OFF, link.s.value.phase)
        vm.onForeground()
        assertTrue(link.starts >= 2)
    }

    @Test fun controllerOverWifiSendsOnlyOverWifi() {
        connectBluetooth()
        vm.updatePcLink { it.copy(enabled = true, controllerOverWifi = true) }
        assertEquals(true, link.config?.controller)
        // 3.14.1: ZorinBridge not there (yet): the presses go over Bluetooth instead of being lost
        assertTrue("Bluetooth still carries the presses", vm.inputsReachPc())
        val btFirst = hid.inner.sent.size
        vm.input.setButton(ControllerButton.SQUARE, true); vm.input.setButton(ControllerButton.SQUARE, false)
        assertTrue("sent over Bluetooth while ZorinBridge is not connected", hid.inner.sent.size > btFirst)
        assertTrue(link.reports.isEmpty())
        link.bridgeAnswers()
        assertTrue(vm.inputsReachPc())
        val btBefore = hid.inner.sent.size
        vm.input.setButton(ControllerButton.CROSS, true)
        assertEquals("never both: the PC would see two controllers", btBefore, hid.inner.sent.size)
        val r = HidReportManager.decode(link.reports.last())
        assertTrue(r.isPressed(ControllerButton.CROSS))
        assertEquals("trigger bytes always go over Wi-Fi", 8, link.reports.last().size)
        link.rumble!!.invoke(90, 0)
        assertEquals(90, rumble.played.last().first)
    }

    @Test fun controllerOverWifiFallsBackToBluetoothWhenZorinBridgeGoesAway() {
        connectBluetooth()
        vm.updatePcLink { it.copy(enabled = true, controllerOverWifi = true) }
        link.bridgeAnswers()
        vm.input.setButton(ControllerButton.CROSS, true)
        assertTrue(HidReportManager.decode(link.reports.last()).isPressed(ControllerButton.CROSS))
        // ZorinBridge closed on the PC (or the Wi-Fi dropped)
        link.s.value = LinkState(LinkPhase.SEARCHING)
        assertTrue("still reaches the PC over Bluetooth", vm.inputsReachPc())
        val btBefore = hid.inner.sent.size
        val wifiBefore = link.reports.size
        vm.input.setButton(ControllerButton.CIRCLE, true)
        assertTrue("the press went over Bluetooth", hid.inner.sent.size > btBefore)
        assertTrue(HidReportManager.decode(hid.inner.sent.last()).isPressed(ControllerButton.CIRCLE))
        assertEquals("nothing more over Wi-Fi", wifiBefore, link.reports.size)
    }

    @Test fun pcKeysAreHeldPerSource() {
        vm.updatePcLink { it.copy(enabled = true) }
        vm.setPcKey("a", 0x57, true)
        vm.setPcKey("b", 0x10, true)
        assertEquals(setOf(0x57, 0x10), link.keys.last())
        vm.setPcKey("a", 0x57, false)
        assertEquals(setOf(0x10), link.keys.last())
        vm.releasePcKeys()
        assertEquals(emptySet<Int>(), link.keys.last())
    }

    @Test fun gyroAndTiltShareTheSensors() {
        vm.navigate(Screen.CONTROLLER)
        vm.setGyroEnabled(true)
        vm.setTiltEnabled(true)
        assertTrue(motion.running); assertEquals(1, motion.starts)
        vm.setGyroEnabled(false)
        assertTrue("tilt still needs them", motion.running)
        vm.setTiltEnabled(false)
        assertFalse(motion.running)
        vm.setTiltEnabled(true)
        assertTrue(motion.running)
        vm.navigate(Screen.HOME)
        assertFalse("off the controller: off (battery)", motion.running)
    }

    @Test fun buttonModesAreSavedPerLayout() {
        vm.setButtonMode(ControlId.CROSS, ButtonMode.TURBO)
        vm.setButtonMode(ControlId.L1, ButtonMode.TOGGLE)
        assertEquals(ButtonMode.TURBO, vm.activeProfile.value.extras.modeOf(ControlId.CROSS))
        vm.setButtonMode(ControlId.CROSS, ButtonMode.NORMAL)
        assertEquals(mapOf(ControlId.L1 to ButtonMode.TOGGLE), vm.activeProfile.value.extras.buttonModes)
    }
}

// ------------------------------------------------------------------ real UI (MOCK Bluetooth)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class Features312UiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L })
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle {
            vm.onPermissionsChanged(true); vm.onForeground(); vm.register()
            hid.emit(HidEvent.AppStatusChanged(true)); hid.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
            vm.navigate(Screen.CONTROLLER)
        }
    }

    private fun centreOf(tag: String): Offset {
        val r = rule.onNodeWithTag("controller").fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        return Offset(b.center.x - r.left, b.center.y - r.top)
    }

    private fun tap(tag: String) {
        val p = centreOf(tag)
        rule.onNodeWithTag("controller").performTouchInput { down(0, p); up(0) }
        rule.waitForIdle()
    }

    private val crossHeld get() = HidReportManager.decode(hid.sent.last()).isPressed(ControllerButton.CROSS)

    @Test fun normalButtonIsHeldOnlyWhileTouched() {
        tap("btn_CROSS")
        assertFalse(crossHeld)
    }

    @Test fun toggleButtonStaysDownUntilTheNextTap() {
        rule.runOnIdle { vm.setButtonMode(ControlId.CROSS, ButtonMode.TOGGLE) }
        rule.waitForIdle()
        tap("btn_CROSS")
        assertTrue("held after the finger lifted", crossHeld)
        tap("btn_CROSS")
        assertFalse(crossHeld)
    }

    @Test fun turboButtonRepeatsWhileHeld() {
        rule.runOnIdle { vm.setButtonMode(ControlId.CROSS, ButtonMode.TURBO); vm.updateExtras { it.copy(turboHz = 10) } }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        hid.sent.clear()
        val p = centreOf("btn_CROSS")
        rule.onNodeWithTag("controller").performTouchInput { down(0, p) }
        rule.mainClock.advanceTimeBy(1_000)
        rule.onNodeWithTag("controller").performTouchInput { up(0) }
        rule.mainClock.advanceTimeBy(200)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        val presses = hid.sent.map { HidReportManager.decode(it).isPressed(ControllerButton.CROSS) }
            .zipWithNext().count { (a, b) -> !a && b } + if (hid.sent.isNotEmpty() && HidReportManager.decode(hid.sent.first()).isPressed(ControllerButton.CROSS)) 1 else 0
        assertTrue("about 10 presses in a second, was $presses", presses in 8..12)
        assertFalse("released after the finger lifts", crossHeld)
    }

    @Test fun menuHasTheNewTilesAndStatsShow() {
        rule.runOnIdle { vm.updatePcLink { it.copy(enabled = true) } } // as saved by an earlier version
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Stats").assertIsDisplayed()
        rule.onNodeWithTag("chip_Mouse").assertIsDisplayed()
        rule.onNodeWithTag("chip_Stats").performClick()
        rule.onNodeWithTag("menuClose").performClick()
        rule.onNodeWithTag("statsHud").assertIsDisplayed()
    }

    /** The PC link switch is gone from Settings, so Mouse/Keys is only offered where the link is already on. */
    @Test fun withoutThePcLinkThereIsNoMouseTile() {
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Stats").assertIsDisplayed()
        rule.onNodeWithTag("chip_Mouse").assertDoesNotExist()
    }

    @Test fun mouseAndKeyboardPanelOpensAndCloses() {
        rule.runOnIdle { vm.updatePcLink { it.copy(enabled = true) } } // as saved by an earlier version
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Mouse").performClick()
        rule.onNodeWithTag("touchpadPanel").assertIsDisplayed()
        rule.onNodeWithTag("touchpad_close").performClick()
        rule.onNodeWithTag("touchpadPanel").assertDoesNotExist()
    }
}
