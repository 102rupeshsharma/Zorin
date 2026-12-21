package com.ps2gamepad

import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidReportManager
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.controller.StickVector
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ControllerProfile
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.ProfileStore
import com.ps2gamepad.model.Stick
import com.ps2gamepad.motion.MotionSample
import com.ps2gamepad.motion.SensorKind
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import kotlin.math.abs
import kotlin.math.sign

/*
 * 3.17.0 "Invert gyro up/down" (☰ → Settings): flips only the up/down of gyro aim on the right stick, saved per layout.
 * Real UI and the real gyro aim engine; Bluetooth and the sensors are MOCKS (samples pushed by hand), so this says
 * nothing about a real phone's sensors.
 */

/** Phone held in landscape (display rotation 1), leaning back 45°: gravity's reaction in screen coordinates. */
private val HELD_UP = Vec3(0f, 0.7071f, 0.7071f)

/** Screen → device coordinates for display rotation 1 (what Android's sensors report). */
private fun device(s: Vec3) = Vec3(s.y, -s.x, s.z)

/** Rotation (rad/s, screen coordinates) for tilting the top edge: about the screen's x axis. */
private val TILT = Vec3(0.5f, 0f, 0f)

/** Rotation (rad/s, screen coordinates) for turning right: about "up", clockwise seen from above. */
private val TURN_RIGHT = HELD_UP * -0.5f

/** Pushes [n] samples (5 ms apart) of the phone rotating at [w] into the mock sensors. */
private class Hand(private val motion: FakeMotionSource) {
    private var t = 0L
    fun rotate(w: Vec3, n: Int = 40) = repeat(n) {
        t += 5_000_000L
        val a = device(HELD_UP * 9.81f)
        motion.listener?.invoke(MotionSample(SensorKind.ACCELEROMETER, a.x, a.y, a.z, t, 1))
        val g = device(w)
        motion.listener?.invoke(MotionSample(SensorKind.GYROSCOPE, g.x, g.y, g.z, t, 1))
    }
    /** Hold still long enough for the gyro stick to centre. */
    fun stop() = rotate(Vec3(0f, 0f, 0f), 20)
}

private fun ProfileStore.withActiveGyro(f: (com.ps2gamepad.model.GyroAim) -> com.ps2gamepad.model.GyroAim) =
    copy(profiles = profiles.map { p: ControllerProfile -> if (p.id == activeId) p.copy(gyroAim = f(p.gyroAim)) else p })

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class GyroInvertUiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private val motion = FakeMotionSource()
    private val hand = Hand(motion)
    private val disk = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var vm: MainViewModel

    @After fun tearDown() = disk.cancel()

    private fun start(saved: String? = null, server: FakeMotionServer? = null) {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = SettingsRepository(InMemoryTextStorage(saved), disk), motionSource = motion, motionServer = server)
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle {
            vm.onPermissionsChanged(true); vm.onForeground(); vm.register()
            hid.emit(HidEvent.AppStatusChanged(true)); hid.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
            vm.navigate(Screen.CONTROLLER)
        }
    }

    private fun openSettings() {
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Settings").performClick()
        rule.onNodeWithTag("controllerSettings").assertIsDisplayed()
    }

    private fun closeSettings() {
        // the switch is further down the panel: scroll back up to Close, like a finger would
        rule.onNodeWithTag("chip_Close").performScrollTo().performClick()
        rule.onNodeWithTag("controllerSettings").assertDoesNotExist()
    }

    private fun tapInvert() = rule.onNodeWithTag("set_gyroInvertY").performScrollTo().performClick()

    private fun saved(): ProfileStore = rule.runOnIdle { vm.profiles.value }
    private fun lastReport() = rule.runOnIdle { HidReportManager.decode(hid.sent.last()) }

    /** Up/down of the right stick (rz) and left/right (z) while the phone [w] rotates. */
    private fun rightStickWhile(w: Vec3): HidReportManager.Decoded {
        rule.runOnIdle { hand.rotate(w) }
        val r = lastReport()
        rule.runOnIdle { hand.stop() }
        return r
    }

    @Test fun theSwitchIsInSettingsOffByDefaultAndChangesOnlyItself() {
        start()
        val before = saved()
        openSettings()
        rule.onNodeWithTag("set_gyroInvertY").performScrollTo().assertIsOff()
        rule.onNodeWithText("Invert gyro up/down").assertIsDisplayed()
        tapInvert()
        rule.onNodeWithTag("set_gyroInvertY").assertIsOn()
        val after = saved()
        assertTrue(after.active.gyroAim.invertY)
        assertEquals("only invert up/down changed", before.withActiveGyro { it.copy(invertY = true) }, after)
        assertFalse("left/right is not inverted", after.active.gyroAim.invertX)
        tapInvert()
        rule.onNodeWithTag("set_gyroInvertY").assertIsOff()
        assertEquals("switched off again: everything as before", before, saved())
    }

    @Test fun withItOnTiltingMovesTheRightStickTheOtherWayAndLeftRightStaysTheSame() {
        start()
        rule.runOnIdle { vm.setGyroEnabled(true); assertTrue("sensors on", motion.running) }
        val normalTilt = rightStickWhile(TILT)
        val normalTurn = rightStickWhile(TURN_RIGHT)
        assertTrue("tilting moves the right stick up or down: rz=${normalTilt.rz}", abs(normalTilt.rz) > 10)
        assertTrue("turning right moves it right: z=${normalTurn.z}", normalTurn.z > 10)

        openSettings()
        tapInvert() // while playing: applies at once, nothing restarts
        closeSettings()
        rule.runOnIdle { assertTrue("sensors still on", motion.running) }

        val invertedTilt = rightStickWhile(TILT)
        val invertedTurn = rightStickWhile(TURN_RIGHT)
        assertEquals("the same tilt now goes the other way", -sign(normalTilt.rz.toFloat()), sign(invertedTilt.rz.toFloat()))
        assertEquals("and just as far", abs(normalTilt.rz).toFloat(), abs(invertedTilt.rz).toFloat(), abs(normalTilt.rz) * 0.2f)
        assertTrue("left/right unchanged: z=${invertedTurn.z}", invertedTurn.z > 10)
        assertEquals("turning still the same", normalTurn.z.toFloat(), invertedTurn.z.toFloat(), normalTurn.z * 0.2f)
        assertEquals("tilting moves nothing sideways", 0f, invertedTilt.z.toFloat(), 3f)
    }

    @Test fun theTouchStickIsNotInverted() {
        start()
        openSettings(); tapInvert(); closeSettings()
        rule.runOnIdle { vm.input.setStick(Stick.RIGHT, StickVector(0f, -1f)) } // thumb pushes the right stick up
        assertTrue("touch stick up stays up: rz=${lastReport().rz}", lastReport().rz < -100)
        rule.runOnIdle { vm.input.setStick(Stick.RIGHT, StickVector.ZERO) }
    }

    @Test fun eachLoadoutKeepsItsOwnChoice() {
        start()
        openSettings(); tapInvert(); closeSettings()
        rule.runOnIdle { vm.switchProfile(DefaultProfiles.GOW) }
        openSettings()
        rule.onNodeWithTag("set_gyroInvertY").performScrollTo().assertIsOff()
        closeSettings()
        rule.runOnIdle { vm.switchProfile(DefaultProfiles.STANDARD) }
        openSettings()
        rule.onNodeWithTag("set_gyroInvertY").performScrollTo().assertIsOn()
        val s = saved()
        assertTrue(s.profiles.first { it.id == DefaultProfiles.STANDARD }.gyroAim.invertY)
        assertFalse(s.profiles.first { it.id == DefaultProfiles.GOW }.gyroAim.invertY)
        assertTrue("kept after saving and loading", ProfileCodec.decode(ProfileCodec.encode(s)).profiles.first { it.id == DefaultProfiles.STANDARD }.gyroAim.invertY)
    }

    @Test fun aChoiceSavedByAnEarlierVersionShowsOnAndCanBeSwitchedOff() {
        start(saved = EarlierSave.JSON) // invertY was on when the switch was removed in 3.15.0
        val before = saved()
        openSettings()
        rule.onNodeWithTag("set_gyroInvertY").performScrollTo().assertIsOn()
        tapInvert()
        assertEquals(before.withActiveGyro { it.copy(invertY = false) }, saved())
    }

    @Test fun theMotionSensorIsNotInverted() {
        val server = FakeMotionServer()
        start(server = server)
        rule.runOnIdle {
            vm.setMotionSensor(true); server.emulatorListens()
            shadowOf(Looper.getMainLooper()).idle()
            hand.rotate(TILT)
        }
        val normal = rule.runOnIdle { server.sent.last().pitch }
        openSettings(); tapInvert(); closeSettings()
        rule.runOnIdle { hand.stop(); hand.rotate(TILT) }
        val withInvert = rule.runOnIdle { server.sent.last().pitch }
        assertTrue("the tilt reaches the emulator: $normal", abs(normal) > 10f)
        assertEquals("the emulator gets the same motion", normal, withInvert, abs(normal) * 0.05f)
    }
}
