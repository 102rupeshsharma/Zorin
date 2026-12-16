package com.ps2gamepad.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ps2gamepad.bluetooth.HidController
import com.ps2gamepad.bluetooth.SenderStats
import com.ps2gamepad.controller.ControllerInputManager
import com.ps2gamepad.controller.LayoutEngine
import com.ps2gamepad.model.Appearance
import com.ps2gamepad.model.ControlId
import com.ps2gamepad.model.ControllerProfile
import com.ps2gamepad.model.LastConnection
import com.ps2gamepad.model.Placement
import com.ps2gamepad.model.ProfileStore
import com.ps2gamepad.model.Stick
import com.ps2gamepad.model.StickSettings
import com.ps2gamepad.settings.InMemoryTextStorage
import com.ps2gamepad.settings.ProfileManager
import com.ps2gamepad.settings.SettingsRepository
import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ConnectionState
import com.ps2gamepad.model.ControllerButton
import com.ps2gamepad.model.DiagnosticLog
import com.ps2gamepad.model.GamepadState
import com.ps2gamepad.model.HidState
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.PermissionState
import com.ps2gamepad.model.RegistrationState
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class Screen { HOME, LAPTOPS, LOADOUTS, DASHBOARD, CONNECTION, CONTROLLER, DIAGNOSTICS, CUSTOMIZE, PROFILES, CALIBRATION }

/** A controller session, for measured (not estimated) battery and duration figures. */
data class Session(val startUptimeMs: Long, val startBattery: Int?)

/**
 * Glue between the Bluetooth layer, the input manager and the UI. Holds no Android framework
 * objects, so it can be unit tested with a fake [HidController].
 */
class MainViewModel(
    private val hid: HidController,
    val bluetoothState: StateFlow<BluetoothState>,
    private val bondedHostsProvider: () -> List<HostDevice>,
    val log: DiagnosticLog,
    val compatibility: List<String>,
    uptimeMs: () -> Long,
    private val reconnectDelaysMs: List<Long> = listOf(2_000, 5_000, 10_000),
    private val cleanup: () -> Unit = {},
    settingsRepository: SettingsRepository? = null,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
    val batteryPercent: () -> Int? = { null },
    private val newId: () -> String = { java.util.UUID.randomUUID().toString().take(8) },
    private val phoneNameControl: com.ps2gamepad.bluetooth.PhoneNameControl? = null,
    private val autoConnectDelayMs: Long = 1_500,
    /** Gyroscope + accelerometer (null in tests that do not need them). */
    private val motionSource: com.ps2gamepad.motion.MotionSource? = null,
    /** Searches for and pairs laptops (null in tests that do not need it). */
    private val laptopScanner: com.ps2gamepad.bluetooth.LaptopScanner? = null,
    /** Which player this phone is (two or more phones on one PC). */
    private val playerPrefs: com.ps2gamepad.bluetooth.PlayerPrefs = com.ps2gamepad.bluetooth.InMemoryPlayerPrefs(),
    /** 3.12.0: Wi-Fi link to ZorinBridge (null in tests that do not need it). */
    private val pcLink: com.ps2gamepad.link.PcLink? = null,
    /** 3.12.0: game rumble on the phone motor (null in tests that do not need it). */
    private val rumble: com.ps2gamepad.feedback.Rumble? = null,
    /** 3.12.0: stronger press vibration and click sound (null = only the phone's own key click). */
    val pressFeedback: com.ps2gamepad.feedback.PressFeedback? = null,
    /** 3.16.0: the phone's motion for emulators, "Motion sensor" (null in tests that do not need it). */
    private val motionServer: com.ps2gamepad.motion.MotionServer? = null,
) : ViewModel() {

    private val uptime = uptimeMs
    val settings: SettingsRepository = settingsRepository ?: SettingsRepository(InMemoryTextStorage(), viewModelScope)
    val profiles: StateFlow<ProfileStore> = settings.store
    val activeProfile: StateFlow<ControllerProfile> =
        settings.store.map { it.active }.stateIn(viewModelScope, SharingStarted.Eagerly, settings.store.value.active)

    val hidState: StateFlow<HidState> = hid.state
    val senderStats: StateFlow<SenderStats> = hid.stats

    /** 3.12.0: the controller goes over the Wi-Fi link instead of Bluetooth (setting on). */
    val wifiController: Boolean get() = profiles.value.pcLink.wifiController && pcLink != null

    /**
     * 3.14.1: where the presses go right now. Over Wi-Fi only while the setting is on AND ZorinBridge is connected;
     * otherwise over Bluetooth. Before, with the setting on and no ZorinBridge (closed, other network) every press
     * went to Wi-Fi and was lost, while Windows showed the phone as connected over Bluetooth.
     */
    val sendsOverWifi: Boolean get() = wifiController && linkState.value.connected

    // 3.12.0: with "controller over Wi-Fi" reports go only to the Wi-Fi link (never both: the PC would see two pads)
    val input = ControllerInputManager(
        sink = { report, t -> if (sendsOverWifi) pcLink?.sendReport(report) == true else hid.sendReport(report, t) },
        clock = uptimeMs,
    )
    val gamepad: StateFlow<GamepadState> = input.state

    // ------------------------------------------------------------------ 3.12.0: PC link over Wi-Fi, rumble, stats

    /** State of the Wi-Fi link to ZorinBridge (always OFF without a link). */
    val linkState: StateFlow<com.ps2gamepad.link.LinkState> = pcLink?.state ?: MutableStateFlow(com.ps2gamepad.link.LinkState())
    /** Last link state seen (declared before init: the collector may run while init is still going). */
    private var previousLink = com.ps2gamepad.link.LinkState()

    /** True when this phone's inputs reach the PC: Bluetooth connected, or the Wi-Fi controller connected. */
    fun inputsReachPc(hidConnected: Boolean = hidState.value.isConnected, link: com.ps2gamepad.link.LinkState = linkState.value): Boolean =
        (wifiController && link.connected) || hidConnected

    private val _statsHud = MutableStateFlow(false)
    /** Small on-screen readout of reports/s, delay, ping and battery (session only). */
    val statsHud: StateFlow<Boolean> = _statsHud.asStateFlow()
    fun setStatsHud(on: Boolean) { _statsHud.value = on }

    /** Starts / stops the Wi-Fi link to match the setting (only while the app is visible). */
    fun refreshLink() {
        val l = pcLink ?: return
        val cfg = profiles.value.pcLink
        if (cfg.enabled && inForeground) {
            val p = _player.value
            l.start(com.ps2gamepad.link.LinkConfig(cfg.pcAddress.trim(), p, cfg.controllerOverWifi, "ZORIN Wi-Fi" + if (p > 1) " P$p" else ""))
        } else {
            l.stop()
        }
    }

    fun updatePcLink(f: (com.ps2gamepad.model.PcLinkSettings) -> com.ps2gamepad.model.PcLinkSettings) {
        val before = profiles.value.pcLink
        val after = f(before).let { it.copy(pcAddress = it.pcAddress.trim().take(64)) }
        if (after == before) return
        if (before.wifiController != after.wifiController) input.releaseAll() // nothing may stay held on the old way
        settings.update { it.copy(pcLink = after) }
        input.advancedReports = profiles.value.advancedController || after.wifiController
        if (before.enabled != after.enabled) log.add(if (after.enabled) "PC link over Wi-Fi: on" else "PC link over Wi-Fi: off")
        if (before.wifiController != after.wifiController) log.add(if (after.wifiController) "Controller goes over Wi-Fi" else "Controller goes over Bluetooth")
        refreshLink()
    }

    /** 3.12.0: game rumble strength (0 = never vibrate for games). */
    fun setRumbleStrength(v: Float) {
        val s = if (v.isFinite()) v.coerceIn(0f, 1f) else 1f
        settings.update { it.copy(rumbleStrength = s) }
        if (s == 0f) rumble?.stop()
    }

    private fun onRumble(strong: Int, weak: Int) {
        val r = rumble ?: return
        if (strong == 0 && weak == 0) r.stop() else r.play(strong, weak, profiles.value.rumbleStrength)
    }

    /** PC keys held through the Wi-Fi link (key buttons and the keyboard panel). */
    private val heldPcKeys = HashMap<String, Int>()

    /** A PC key pressed / released by [source] (a key button, the keyboard panel). Needs the Wi-Fi link. */
    fun setPcKey(source: String, vk: Int, down: Boolean) {
        val l = pcLink ?: return
        val keys = synchronized(heldPcKeys) {
            if (down) heldPcKeys[source] = vk else heldPcKeys.remove(source)
            heldPcKeys.values.toSet()
        }
        l.setKeys(keys)
    }

    /** One short key press (keyboard panel). */
    fun tapPcKey(vk: Int) {
        val src = "tap_$vk"
        setPcKey(src, vk, true)
        viewModelScope.launch { delay(PC_KEY_TAP_MS); setPcKey(src, vk, false) }
    }

    fun releasePcKeys() {
        val had = synchronized(heldPcKeys) { heldPcKeys.isNotEmpty().also { heldPcKeys.clear() } }
        if (had) pcLink?.setKeys(emptySet())
        pcLink?.setMouseButtons(0)
    }

    fun moveMouse(dx: Int, dy: Int, wheel: Int = 0) = pcLink?.moveMouse(dx, dy, wheel)
    fun setMouseButtons(buttons: Int) = pcLink?.setMouseButtons(buttons)
    fun sendPcText(text: String) = pcLink?.sendText(text)

    /** One mouse click (touchpad tap): button down, then up. */
    fun clickMouse(button: Int) {
        val l = pcLink ?: return
        l.setMouseButtons(button)
        viewModelScope.launch { delay(PC_KEY_TAP_MS); l.setMouseButtons(0) }
    }

    private val _permission = MutableStateFlow(PermissionState.REQUIRED)
    val permission: StateFlow<PermissionState> = _permission.asStateFlow()

    private val _screen = MutableStateFlow(Screen.HOME)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    private val _bondedHosts = MutableStateFlow<List<HostDevice>>(emptyList())
    val bondedHosts: StateFlow<List<HostDevice>> = _bondedHosts.asStateFlow()

    private val _editMode = MutableStateFlow(false)
    /** Layout editor active: controls are not interactive and send nothing. */
    val editMode: StateFlow<Boolean> = _editMode.asStateFlow()

    private val _connectedSince = MutableStateFlow<Long?>(null)
    /** Uptime (ms) when the current connection was confirmed by the stack; null when not connected. */
    val connectedSince: StateFlow<Long?> = _connectedSince.asStateFlow()

    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session.asStateFlow()

    fun uptimeNow(): Long = uptime()

    // ------------------------------------------------------------------ gyro aiming (right stick)

    /** True when this phone has a gyroscope and an accelerometer. */
    val gyroAvailable: Boolean get() = motionSource?.status?.usable == true
    private val _gyroRunning = MutableStateFlow(false)
    /** The sensors are running and drive the right stick. */
    val gyroRunning: StateFlow<Boolean> = _gyroRunning.asStateFlow()
    @Volatile private var gyroAim: com.ps2gamepad.motion.GyroAimEngine? = null
    /** Orders gyro samples against stopping the gyro (see [refreshMotion]). */
    private val motionLock = Any()
    private var windowFocused = true

    /** Gyro on/off for the loadout in use (top bar of the controller). */
    fun setGyroEnabled(on: Boolean) = updateGyroAim { it.copy(enabled = on) }

    fun updateGyroAim(f: (com.ps2gamepad.model.GyroAim) -> com.ps2gamepad.model.GyroAim) {
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(gyroAim = f(it.gyroAim)) } }
        log.add("Gyro aim: " + if (settings.store.value.active.gyroAim.enabled) "on" else "off")
        refreshMotion()
    }

    /**
     * Sensors run only while they are used: controller shown (not editing), app visible and focused,
     * gyro on for the loadout in use. Stopping always centres the gyro part of the right stick.
     */
    fun refreshMotion() {
        val source = motionSource ?: return
        val active = settings.store.value.active
        val aim = active.gyroAim
        val tilt = active.extras.tilt
        val canRun = source.status.usable && inForeground && windowFocused &&
            _screen.value == Screen.CONTROLLER && !_editMode.value
        val want = aim.enabled && canRun
        // 3.12.0: tilt steering shares the same sensors (one listener for both)
        val wantTilt = tilt.enabled && canRun
        // 3.16.0: so does the Motion sensor, while an emulator listens (nobody to send to otherwise)
        val wantPass = settings.store.value.motionSensor && canRun && motionServer != null && motionListeners.value > 0
        val engine = gyroAim
        if (want && engine == null) {
            val e = com.ps2gamepad.motion.GyroAimEngine().also { it.settings = aim }
            gyroAim = e
            if (startSensors(source)) {
                _gyroRunning.value = true
                log.add("Gyro aim started")
            } else {
                gyroAim = null
                log.add("Gyro aim: sensors not available")
            }
        } else if (!want && engine != null) {
            if (!wantTilt && !wantPass) stopSensors(source)
            // Under motionLock: a sample already in flight on the sensor thread can no longer write
            // its value AFTER this centring (that left the right stick stuck off-centre with gyro off).
            synchronized(motionLock) {
                gyroAim = null
                input.setGyroStick(com.ps2gamepad.controller.StickVector.ZERO)
            }
            _gyroRunning.value = false
        }
        gyroAim?.settings = aim

        val steer = tiltEngine
        if (wantTilt && steer == null) {
            tiltEngine = com.ps2gamepad.motion.TiltSteerEngine().also { it.settings = tilt }
            if (startSensors(source)) log.add("Tilt steering started")
            else { tiltEngine = null; log.add("Tilt steering: sensors not available") }
        } else if (!wantTilt && steer != null) {
            if (gyroAim == null && !wantPass) stopSensors(source)
            synchronized(motionLock) {
                tiltEngine = null
                input.setTiltStick(com.ps2gamepad.controller.StickVector.ZERO)
            }
        }
        tiltEngine?.settings = tilt

        // 3.16.0: Motion sensor. Only sends motion: never touches a stick or a button.
        val pass = motionOut
        if (wantPass && pass == null) {
            motionOut = com.ps2gamepad.motion.DsuMotionConverter()
            if (startSensors(source)) log.add("Motion sensor: an emulator is listening, sending motion")
            else { motionOut = null; log.add("Motion sensor: sensors not available") }
        } else if (!wantPass && pass != null) {
            motionOut = null
            if (gyroAim == null && tiltEngine == null) stopSensors(source)
        }
    }

    // ------------------------------------------------------------------ 3.16.0: Motion sensor (motion for emulators)

    /** The Motion sensor's converter while it runs (phone motion → emulators). */
    @Volatile private var motionOut: com.ps2gamepad.motion.DsuMotionConverter? = null

    /** Emulators that want this phone's motion right now. */
    val motionListeners: StateFlow<Int> = motionServer?.listeners ?: MutableStateFlow(0)
    /** Why the Motion sensor could not start (null = fine). */
    val motionServerError: StateFlow<String?> = motionServer?.error ?: MutableStateFlow(null)
    /** The port to type in the emulator, next to [motionAddresses]. */
    val motionPort: Int get() = motionServer?.port ?: com.ps2gamepad.motion.DsuProtocol.PORT
    /** This phone's address(es) to type in the emulator (empty = not on a network the PC can share). */
    fun motionAddresses(): List<String> = motionServer?.addresses() ?: emptyList()

    /**
     * 3.16.0 "Motion sensor" on/off (all layouts). On: the phone answers emulators on the same network (DSU / cemuhook,
     * the phone's address typed once in the emulator) with its motion. Games that read motion use it; all other games see
     * no difference, because buttons and sticks still go over Bluetooth exactly as before. Nothing is needed on the PC.
     */
    fun setMotionSensor(on: Boolean) {
        if (profiles.value.motionSensor == on) return
        settings.update { it.copy(motionSensor = on) }
        log.add("Motion sensor: " + if (on) "on" else "off")
        refreshMotionServer()
        refreshMotion()
    }

    /** The server is open while the Motion sensor is on and the app is visible (so an emulator can find the phone). */
    private fun refreshMotionServer() {
        val server = motionServer ?: return
        if (profiles.value.motionSensor && inForeground && gyroAvailable) server.start() else server.stop()
    }

    /** 3.12.0: tilt steering engine while it runs (left stick from the phone's tilt). */
    @Volatile private var tiltEngine: com.ps2gamepad.motion.TiltSteerEngine? = null
    private var sensorsRunning = false

    private fun startSensors(source: com.ps2gamepad.motion.MotionSource): Boolean {
        if (sensorsRunning) return true
        sensorsRunning = source.start(::onMotionSample)
        return sensorsRunning
    }

    private fun stopSensors(source: com.ps2gamepad.motion.MotionSource) {
        if (!sensorsRunning) return
        source.stop()
        sensorsRunning = false
    }

    /** Sensor thread: every sample goes to the gyro aim and the tilt steering, whichever is on. */
    private fun onMotionSample(sample: com.ps2gamepad.motion.MotionSample) {
        val e = gyroAim
        if (e != null) {
            val v = e.onSample(sample)
            if (v != null) synchronized(motionLock) {
                if (e === gyroAim) input.setGyroStick(v) // not stopped while this sample was being computed
            }
        }
        val t = tiltEngine
        if (t != null) {
            val v = t.onSample(sample)
            if (v != null) synchronized(motionLock) {
                if (t === tiltEngine) input.setTiltStick(v)
            }
        }
        // 3.16.0: Motion sensor (the converter is only used on this thread)
        motionOut?.onSample(sample)?.let { motionServer?.send(it) }
    }

    /** 3.12.0: tilt steering on/off for the loadout in use. */
    fun setTiltEnabled(on: Boolean) = updateExtras { it.copy(tilt = it.tilt.copy(enabled = on)) }

    /** 3.12.0: the way the phone is held right now counts as "straight". False when the tilt is not measured yet. */
    fun calibrateTiltCenter(): Boolean {
        val a = tiltEngine?.angleDeg ?: return false
        if (!a.isFinite()) return false
        updateExtras { it.copy(tilt = it.tilt.copy(centerAngle = a)) }
        log.add("Tilt steering centre set (%.1f°)".format(a))
        return true
    }

    /** 3.12.0: per-loadout extras (turbo, ghost mode, button feel, analog triggers, tilt). */
    fun updateExtras(f: (com.ps2gamepad.model.PlayExtras) -> com.ps2gamepad.model.PlayExtras) {
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(extras = f(it.extras)) } }
        refreshMotion()
    }

    /** 3.12.0: Normal / Turbo / Toggle for a built-in button of the loadout in use. */
    fun setButtonMode(id: ControlId, mode: com.ps2gamepad.model.ButtonMode) {
        if (id !in ControlId.customizable) return
        input.releaseAll() // a toggled button must not stay held under its old mode
        updateExtras { it.copy(buttonModes = if (mode == com.ps2gamepad.model.ButtonMode.NORMAL) it.buttonModes - id else it.buttonModes + (id to mode)) }
    }

    /** Window focus is back (after a dialog, the notification shade...). */
    fun onFocusGained() { windowFocused = true; refreshMotion() }

    // ------------------------------------------------------------------ simple mode (auto start / connect / name)

    private val _phoneName = MutableStateFlow<String?>(null)
    /** The phone's Bluetooth name as the PC sees it. */
    val phoneName: StateFlow<String?> = _phoneName.asStateFlow()
    /** True after the user explicitly tapped Unregister: then nothing starts automatically. */
    private var userUnregistered = false
    private var autoConnectJob: Job? = null

    /** Laptops/PCs paired with the phone (earbuds and other devices are hidden). */
    val computerHosts: List<HostDevice> get() = _bondedHosts.value.filter { it.isComputer }

    /** The PC to connect to: the last one used, else the only paired computer. */
    val knownPc: HostDevice?
        get() = lastHost
            ?: profiles.value.lastConnection?.let { lc -> lc.address?.let { HostDevice(it, lc.hostName) } }
            ?: computerHosts.singleOrNull()

    /**
     * Called whenever the app comes to the foreground (and after permissions are granted). It names the
     * phone "ZORIN". 3.13.0: when the app is opened and a laptop was connected before, it connects to that
     * laptop by itself (once per launch, like tapping Connect). Without a previous connection nothing
     * starts until the user taps Connect ([connectNow]). After that, the existing behaviour stays: the
     * gamepad is re-registered when the app comes back, and a lost connection is retried.
     */
    fun autoStart() {
        if (permission.value != PermissionState.GRANTED || bluetoothState.value != BluetoothState.ENABLED) return
        applyPhoneName()
        connectLastLaptopOnOpen()
    }

    /** The open-the-app auto connect ran (or was ruled out) for this launch. */
    private var openConnectDone = false
    /** autoStart() ran before the saved settings (with the last laptop) were loaded: check again once they are. */
    private var openConnectWhenLoaded = false

    private fun connectLastLaptopOnOpen() {
        if (openConnectDone) return
        if (!settings.loaded.value) { openConnectWhenLoaded = true; return }
        openConnectDone = true
        if (userUnregistered || userDisconnected || wantRegistered || hidState.value.isConnected) return
        val address = profiles.value.lastConnection?.address ?: return
        refreshBondedHosts()
        val pc = _bondedHosts.value.firstOrNull { it.address == address }
        if (pc == null) { log.add("The laptop used last is no longer paired with this phone: not connecting by itself"); return }
        log.add("App opened: connecting to ${pc.displayName} (used last)")
        connectNow(automatic = true) // 3.14.1: by itself, so a search by the user wins
    }

    private val _connectRequested = MutableStateFlow(false)
    /** The user tapped Connect and the connection is not established yet (shown as "Connecting…"). */
    val connectRequested: StateFlow<Boolean> = _connectRequested.asStateFlow()
    private var connectTimeoutJob: Job? = null

    /** True once the user started the gamepad with Connect in this app session. */
    val started: Boolean get() = wantRegistered

    /**
     * The home screen's Connect button: starts the gamepad and connects to the laptop used last.
     * Returns true when no laptop is known yet, so the caller makes the phone visible for pairing.
     */
    fun connectNow(automatic: Boolean = false): Boolean {
        if (permission.value != PermissionState.GRANTED || bluetoothState.value != BluetoothState.ENABLED) return false
        applyPhoneName()
        userUnregistered = false
        userDisconnected = false
        wantRegistered = true
        autoRegisterAttempts = 0
        _connectRequested.value = true
        _connectProblem.value = null
        _pairedWithoutController.value = null
        // Connect was tapped: no longer only waiting for a new laptop, so every paired laptop is tried
        waitingForNewLaptop = false
        newLaptopJob?.cancel()
        connectTimeoutJob?.cancel()
        val waitMs = maxOf(CONNECT_TIMEOUT_MS, ATTEMPT_MS * connectCandidates().size + 4_000)
        connectTimeoutJob = viewModelScope.launch {
            delay(waitMs)
            if (!hidState.value.isConnected && _pairing.value == null) { _connectRequested.value = false; log.add("Connect: no answer from the laptop") }
        }
        val pc = knownPc
        when (hidState.value.registration) {
            RegistrationState.Registered -> connectInTurn(connectCandidates(), chosen = false, automatic = automatic)
            RegistrationState.Registering -> Unit // connects to the known laptop once registered
            else -> { log.add("Connect: starting the gamepad"); registerInternal() }
        }
        return pc == null
    }

    // ------------------------------------------------------------------ choosing a laptop (3.5.0)

    /**
     * The laptop the user picked in "Choose a laptop". While it is set, connections to any OTHER
     * laptop (e.g. Android's automatic reconnect to the last one) are dropped and the chosen one is
     * connected instead. Cleared once connected to it.
     */
    @Volatile private var chosenHost: HostDevice? = null
    /** "Make this phone visible": wait for a (new) laptop to connect; never auto-connect to the old one. */
    @Volatile private var waitingForNewLaptop = false

    private val _pairing = MutableStateFlow<String?>(null)
    /** Address being paired from the phone ("Pair & connect"), null when none. */
    val pairing: StateFlow<String?> = _pairing.asStateFlow()

    val searchResults: StateFlow<List<HostDevice>> = laptopScanner?.found ?: MutableStateFlow(emptyList())
    val searching: StateFlow<Boolean> = laptopScanner?.scanning ?: MutableStateFlow(false)
    val canSearch: Boolean get() = laptopScanner != null

    /** Start the gamepad (if needed) without reconnecting to the old laptop by itself. */
    private fun startGamepadForChoice() {
        applyPhoneName()
        userUnregistered = false
        userDisconnected = false
        wantRegistered = true
        autoRegisterAttempts = 0
        _connectRequested.value = true
        connectTimeoutJob?.cancel()
        connectTimeoutJob = viewModelScope.launch {
            delay(CONNECT_TIMEOUT_MS)
            if (!hidState.value.isConnected && _pairing.value == null) { _connectRequested.value = false; log.add("Connect: no answer from the laptop") }
        }
        if (hidState.value.registration == RegistrationState.NotRegistered || hidState.value.registration is RegistrationState.Failed) {
            log.add("Starting the gamepad")
            registerInternal()
        }
    }

    /** "Connect" on one laptop of the list: switches to it (disconnecting another laptop first). */
    fun chooseLaptop(host: HostDevice) {
        if (permission.value != PermissionState.GRANTED || bluetoothState.value != BluetoothState.ENABLED) return
        waitingForNewLaptop = false
        _pairedWithoutController.value = null
        chosenHost = host
        lastHost = host
        reconnectJob?.cancel()
        startGamepadForChoice()
        val st = hidState.value
        when {
            st.connectedHost?.address == host.address -> { chosenHost = null; _connectRequested.value = false }
            st.isConnected -> { log.add("Switching laptop: ${st.connectedHost?.displayName} -> ${host.displayName}"); hid.disconnect() }
            st.registration == RegistrationState.Registered -> connectInTurn(listOf(host), chosen = true)
            else -> Unit // connects in onHidState once registered
        }
    }

    // ------------------------------------------------------------------ connecting to any laptop (3.6.1)

    private val _connectingTo = MutableStateFlow<HostDevice?>(null)
    /** The laptop Connect is trying right now (null when not trying). */
    val connectingTo: StateFlow<HostDevice?> = _connectingTo.asStateFlow()

    private val _connectProblem = MutableStateFlow<HostDevice?>(null)
    /**
     * A laptop the user picked that did not answer. Usually its pairing is broken on one side (the laptop
     * removed the phone, or the phone was reset); the "Choose a laptop" screen then offers Pair again.
     */
    val connectProblem: StateFlow<HostDevice?> = _connectProblem.asStateFlow()

    private val _forgetInSettings = MutableStateFlow<HostDevice?>(null)
    /** This phone did not let the app remove the old pairing: the user forgets the laptop in Android's settings. */
    val forgetInSettings: StateFlow<HostDevice?> = _forgetInSettings.asStateFlow()

    private val _pairedWithoutController = MutableStateFlow<HostDevice?>(null)
    /**
     * 3.14.2: PC has an active Bluetooth link (Windows shows "Connected") but rejected the HID controller
     * connection — usually because it was paired from the phone as a plain phone without the game controller service.
     */
    val pairedWithoutController: StateFlow<HostDevice?> = _pairedWithoutController.asStateFlow()

    /** Addresses with an active Bluetooth ACL link (e.g. Windows showing "Connected"). */
    private val aclConnected = HashSet<String>()
    private val hidGeneration = MutableStateFlow(0)

    private var connectInTurnJob: Job? = null

    /** Every laptop Connect may use: the one used last first, then all other paired laptops. */
    fun connectCandidates(): List<HostDevice> = (listOfNotNull(knownPc) + computerHosts).distinctBy { it.address }

    /**
     * Connects to the first laptop of [hosts] that answers, trying them one after the other ([ATTEMPT_MS]
     * each), so Connect works with whichever laptop is switched on and nearby. [chosen]: the user picked
     * this one laptop; if it never answers, [connectProblem] offers Pair again.
     *
     * If a PC actively rejects/disconnects HID (e.g. Windows is still finishing driver install after pairing),
     * retries a couple of times before giving up or flagging [pairedWithoutController].
     */
    private fun connectInTurn(hosts: List<HostDevice>, chosen: Boolean, automatic: Boolean = false) {
        connectInTurnJob?.cancel()
        if (hosts.isEmpty()) return
        // 3.14.1: the app never connects by itself while the user is searching for a new PC (it stopped the search)
        if (automatic && searching.value) {
            log.add("A search for laptops is running: not connecting to ${hosts[0].displayName} by itself")
            _connectingTo.value = null; _connectRequested.value = false; connectTimeoutJob?.cancel()
            return
        }
        cycleIsChosen = chosen
        cycleIsAutomatic = automatic
        _connectProblem.value = null
        _pairedWithoutController.value = null
        val maxTries = if (chosen || hosts.size == 1) MAX_CHOSEN_CONNECT_TRIES else 2
        val gen0 = hidGeneration.value
        tryLaptop(hosts[0], previous = null, stopSearch = !automatic)
        connectInTurnJob = viewModelScope.launch {
            var aclRejectedHost: HostDevice? = null
            for (i in hosts.indices) {
                val h = hosts[i]
                var sawRejection = false
                for (attempt in 1..maxTries) {
                    val genBefore: Int
                    if (attempt == 1) {
                        if (i > 0) {
                            val st = hidState.value
                            if (st.isConnected || userDisconnected || waitingForNewLaptop || st.registration != RegistrationState.Registered) return@launch
                            if (automatic && searching.value) { _connectingTo.value = null; _connectRequested.value = false; return@launch }
                            genBefore = hidGeneration.value
                            tryLaptop(h, previous = hosts[i - 1], stopSearch = !automatic)
                        } else {
                            genBefore = gen0
                        }
                    } else {
                        delay(RETRY_AFTER_DISCONNECT_MS)
                        val st = hidState.value
                        if (st.isConnected || userDisconnected || waitingForNewLaptop || st.registration != RegistrationState.Registered) return@launch
                        if (automatic && searching.value) { _connectingTo.value = null; _connectRequested.value = false; return@launch }
                        log.add("Retrying controller connection to ${h.displayName} ($attempt/$maxTries)")
                        genBefore = hidGeneration.value
                        hid.connect(h.address)
                    }
                    val settled = withTimeoutOrNull(ATTEMPT_MS) {
                        hidGeneration.first { gen ->
                            val st = hidState.value
                            st.isConnected || (gen > genBefore && (st.connection is ConnectionState.Disconnected || st.connection is ConnectionState.Error))
                        }
                    }
                    if (hidState.value.isConnected) return@launch
                    if (settled == null) break // silent timeout (PC off/unreachable): do not retry same host
                    sawRejection = true
                }
                if (sawRejection && h.address in aclConnected && aclRejectedHost == null) {
                    aclRejectedHost = h
                }
            }
            _connectingTo.value = null
            _connectRequested.value = false
            connectTimeoutJob?.cancel()
            val noCtrl = aclRejectedHost
            if (noCtrl != null) {
                _pairedWithoutController.value = noCtrl
                log.add("${noCtrl.displayName} is connected over Bluetooth without the game controller service")
            } else if (chosen) {
                _connectProblem.value = hosts[0]
                log.add("${hosts[0].displayName} did not answer (pairing broken on one side?): Pair again offered")
            } else {
                log.add("No paired laptop answered: ${hosts.joinToString { it.displayName }}")
            }
        }
    }

    /** The running [connectInTurnJob] is for one laptop the user picked / was started by the app itself. */
    private var cycleIsChosen = false
    private var cycleIsAutomatic = false

    /**
     * 3.14.1: the user starts something with Bluetooth themselves (a search, Pair & connect, Make this phone
     * visible): first stop the app's own attempts to connect to the laptops it knows. They used to keep going in
     * the background: each attempt stopped the search (the new PC never showed up in the list) and called the
     * old laptop in the middle of pairing the new one.
     */
    private fun stopAutomaticConnecting(why: String) {
        val cycle = connectInTurnJob?.isActive == true && !cycleIsChosen
        val pending = autoConnectJob?.isActive == true || reconnectJob?.isActive == true
        autoConnectJob?.cancel()
        reconnectJob?.cancel()
        if (cycle) {
            connectInTurnJob?.cancel()
            _connectingTo.value = null
            _connectRequested.value = false
            connectTimeoutJob?.cancel()
        }
        if (cycle || pending) log.add("Stopped connecting to the known laptops: $why")
    }

    private fun tryLaptop(h: HostDevice, previous: HostDevice?, stopSearch: Boolean = true) {
        // a running search hogs the radio and makes connecting slow or fail (only when the user asked to connect)
        if (stopSearch) laptopScanner?.stop()
        _connectingTo.value = h
        log.add(if (previous == null) "Connecting to ${h.displayName}" else "${previous.displayName} did not answer: trying ${h.displayName}")
        hid.connect(h.address)
    }

    /**
     * "Pair again" for a laptop whose pairing is broken: the phone forgets its old pairing, then pairs
     * fresh and connects. If this phone does not allow apps to forget a pairing, [forgetInSettings] asks the
     * user to do it in Android's Bluetooth settings.
     */
    fun pairAgain(host: HostDevice) {
        val s = laptopScanner ?: run { _forgetInSettings.value = host; return }
        _connectProblem.value = null
        _forgetInSettings.value = null
        _pairing.value = host.address
        log.add("Pair again with ${host.displayName}: removing the old pairing")
        val started = s.forget(host.address) { forgotten ->
            if (!forgotten) {
                _pairing.value = null
                _forgetInSettings.value = host
                log.add("Could not remove the old pairing with ${host.displayName}: forget it in Bluetooth settings")
                return@forget
            }
            refreshBondedHosts()
            pairAndConnect(host)
        }
        if (!started) {
            _pairing.value = null
            _forgetInSettings.value = host
            log.add("This phone does not let apps remove a pairing: forget ${host.displayName} in Bluetooth settings")
        }
    }

    /** The user dismissed the "did not answer" / "no controller" help. */
    fun clearConnectProblem() { _connectProblem.value = null; _forgetInSettings.value = null; _pairedWithoutController.value = null }

    /** "Search for laptops" (scan permission must already be granted). */
    fun startSearch(): Boolean {
        stopAutomaticConnecting("the user is searching for laptops")
        val ok = laptopScanner?.start() ?: false
        log.add(if (ok) "Searching for laptops..." else "Search could not start (Bluetooth off or permission missing)")
        return ok
    }

    fun stopSearch() = laptopScanner?.stop()

    /** "Pair & connect" on a laptop found by the search: pair from the phone, then connect to it. */
    fun pairAndConnect(host: HostDevice) {
        val s = laptopScanner ?: return
        stopAutomaticConnecting("pairing ${host.displayName}")
        _pairedWithoutController.value = null
        _pairing.value = host.address
        userUnregistered = false
        userDisconnected = false
        wantRegistered = true
        chosenHost = null
        waitingForNewLaptop = true
        autoConnectJob?.cancel()
        reconnectJob?.cancel()
        if (hidState.value.registration == RegistrationState.Registered) { startPairing(s, host); return }
        // 3.6.2: Windows reads the phone's services WHILE pairing. If the gamepad is not registered yet, Windows
        // pairs it as a plain phone: the PC says "Connected" but never treats it as a game controller.
        // So: start the gamepad first (without connecting to any old laptop), then pair.
        log.add("Starting the gamepad before pairing, so ${host.displayName} sees a game controller")
        startGamepadForChoice()
        viewModelScope.launch {
            val ready = withTimeoutOrNull(REGISTER_WAIT_MS) {
                hidState.first { it.registration == RegistrationState.Registered || it.registration is RegistrationState.Failed }
            }
            if (ready?.registration != RegistrationState.Registered) {
                _pairing.value = null
                log.add("The gamepad did not start, so ${host.displayName} was not paired")
                return@launch
            }
            startPairing(s, host)
        }
    }

    private fun startPairing(s: com.ps2gamepad.bluetooth.LaptopScanner, host: HostDevice) {
        log.add("Pairing with ${host.displayName}...")
        val started = s.pair(host.address) { ok ->
            _pairing.value = null
            if (ok) {
                log.add("Paired with ${host.displayName}")
                refreshBondedHosts()
                connectAfterPairing(host)
            } else {
                log.add("Pairing with ${host.displayName} failed or was cancelled")
            }
        }
        if (!started) { _pairing.value = null; log.add("Could not start pairing with ${host.displayName}") }
    }

    /**
     * 3.13.0: right after pairing, Windows reads the phone's services and installs the game controller.
     * Connecting at that very moment often failed ("Connect after pairing does not work": the PC listed
     * the phone as paired with no controller). Wait like [onLaptopPaired] does: until the app is visible
     * again, then [NEW_LAPTOP_WAIT_MS] (longer if the laptop is connecting by itself), then connect.
     */
    private fun connectAfterPairing(host: HostDevice) =
        connectWhenReady(host.address, host, switchFromOther = true, why = "the newly paired ${host.displayName}") { true }

    /**
     * Connects the controller to the laptop [address] that was just paired, or whose Bluetooth link just came
     * up, once Windows had a moment to set up the controller: waits until the app is visible (Android only
     * lets a visible app run the gamepad), then [NEW_LAPTOP_WAIT_MS], longer while the laptop is connecting
     * by itself. Nothing happens if by then the laptop connected by itself, the user disconnected or picked
     * another laptop, or [stillWanted] says no. [switchFromOther]: also leave another connected laptop.
     */
    private fun connectWhenReady(
        address: String, known: HostDevice?, switchFromOther: Boolean, why: String, stillWanted: () -> Boolean,
    ) {
        newLaptopJob?.cancel()
        known?.let { _connectingTo.value = it }
        val choiceBefore = chosenHost
        fun giveUp() { if (_connectingTo.value?.address == address) _connectingTo.value = null }
        newLaptopJob = viewModelScope.launch {
            var waited = 0L
            while (!inForeground && waited < FOREGROUND_WAIT_MS) { delay(500); waited += 500 }
            if (!inForeground) { giveUp(); return@launch }
            delay(NEW_LAPTOP_WAIT_MS)
            if (hidState.value.connection is ConnectionState.Connecting) delay(ATTEMPT_MS) // the laptop is connecting by itself
            val st = hidState.value
            if (st.connectedHost?.address == address) return@launch
            val pickedOther = chosenHost != choiceBefore && chosenHost?.address != address
            if (!stillWanted() || userDisconnected || pickedOther || (st.isConnected && !switchFromOther)) { giveUp(); return@launch }
            refreshBondedHosts()
            val host = _bondedHosts.value.firstOrNull { it.address == address && it.isComputer } ?: known
            if (host == null) { giveUp(); return@launch }
            log.add("Connecting to $why")
            chooseLaptop(host)
        }
    }

    /** The laptop a help card is about ("did not answer", "remove the old pairing", or "no controller"), null when none is shown. */
    private fun problemHost(): HostDevice? = _forgetInSettings.value ?: _connectProblem.value ?: _pairedWithoutController.value

    /**
     * 3.13.0 / 3.14.2: a laptop connected to the phone over Bluetooth ACL (Windows shows "Connected").
     * If a help card was waiting on it, or if the user already started Connect / is waiting for a new
     * laptop, connect the HID controller now.
     */
    private fun onLaptopLinkUp(address: String) {
        aclConnected.add(address)
        if (hidState.value.isConnected || _connectingTo.value != null || _pairing.value != null) return
        val activeProblem = problemHost()
        if (activeProblem != null) {
            if (activeProblem.address != address || _pairedWithoutController.value?.address == address) return
            log.add("${activeProblem.displayName} connected to the phone over Bluetooth: connecting the controller")
            clearConnectProblem()
            connectWhenReady(address, activeProblem, switchFromOther = false, why = activeProblem.displayName) { true }
            return
        }
        val canAutoJoin = waitingForNewLaptop || (wantRegistered && !userDisconnected && hidState.value.registration == RegistrationState.Registered)
        if (!canAutoJoin) return
        refreshBondedHosts()
        val host = _bondedHosts.value.firstOrNull { it.address == address && it.isComputer } ?: return
        log.add("${host.displayName} connected over Bluetooth: connecting the controller")
        connectWhenReady(address, host, switchFromOther = false, why = host.displayName) {
            waitingForNewLaptop || (wantRegistered && !userDisconnected && !hidState.value.isConnected)
        }
    }

    private fun onLaptopLinkDown(address: String) {
        aclConnected.remove(address)
    }

    /**
     * 3.13.0: back from Android's Bluetooth settings after "Remove the old pairing": once the old pairing is
     * really gone, carry on with Pair again by itself (from the app, so the gamepad is running while pairing).
     */
    private fun continuePairAgainIfForgotten() {
        val h = _forgetInSettings.value ?: return
        if (permission.value != PermissionState.GRANTED || bluetoothState.value != BluetoothState.ENABLED) return
        if (_bondedHosts.value.any { it.address == h.address }) return // still paired: the card stays
        log.add("The old pairing with ${h.displayName} was removed: pairing again")
        _forgetInSettings.value = null
        pairAndConnect(h)
    }

    /**
     * "Make this phone visible" (pair from the laptop): start the gamepad but do NOT reconnect to the
     * old laptop, so the new laptop can pair and connect. Whoever connects first is then used.
     */
    fun prepareForNewLaptop() {
        if (permission.value != PermissionState.GRANTED || bluetoothState.value != BluetoothState.ENABLED) return
        chosenHost = null
        clearConnectProblem()
        stopAutomaticConnecting("waiting for a new laptop to pair")
        waitingForNewLaptop = true
        laptopScanner?.onPaired(::onLaptopPaired)
        startGamepadForChoice()
        if (hidState.value.isConnected) { log.add("Disconnecting so a new laptop can connect"); hid.disconnect() }
    }

    private var newLaptopJob: Job? = null

    /**
     * A laptop was paired from its own Bluetooth settings while the phone was visible. Windows then shows
     * "Connected"/"Paired", but often never opens the gamepad connection by itself, so the app stayed on
     * "Not connected". Give the laptop a moment, then connect to it from the phone.
     * 3.13.0: the same when the laptop of a help card ("remove the old pairing") is paired again; the card goes.
     */
    private fun onLaptopPaired(address: String) {
        val problem = problemHost()?.takeIf { it.address == address }
        if (problem != null) {
            if (hidState.value.isConnected || _connectingTo.value != null) return
            log.add("${problem.displayName} was paired again: connecting the controller")
            clearConnectProblem()
            connectWhenReady(address, problem, switchFromOther = false, why = problem.displayName) { true }
            return
        }
        if (!waitingForNewLaptop) return
        connectWhenReady(address, known = null, switchFromOther = false, why = "the new laptop (paired from its side, did not connect by itself)") {
            waitingForNewLaptop
        }
    }

    fun applyPhoneName() {
        val c = phoneNameControl ?: return
        val before = c.current()
        val target = com.ps2gamepad.bluetooth.PlayerSlot.phoneName(_player.value)
        if (before != target) {
            val ok = c.applyGamepadName(target)
            log.add(if (ok) "Phone Bluetooth name changed from \"$before\" to \"$target\""
                    else "Could not rename the phone (still \"$before\")")
        }
        _phoneName.value = c.current() ?: before
    }

    fun restorePhoneName() {
        val c = phoneNameControl ?: return
        val original = c.originalName
        log.add(if (c.restoreOriginal()) "Phone name restored to \"$original\"" else "Could not restore the phone name")
        _phoneName.value = c.current()
    }

    fun connectKnownPc() {
        val pc = knownPc ?: run { log.add("No paired laptop known: pair from the laptop first"); return }
        connect(pc)
    }

    /** After registering, connect to the known PC automatically unless the user disconnected. */
    private fun scheduleAutoConnect() {
        autoConnectJob?.cancel()
        if (userDisconnected || waitingForNewLaptop) return
        chosenHost?.let { h -> connectInTurn(listOf(h), chosen = true); return }
        autoConnectJob = viewModelScope.launch {
            delay(autoConnectDelayMs) // give the stack's own reconnect a chance first
            val st = hidState.value
            if (st.isConnected || st.connection is ConnectionState.Connecting || userDisconnected || waitingForNewLaptop) return@launch
            if (st.registration != RegistrationState.Registered) return@launch
            val all = connectCandidates()
            if (all.isEmpty()) return@launch
            log.add("Auto connect: ${all.joinToString { it.displayName }}")
            connectInTurn(all, chosen = false, automatic = true)
        }
    }

    /** True while the user wants the HID app registered (survives stack-initiated unregistration). */
    private var wantRegistered = false
    private var userDisconnected = false
    private var lastHost: HostDevice? = null
    private var reconnectJob: Job? = null
    private var inForeground = false
    /** Automatic re-registrations since the last user action or successful connection (loop guard). */
    private var autoRegisterAttempts = 0
    private var previous: HidState = hid.state.value

    private val _player = MutableStateFlow(com.ps2gamepad.bluetooth.PlayerSlot.clamp(playerPrefs.load()))
    /** This phone's player number, 1-4 (player 1 uses the same names as before). */
    val player: StateFlow<Int> = _player.asStateFlow()

    /**
     * Makes this phone player [n]: the PC then shows it as "ZORIN P2" / "ZORIN Gamepad P2".
     * Only while not connected (the PC reads the names when it connects). A started gamepad is stopped,
     * so the next Connect registers with the new name. Returns false when it was not changed.
     */
    fun setPlayer(n: Int): Boolean {
        val p = com.ps2gamepad.bluetooth.PlayerSlot.clamp(n)
        if (p == _player.value) return true
        if (hidState.value.isConnected) { log.add("Disconnect first to change the player"); return false }
        _player.value = p
        playerPrefs.save(p)
        hid.setControllerName(com.ps2gamepad.bluetooth.PlayerSlot.controllerName(p))
        log.add("This phone is now player $p (\"${com.ps2gamepad.bluetooth.PlayerSlot.controllerName(p)}\")")
        if (wantRegistered || hidState.value.registration != RegistrationState.NotRegistered) {
            unregister() // registered under the old name: the next Connect registers again with the new one
            _connectRequested.value = false
        }
        if (permission.value == PermissionState.GRANTED && bluetoothState.value == BluetoothState.ENABLED) applyPhoneName()
        refreshLink() // the Wi-Fi link introduces itself with the player number
        return true
    }

    init {
        hid.setControllerName(com.ps2gamepad.bluetooth.PlayerSlot.controllerName(_player.value))
        compatibility.forEach { log.add(it) }
        // 3.13.0: always watch for laptops being paired / connecting, not only after "Make this phone visible"
        laptopScanner?.onPaired(::onLaptopPaired)
        laptopScanner?.onLinkUp(::onLaptopLinkUp)
        laptopScanner?.onLinkDown(::onLaptopLinkDown)
        viewModelScope.launch { hid.state.collect(::onHidState) }
        viewModelScope.launch { bluetoothState.collect(::onBluetoothState) }
        viewModelScope.launch {
            settings.loaded.collect { loaded ->
                if (loaded && registerWhenLoaded) { registerWhenLoaded = false; if (wantRegistered) registerInternal() }
                if (loaded && openConnectWhenLoaded) { openConnectWhenLoaded = false; if (inForeground) autoStart() }
            }
        }
        // battery saver also covers the saved setting once it is loaded from disk
        viewModelScope.launch { settings.store.map { it.batterySaver }.distinctUntilChanged().collect { hid.setPowerSaving(it) } }
        // 3.9.0: the saved choice is applied before anything registers (registering waits for the saved settings)
        viewModelScope.launch {
            settings.store.map { it.diagonalButtons }.distinctUntilChanged().collect { hid.setExtendedReports(it); input.extendedReports = it }
        }
        // 3.12.0: analog triggers + rumble descriptor, and the trigger bytes (also always sent over the Wi-Fi link)
        viewModelScope.launch {
            settings.store.map { it.advancedController to it.pcLink.wifiController }.distinctUntilChanged().collect { (adv, wifi) ->
                hid.setAdvancedReports(adv)
                input.advancedReports = adv || wifi
            }
        }
        hid.setRumbleListener(::onRumble)
        pcLink?.setRumbleListener(::onRumble)
        // the saved PC link setting is applied once it is loaded
        viewModelScope.launch { settings.store.map { it.pcLink }.distinctUntilChanged().collect { refreshLink() } }
        viewModelScope.launch { linkState.collect(::onLinkState) }
        // 3.16.0: the saved Motion sensor setting is applied once it is loaded; the sensors run while an emulator listens
        viewModelScope.launch {
            settings.store.map { it.motionSensor }.distinctUntilChanged().collect { refreshMotionServer(); refreshMotion() }
        }
        viewModelScope.launch { motionListeners.collect { refreshMotion() } }
    }

    private fun onLinkState(s: com.ps2gamepad.link.LinkState) {
        val prev = previousLink
        previousLink = s
        if (prev.connected == s.connected) return
        if (s.connected) {
            log.add("PC link: connected to ${s.pcName ?: s.pcAddress ?: "ZorinBridge"}")
            if (wifiController) {
                // presses move from Bluetooth to Wi-Fi: let go of everything on the Bluetooth side first
                if (hidState.value.isConnected) hid.sendReport(com.ps2gamepad.bluetooth.HidReportManager.NEUTRAL_REPORT, uptime())
                input.releaseAll() // fresh baseline for the PC
            }
        } else {
            log.add("PC link: disconnected")
            rumble?.stop()
            if (wifiController) {
                input.releaseAll()
                if (hidState.value.isConnected) log.add("Controller goes over Bluetooth until ZorinBridge is back")
                else input.onHostLost()
            }
            releasePcKeys()
        }
    }

    // ------------------------------------------------------------------ inputs from the Activity

    fun onPermissionsChanged(granted: Boolean) {
        val newState = if (granted) PermissionState.GRANTED else PermissionState.REQUIRED
        if (newState != _permission.value) log.add("Bluetooth permissions: ${if (granted) "granted" else "required"}")
        _permission.value = newState
        if (granted) refreshBondedHosts()
    }

    /** Activity resumed. The stack unregisters HID apps that leave the foreground, so restore it. */
    fun onForeground() {
        inForeground = true
        refreshMotion()
        refreshLink()
        refreshMotionServer()
        refreshBondedHosts()
        if (wantRegistered && hidState.value.registration == RegistrationState.NotRegistered) {
            log.add("Back in foreground: HID registration was dropped by the system, registering again")
            autoRegister()
        }
        continuePairAgainIfForgotten()
    }

    /** Activity stopped (not visible). Android drops HID registrations of background apps. */
    fun onBackground() {
        inForeground = false
        refreshMotion()
        input.releaseAll()
        releasePcKeys()
        rumble?.stop()
        refreshLink()
        refreshMotionServer()
    }

    /** Activity paused / lost window focus: never leave buttons held on the host. */
    fun onInterrupted(reason: String) {
        windowFocused = false
        refreshMotion()
        if (input.state.value != GamepadState.NEUTRAL || input.activePointers.value > 0) {
            log.add("Input interrupted ($reason): all inputs released")
        }
        input.releaseAll()
    }

    // ------------------------------------------------------------------ user actions

    fun register() {
        userUnregistered = false
        wantRegistered = true
        autoRegisterAttempts = 0
        registerInternal()
    }

    private fun autoRegister() {
        if (autoRegisterAttempts >= MAX_AUTO_REGISTER) {
            log.add("Not re-registering automatically: dropped $autoRegisterAttempts times in a row. Tap Register HID Device.")
            wantRegistered = false
            return
        }
        autoRegisterAttempts++
        registerInternal()
    }

    /** Set when a registration was requested before the saved settings were loaded (registered once they are). */
    private var registerWhenLoaded = false

    private fun registerInternal() {
        when {
            bluetoothState.value != BluetoothState.ENABLED -> log.add("Cannot register: ${bluetoothState.value.label}")
            permission.value != PermissionState.GRANTED -> log.add("Cannot register: Bluetooth permission required")
            !settings.loaded.value -> { registerWhenLoaded = true; log.add("Waiting for saved settings before registering...") }
            else -> {
                // 3.9.0: the descriptor follows the SAVED choice at the moment of registering (no race with collectors)
                val diag = profiles.value.diagonalButtons
                hid.setExtendedReports(diag); input.extendedReports = diag
                val adv = profiles.value.advancedController
                hid.setAdvancedReports(adv); input.advancedReports = adv || profiles.value.pcLink.wifiController
                log.add("Registering HID gamepad...")
                hid.register(autoConnectPlugged = !userDisconnected && chosenHost == null && !waitingForNewLaptop)
            }
        }
    }

    fun unregister() {
        userUnregistered = true
        connectInTurnJob?.cancel()
        _connectingTo.value = null
        autoConnectJob?.cancel()
        wantRegistered = false
        userDisconnected = true
        reconnectJob?.cancel()
        input.releaseAll()
        log.add("Unregistering HID gamepad")
        hid.unregister()
    }

    fun connect(host: HostDevice) {
        userDisconnected = false
        lastHost = host
        log.add("Connecting to ${host.displayName}")
        hid.connect(host.address)
    }

    fun disconnect() {
        userDisconnected = true
        connectInTurnJob?.cancel()
        _connectingTo.value = null
        autoConnectJob?.cancel()
        reconnectJob?.cancel()
        input.releaseAll()
        hid.disconnect()
    }

    fun refreshBondedHosts() {
        if (permission.value == PermissionState.GRANTED) _bondedHosts.value = bondedHostsProvider()
    }

    /** Phase 1 diagnostic buttons: toggle HID buttons 1-3. */
    fun toggleTestButton(index: Int) {
        val button = when (index) { 1 -> ControllerButton.SQUARE; 2 -> ControllerButton.CROSS; 3 -> ControllerButton.CIRCLE; else -> return }
        val pressed = !input.state.value.isPressed(button)
        input.setButton(button, pressed)
        log.add("Test Button $index (HID button ${button.hidButton}) ${if (pressed) "pressed" else "released"}" + sentSuffix())
    }

    fun releaseAllInputs() {
        input.releaseAll()
        log.add("Release All: neutral report" + sentSuffix())
    }

    private fun sentSuffix() = if (hidState.value.isConnected) "" else " (not sent: no host connected)"

    // ------------------------------------------------------------------ customisation & profiles

    fun updateAppearance(f: (Appearance) -> Appearance) =
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(appearance = f(it.appearance)) } }

    fun updateStick(stick: Stick, f: (StickSettings) -> StickSettings) = settings.update { s ->
        ProfileManager.updateActive(s) { if (stick == Stick.LEFT) it.copy(left = f(it.left)) else it.copy(right = f(it.right)) }
    }

    /** Opacity of one control (1 = fully visible); stored per profile. */
    /**
     * 3.9.0: "Diagonal buttons for emulators" on/off. The new controller description is only used from the
     * next registration, so a running gamepad is stopped (Connect again) and the PC must pair again once.
     */
    private val _mappingMode = MutableStateFlow(false)
    /** 3.10.0: Mapping mode (session only, never saved: the app always starts with normal sticks). */
    val mappingMode: StateFlow<Boolean> = _mappingMode.asStateFlow()

    /**
     * Mapping mode on/off. Needs "Diagonal buttons for emulators" (diagonals have no code without it):
     * returns false and stays off when that setting is off.
     */
    fun setMappingMode(on: Boolean): Boolean {
        if (on && !profiles.value.diagonalButtons) {
            log.add("Mapping mode needs the diagonal buttons, which are off")
            return false
        }
        if (_mappingMode.value == on) return true
        _mappingMode.value = on
        input.setMappingMode(on)
        log.add(if (on) "Mapping mode ON: every stick direction sends its own code" else "Mapping mode OFF: normal sticks")
        return true
    }

    fun setDiagonalButtons(on: Boolean) {
        if (profiles.value.diagonalButtons == on) return
        if (!on) setMappingMode(false)
        settings.update { it.copy(diagonalButtons = on) }
        hid.setExtendedReports(on)
        input.extendedReports = on
        log.add(if (on) "Diagonal buttons ON: on the PC remove ZORIN and pair again once, then Connect"
                else "Diagonal buttons OFF: on the PC remove ZORIN and pair again once, then Connect")
        if (wantRegistered || hidState.value.registration != RegistrationState.NotRegistered) {
            unregister()
            _connectRequested.value = false
        }
    }

    /**
     * 3.12.0: "Analog L2/R2 + vibration" on/off (all layouts). Like the diagonal buttons, the new controller
     * description is only used from the next registration: a running gamepad is stopped (Connect again) and the PC
     * must pair again once.
     */
    fun setAdvancedController(on: Boolean) {
        if (profiles.value.advancedController == on) return
        settings.update { it.copy(advancedController = on) }
        hid.setAdvancedReports(on)
        input.advancedReports = on || profiles.value.pcLink.wifiController
        if (!on) rumble?.stop()
        log.add(if (on) "Analog L2/R2 + vibration ON: on the PC remove ZORIN and pair again once, then Connect"
                else "Analog L2/R2 + vibration OFF: on the PC remove ZORIN and pair again once, then Connect")
        if (wantRegistered || hidState.value.registration != RegistrationState.NotRegistered) {
            unregister()
            _connectRequested.value = false
        }
    }

    /** 3.11.0: own text for a button in the layout in use (blank = back to the normal label). */
    fun setControlLabel(id: ControlId, text: String) {
        if (id !in ControlId.customizable) return
        val clean = com.ps2gamepad.model.ButtonShape.cleanLabel(text)
        updateAppearance { it.copy(labels = if (clean == null) it.labels - id else it.labels + (id to clean)) }
    }

    /** 3.11.0: own shape for a button in the layout in use (null = the normal shape). */
    fun setControlShape(id: ControlId, shape: com.ps2gamepad.model.ButtonShape?) {
        if (id !in ControlId.customizable) return
        updateAppearance { it.copy(shapes = if (shape == null) it.shapes - id else it.shapes + (id to shape)) }
    }

    /** 3.8.0: hide or show a control in the layout in use (hidden = not drawn, cannot be pressed). */
    fun setControlHidden(id: ControlId, hidden: Boolean) {
        if (hidden) input.releaseAll() // nothing hidden may stay pressed
        updateAppearance { it.copy(hidden = if (hidden) it.hidden + id else it.hidden - id) }
    }

    fun setControlOpacity(id: ControlId, value: Float) = updateAppearance {
        it.copy(controlOpacity = if (value >= 0.995f) it.controlOpacity - id else it.controlOpacity + (id to value))
    }

    fun savePlacements(placements: Map<ControlId, Placement>) =
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(placements = placements) } }

    /** Battery saver (60 Hz screen and 125 Hz reports while playing). */
    fun setBatterySaver(on: Boolean) {
        settings.update { it.copy(batterySaver = on) }
        hid.setPowerSaving(on)
    }

    /** Layout editor "Save": positions/sizes of the built-in controls plus the user's extra buttons. */
    fun saveLayout(placements: Map<ControlId, Placement>, extras: List<com.ps2gamepad.model.ExtraButton>) =
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(placements = placements, extraButtons = extras) } }

    fun resetLayout() {
        settings.update { s -> ProfileManager.updateActive(s) { it.copy(placements = emptyMap()) } }
        log.add("Layout reset to default positions")
    }

    fun resetAppearance() = settings.update { s -> ProfileManager.updateActive(s) { it.copy(appearance = Appearance()) } }

    fun switchProfile(id: String) {
        input.releaseAll()
        settings.update { ProfileManager.switchTo(it, id) }
        refreshMotion()
    }
    fun createProfile(name: String) {
        if (!ProfileManager.canCreateLoadout(profiles.value)) { log.add(LOADOUT_LIMIT_MESSAGE); return }
        settings.update { ProfileManager.create(it, name, newId) }
    }
    fun duplicateProfile(id: String) {
        if (!ProfileManager.canCreateLoadout(profiles.value)) { log.add(LOADOUT_LIMIT_MESSAGE); return }
        settings.update { ProfileManager.duplicate(it, id, newId) }
    }

    // ------------------------------------------------------------------ loadouts (per-game setups)

    /** The user's own loadouts (max [ProfileManager.MAX_LOADOUTS]). */
    val loadouts: List<ControllerProfile> get() = ProfileManager.loadouts(profiles.value)
    val canCreateLoadout: Boolean get() = ProfileManager.canCreateLoadout(profiles.value)

    /** "Open Controller" goes through the loadout picker. */
    fun openController() = navigate(Screen.LOADOUTS)

    /** Play with [id]: make it active and open the controller. */
    fun playLoadout(id: String) {
        switchProfile(id)
        navigate(Screen.CONTROLLER)
    }

    /**
     * Creates a loadout named [name] from the current setup, makes it active and opens the
     * controller in Edit mode so the buttons can be arranged right away. Returns false at the limit.
     */
    fun createLoadout(name: String): Boolean {
        val before = profiles.value
        if (!ProfileManager.canCreateLoadout(before)) { log.add(LOADOUT_LIMIT_MESSAGE); return false }
        settings.update { ProfileManager.createFrom(it, name, it.activeId, newId) }
        log.add("Loadout \"${profiles.value.active.name}\" created")
        navigate(Screen.CONTROLLER)
        setEditMode(true)
        return true
    }

    fun deleteLoadout(id: String) {
        val name = profiles.value.profiles.firstOrNull { it.id == id }?.name
        settings.update { ProfileManager.delete(it, id) }
        log.add("Loadout \"$name\" deleted")
    }
    fun renameProfile(id: String, name: String) = settings.update { ProfileManager.rename(it, id, name) }
    fun deleteProfile(id: String) = settings.update { ProfileManager.delete(it, id) }
    fun restoreProfileDefaults(id: String) = settings.update { ProfileManager.restoreDefaults(it, id) }

    /** Stores the thumb's natural resting point (fraction of travel) as the fixed-mode centre. */
    fun calibrateCenter(stick: Stick, offsetX: Float, offsetY: Float) {
        updateStick(stick) { it.copy(centerOffsetX = offsetX, centerOffsetY = offsetY) }
        log.add("Calibrated $stick stick centre: (%.2f, %.2f)".format(offsetX, offsetY))
    }

    fun setEditMode(on: Boolean) {
        input.releaseAll() // nothing may stay held while controls move
        _editMode.value = on
        refreshMotion()
    }

    /** Overlapping controls in the active layout for a screen of [w] x [h] dp. */
    fun layoutOverlaps(w: Float, h: Float) = activeProfile.value.let {
        LayoutEngine.overlaps(LayoutEngine.resolve(w, h, it.appearance, it.placements))
    }

    fun reconnect() {
        val host = lastHost ?: profiles.value.lastConnection?.let { lc -> lc.address?.let { HostDevice(it, lc.hostName) } }
        if (host == null) { log.add("Reconnect: no previous host known"); return }
        connect(host)
    }

    val lastKnownHostName: String? get() = lastHost?.displayName ?: profiles.value.lastConnection?.hostName

    fun navigate(to: Screen) {
        if (to != Screen.CONTROLLER) setMappingMode(false) // never left on by accident: back to normal sticks
        if (to != _screen.value) input.releaseAll()
        if (to != Screen.CONTROLLER) _editMode.value = false
        if (to == Screen.CONTROLLER && _session.value == null) _session.value = Session(uptime(), batteryPercent())
        _screen.value = to
        refreshMotion()
    }

    fun resetSession() { _session.value = Session(uptime(), batteryPercent()) }

    /** Persist pending settings now (app going to the background). */
    fun flushSettings() = settings.flush()

    // ------------------------------------------------------------------ state reactions

    private fun onBluetoothState(s: BluetoothState) {
        log.add("Adapter: ${s.label}")
        when (s) {
            BluetoothState.TURNING_OFF, BluetoothState.DISABLED -> {
                reconnectJob?.cancel()
                input.releaseAll()
                hid.onBluetoothOff()
            }
            BluetoothState.ENABLED -> {
                refreshBondedHosts()
                if (inForeground) autoStart()
                if (wantRegistered && hidState.value.registration == RegistrationState.NotRegistered) {
                    log.add("Bluetooth back on: registering again")
                    autoRegister()
                }
            }
            else -> Unit
        }
    }

    private fun onHidState(s: HidState) {
        val prev = previous
        previous = s
        if (prev.registration != s.registration) log.add("Registration: ${s.registration.label}")
        if (prev.connection != s.connection) log.add("Connection: ${s.connection.label}")

        if (s.registration is RegistrationState.Failed) { wantRegistered = false; _connectRequested.value = false }
        if (prev.registration != RegistrationState.Registered && s.registration == RegistrationState.Registered && !s.isConnected) {
            scheduleAutoConnect()
        }
        // Registration dropped by the system while we are visible (e.g. a dialog briefly took the
        // foreground). In the background we wait for onForeground() instead.
        if (prev.registration == RegistrationState.Registered && s.registration == RegistrationState.NotRegistered &&
            wantRegistered && inForeground && bluetoothState.value == BluetoothState.ENABLED
        ) {
            log.add("HID registration dropped by the system, registering again")
            autoRegister()
        }

        val wasConnected = prev.connection is ConnectionState.Connected
        val chosen = chosenHost
        if (s.isConnected && chosen != null && s.connectedHost?.address != chosen.address) {
            // connected to a different laptop (e.g. Android reconnected the last one): switch to the chosen one
            log.add("Connected to ${s.connectedHost?.displayName}, but ${chosen.displayName} was chosen: switching")
            hid.disconnect()
            previous = s
            return
        }
        if (!s.isConnected && wasConnectedTo(prev) && chosen != null && s.registration == RegistrationState.Registered &&
            s.connection !is ConnectionState.Connecting) {
            connectInTurn(listOf(chosen), chosen = true)
        }
        if (s.isConnected && !wasConnected) {
            connectInTurnJob?.cancel()
            _connectingTo.value = null
            _connectProblem.value = null
            _forgetInSettings.value = null
            _pairedWithoutController.value = null
            chosenHost = null
            waitingForNewLaptop = false
            _connectRequested.value = false
            connectTimeoutJob?.cancel()
            autoConnectJob?.cancel() // connected: a pending auto-connect must not fire later
            _connectedSince.value = uptime()
            s.connectedHost?.let { h ->
                settings.update { ProfileManager.recordConnection(it, LastConnection(h.displayName, wallClockMs(), h.address)) }
            }
            reconnectJob?.cancel()
            userDisconnected = false
            autoRegisterAttempts = 0
            lastHost = s.connectedHost
            // Fresh baseline for the host (HidDeviceManager also queues one).
            input.releaseAll()
        } else if (wasConnected && !s.isConnected) {
            _connectedSince.value = null
            if (!(pcLink != null && linkState.value.connected)) rumble?.stop() // the Bluetooth PC is gone: so is its rumble
            // Stop, clear touches, reset state. The sink already drops reports while disconnected.
            input.releaseAll()
            input.onHostLost()
            log.add("WARNING: host connection lost - inputs reset")
            if (chosenHost == null && !waitingForNewLaptop) scheduleReconnect()
        }
        hidGeneration.value = hidGeneration.value + 1
    }

    private fun wasConnectedTo(prev: HidState) = prev.connection is ConnectionState.Connected

    private fun scheduleReconnect() {
        val host = lastHost ?: return
        if (userDisconnected || !wantRegistered) return
        reconnectJob?.cancel()
        reconnectJob = viewModelScope.launch {
            for ((i, d) in reconnectDelaysMs.withIndex()) {
                delay(d)
                val st = hidState.value
                if (st.isConnected || !wantRegistered || userDisconnected) return@launch
                if (st.registration != RegistrationState.Registered || bluetoothState.value != BluetoothState.ENABLED) continue
                log.add("Auto-reconnect attempt ${i + 1}/${reconnectDelaysMs.size} to ${host.displayName}")
                hid.connect(host.address)
            }
        }
    }

    companion object {
        val LOADOUT_LIMIT_MESSAGE = "You already have ${ProfileManager.MAX_LOADOUTS} loadouts. Delete one to create a new one."
        const val MAX_AUTO_REGISTER = 3
        /** How long "Connecting…" is shown after tapping Connect without a connection. */
        const val CONNECT_TIMEOUT_MS = 20_000L
        /** Connect waits this long for one laptop before trying the next paired laptop. */
        const val ATTEMPT_MS = 8_000L
        /** Pause before retrying after the PC actively rejected/disconnected HID (e.g. Windows still installing driver). */
        const val RETRY_AFTER_DISCONNECT_MS = 1_500L
        const val MAX_CHOSEN_CONNECT_TRIES = 3
        /** Pair & connect waits this long for the gamepad to start before pairing. */
        const val REGISTER_WAIT_MS = 10_000L
        /** After a laptop paired from its side: wait this long for it to connect by itself, then connect from the phone. */
        const val NEW_LAPTOP_WAIT_MS = 3_000L
        /** ...and at most this long for the app to be visible again after the pairing dialog. */
        const val FOREGROUND_WAIT_MS = 120_000L
        /** How long a tapped PC key / mouse click is held. */
        const val PC_KEY_TAP_MS = 40L
    }

    override fun onCleared() {
        motionSource?.stop()
        gyroAim = null
        tiltEngine = null
        motionOut = null
        motionServer?.close()
        rumble?.stop()
        pcLink?.close()
        reconnectJob?.cancel()
        input.releaseAll()
        cleanup()
        hid.close()
    }
}
