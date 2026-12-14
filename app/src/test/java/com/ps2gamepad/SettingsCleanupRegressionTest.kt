package com.ps2gamepad

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import com.ps2gamepad.bluetooth.HidDescriptor
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidReportManager
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ButtonMode
import com.ps2gamepad.model.ButtonStyle
import com.ps2gamepad.model.ComboStep
import com.ps2gamepad.model.ControlId
import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.ControllerProfile
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.FaceLabels
import com.ps2gamepad.model.GyroAim
import com.ps2gamepad.model.HapticLevel
import com.ps2gamepad.model.Hat
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.PcLinkSettings
import com.ps2gamepad.model.PlayExtras
import com.ps2gamepad.model.ProfileStore
import com.ps2gamepad.model.Stick
import com.ps2gamepad.model.StickDirection
import com.ps2gamepad.model.TiltSteering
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/*
 * The Settings panel inside the controller was cut down to three things (button style, face buttons, gyro
 * sensitivity) and "+ Button / + Stick / + Combo" left the layout editor. Only CONTROLS were removed. These tests
 * pin down that nothing else moved:
 *  - every option that lost its control is still read from disk, saved again unchanged, and still applied;
 *  - a fresh install gets the same defaults as before (nobody can change them any more, so they are fixed here);
 *  - each of the three controls that are left changes its own value and nothing else;
 *  - the layout editor and the Customize screen (now the only place for size, opacity and stick settings) still work.
 * Bluetooth, Wi-Fi and the sensors are MOCKS: this says nothing about a real phone and PC.
 */

/** What a phone that used every one of those options has on disk (keys as the released app writes them). */
internal object EarlierSave {
    val JSON = """
        {"activeId":"standard","batterySaver":false,"diagonalButtons":true,"advancedController":true,"rumbleStrength":0.4,
         "pcLink":{"enabled":true,"controllerOverWifi":true,"pcAddress":"192.168.1.20"},
         "profiles":[{"id":"standard","name":"Standard PS2","builtIn":true,
           "appearance":{"buttonScale":1.2,"stickScale":0.8,"buttonOpacity":0.7,"haptics":false,"hidden":["L2","R2"]},
           "left":{"sensitivity":1.5},"right":{"sensitivity":0.8},
           "gyroAim":{"enabled":true,"sensitivity":2.0,"gameDeadZone":0.3,"verticalScale":1.2,"invertX":true,"invertY":true},
           "extras":{"buttonModes":{"SELECT":"TOGGLE"},"turboHz":20,"ghostMode":true,"ghostOpacity":0.3,"analogTriggers":true,
                     "hapticLevel":"STRONG","pressSound":true,
                     "tilt":{"enabled":true,"maxAngle":45.0,"deadZone":5.0,"invert":true,"centerAngle":10.0}},
           "extraButtons":[
             {"id":"a","button":"R3","cx":0.5,"cy":0.55},
             {"id":"c","button":"CROSS","cx":0.5,"cy":0.3,"steps":[{"buttons":["L1","R1"]}]},
             {"id":"d","button":"CROSS","cx":0.4,"cy":0.45,"stickDirection":{"stick":"LEFT","dir":"UP_LEFT","ownButton":true}},
             {"id":"k","button":"CROSS","cx":0.6,"cy":0.45,"pcKey":27}]}]}
    """.trimIndent()

    fun store(): ProfileStore = ProfileCodec.decode(JSON)
}

/** [this] with its active layout passed through [f] (used to undo one change and compare the rest). */
private fun ProfileStore.withActive(f: (ControllerProfile) -> ControllerProfile) =
    copy(profiles = profiles.map { if (it.id == activeId) f(it) else it })

// ------------------------------------------------------------------ saved data (no Android needed)

class SavedSettingsCompatibilityTest {
    private val s = EarlierSave.store()
    private val p = s.active

    @Test fun everyOptionThatLostItsControlIsStillRead() {
        // all layouts
        assertFalse(s.batterySaver)
        assertTrue(s.diagonalButtons)
        assertTrue(s.advancedController)
        assertEquals(0.4f, s.rumbleStrength)
        assertEquals(PcLinkSettings(enabled = true, controllerOverWifi = true, pcAddress = "192.168.1.20"), s.pcLink)
        // this layout
        assertEquals(setOf(ControlId.L2, ControlId.R2), p.appearance.hidden)
        assertEquals(listOf(1.2f, 0.8f, 0.7f), listOf(p.appearance.buttonScale, p.appearance.stickScale, p.appearance.buttonOpacity))
        assertFalse(p.appearance.haptics)
        assertEquals(listOf(1.5f, 0.8f), listOf(p.left.sensitivity, p.right.sensitivity))
        assertEquals(GyroAim(enabled = true, sensitivity = 2f, gameDeadZone = 0.3f, verticalScale = 1.2f, invertX = true, invertY = true), p.gyroAim)
        assertEquals(
            PlayExtras(
                buttonModes = mapOf(ControlId.SELECT to ButtonMode.TOGGLE), turboHz = 20, ghostMode = true, ghostOpacity = 0.3f,
                analogTriggers = true, hapticLevel = HapticLevel.STRONG, pressSound = true,
                tilt = TiltSteering(enabled = true, maxAngle = 45f, deadZone = 5f, invert = true, centerAngle = 10f),
            ),
            p.extras,
        )
    }

    @Test fun buttonsAddedEarlierAreStillRead() {
        val byId = p.extraButtons.associateBy { it.id }
        assertEquals(listOf("a", "c", "d", "k"), p.extraButtons.map { it.id })
        assertEquals(ControllerButton.R3, byId.getValue("a").button)
        assertEquals(listOf(ComboStep(setOf(ControllerButton.L1, ControllerButton.R1))), byId.getValue("c").steps)
        assertTrue(byId.getValue("c").isCombo)
        assertEquals(StickDirection(Stick.LEFT, Hat.UP_LEFT, ownButton = true), byId.getValue("d").stickDirection)
        assertEquals(27, byId.getValue("k").pcKey)
        assertTrue(byId.getValue("k").isPcKey)
    }

    @Test fun savingAgainKeepsEveryOneOfThem() {
        assertEquals(s, ProfileCodec.decode(ProfileCodec.encode(s)))
    }

    /** With no control left, these defaults are what every new install plays with from now on. */
    @Test fun aFreshInstallHasTheSameDefaultsAsBefore() {
        val fresh = DefaultProfiles.store()
        assertTrue(fresh.batterySaver)
        assertFalse(fresh.diagonalButtons)
        assertFalse(fresh.advancedController)
        assertEquals(1f, fresh.rumbleStrength)
        assertEquals(PcLinkSettings(enabled = false, controllerOverWifi = false, pcAddress = ""), fresh.pcLink)
        for (layout in fresh.profiles) {
            val g = layout.gyroAim
            assertEquals(layout.name, listOf(1f, 0.2f, 1f, 0.3f), listOf(g.sensitivity, g.gameDeadZone, g.verticalScale, g.smoothing))
            assertEquals(layout.name, listOf(false, false, false), listOf(g.enabled, g.invertX, g.invertY))
            val x = layout.extras
            assertEquals(layout.name, emptyMap<ControlId, ButtonMode>(), x.buttonModes)
            assertEquals(layout.name, 12, x.turboHz)
            assertEquals(layout.name, listOf(false, false, false), listOf(x.ghostMode, x.analogTriggers, x.pressSound))
            assertEquals(layout.name, 0.12f, x.ghostOpacity)
            assertEquals(layout.name, HapticLevel.SYSTEM, x.hapticLevel)
            assertEquals(layout.name, TiltSteering(enabled = false, maxAngle = 30f, deadZone = 2f, invert = false, centerAngle = 0f), x.tilt)
            assertTrue(layout.name, layout.appearance.hidden.isEmpty())
            assertTrue(layout.name, layout.appearance.haptics)
            assertEquals(layout.name, listOf(1f, 1f), listOf(layout.appearance.buttonOpacity, layout.appearance.stickScale))
            assertTrue(layout.name, layout.extraButtons.isEmpty())
        }
    }
}

// ------------------------------------------------------------------ the saved options still do their job

/** A phone that had the options switched on keeps behaving the same, although their switches are gone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SavedOptionsStillApplyTest {
    private val hid = FakeHid312()
    private val link = FakePcLink()
    private val rumble = FakeRumble()
    private val motion = FakeMotionSource()
    private val disk = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = SettingsRepository(InMemoryTextStorage(EarlierSave.JSON), disk),
            motionSource = motion, pcLink = link, rumble = rumble)
        vm.onPermissionsChanged(true); vm.onForeground()
    }

    @After fun tearDown() = disk.cancel()

    private fun connectBluetooth() {
        vm.register()
        hid.inner.emit(HidEvent.AppStatusChanged(true))
        hid.inner.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
    }

    @Test fun startingTheAppRewritesNothing() {
        vm.register(); vm.navigate(Screen.CONTROLLER)
        assertEquals(EarlierSave.store(), vm.profiles.value)
    }

    @Test fun diagonalButtonsAndAnalogTriggersAreStillRegisteredAndSent() {
        connectBluetooth()
        assertEquals(listOf(true), hid.inner.registeredExtended)
        assertEquals(listOf(true), hid.registeredAdvanced)
        vm.input.setButton(ControllerButton.CROSS, true)
        assertEquals("buttons + diagonals + two triggers", HidDescriptor.reportLength(true, true), hid.inner.sent.last().size)
        assertTrue(HidReportManager.decode(hid.inner.sent.last()).isPressed(ControllerButton.CROSS))
    }

    @Test fun batterySaverStaysOff() {
        assertEquals(false, hid.inner.powerSaving)
    }

    @Test fun mappingModeCanStillBeSwitchedOn() {
        vm.navigate(Screen.CONTROLLER)
        assertTrue(vm.setMappingMode(true))
        assertTrue(vm.mappingMode.value)
    }

    @Test fun theWifiLinkStillStartsWithTheSavedAddressAndCarriesTheController() {
        assertEquals(1, link.starts)
        assertEquals("192.168.1.20", link.config?.address)
        assertEquals(true, link.config?.controller)
        connectBluetooth()
        link.bridgeAnswers()
        val overBluetooth = hid.inner.sent.size
        vm.input.setButton(ControllerButton.CROSS, true)
        assertTrue(HidReportManager.decode(link.reports.last()).isPressed(ControllerButton.CROSS))
        assertEquals("never both ways at once", overBluetooth, hid.inner.sent.size)
    }

    @Test fun gameRumbleStillUsesTheSavedStrength() {
        connectBluetooth()
        hid.rumbleFromPc!!.invoke(200, 10)
        assertEquals(Triple(200, 10, 0.4f), rumble.played.last())
    }

    @Test fun gyroAimAndTiltSteeringStillStartOnTheController() {
        assertFalse(motion.running)
        vm.navigate(Screen.CONTROLLER)
        assertTrue(motion.running)
        assertTrue(vm.gyroRunning.value)
    }
}

// ------------------------------------------------------------------ real UI (landscape), MOCK Bluetooth

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w891dp-h411dp-land")
class SettingsPanelChangesNothingElseUiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private val disk = CoroutineScope(Dispatchers.Unconfined)
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = SettingsRepository(InMemoryTextStorage(EarlierSave.JSON), disk), motionSource = FakeMotionSource())
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle {
            vm.onPermissionsChanged(true); vm.onForeground(); vm.register()
            hid.emit(HidEvent.AppStatusChanged(true)); hid.emit(HidEvent.ConnectionChanged(HostDevice("1", "PC"), HidStateReducer.STATE_CONNECTED))
            vm.navigate(Screen.CONTROLLER)
        }
    }

    @After fun tearDown() = disk.cancel()

    private fun saved(): ProfileStore = rule.runOnIdle { vm.profiles.value }

    private fun openSettings() {
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Settings").performClick()
        rule.onNodeWithTag("controllerSettings").assertIsDisplayed()
    }

    private fun openEditor() {
        rule.onNodeWithTag("menuButton").performClick()
        rule.onNodeWithTag("chip_Edit").performClick()
        rule.onNodeWithTag("chip_Save").assertIsDisplayed()
    }

    /** Presses [tag] like a finger on the controller and returns the report sent while it is held. */
    private fun press(tag: String): HidReportManager.Decoded {
        val root = rule.onNodeWithTag("controller")
        val r = root.fetchSemanticsNode().boundsInRoot
        val b = rule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        root.performTouchInput { down(0, Offset(b.center.x - r.left, b.center.y - r.top)) }
        rule.waitForIdle()
        val held = HidReportManager.decode(hid.sent.last())
        root.performTouchInput { up(0) }
        rule.waitForIdle()
        return held
    }

    @Test fun openingAndClosingSettingsSavesNothing() {
        val before = saved()
        openSettings()
        rule.onNodeWithTag("chip_Close").performClick()
        rule.onNodeWithTag("controllerSettings").assertDoesNotExist()
        assertEquals(before, saved())
    }

    @Test fun buttonStyleChangesTheButtonStyleAndNothingElse() {
        val before = saved()
        openSettings()
        rule.onNodeWithTag("style_GLOSSY").performClick()
        val after = saved()
        assertEquals(ButtonStyle.GLOSSY, after.active.appearance.buttonStyle)
        assertEquals("everything else is as it was", before,
            after.withActive { it.copy(appearance = it.appearance.copy(buttonStyle = before.active.appearance.buttonStyle)) })
    }

    @Test fun faceButtonsChangeTheLabelsAndNothingElse() {
        val before = saved()
        openSettings()
        rule.onNodeWithTag("faces_NINTENDO").performClick()
        val after = saved()
        assertEquals(FaceLabels.NINTENDO, after.active.appearance.faceLabels)
        assertEquals("everything else is as it was", before,
            after.withActive { it.copy(appearance = it.appearance.copy(faceLabels = before.active.appearance.faceLabels)) })
    }

    @Test fun gyroSensitivityChangesTheSensitivityAndNothingElse() {
        val before = saved()
        openSettings()
        rule.onNodeWithTag("set_gyroSens").performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
        rule.waitForIdle()
        val after = saved()
        assertEquals(3f, after.active.gyroAim.sensitivity, 0.01f)
        assertEquals("everything else is as it was", before,
            after.withActive { it.copy(gyroAim = it.gyroAim.copy(sensitivity = before.active.gyroAim.sensitivity)) })
    }

    @Test fun aLayoutFromBeforeLooksAndPlaysTheSame() {
        // hidden controls stay hidden, the rest is there
        rule.onNodeWithTag("btn_L2").assertDoesNotExist()
        rule.onNodeWithTag("btn_R2").assertDoesNotExist()
        for (tag in listOf("btn_L1", "btn_R1", "btn_CROSS", "dpad", "stick_left", "stick_right")) rule.onNodeWithTag(tag).assertExists()
        // buttons added earlier are still drawn and still send what they sent
        for (id in listOf("a", "c", "d", "k")) rule.onNodeWithTag("extra_$id").assertExists()
        assertEquals("added R3 button", ControllerButton.R3.mask, press("extra_a").buttons)
        assertEquals("combo L1+R1", ControllerButton.L1.mask or ControllerButton.R1.mask, press("extra_c").buttons)
        val diagonal = press("extra_d")
        assertEquals("left stick up-left as its own button", 1, diagonal.diagonals)
        assertEquals("the stick itself does not move", listOf(0, 0), listOf(diagonal.x, diagonal.y))
        assertEquals("a normal button still sends itself", ControllerButton.CROSS.mask, press("btn_CROSS").buttons)
        assertEquals("everything is released again", 0, HidReportManager.decode(hid.sent.last()).buttons)
    }

    @Test fun theMenuStillOffersEverythingThisPhoneHadOn() {
        rule.onNodeWithTag("menuButton").performClick()
        for (tile in listOf("chip_Home", "chip_Live", "chip_Edit", "chip_Settings", "chip_gyro", "chip_Mapping", "chip_Stats", "chip_Mouse", "chip_Tilt")) {
            rule.onNodeWithTag(tile).assertIsDisplayed()
        }
        rule.onNodeWithText("Gyro ON").assertIsDisplayed()
        rule.onNodeWithText("Tilt ON").assertIsDisplayed()
    }

    @Test fun savingTheEditorWithoutChangesKeepsEverything() {
        val before = saved()
        openEditor()
        rule.onNodeWithTag("chip_Save").performClick()
        rule.waitForIdle()
        assertEquals(before, saved())
    }

    @Test fun cancellingTheEditorKeepsEverything() {
        val before = saved()
        openEditor()
        rule.onNodeWithTag("editx_a").performClick()
        rule.onNodeWithTag("map_L3").performClick() // a change that is then thrown away
        rule.onNodeWithTag("chip_Cancel").performClick()
        rule.waitForIdle()
        assertEquals(before, saved())
    }

    @Test fun aButtonAddedEarlierCanStillBeChangedAndDeleted() {
        openEditor()
        // one at a time: a selected button's panel covers the middle of the screen, so delete first (that closes it)
        rule.onNodeWithTag("editx_k").performClick()
        rule.onNodeWithTag("extra_delete").performClick()
        rule.onNodeWithTag("editx_a").performClick()
        rule.onNodeWithTag("map_L3").performClick()
        rule.onNodeWithTag("chip_Save").performClick()
        rule.waitForIdle()
        val extras = saved().active.extraButtons
        assertEquals(listOf("a", "c", "d"), extras.map { it.id })
        assertEquals(ControllerButton.L3, extras.first().button)
        assertNull("no new button appeared", extras.firstOrNull { it.id !in setOf("a", "c", "d") })
        assertEquals(ControllerButton.L3.mask, press("extra_a").buttons)
    }
}

// ------------------------------------------------------------------ Customize (portrait): the place for size, opacity, sticks

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port")
class CustomizeScreenStillWorksUiTest {
    @get:Rule val rule = createComposeRule()
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        vm = MainViewModel(FakeHid(), MutableStateFlow(BluetoothState.ENABLED), { emptyList() }, DiagnosticLog(), emptyList(), { 0L })
        rule.setContent { App(vm, AppActions({}, {}, {}, {})) }
        rule.runOnIdle { vm.navigate(Screen.CUSTOMIZE) }
    }

    private fun slide(tag: String, value: Float) {
        rule.onNodeWithTag(tag).performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(value) }
        rule.waitForIdle()
    }

    private val layout get() = vm.activeProfile.value

    @Test fun sizeAndOpacityAreChangedHere() {
        slide("s_buttonScale", 1.3f); slide("s_stickScale", 0.8f); slide("s_buttonOpacity", 0.5f)
        rule.runOnIdle {
            val a = layout.appearance
            assertEquals(1.3f, a.buttonScale, 0.01f); assertEquals(0.8f, a.stickScale, 0.01f); assertEquals(0.5f, a.buttonOpacity, 0.01f)
        }
    }

    @Test fun eachSticksSensitivityIsChangedHere() {
        slide("s_sens", 1.8f)
        rule.onNodeWithTag("tab_RIGHT").performScrollTo().performClick()
        slide("s_sens", 0.7f)
        rule.runOnIdle {
            assertEquals(1.8f, layout.left.sensitivity, 0.01f)
            assertEquals(0.7f, layout.right.sensitivity, 0.01f)
        }
    }

    @Test fun vibrationOnPressIsSwitchedHere() {
        assertTrue(layout.appearance.haptics)
        rule.onNodeWithTag("sw_haptics").performScrollTo().performClick()
        rule.runOnIdle { assertFalse(layout.appearance.haptics) }
    }

    @Test fun whatIsSetHereIsSaved() {
        slide("s_buttonScale", 1.4f)
        val back = ProfileCodec.decode(ProfileCodec.encode(vm.profiles.value)).active.appearance
        assertEquals(1.4f, back.buttonScale, 0.01f)
    }
}
