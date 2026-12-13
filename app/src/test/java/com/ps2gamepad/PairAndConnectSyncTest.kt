package com.ps2gamepad

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.ps2gamepad.bluetooth.AndroidLaptopScanner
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
class PairAndConnectSyncTest {
    private val dispatcher = StandardTestDispatcher()
    private val hid = FakeHid()
    private val scanner = FakeLaptopScanner()
    private val oldPc = HostDevice("AA:AA", "OLD-PC", isComputer = true)
    private val newPc = HostDevice("BB:BB", "DESKTOP-O7DK6LQ", isComputer = true)
    private var paired = listOf(oldPc)
    private lateinit var vm: MainViewModel

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { paired }, DiagnosticLog(), emptyList(), { 0L },
            phoneNameControl = FakePhoneName(), laptopScanner = scanner)
    }

    @After fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.open() { vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart(); runCurrent() }
    private fun TestScope.registered() { hid.emit(HidEvent.AppStatusChanged(true)); runCurrent() }
    private fun TestScope.connecting(h: HostDevice) { hid.emit(HidEvent.ConnectionChanged(h, HidStateReducer.STATE_CONNECTING)); runCurrent() }
    private fun TestScope.connected(h: HostDevice) { hid.emit(HidEvent.ConnectionChanged(h, HidStateReducer.STATE_CONNECTED)); runCurrent() }
    private fun TestScope.disconnected(h: HostDevice) { hid.emit(HidEvent.ConnectionChanged(h, HidStateReducer.STATE_DISCONNECTED)); runCurrent() }

    @Test fun retriesWhenPcRejectsFirstHidAttemptAfterPairing() = runTest(dispatcher) {
        open()
        vm.pairAndConnect(newPc); runCurrent()
        registered()
        paired = listOf(oldPc, newPc)
        scanner.finishPairing(newPc.address, ok = true); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals(listOf(newPc.address), hid.connects)

        // Windows was still installing the HID driver, so the first attempt disconnected.
        disconnected(newPc)
        advanceTimeBy(MainViewModel.RETRY_AFTER_DISCONNECT_MS + 100); runCurrent()
        assertEquals("retries automatically after active disconnect", listOf(newPc.address, newPc.address), hid.connects)
        connected(newPc)
        assertTrue(vm.hidState.value.isConnected)
        assertEquals(newPc, vm.knownPc)
        assertNull(vm.pairedWithoutController.value)
    }

    @Test fun pairAndConnectWhenAlreadyRegisteredStillWaitsForNewLaptop() = runTest(dispatcher) {
        open()
        vm.connectNow(); runCurrent(); registered()
        advanceTimeBy(2_000); runCurrent()
        connected(oldPc)
        hid.connects.clear()

        // Disconnect and pair a new PC while HID is already Registered.
        vm.disconnect(); disconnected(oldPc)
        vm.pairAndConnect(newPc); runCurrent()
        assertEquals(listOf(newPc.address), scanner.pairRequests)
        paired = listOf(oldPc, newPc)
        scanner.finishPairing(newPc.address, ok = true); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals(listOf(newPc.address), hid.connects)
    }

    @Test fun aclLinkUpAfterConnectStartedTriggersControllerConnect() = runTest(dispatcher) {
        paired = listOf(newPc)
        open()
        vm.connectNow(); runCurrent(); registered()
        advanceTimeBy(2_000 + MainViewModel.ATTEMPT_MS); runCurrent() // initial silent attempt finished
        hid.connects.clear()

        // User clicks Connect in Windows -> ACL link comes up.
        scanner.linkUp(newPc.address); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals(listOf(newPc.address), hid.connects)
        connected(newPc)
        assertTrue(vm.hidState.value.isConnected)
    }

    @Test fun aclConnectedWithRepeatedHidRejectionsDiagnosesMissingControllerService() = runTest(dispatcher) {
        paired = listOf(newPc)
        open()
        scanner.linkUp(newPc.address); runCurrent()
        vm.connectNow(); runCurrent(); registered()
        advanceTimeBy(2_000); runCurrent()

        repeat(MainViewModel.MAX_CHOSEN_CONNECT_TRIES) {
            connecting(newPc)
            disconnected(newPc)
            advanceTimeBy(MainViewModel.RETRY_AFTER_DISCONNECT_MS + 100); runCurrent()
        }
        assertEquals(newPc, vm.pairedWithoutController.value)
    }

    @Test fun aclLinkDownClearsAclConnectedState() = runTest(dispatcher) {
        paired = listOf(newPc)
        open()
        scanner.linkUp(newPc.address); runCurrent()
        scanner.linkDown(newPc.address); runCurrent()
        vm.connectNow(); runCurrent(); registered()
        advanceTimeBy(2_000); runCurrent()
        repeat(MainViewModel.MAX_CHOSEN_CONNECT_TRIES) {
            connecting(newPc)
            disconnected(newPc)
            advanceTimeBy(MainViewModel.RETRY_AFTER_DISCONNECT_MS + 100); runCurrent()
        }
        assertNull("PC link went down: not flagged as connected without controller", vm.pairedWithoutController.value)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-port")
class PairAndConnectUiAndScannerTest {
    @get:Rule val rule = createComposeRule()

    @Test fun scannerBondBondedFiresPendingOnlyWhenInitiatedByApp() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        val adapter = ctx.getSystemService(BluetoothManager::class.java).adapter
        val scanner = AndroidLaptopScanner(ctx) { adapter }
        var pairedEvents = 0
        var pairResults = 0
        scanner.onPaired { pairedEvents++ }

        val dev = adapter.getRemoteDevice("AA:BB:CC:DD:EE:FF")
        shadowOf(dev).setCreatedBond(true)
        assertTrue(scanner.pair("AA:BB:CC:DD:EE:FF") { if (it) pairResults++ })

        ctx.sendBroadcast(
            Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, dev)
                .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_BONDED)
                .putExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_BONDING)
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, pairResults)
        assertEquals("external onPaired must not double-fire for app-initiated pair()", 0, pairedEvents)

        // Pairing initiated from the PC side (no pending callback) still fires onPaired.
        val dev2 = adapter.getRemoteDevice("11:22:33:44:55:66")
        ctx.sendBroadcast(
            Intent(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                .putExtra(BluetoothDevice.EXTRA_DEVICE, dev2)
                .putExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_BONDED)
                .putExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_BONDING)
        )
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, pairedEvents)
    }

    @Test fun homeAndLaptopsShowMakeVisibleFixWhenPcConnectedWithoutController() {
        val hid = FakeHid()
        val scanner = FakeLaptopScanner()
        val pc = HostDevice("BB:BB", "DESKTOP-O7DK6LQ", isComputer = true)
        var discoverable = 0
        val vm = MainViewModel(
            hid, MutableStateFlow(BluetoothState.ENABLED), { listOf(pc) }, DiagnosticLog(),
            emptyList(), { 0L }, phoneNameControl = FakePhoneName(), laptopScanner = scanner,
        )
        rule.setContent { App(vm, AppActions({}, {}, { discoverable++ }, {}, { it() })) }
        rule.runOnIdle { vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart() }
        rule.runOnIdle {
            scanner.linkUp(pc.address)
            vm.connectNow()
            hid.emit(HidEvent.AppStatusChanged(true))
        }
        rule.runOnIdle {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(2_000, java.util.concurrent.TimeUnit.MILLISECONDS)
        }
        repeat(MainViewModel.MAX_CHOSEN_CONNECT_TRIES) {
            rule.runOnIdle { hid.emit(HidEvent.ConnectionChanged(pc, HidStateReducer.STATE_CONNECTING)) }
            rule.runOnIdle { hid.emit(HidEvent.ConnectionChanged(pc, HidStateReducer.STATE_DISCONNECTED)) }
            rule.runOnIdle {
                org.robolectric.shadows.ShadowLooper.idleMainLooper(MainViewModel.RETRY_AFTER_DISCONNECT_MS + 100, java.util.concurrent.TimeUnit.MILLISECONDS)
            }
        }
        rule.onNodeWithText("DESKTOP-O7DK6LQ has no controller").assertIsDisplayed()
        rule.onNodeWithText("Make phone visible").assertIsDisplayed()

        // Also check LaptopsScreen shows the card and tapping Make visible makes the phone discoverable.
        rule.onNodeWithTag("homePairNew").performScrollTo().performClick()
        rule.onNodeWithTag("noControllerCard").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("fixMakeVisible").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(1, discoverable) }
    }
}
