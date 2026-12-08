package com.ps2gamepad.ui

import com.ps2gamepad.model.BluetoothState
import com.ps2gamepad.model.ConnectionState
import com.ps2gamepad.model.HidState
import com.ps2gamepad.model.HostDevice
import com.ps2gamepad.model.PermissionState
import com.ps2gamepad.model.RegistrationState

/** The single thing the user should do next on the simple home screen. */
enum class SimpleAction { ALLOW_PERMISSION, TURN_ON_BLUETOOTH, NONE_WAIT, RETRY_SETUP, MAKE_VISIBLE, CONNECT_PC, OPEN_CONTROLLER, CONNECT }

/** One plain-language status: a short title, one sentence of help, a colour and one main action. */
data class SimpleStatus(
    val title: String,
    val help: String,
    val severity: Severity,
    val action: SimpleAction,
    val actionLabel: String,
)

/**
 * Pure mapping from the real state to what the simple home screen shows. "Connected" appears only
 * when the Bluetooth stack has confirmed the connection.
 */
fun simpleStatus(
    bt: BluetoothState,
    perm: PermissionState,
    hid: HidState,
    knownPc: HostDevice?,
    phoneName: String,
    /** The user tapped Connect in this session (3.3.0: nothing starts before that). */
    started: Boolean = true,
    /** Connect was tapped and the connection is not there yet. */
    connecting: Boolean = false,
    /** The laptop being tried right now (Connect tries every paired laptop in turn). */
    trying: HostDevice? = null,
    /** How many OTHER paired laptops Connect tries when the first one does not answer. */
    otherLaptops: Int = 0,
): SimpleStatus = when {
    // 3.14.0: short sentences, everyday words ("PC", "controller"), no technical terms
    bt == BluetoothState.UNAVAILABLE -> SimpleStatus(
        "This phone has no Bluetooth", "ZORIN needs Bluetooth, so it cannot work on this phone.", Severity.BAD, SimpleAction.NONE_WAIT, "")
    perm != PermissionState.GRANTED -> SimpleStatus(
        "Allow Bluetooth access", "ZORIN needs this to talk to your PC. Tap Allow, then choose Allow again.",
        Severity.WARN, SimpleAction.ALLOW_PERMISSION, "Allow")
    bt != BluetoothState.ENABLED -> SimpleStatus(
        "Bluetooth is off", "Turn on Bluetooth on this phone.", Severity.BAD, SimpleAction.TURN_ON_BLUETOOTH, "Turn on Bluetooth")
    hid.connection is ConnectionState.Connected -> {
        val c = hid.connection as ConnectionState.Connected
        SimpleStatus(
            "Connected to ${c.host.displayName} ✓", "You can play now. Keep this app open while you play.",
            Severity.GOOD, SimpleAction.OPEN_CONTROLLER, "Open Controller")
    }
    connecting -> (trying ?: knownPc).let { pc ->
        SimpleStatus(
            if (pc != null) "Connecting to ${pc.displayName}…" else "Waiting for your PC…",
            when {
                pc == null -> "On your PC: Settings → Bluetooth & devices → Add device → Bluetooth → choose \"$phoneName\"."
                otherLaptops > 0 -> "Check that Bluetooth is on on your PC. If it does not answer, your other PCs are tried next."
                else -> "Check that Bluetooth is on on your PC."
            },
            Severity.INFO, SimpleAction.NONE_WAIT, "")
    }
    !started && hid.registration !is RegistrationState.Failed -> SimpleStatus(
        "Not connected",
        if (knownPc != null && otherLaptops > 0) "Tap Connect. It tries ${knownPc.displayName} first, then your other ${if (otherLaptops == 1) "PC" else "$otherLaptops PCs"}."
        else if (knownPc != null) "Turn on Bluetooth on ${knownPc.displayName}, then tap Connect."
        else "Tap Connect to choose your PC, or to add a new one.",
        Severity.WARN, SimpleAction.CONNECT, "Connect")
    hid.registration is RegistrationState.Failed -> SimpleStatus(
        "Could not start", "This phone did not start the controller (${(hid.registration as RegistrationState.Failed).reason}). Tap Try again.",
        Severity.BAD, SimpleAction.RETRY_SETUP, "Try again")
    hid.registration != RegistrationState.Registered -> SimpleStatus(
        "Getting ready…", "Starting the controller. This takes a second.", Severity.INFO, SimpleAction.NONE_WAIT, "")
    else -> when (val c = hid.connection) {
        is ConnectionState.Connected -> SimpleStatus(
            "Connected to ${c.host.displayName} ✓", "You can play now. Keep this app open while you play.",
            Severity.GOOD, SimpleAction.OPEN_CONTROLLER, "Open Controller")
        is ConnectionState.Connecting -> SimpleStatus(
            "Connecting to ${c.host.displayName}…", "Check that Bluetooth is on on your PC.", Severity.INFO, SimpleAction.NONE_WAIT, "")
        else -> if (knownPc != null) SimpleStatus(
            "Not connected",
            "Turn on Bluetooth on ${knownPc.displayName} and tap Connect. Still not working? On the PC remove \"$phoneName\" from Bluetooth, then add it again.",
            Severity.WARN, SimpleAction.CONNECT, "Connect")
        else SimpleStatus(
            "Ready to connect",
            "Tap Connect and choose your PC. Or on your PC: Settings → Bluetooth & devices → Add device → choose \"$phoneName\".",
            Severity.WARN, SimpleAction.CONNECT, "Connect")
    }
}
