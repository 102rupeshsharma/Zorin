package com.ps2gamepad.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import androidx.core.content.ContextCompat
import com.ps2gamepad.model.HostDevice
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Finds laptops near the phone and pairs with one (3.5.0, "Choose a laptop").
 *
 * Before, the app only knew the laptop it was connected to last; the second laptop could only pair
 * from its own Bluetooth settings, and meanwhile the phone reconnected to the first one. Now the
 * phone can search (classic Bluetooth discovery) and pair a laptop the user picks from a list.
 */
interface LaptopScanner {
    /** Devices found by the current / last search (computers first), excluding nothing: the UI filters. */
    val found: StateFlow<List<HostDevice>>
    val scanning: StateFlow<Boolean>
    /** Starts a ~12 s search. False when Bluetooth or the scan permission is missing. */
    fun start(): Boolean
    fun stop()
    /** Pairs with [address] (already paired = immediately true). [onResult] runs on the main thread. */
    fun pair(address: String, onResult: (Boolean) -> Unit): Boolean
    /**
     * Removes the phone's own pairing with [address] (for a pairing that is broken on one side, e.g. the
     * laptop removed the phone). False when this phone does not allow apps to do it: then the user
     * forgets the laptop in Android's Bluetooth settings.
     */
    fun forget(address: String, onResult: (Boolean) -> Unit): Boolean = false
    /**
     * [listener] (main thread) gets the address of every device that becomes paired from now on, also when
     * the pairing was started from the laptop's Bluetooth settings.
     */
    fun onPaired(listener: (String) -> Unit) {}
    /**
     * 3.13.0: [listener] (main thread) gets the address of every device whose Bluetooth link to the phone comes up
     * (the laptop shows the phone as "Connected"), even when no game controller connection follows.
     */
    fun onLinkUp(listener: (String) -> Unit) {}
    /** 3.14.2: [listener] (main thread) gets the address when a device's Bluetooth ACL link drops. */
    fun onLinkDown(listener: (String) -> Unit) {}
}

@SuppressLint("MissingPermission") // every call is guarded by try/catch SecurityException
class AndroidLaptopScanner(
    private val context: Context,
    private val adapter: () -> BluetoothAdapter?,
) : LaptopScanner {
    private val _found = MutableStateFlow<List<HostDevice>>(emptyList())
    override val found: StateFlow<List<HostDevice>> = _found.asStateFlow()
    private val _scanning = MutableStateFlow(false)
    override val scanning: StateFlow<Boolean> = _scanning.asStateFlow()
    private val pending = HashMap<String, (Boolean) -> Unit>()
    private val forgetting = HashMap<String, (Boolean) -> Unit>()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var registered = false
    private var pairedListener: ((String) -> Unit)? = null

    override fun onPaired(listener: (String) -> Unit) {
        pairedListener = listener
        try { ensureRegistered() } catch (_: Exception) {}
    }

    private var linkListener: ((String) -> Unit)? = null
    private var linkDownListener: ((String) -> Unit)? = null

    override fun onLinkUp(listener: (String) -> Unit) {
        linkListener = listener
        try { ensureRegistered() } catch (_: Exception) {}
    }

    override fun onLinkDown(listener: (String) -> Unit) {
        linkDownListener = listener
        try { ensureRegistered() } catch (_: Exception) {}
    }

    /** True from start() until stop(): late name updates still belong to this search after discovery ends. */
    @Volatile private var collecting = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                // 3.13.0: also NAME_CHANGED. A PC is often FOUND before its name is known; it used to be dropped
                // then and never shown, so the list missed devices that were right next to the phone.
                BluetoothDevice.ACTION_FOUND, BluetoothDevice.ACTION_NAME_CHANGED -> {
                    if (!collecting) return
                    val d = device(i) ?: return
                    try {
                        if (d.type == BluetoothDevice.DEVICE_TYPE_LE) return // HID device profile is classic Bluetooth
                        val name = d.name ?: i.getStringExtra(BluetoothDevice.EXTRA_NAME) ?: return // no name yet: NAME_CHANGED adds it later
                        val host = HostDevice(d.address, name, isComputer = BluetoothManagerHelper.isComputerDevice(d))
                        _found.value = (_found.value.filter { it.address != host.address } + host)
                            .sortedWith(compareBy({ !it.isComputer }, { it.displayName.lowercase() }))
                    } catch (_: SecurityException) {}
                }
                BluetoothAdapter.ACTION_DISCOVERY_STARTED -> _scanning.value = true
                BluetoothAdapter.ACTION_DISCOVERY_FINISHED -> _scanning.value = false
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val d = device(i) ?: return
                    val state = i.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    val prev = i.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE)
                    when {
                        state == BluetoothDevice.BOND_BONDED -> {
                            val cb = pending.remove(d.address)
                            if (cb != null) cb(true) else pairedListener?.invoke(d.address)
                        }
                        state == BluetoothDevice.BOND_NONE && prev == BluetoothDevice.BOND_BONDING -> pending.remove(d.address)?.invoke(false)
                    }
                    if (state == BluetoothDevice.BOND_NONE) forgetting.remove(d.address)?.invoke(true)
                }
                BluetoothDevice.ACTION_ACL_CONNECTED -> device(i)?.let { d -> linkListener?.invoke(d.address) }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> device(i)?.let { d -> linkDownListener?.invoke(d.address) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun device(i: Intent): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        else i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)

    private fun ensureRegistered() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_FOUND)
            addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_STARTED)
            addAction(BluetoothAdapter.ACTION_DISCOVERY_FINISHED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        ContextCompat.registerReceiver(context.applicationContext, receiver, f, ContextCompat.RECEIVER_EXPORTED)
        registered = true
    }

    override fun start(): Boolean = try {
        val a = adapter() ?: return false
        ensureRegistered()
        _found.value = emptyList()
        if (a.isDiscovering) a.cancelDiscovery()
        a.startDiscovery().also { _scanning.value = it; collecting = it }
    } catch (e: SecurityException) {
        false
    }

    override fun stop() {
        collecting = false
        try { adapter()?.cancelDiscovery() } catch (_: SecurityException) {}
        _scanning.value = false
    }

    override fun pair(address: String, onResult: (Boolean) -> Unit): Boolean = try {
        val a = adapter() ?: return false
        ensureRegistered()
        a.cancelDiscovery() // discovery slows down pairing and connecting
        val d = a.getRemoteDevice(address)
        if (d.bondState == BluetoothDevice.BOND_BONDED) {
            onResult(true); true
        } else {
            pending[address] = onResult
            d.createBond().also { if (!it) pending.remove(address) }
        }
    } catch (e: SecurityException) {
        false
    } catch (e: IllegalArgumentException) {
        false
    }

    override fun forget(address: String, onResult: (Boolean) -> Unit): Boolean = try {
        val a = adapter() ?: return false
        ensureRegistered()
        a.cancelDiscovery()
        val d = a.getRemoteDevice(address)
        if (d.bondState == BluetoothDevice.BOND_NONE) {
            onResult(true); true
        } else {
            forgetting[address] = onResult
            // not in the public API; most phones still allow it, otherwise the user forgets it in Settings
            val ok = d.javaClass.getMethod("removeBond").invoke(d) as? Boolean == true
            if (!ok) forgetting.remove(address)
            else main.postDelayed({
                // no broadcast after 6 s: decide from the real bond state
                forgetting.remove(address)?.invoke(try { d.bondState == BluetoothDevice.BOND_NONE } catch (_: SecurityException) { false })
            }, 6_000)
            ok
        }
    } catch (e: Exception) { // SecurityException, NoSuchMethodException (blocked on this phone), ...
        forgetting.remove(address)
        false
    }
}
