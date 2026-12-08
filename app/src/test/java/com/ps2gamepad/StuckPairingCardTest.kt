package com.ps2gamepad

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.ui.App
import com.ps2gamepad.ui.AppActions
import com.ps2gamepad.ui.MainViewModel
import com.ps2gamepad.ui.Screen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 3.13.0, reported: "I paired again, the PC says Connected, but the phone still says remove the old pairing".
 * The phone does not let apps remove a pairing, so "Pair again" shows the "Remove the old pairing" card. The
 * person then pairs again (from the PC or the phone's Bluetooth settings), but the app never noticed: the card
 * stayed and the controller never connected. MOCK Bluetooth: the fakes play the Android stack and the laptop.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class StuckPairingCardTest {
    private val dispatcher = StandardTestDispatcher()
    private val hid = FakeHid()
    private val scanner = FakeLaptopScanner().apply { canForget = false }
    private val laptopA = HostDevice("AA:AA", "RUPESH-LAPTOP", isComputer = true)
    private val laptopB = HostDevice("BB:BB", "OFFICE-LAPTOP", isComputer = true)
    private var paired = listOf(laptopA, laptopB)
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { paired }, DiagnosticLog(), emptyList(), { 0L },
            phoneNameControl = FakePhoneName(), laptopScanner = scanner)
    }
    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() { vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart(); runCurrent() }
    private fun TestScope.connected(h: HostDevice) { hid.emit(HidEvent.ConnectionChanged(h, HidStateReducer.STATE_CONNECTED)); runCurrent() }

    /** Connect to A fails, "Pair again" is tapped, and this phone refuses to remove the pairing: the card shows. */
    private fun TestScope.reachRemoveOldPairingCard() {
        open()
        vm.chooseLaptop(laptopA); runCurrent()
        hid.emit(HidEvent.AppStatusChanged(true)); runCurrent()
        advanceTimeBy(MainViewModel.ATTEMPT_MS + 100); runCurrent()
        assertEquals("A did not answer", laptopA, vm.connectProblem.value)
        vm.pairAgain(laptopA); runCurrent()
        assertEquals("this phone cannot remove pairings: the card asks the user", laptopA, vm.forgetInSettings.value)
        hid.connects.clear()
    }

    @Test fun pcConnectedAgainClearsTheCardAndConnectsTheController() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        // the person paired again; Windows shows "Connected" (Bluetooth link up) but opens no controller connection
        scanner.linkUp(laptopA.address); runCurrent()
        assertNull("the old-pairing card must go away", vm.forgetInSettings.value)
        assertNull(vm.connectProblem.value)
        assertEquals("the app says what it does", laptopA, vm.connectingTo.value)
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals("the phone opens the controller connection itself", listOf(laptopA.address), hid.connects)
        connected(laptopA)
        assertTrue(vm.hidState.value.isConnected)
        assertEquals(laptopA, vm.knownPc)
    }

    @Test fun pairedAgainFromThePcClearsTheCardAndConnects() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        scanner.pairedFromLaptop(laptopA.address); runCurrent()
        assertNull(vm.forgetInSettings.value)
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals(listOf(laptopA.address), hid.connects)
    }

    @Test fun pcThatOpensTheControllerByItselfIsNotConnectedTwice() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        scanner.linkUp(laptopA.address); runCurrent()
        advanceTimeBy(1_000); connected(laptopA) // Windows connects the controller itself during the wait
        advanceUntilIdle()
        assertTrue("no second connect on top: ${hid.connects}", hid.connects.isEmpty())
        assertNull(vm.forgetInSettings.value)
    }

    @Test fun ifItStillDoesNotAnswerTheHelpComesBackInsteadOfConnectingForever() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        scanner.linkUp(laptopA.address); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + MainViewModel.ATTEMPT_MS + 500); runCurrent()
        assertEquals(listOf(laptopA.address), hid.connects)
        assertEquals("did not answer again: Pair again is offered", laptopA, vm.connectProblem.value)
        assertNull(vm.connectingTo.value)
    }

    @Test fun forgottenInBluetoothSettingsTheAppPairsAgainWhenTheUserComesBack() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        vm.onBackground() // the person opens Android's Bluetooth settings and forgets A there
        paired = listOf(laptopB)
        vm.onForeground(); runCurrent()
        assertNull("done: the card goes away", vm.forgetInSettings.value)
        assertEquals("pairs A again from the app (gamepad running, so Windows sees a controller)", listOf(laptopA.address), scanner.pairRequests)
        paired = listOf(laptopA, laptopB)
        scanner.finishPairing(laptopA.address, ok = true); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals(listOf(laptopA.address), hid.connects)
    }

    @Test fun cardStaysWhileTheOldPairingIsStillThere() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        vm.onBackground(); vm.onForeground(); runCurrent() // came back without forgetting A
        assertEquals(laptopA, vm.forgetInSettings.value)
        assertTrue(scanner.pairRequests.isEmpty())
    }

    @Test fun otherDevicesConnectingDoNotTouchTheCard() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        scanner.linkUp("EE:EE") // e.g. earbuds
        scanner.linkUp(laptopB.address)
        runCurrent(); advanceUntilIdle()
        assertEquals(laptopA, vm.forgetInSettings.value)
        assertTrue(hid.connects.isEmpty())
    }

    @Test fun linkUpWithoutAnyProblemShownDoesNothing() = runTest(dispatcher) {
        open()
        scanner.linkUp(laptopA.address); runCurrent(); advanceUntilIdle()
        assertEquals("nothing was started by a plain Bluetooth link", 0, hid.registerCalls)
        assertTrue(hid.connects.isEmpty())
    }

    @Test fun choosingAnotherLaptopDuringTheWaitWins() = runTest(dispatcher) {
        reachRemoveOldPairingCard()
        scanner.linkUp(laptopA.address); runCurrent()
        vm.chooseLaptop(laptopB); runCurrent() // the person picks B instead
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals("only B, the user's choice: ${hid.connects}", listOf(laptopB.address), hid.connects)
    }
}

/** The same journey on the real "Choose a laptop" screen (portrait phone), MOCK Bluetooth. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port")
class StuckPairingCardUiTest {
    @get:Rule val rule = createComposeRule()
    private val hid = FakeHid()
    private val scanner = FakeLaptopScanner().apply { canForget = false }
    private val laptopA = HostDevice("AA:AA", "RUPESH-LAPTOP", isComputer = true)
    private lateinit var vm: MainViewModel

    private fun passTime(ms: Long) = rule.runOnIdle { org.robolectric.shadows.ShadowLooper.idleMainLooper(ms, java.util.concurrent.TimeUnit.MILLISECONDS) }

    @Before fun setUp() {
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { listOf(laptopA) }, DiagnosticLog(), emptyList(), { 0L },
            phoneNameControl = FakePhoneName(), laptopScanner = scanner)
        rule.setContent { App(vm, AppActions({}, {}, {}, {}, { granted -> granted() })) }
        rule.runOnIdle { vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart(); vm.navigate(Screen.LAPTOPS) }
    }

    @Test fun removeOldPairingCardDisappearsOncePcConnectsAndTheControllerConnects() {
        rule.onNodeWithTag("laptop_AA:AA_btn").performScrollTo().performClick()
        rule.runOnIdle { hid.emit(HidEvent.AppStatusChanged(true)) }
        passTime(MainViewModel.ATTEMPT_MS + 500)
        rule.onNodeWithTag("noAnswerCard").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("pairAgain").performScrollTo().performClick()
        rule.onNodeWithTag("forgetCard").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Remove the old pairing with RUPESH-LAPTOP").assertIsDisplayed()

        // paired again: the PC shows "Connected"
        rule.runOnIdle { scanner.linkUp("AA:AA") }
        rule.onNodeWithTag("forgetCard").assertDoesNotExist()
        rule.onNodeWithText("Connecting to RUPESH-LAPTOP…").assertIsDisplayed()
        passTime(MainViewModel.NEW_LAPTOP_WAIT_MS + 500)
        rule.runOnIdle { assertEquals("AA:AA", hid.connects.last()) }
        rule.runOnIdle { hid.emit(HidEvent.ConnectionChanged(laptopA, HidStateReducer.STATE_CONNECTED)) }
        rule.runOnIdle { assertEquals("connected: back to the start screen", Screen.HOME, vm.screen.value) }
        rule.onNodeWithText("Connected to RUPESH-LAPTOP ✓").assertIsDisplayed()
    }
}
