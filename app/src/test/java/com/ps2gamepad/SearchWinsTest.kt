package com.ps2gamepad

import com.ps2gamepad.bluetooth.HidEvent
import com.ps2gamepad.bluetooth.HidStateReducer
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.LastConnection
import com.ps2gamepad.settings.DefaultProfiles
import com.ps2gamepad.settings.InMemoryTextStorage
import com.ps2gamepad.settings.ProfileCodec
import com.ps2gamepad.settings.SettingsRepository
import com.ps2gamepad.ui.MainViewModel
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 3.14.1, reported: "now it does not connect at all, the PC does not even see the phone". Opening the app
 * started connecting to the laptops it knew (3.13.0); every attempt stopped the search, so the PC the user
 * wanted to add never showed up, and the old laptop was called in the middle of pairing the new one.
 * What the user starts (search, Pair & connect, Make this phone visible) now always wins. MOCK Bluetooth.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchWinsTest {
    private val dispatcher = StandardTestDispatcher()
    private val hid = FakeHid()
    private val scanner = FakeLaptopScanner()
    private val oldA = HostDevice("AA:AA", "OLD-LAPTOP", isComputer = true)
    private val oldB = HostDevice("BB:BB", "OFFICE-LAPTOP", isComputer = true)
    private val newPc = HostDevice("CC:CC", "GAMING-PC", isComputer = true)
    private var paired = listOf(oldA, oldB)
    private lateinit var vm: MainViewModel

    @Before fun setUp() = Dispatchers.setMain(dispatcher)
    @After fun tearDown() = Dispatchers.resetMain()

    /** App start with [oldA] connected in an earlier launch: it starts connecting by itself. */
    private fun TestScope.launchApp() {
        val saved = DefaultProfiles.store().copy(lastConnection = LastConnection(oldA.displayName, 0L, oldA.address))
        val repo = SettingsRepository(InMemoryTextStorage(ProfileCodec.encode(saved)), backgroundScope)
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { paired }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = repo, phoneNameControl = FakePhoneName(), laptopScanner = scanner)
        vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart(); runCurrent()
        hid.emit(HidEvent.AppStatusChanged(true)); runCurrent()
    }

    @Test fun searchingStopsTheAppsOwnConnectingAndIsNeverStoppedByIt() = runTest(dispatcher) {
        launchApp()
        advanceTimeBy(1_600); runCurrent()
        assertEquals("the app tries the laptop used last by itself", listOf(oldA.address), hid.connects)
        // the user opens "Choose another laptop / pair a new one": the search starts
        assertTrue(vm.startSearch())
        assertTrue(scanner.scanning.value)
        assertFalse("no more 'Connecting…'", vm.connectRequested.value)
        advanceTimeBy(MainViewModel.ATTEMPT_MS * 3); runCurrent()
        assertEquals("the other old laptop is not tried meanwhile", listOf(oldA.address), hid.connects)
        assertTrue("the search keeps running, so the new PC can show up", scanner.scanning.value)
    }

    @Test fun theAppDoesNotStartConnectingByItselfWhileTheUserSearches() = runTest(dispatcher) {
        val saved = DefaultProfiles.store().copy(lastConnection = LastConnection(oldA.displayName, 0L, oldA.address))
        val repo = SettingsRepository(InMemoryTextStorage(ProfileCodec.encode(saved)), backgroundScope)
        vm = MainViewModel(hid, MutableStateFlow(BluetoothState.ENABLED), { paired }, DiagnosticLog(), emptyList(), { 0L },
            settingsRepository = repo, phoneNameControl = FakePhoneName(), laptopScanner = scanner)
        vm.onPermissionsChanged(true); vm.onForeground(); vm.autoStart(); runCurrent()
        vm.startSearch(); runCurrent() // the search starts before the gamepad is ready
        hid.emit(HidEvent.AppStatusChanged(true)); runCurrent()
        advanceUntilIdle()
        assertTrue("nothing connects by itself during the search: ${hid.connects}", hid.connects.isEmpty())
        assertTrue(scanner.scanning.value)
    }

    @Test fun pairAndConnectIsNotDisturbedByTheOldLaptops() = runTest(dispatcher) {
        launchApp()
        advanceTimeBy(1_600); runCurrent()
        hid.connects.clear()
        scanner.found.value = listOf(newPc)
        vm.pairAndConnect(newPc); runCurrent()
        assertEquals(listOf(newPc.address), scanner.pairRequests)
        advanceTimeBy(MainViewModel.ATTEMPT_MS * 2); runCurrent() // the user is reading the code on both screens
        assertTrue("no old laptop is called while pairing: ${hid.connects}", hid.connects.isEmpty())
        paired = listOf(oldA, oldB, newPc)
        scanner.finishPairing(newPc.address, ok = true); runCurrent()
        advanceTimeBy(MainViewModel.NEW_LAPTOP_WAIT_MS + 100); runCurrent()
        assertEquals("then exactly the new PC", listOf(newPc.address), hid.connects)
        hid.emit(HidEvent.ConnectionChanged(newPc, HidStateReducer.STATE_CONNECTED)); runCurrent()
        assertEquals(newPc, vm.knownPc)
    }

    @Test fun makeThisPhoneVisibleStopsTheAppsOwnConnecting() = runTest(dispatcher) {
        launchApp()
        advanceTimeBy(1_600); runCurrent()
        vm.prepareForNewLaptop(); runCurrent()
        hid.connects.clear()
        advanceTimeBy(MainViewModel.ATTEMPT_MS * 3); runCurrent()
        assertTrue("the PC can pair the phone without the app calling the old laptops: ${hid.connects}", hid.connects.isEmpty())
    }

    @Test fun tappingConnectStillStopsASearch() = runTest(dispatcher) {
        launchApp()
        vm.startSearch()
        vm.chooseLaptop(oldB); runCurrent()
        assertEquals(oldB.address, hid.connects.last())
        assertFalse("the user asked to connect: the search makes way", scanner.scanning.value)
    }
}
