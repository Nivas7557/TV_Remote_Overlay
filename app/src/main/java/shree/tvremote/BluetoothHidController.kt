package shree.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppQosSettings
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import java.util.concurrent.Executors

/**
 * Turns the phone into a real Bluetooth HID Composite Device (Keyboard + TV Consumer Remote).
 * Works across the entire Android TV / Google TV / Fire TV system (Home, Settings, YouTube, Netflix)
 * with ZERO helper code required on the TV. Requires Android 9 (API 28+).
 */
object BluetoothHidController {

    private const val REPORT_ID_KEYBOARD = 1
    private const val REPORT_ID_CONSUMER = 2

    private const val SHIFT_MODIFIER: Byte = 0x02

    // Consumer Control bitmasks (matches Report ID 2 descriptor)
    const val CC_HOME: Byte = 0x01      // 0x0223 AC Home
    const val CC_BACK: Byte = 0x02      // 0x0224 AC Back
    const val CC_MENU: Byte = 0x04      // 0x0040 Menu
    const val CC_PLAY_PAUSE: Byte = 0x08 // 0x00CD Play/Pause
    const val CC_VOL_UP: Byte = 0x10    // 0x00E9 Volume Increment
    const val CC_VOL_DOWN: Byte = 0x20  // 0x00EA Volume Decrement
    const val CC_MUTE: Byte = 0x40      // 0x00E2 Mute
    const val CC_POWER: Byte = 0x80.toByte() // 0x0030 Power

    // Composite USB/Bluetooth HID Descriptor: Keyboard (ID 1) + Consumer Control (ID 2)
    private val HID_REPORT_DESCRIPTOR = byteArrayOf(
        // --- Keyboard (Report ID 1) ---
        0x05, 0x01,       // Usage Page (Generic Desktop)
        0x09, 0x06,       // Usage (Keyboard)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), REPORT_ID_KEYBOARD.toByte(), // Report ID (1)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0xE0.toByte(), // Usage Minimum (Left Control)
        0x29, 0xE7.toByte(), // Usage Maximum (Right GUI)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95.toByte(), 0x08, // Report Count (8)
        0x81.toByte(), 0x02, // Input (Data, Var, Abs) - Modifier byte
        0x95.toByte(), 0x01, // Report Count (1)
        0x75, 0x08,       //   Report Size (8)
        0x81.toByte(), 0x01, // Input (Const, Array, Abs) - Reserved byte
        0x95.toByte(), 0x05, // Report Count (5)
        0x75, 0x01,       //   Report Size (1)
        0x05, 0x08,       //   Usage Page (LEDs)
        0x19, 0x01,       //   Usage Minimum (Num Lock)
        0x29, 0x05,       //   Usage Maximum (Kana)
        0x91.toByte(), 0x02, // Output (Data, Var, Abs) - LEDs
        0x95.toByte(), 0x01, // Report Count (1)
        0x75, 0x03,       //   Report Size (3)
        0x91.toByte(), 0x01, // Output (Const, Array, Abs) - LED padding
        0x95.toByte(), 0x06, // Report Count (6)
        0x75, 0x08,       //   Report Size (8)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x65,       //   Logical Maximum (101)
        0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
        0x19, 0x00,       //   Usage Minimum (0)
        0x29, 0x65,       //   Usage Maximum (101)
        0x81.toByte(), 0x00, // Input (Data, Array, Abs) - Key array
        0xC0.toByte(),    // End Collection

        // --- Consumer Control / TV Remote (Report ID 2) ---
        0x05, 0x0C,       // Usage Page (Consumer)
        0x09, 0x01,       // Usage (Consumer Control)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), REPORT_ID_CONSUMER.toByte(), // Report ID (2)
        0x15, 0x00,       //   Logical Minimum (0)
        0x25, 0x01,       //   Logical Maximum (1)
        0x75, 0x01,       //   Report Size (1)
        0x95.toByte(), 0x08, // Report Count (8)
        0x0A, 0x23, 0x02, //   Bit 0: AC Home (0x0223)
        0x0A, 0x24, 0x02, //   Bit 1: AC Back (0x0224)
        0x09, 0x40,       //   Bit 2: Menu (0x0040)
        0x09, 0xCD.toByte(), // Bit 3: Play/Pause (0x00CD)
        0x09, 0xE9.toByte(), // Bit 4: Volume Up (0x00E9)
        0x09, 0xEA.toByte(), // Bit 5: Volume Down (0x00EA)
        0x09, 0xE2.toByte(), // Bit 6: Mute (0x00E2)
        0x09, 0x30,       //   Bit 7: Power (0x0030)
        0x81.toByte(), 0x02, // Input (Data, Var, Abs)
        0xC0.toByte()     // End Collection
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var hidDevice: BluetoothHidDevice? = null

    @Volatile
    private var connectedDevice: BluetoothDevice? = null

    @Volatile
    private var lastCallback: BluetoothHidDevice.Callback? = null

    @Volatile
    var status: String = "Idle (Not registered)"
        private set

    @Volatile
    var isRegistered: Boolean = false
        private set

    @Volatile
    var lastFailureNeedsRepair: Boolean = false
        private set

    @Volatile
    var connectedTvName: String = ""
        private set

    @Volatile
    var connectedTvAddress: String = ""
        private set

    @Volatile
    private var pendingConnectAddress: String? = null

    @Volatile
    private var isProxyLoading: Boolean = false

    @Volatile
    private var isRegistering: Boolean = false

    @Volatile
    private var activeConnectAddress: String = ""

    @Volatile
    private var activeConnectName: String = ""

    @Volatile
    private var connectingStartedAtMs: Long = 0L

    @Volatile
    private var autoRetryUsed: Boolean = false

    @Volatile
    private var userRequestedDisconnect: Boolean = false

    private var retryRunnable: Runnable? = null
    private var delayedConnectRunnable: Runnable? = null
    private var onStatusChange: (() -> Unit)? = null

    fun setStatusCallback(callback: () -> Unit) {
        onStatusChange = callback
    }

    private fun updateStatus(newStatus: String) {
        status = newStatus
        mainHandler.post { onStatusChange?.invoke() }
    }

    private fun cancelPendingTimers() {
        retryRunnable?.let { mainHandler.removeCallbacks(it) }
        retryRunnable = null
        delayedConnectRunnable?.let { mainHandler.removeCallbacks(it) }
        delayedConnectRunnable = null
    }

    fun isSupported(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    fun isConnected(): Boolean = connectedDevice != null && hidDevice != null

    fun hasConnectPermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun hasAdvertisePermission(ctx: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    @SuppressLint("MissingPermission")
    fun ensureRegistered(ctx: Context, autoConnectAddress: String? = null, forceReset: Boolean = false) {
        appContext = ctx.applicationContext
        if (!isSupported()) {
            updateStatus("Requires Android 9+ (API 28+)")
            return
        }
        if (!hasConnectPermission(ctx)) {
            updateStatus("Bluetooth permission required")
            return
        }
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            updateStatus("Turn ON Bluetooth first")
            return
        }

        if (!autoConnectAddress.isNullOrBlank()) {
            pendingConnectAddress = autoConnectAddress
            activeConnectAddress = autoConnectAddress
        }

        if (forceReset) {
            cancelPendingTimers()
            lastFailureNeedsRepair = false
            val oldHid = hidDevice
            if (oldHid != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try { oldHid.unregisterApp() } catch (_: Exception) {}
                isRegistered = false
                isRegistering = false
                connectedDevice = null
                updateStatus("Re-registering Bluetooth HID...")
                registerHidApp(oldHid, adapter)
                return
            }
        }

        val existing = hidDevice
        if (existing != null) {
            if (isRegistered) {
                if (!pendingConnectAddress.isNullOrBlank()) {
                    connectInternal(adapter, pendingConnectAddress!!)
                } else {
                    updateStatus(if (isConnected()) "Connected ($connectedTvName)" else "Ready • Pair or pick TV")
                }
                return
            }
            if (!isRegistering) {
                registerHidApp(existing, adapter)
            }
            return
        }

        if (isProxyLoading) return
        isProxyLoading = true
        updateStatus("Registering Bluetooth HID Remote...")
        try {
            val ok = adapter.getProfileProxy(ctx.applicationContext, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                    isProxyLoading = false
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
                    if (profile != BluetoothProfile.HID_DEVICE) return
                    val hid = proxy as? BluetoothHidDevice ?: return
                    hidDevice = hid
                    registerHidApp(hid, adapter)
                }

                override fun onServiceDisconnected(profile: Int) {
                    isProxyLoading = false
                    if (profile == BluetoothProfile.HID_DEVICE) {
                        cancelPendingTimers()
                        hidDevice = null
                        connectedDevice = null
                        isRegistered = false
                        isRegistering = false
                        connectedTvName = ""
                        connectedTvAddress = ""
                        updateStatus("HID profile disconnected")
                    }
                }
            }, BluetoothProfile.HID_DEVICE)
            if (!ok) {
                isProxyLoading = false
                updateStatus("HID profile unavailable on this phone")
            }
        } catch (e: Exception) {
            isProxyLoading = false
            updateStatus("HID init failed: ${e.message ?: "Retry"}")
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerHidApp(hid: BluetoothHidDevice, adapter: BluetoothAdapter) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (isRegistering) return
        isRegistering = true

        val sdp = BluetoothHidDeviceAppSdpSettings(
            "TV Remote Pro",
            "Universal Android TV Bluetooth Remote & Keyboard",
            "TV Remote",
            BluetoothHidDevice.SUBCLASS1_COMBO,
            HID_REPORT_DESCRIPTOR
        )

        val callback = object : BluetoothHidDevice.Callback() {
            override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
                isRegistering = false
                isRegistered = registered
                if (registered) {
                    lastFailureNeedsRepair = false
                    val target = pendingConnectAddress
                    if (!target.isNullOrBlank()) {
                        // Give the local Bluetooth stack a brief settle window so SDP/L2CAP is ready
                        updateStatus("HID ready • Connecting...")
                        delayedConnectRunnable?.let { mainHandler.removeCallbacks(it) }
                        val r = Runnable {
                            if (isRegistered && !isConnected()) {
                                connectInternal(adapter, target)
                            }
                        }
                        delayedConnectRunnable = r
                        mainHandler.postDelayed(r, 380L)
                    } else if (pluggedDevice != null) {
                        connectedDevice = pluggedDevice
                        connectedTvName = safeDeviceName(pluggedDevice)
                        connectedTvAddress = pluggedDevice.address
                        activeConnectAddress = pluggedDevice.address
                        activeConnectName = connectedTvName
                        updateStatus("Connected ($connectedTvName)")
                    } else {
                        updateStatus("Ready • Pair or pick TV")
                    }
                } else {
                    cancelPendingTimers()
                    connectedDevice = null
                    connectedTvName = ""
                    connectedTvAddress = ""
                    updateStatus("HID released (tap Reset HID to re-enable)")
                }
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                val devName = if (device != null) safeDeviceName(device) else activeConnectName.ifBlank { "TV" }
                val devAddr = device?.address.orEmpty()
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        cancelPendingTimers()
                        autoRetryUsed = false
                        lastFailureNeedsRepair = false
                        userRequestedDisconnect = false
                        connectingStartedAtMs = 0L
                        connectedDevice = device
                        connectedTvName = devName
                        connectedTvAddress = devAddr
                        activeConnectAddress = devAddr
                        activeConnectName = devName
                        pendingConnectAddress = null
                        updateStatus("Connected ($connectedTvName)")
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        connectingStartedAtMs = System.currentTimeMillis()
                        if (devAddr.isNotBlank()) activeConnectAddress = devAddr
                        activeConnectName = devName
                        updateStatus("Connecting to $devName...")
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        val wasConnecting = connectingStartedAtMs > 0L
                        val elapsedMs = if (wasConnecting) System.currentTimeMillis() - connectingStartedAtMs else -1L
                        connectingStartedAtMs = 0L
                        val wasActive = connectedDevice?.address == devAddr || (connectedDevice == null && wasConnecting)
                        if (connectedDevice?.address == devAddr) {
                            connectedDevice = null
                            connectedTvName = ""
                            connectedTvAddress = ""
                        }

                        if (userRequestedDisconnect) {
                            userRequestedDisconnect = false
                            autoRetryUsed = false
                            pendingConnectAddress = null
                            updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected")
                            return
                        }

                        if (wasConnecting && elapsedMs in 0..4500L && devAddr.isNotBlank() && !autoRetryUsed) {
                            autoRetryUsed = true
                            pendingConnectAddress = devAddr
                            updateStatus("Retrying $devName (wake TV BT)...")
                            retryRunnable?.let { mainHandler.removeCallbacks(it) }
                            val r = Runnable {
                                if (!isConnected() && isRegistered) {
                                    connectInternal(adapter, devAddr)
                                }
                            }
                            retryRunnable = r
                            mainHandler.postDelayed(r, 950L)
                            return
                        }

                        if (wasConnecting && elapsedMs in 0..5000L) {
                            pendingConnectAddress = null
                            lastFailureNeedsRepair = true
                            updateStatus("$devName rejected HID • Unpair & re-pair while Discoverable")
                        } else if (wasActive && isRegistered) {
                            pendingConnectAddress = null
                            updateStatus("Disconnected from $devName • Tap Connect")
                        } else {
                            updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected")
                        }
                    }
                }
            }

            override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                if (device == null) return
                try {
                    when (id.toInt()) {
                        REPORT_ID_KEYBOARD -> hid.replyReport(device, type, id, ByteArray(8))
                        REPORT_ID_CONSUMER -> hid.replyReport(device, type, id, ByteArray(1))
                        else -> hid.reportError(device, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
                    }
                } catch (_: Exception) {}
            }

            override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
                if (device == null) return
                try {
                    hid.reportError(device, BluetoothHidDevice.ERROR_RSP_SUCCESS)
                } catch (_: Exception) {}
            }
        }
        lastCallback = callback

        try {
            // Use null inQos/outQos so Android TV / PC / ColorOS stacks negotiate default L2CAP HID latency cleanly.
            val started = hid.registerApp(sdp, null, null, btExecutor, callback)
            if (!started) {
                isRegistering = false
                updateStatus("HID register failed • Close other remote apps & tap Reset HID")
            }
        } catch (e: Exception) {
            isRegistering = false
            updateStatus("Register failed: ${e.message ?: "Check BT"}")
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(ctx: Context, address: String, name: String) {
        if (address.isBlank()) {
            updateStatus("Pick a paired TV first")
            return
        }
        if (!isSupported()) {
            updateStatus("Requires Android 9+ (API 28+)")
            return
        }
        if (!hasConnectPermission(ctx)) {
            updateStatus("Bluetooth permission required")
            return
        }
        cancelPendingTimers()
        userRequestedDisconnect = false
        autoRetryUsed = false
        lastFailureNeedsRepair = false
        activeConnectAddress = address
        activeConnectName = name
        pendingConnectAddress = address
        ensureRegistered(ctx, autoConnectAddress = address)
    }

    @SuppressLint("MissingPermission")
    private fun connectInternal(adapter: BluetoothAdapter, address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val hid = hidDevice ?: return
        try {
            val device = adapter.getRemoteDevice(address)
            val name = safeDeviceName(device)
            activeConnectAddress = device.address
            activeConnectName = name

            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                pendingConnectAddress = null
                lastFailureNeedsRepair = true
                updateStatus("$name is not paired • Tap 1. Make Discoverable & pair on TV")
                return
            }

            when (hid.getConnectionState(device)) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedDevice = device
                    connectedTvName = name
                    connectedTvAddress = device.address
                    pendingConnectAddress = null
                    lastFailureNeedsRepair = false
                    updateStatus("Connected ($name)")
                    return
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    updateStatus("Connecting to $name...")
                    return
                }
            }

            // Active BT discovery can cause immediate L2CAP HID disconnects on many phones.
            try { adapter.cancelDiscovery() } catch (_: SecurityException) {}

            connectingStartedAtMs = System.currentTimeMillis()
            updateStatus("Connecting to $name...")
            val ok = hid.connect(device)
            if (!ok) {
                connectingStartedAtMs = 0L
                pendingConnectAddress = null
                lastFailureNeedsRepair = true
                updateStatus("Connect refused • Unpair & re-pair $name from TV Settings")
            }
        } catch (e: Exception) {
            connectingStartedAtMs = 0L
            pendingConnectAddress = null
            lastFailureNeedsRepair = true
            updateStatus("Connect failed: ${e.message ?: "Check TV"}")
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        cancelPendingTimers()
        userRequestedDisconnect = true
        pendingConnectAddress = null
        connectingStartedAtMs = 0L
        val hid = hidDevice ?: return
        val dev = connectedDevice
        if (dev != null) {
            try {
                hid.disconnect(dev)
            } catch (_: Exception) {}
        }
        connectedDevice = null
        connectedTvName = ""
        connectedTvAddress = ""
        updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected")
    }

    @SuppressLint("MissingPermission")
    fun sendKeyEvent(keyCode: Int, longPress: Boolean = false): Boolean {
        if (!isSupported()) return false
        if (!isConnected()) {
            val ctx = appContext
            if (ctx != null && !userRequestedDisconnect && !lastFailureNeedsRepair && activeConnectAddress.isNotBlank()) {
                ensureRegistered(ctx, activeConnectAddress)
            }
            return false
        }

        // Prefer Consumer Control usages for native Android TV system/media keys
        val consumerMask: Byte = when (keyCode) {
            KeyEvent.KEYCODE_HOME -> CC_HOME
            KeyEvent.KEYCODE_BACK -> CC_BACK
            KeyEvent.KEYCODE_MENU -> CC_MENU
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> CC_PLAY_PAUSE
            KeyEvent.KEYCODE_VOLUME_UP -> CC_VOL_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> CC_VOL_DOWN
            KeyEvent.KEYCODE_VOLUME_MUTE -> CC_MUTE
            KeyEvent.KEYCODE_POWER -> CC_POWER
            else -> 0
        }
        if (consumerMask != 0.toByte()) {
            sendConsumerReport(consumerMask, if (longPress) 550L else 35L)
            return true
        }

        // Standard HID Keyboard usages for D-Pad Arrows, OK/Enter, Escape, Backspace, etc.
        val hidUsage: Byte = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> 0x52
            KeyEvent.KEYCODE_DPAD_DOWN -> 0x51
            KeyEvent.KEYCODE_DPAD_LEFT -> 0x50
            KeyEvent.KEYCODE_DPAD_RIGHT -> 0x4F
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER -> 0x28
            KeyEvent.KEYCODE_ESCAPE -> 0x29
            KeyEvent.KEYCODE_DEL -> 0x2A
            KeyEvent.KEYCODE_SPACE -> 0x2C
            KeyEvent.KEYCODE_CHANNEL_UP,
            KeyEvent.KEYCODE_PAGE_UP -> 0x4B.toByte() // Page Up / Channel Up
            KeyEvent.KEYCODE_CHANNEL_DOWN,
            KeyEvent.KEYCODE_PAGE_DOWN -> 0x4E.toByte() // Page Down / Channel Down
            KeyEvent.KEYCODE_TV_INPUT -> 0x3F.toByte() // F6 / Input
            KeyEvent.KEYCODE_SETTINGS -> 0x40.toByte() // F7 / Settings
            else -> return false
        }
        sendKeyboardReport(0, hidUsage, if (longPress) 550L else 35L)
        return true
    }

    fun sendTextChar(ch: String): Boolean {
        if (ch.isEmpty() || !isConnected()) return false
        when (ch) {
            "\b" -> {
                sendKeyboardReport(0, 0x2A, 30L)
                return true
            }
            "\n" -> {
                sendKeyboardReport(0, 0x28, 30L)
                return true
            }
            " " -> {
                sendKeyboardReport(0, 0x2C, 30L)
                return true
            }
        }
        val c = ch[0]
        val pair = charToHidUsage(c) ?: return false
        sendKeyboardReport(pair.first, pair.second, 28L)
        return true
    }

    @SuppressLint("MissingPermission")
    private fun sendKeyboardReport(modifier: Byte, usage: Byte, holdMs: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val hid = hidDevice ?: return
        val dev = connectedDevice ?: return
        btExecutor.execute {
            try {
                val down = byteArrayOf(modifier, 0x00, usage, 0x00, 0x00, 0x00, 0x00, 0x00)
                hid.sendReport(dev, REPORT_ID_KEYBOARD, down)
                Thread.sleep(holdMs)
                hid.sendReport(dev, REPORT_ID_KEYBOARD, ByteArray(8))
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendConsumerReport(mask: Byte, holdMs: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val hid = hidDevice ?: return
        val dev = connectedDevice ?: return
        btExecutor.execute {
            try {
                hid.sendReport(dev, REPORT_ID_CONSUMER, byteArrayOf(mask))
                Thread.sleep(holdMs)
                hid.sendReport(dev, REPORT_ID_CONSUMER, byteArrayOf(0x00))
            } catch (_: Exception) {}
        }
    }

    private fun charToHidUsage(c: Char): Pair<Byte, Byte>? {
        val mod: Byte = if (c.isUpperCase()) SHIFT_MODIFIER else 0
        val lower = c.lowercaseChar()
        if (lower in 'a'..'z') {
            return mod to (0x04 + (lower - 'a')).toByte()
        }
        return when (c) {
            '1' -> 0.toByte() to 0x1E.toByte()
            '2' -> 0.toByte() to 0x1F.toByte()
            '3' -> 0.toByte() to 0x20.toByte()
            '4' -> 0.toByte() to 0x21.toByte()
            '5' -> 0.toByte() to 0x22.toByte()
            '6' -> 0.toByte() to 0x23.toByte()
            '7' -> 0.toByte() to 0x24.toByte()
            '8' -> 0.toByte() to 0x25.toByte()
            '9' -> 0.toByte() to 0x26.toByte()
            '0' -> 0.toByte() to 0x27.toByte()
            '-' -> 0.toByte() to 0x2D.toByte()
            '=' -> 0.toByte() to 0x2E.toByte()
            ',' -> 0.toByte() to 0x36.toByte()
            '.' -> 0.toByte() to 0x37.toByte()
            '/' -> 0.toByte() to 0x38.toByte()
            ';' -> 0.toByte() to 0x33.toByte()
            '\'' -> 0.toByte() to 0x34.toByte()
            '@' -> SHIFT_MODIFIER to 0x1F.toByte()
            '_' -> SHIFT_MODIFIER to 0x2D.toByte()
            else -> null
        }
    }

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String {
        return try {
            device.name ?: device.address
        } catch (_: SecurityException) {
            device.address
        }
    }
}
