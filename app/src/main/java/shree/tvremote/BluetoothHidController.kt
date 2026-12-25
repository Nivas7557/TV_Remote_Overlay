package shree.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.view.KeyEvent
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Turns the phone into a real 3-in-1 Bluetooth HID Composite Device:
 *   - Report ID 1: Full HID Keyboard (D-Pad arrows, OK, Escape, full US ASCII symbols)
 *   - Report ID 2: 16-bit TV Consumer Remote (Home, Back, Menu, Play/Pause, Vol, Mute, Power, CH+/CH-, Media, Search)
 *   - Report ID 3: Relative Air Mouse / Cursor (L/R/M click + X/Y delta + scroll wheel)
 *
 * Works natively across Android TV / Google TV / Fire TV / PC with ZERO helper app on the TV.
 * Requires Android 9 (API 28+).
 */
object BluetoothHidController {

    private const val REPORT_ID_KEYBOARD = 1
    private const val REPORT_ID_CONSUMER = 2
    private const val REPORT_ID_MOUSE = 3

    private const val SHIFT_MODIFIER: Byte = 0x02

    const val MOUSE_BTN_LEFT: Byte = 0x01
    const val MOUSE_BTN_RIGHT: Byte = 0x02
    const val MOUSE_BTN_MIDDLE: Byte = 0x04

    // 16-bit Consumer Control bitmasks (matches Report ID 2 descriptor)
    // Low byte (bits 0..7)
    private const val CC_HOME = 0x0001          // 0x0223 AC Home
    private const val CC_BACK = 0x0002          // 0x0224 AC Back
    private const val CC_MENU = 0x0004          // 0x0040 Menu
    private const val CC_PLAY_PAUSE = 0x0008    // 0x00CD Play/Pause
    private const val CC_VOL_UP = 0x0010        // 0x00E9 Volume Increment
    private const val CC_VOL_DOWN = 0x0020      // 0x00EA Volume Decrement
    private const val CC_MUTE = 0x0040          // 0x00E2 Mute
    private const val CC_POWER = 0x0080         // 0x0030 Power
    // High byte (bits 8..15)
    private const val CC_CH_UP = 0x0100         // 0x009C Channel Increment
    private const val CC_CH_DOWN = 0x0200       // 0x009D Channel Decrement
    private const val CC_NEXT_TRACK = 0x0400    // 0x00B5 Scan Next Track
    private const val CC_PREV_TRACK = 0x0800    // 0x00B6 Scan Previous Track
    private const val CC_FAST_FWD = 0x1000      // 0x00B3 Fast Forward
    private const val CC_REWIND = 0x2000        // 0x00B4 Rewind
    private const val CC_STOP = 0x4000          // 0x00B7 Stop
    private const val CC_SEARCH = 0x8000        // 0x0221 AC Search

    enum class LinkState {
        IDLE, REGISTERING, READY, CONNECTING, CONNECTED, RETRYING, NEEDS_REPAIR
    }

    // 3-in-1 Composite HID Descriptor: Keyboard (1) + 16-bit Consumer Remote (2) + Mouse/Cursor (3)
    private val HID_REPORT_DESCRIPTOR = byteArrayOf(
        // --- Keyboard (Report ID 1) ---
        0x05, 0x01,          // Usage Page (Generic Desktop)
        0x09, 0x06,          // Usage (Keyboard)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), REPORT_ID_KEYBOARD.toByte(), // Report ID (1)
        0x05, 0x07,          //   Usage Page (Keyboard/Keypad)
        0x19, 0xE0.toByte(), //   Usage Minimum (Left Control)
        0x29, 0xE7.toByte(), //   Usage Maximum (Right GUI)
        0x15, 0x00,          //   Logical Minimum (0)
        0x25, 0x01,          //   Logical Maximum (1)
        0x75, 0x01,          //   Report Size (1)
        0x95.toByte(), 0x08, //   Report Count (8)
        0x81.toByte(), 0x02, //   Input (Data, Var, Abs) - Modifier byte
        0x95.toByte(), 0x01, //   Report Count (1)
        0x75, 0x08,          //   Report Size (8)
        0x81.toByte(), 0x01, //   Input (Const, Array, Abs) - Reserved byte
        0x95.toByte(), 0x05, //   Report Count (5)
        0x75, 0x01,          //   Report Size (1)
        0x05, 0x08,          //   Usage Page (LEDs)
        0x19, 0x01,          //   Usage Minimum (Num Lock)
        0x29, 0x05,          //   Usage Maximum (Kana)
        0x91.toByte(), 0x02, //   Output (Data, Var, Abs) - LEDs
        0x95.toByte(), 0x01, //   Report Count (1)
        0x75, 0x03,          //   Report Size (3)
        0x91.toByte(), 0x01, //   Output (Const, Array, Abs) - LED padding
        0x95.toByte(), 0x06, //   Report Count (6)
        0x75, 0x08,          //   Report Size (8)
        0x15, 0x00,          //   Logical Minimum (0)
        0x25, 0x65,          //   Logical Maximum (101)
        0x05, 0x07,          //   Usage Page (Keyboard/Keypad)
        0x19, 0x00,          //   Usage Minimum (0)
        0x29, 0x65,          //   Usage Maximum (101)
        0x81.toByte(), 0x00, //   Input (Data, Array, Abs) - Key array
        0xC0.toByte(),       // End Collection

        // --- Consumer Control / TV Remote (Report ID 2, 16-bit = 2 bytes) ---
        0x05, 0x0C,          // Usage Page (Consumer)
        0x09, 0x01,          // Usage (Consumer Control)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), REPORT_ID_CONSUMER.toByte(), // Report ID (2)
        0x15, 0x00,          //   Logical Minimum (0)
        0x25, 0x01,          //   Logical Maximum (1)
        0x75, 0x01,          //   Report Size (1)
        0x95.toByte(), 0x10, //   Report Count (16)
        0x0A, 0x23, 0x02,    //   Bit 0:  AC Home (0x0223)
        0x0A, 0x24, 0x02,    //   Bit 1:  AC Back (0x0224)
        0x09, 0x40,          //   Bit 2:  Menu (0x0040)
        0x09, 0xCD.toByte(), //   Bit 3:  Play/Pause (0x00CD)
        0x09, 0xE9.toByte(), //   Bit 4:  Volume Up (0x00E9)
        0x09, 0xEA.toByte(), //   Bit 5:  Volume Down (0x00EA)
        0x09, 0xE2.toByte(), //   Bit 6:  Mute (0x00E2)
        0x09, 0x30,          //   Bit 7:  Power (0x0030)
        0x09, 0x9C.toByte(), //   Bit 8:  Channel Increment (0x009C)
        0x09, 0x9D.toByte(), //   Bit 9:  Channel Decrement (0x009D)
        0x09, 0xB5.toByte(), //   Bit 10: Next Track (0x00B5)
        0x09, 0xB6.toByte(), //   Bit 11: Previous Track (0x00B6)
        0x09, 0xB3.toByte(), //   Bit 12: Fast Forward (0x00B3)
        0x09, 0xB4.toByte(), //   Bit 13: Rewind (0x00B4)
        0x09, 0xB7.toByte(), //   Bit 14: Stop (0x00B7)
        0x0A, 0x21, 0x02,    //   Bit 15: AC Search (0x0221)
        0x81.toByte(), 0x02, //   Input (Data, Var, Abs)
        0xC0.toByte(),       // End Collection

        // --- Relative Mouse / Air Mouse Cursor (Report ID 3, 4 bytes: buttons, dx, dy, wheel) ---
        0x05, 0x01,          // Usage Page (Generic Desktop)
        0x09, 0x02,          // Usage (Mouse)
        0xA1.toByte(), 0x01, // Collection (Application)
        0x85.toByte(), REPORT_ID_MOUSE.toByte(), // Report ID (3)
        0x09, 0x01,          //   Usage (Pointer)
        0xA1.toByte(), 0x00, //   Collection (Physical)
        0x05, 0x09,          //     Usage Page (Button)
        0x19, 0x01,          //     Usage Minimum (Button 1 - Left)
        0x29, 0x03,          //     Usage Maximum (Button 3 - Middle)
        0x15, 0x00,          //     Logical Minimum (0)
        0x25, 0x01,          //     Logical Maximum (1)
        0x95.toByte(), 0x03, //     Report Count (3)
        0x75, 0x01,          //     Report Size (1)
        0x81.toByte(), 0x02, //     Input (Data, Var, Abs) - Buttons
        0x95.toByte(), 0x01, //     Report Count (1)
        0x75, 0x05,          //     Report Size (5)
        0x81.toByte(), 0x03, //     Input (Const, Var, Abs) - Padding
        0x05, 0x01,          //     Usage Page (Generic Desktop)
        0x09, 0x30,          //     Usage (X)
        0x09, 0x31,          //     Usage (Y)
        0x09, 0x38,          //     Usage (Wheel)
        0x15, 0x81.toByte(), //     Logical Minimum (-127)
        0x25, 0x7F,          //     Logical Maximum (127)
        0x75, 0x08,          //     Report Size (8)
        0x95.toByte(), 0x03, //     Report Count (3)
        0x81.toByte(), 0x06, //     Input (Data, Var, Rel) - X, Y, Wheel
        0xC0.toByte(),       //   End Collection (Physical)
        0xC0.toByte()        // End Collection (Application)
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val btExecutor = Executors.newSingleThreadExecutor()
    private val txCounter = AtomicInteger(0)
    private val txFailCounter = AtomicInteger(0)
    private val mouseTxOkCounter = AtomicInteger(0)
    private val mouseTxFailCounter = AtomicInteger(0)
    private val pendingMouseX = AtomicInteger(0)
    private val pendingMouseY = AtomicInteger(0)
    private val pendingMouseW = AtomicInteger(0)
    private val mouseFlushScheduled = java.util.concurrent.atomic.AtomicBoolean(false)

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
    var linkState: LinkState = LinkState.IDLE
        private set

    @Volatile
    var isRegistered: Boolean = false
        private set

    @Volatile
    var lastFailureNeedsRepair: Boolean = false
        private set

    @Volatile
    var isA2dpAudioConflict: Boolean = false
        private set

    @Volatile
    var connectedTvName: String = ""
        private set

    @Volatile
    var connectedTvAddress: String = ""
        private set

    @Volatile
    var lastMouseError: String = ""
        private set

    val txPacketCount: Int
        get() = txCounter.get()

    val txFailCount: Int
        get() = txFailCounter.get()

    val mouseTxOkCount: Int
        get() = mouseTxOkCounter.get()

    val mouseTxFailCount: Int
        get() = mouseTxFailCounter.get()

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
    private var lastConnectedAtMs: Long = 0L

    @Volatile
    private var autoRetryCount: Int = 0

    @Volatile
    private var userRequestedDisconnect: Boolean = false

    private var retryRunnable: Runnable? = null
    private var delayedConnectRunnable: Runnable? = null
    private var onStatusChange: (() -> Unit)? = null

    fun setStatusCallback(callback: () -> Unit) {
        onStatusChange = callback
    }

    private fun updateStatus(newStatus: String, newState: LinkState = linkState) {
        status = newStatus
        linkState = newState
        mainHandler.post { onStatusChange?.invoke() }
    }

    private val HID_SERVICE_UUID = UUID.fromString("00001812-0000-1000-8000-00805F9B34FB")

    @Volatile
    private var bleAdvertiseCallback: AdvertiseCallback? = null

    @SuppressLint("MissingPermission")
    fun startBleAdvertising(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !hasAdvertisePermission(ctx)) return
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return
        if (!adapter.isEnabled) return
        val advertiser = adapter.bluetoothLeAdvertiser ?: return
        stopBleAdvertising()

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(180000)
            .build()

        val data = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .addServiceUuid(ParcelUuid(HID_SERVICE_UUID))
            .build()

        val cb = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {}
            override fun onStartFailure(errorCode: Int) {}
        }
        bleAdvertiseCallback = cb
        try {
            advertiser.startAdvertising(settings, data, cb)
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun stopBleAdvertising() {
        val cb = bleAdvertiseCallback ?: return
        bleAdvertiseCallback = null
        val bm = appContext?.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val advertiser = bm?.adapter?.bluetoothLeAdvertiser
        try {
            advertiser?.stopAdvertising(cb)
        } catch (_: Exception) {}
    }

    private fun cancelPendingTimers() {
        stopBleAdvertising()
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

    fun describeDeviceClass(device: BluetoothDevice): String {
        return try {
            val major = device.bluetoothClass?.majorDeviceClass ?: return "BT Device"
            when (major) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> {
                    when (device.bluetoothClass?.deviceClass) {
                        BluetoothClass.Device.AUDIO_VIDEO_VIDEO_DISPLAY_AND_LOUDSPEAKER,
                        BluetoothClass.Device.AUDIO_VIDEO_VIDEO_MONITOR,
                        BluetoothClass.Device.AUDIO_VIDEO_SET_TOP_BOX -> "TV / Display"
                        BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER,
                        BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET,
                        BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> "Audio Speaker"
                        else -> "TV / Media"
                    }
                }
                BluetoothClass.Device.Major.COMPUTER -> "PC / Box"
                BluetoothClass.Device.Major.PHONE -> "Phone"
                BluetoothClass.Device.Major.PERIPHERAL -> "Input Device"
                else -> "BT Accessory"
            }
        } catch (_: SecurityException) {
            "BT Device"
        }
    }

    fun isLikelyTvDevice(device: BluetoothDevice): Boolean {
        return try {
            val major = device.bluetoothClass?.majorDeviceClass
            val name = (device.name ?: "").lowercase()
            major == BluetoothClass.Device.Major.AUDIO_VIDEO ||
                major == BluetoothClass.Device.Major.COMPUTER ||
                name.contains("tv") ||
                name.contains("stick") ||
                name.contains("box") ||
                name.contains("mi ") ||
                name.contains("bravia") ||
                name.contains("shield") ||
                name.contains("fire") ||
                name.contains("google") ||
                name.contains("chromecast")
        } catch (_: SecurityException) {
            false
        }
    }

    /**
     * Read-only check to detect if the paired TV is currently routed as an A2DP Audio speaker.
     * That causes phone media sound to play on the TV instead of keeping it strictly as an HID remote.
     */
    @SuppressLint("MissingPermission")
    fun checkA2dpAudioConflict(ctx: Context, targetAddress: String = connectedTvAddress.ifBlank { activeConnectAddress }) {
        if (targetAddress.isBlank() || !hasConnectPermission(ctx)) {
            isA2dpAudioConflict = false
            return
        }
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return
        if (!adapter.isEnabled) {
            isA2dpAudioConflict = false
            return
        }
        try {
            adapter.getProfileProxy(ctx.applicationContext, object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
                    if (profile != BluetoothProfile.A2DP || proxy == null) return
                    val conflict = try {
                        proxy.connectedDevices.any { it.address.equals(targetAddress, ignoreCase = true) }
                    } catch (_: Exception) {
                        false
                    }
                    try { adapter.closeProfileProxy(BluetoothProfile.A2DP, proxy) } catch (_: Exception) {}
                    if (conflict != isA2dpAudioConflict) {
                        isA2dpAudioConflict = conflict
                        mainHandler.post { onStatusChange?.invoke() }
                    }
                }
                override fun onServiceDisconnected(profile: Int) {}
            }, BluetoothProfile.A2DP)
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    fun ensureRegistered(ctx: Context, autoConnectAddress: String? = null, forceReset: Boolean = false) {
        appContext = ctx.applicationContext
        if (!isSupported()) {
            updateStatus("Requires Android 9+ (API 28+)", LinkState.IDLE)
            return
        }
        if (!hasConnectPermission(ctx)) {
            updateStatus("Bluetooth permission required", LinkState.IDLE)
            return
        }
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter: BluetoothAdapter? = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            updateStatus("Turn ON Bluetooth first", LinkState.IDLE)
            return
        }

        if (!autoConnectAddress.isNullOrBlank()) {
            pendingConnectAddress = autoConnectAddress
            activeConnectAddress = autoConnectAddress
        }

        if (forceReset) {
            cancelPendingTimers()
            lastFailureNeedsRepair = false
            autoRetryCount = 0
            txCounter.set(0)
            txFailCounter.set(0)
            mouseTxOkCounter.set(0)
            mouseTxFailCounter.set(0)
            pendingMouseX.set(0)
            pendingMouseY.set(0)
            pendingMouseW.set(0)
            lastMouseError = ""
            val oldHid = hidDevice
            if (oldHid != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                try { oldHid.unregisterApp() } catch (_: Exception) {}
                isRegistered = false
                isRegistering = false
                connectedDevice = null
                connectedTvName = ""
                connectedTvAddress = ""
                updateStatus("Re-registering 3-in-1 HID Remote...", LinkState.REGISTERING)
                mainHandler.postDelayed({
                    registerHidApp(oldHid, adapter)
                }, 220L)
                return
            }
        }

        val existing = hidDevice
        if (existing != null) {
            if (isRegistered) {
                val savedAddr = autoConnectAddress?.takeIf { it.isNotBlank() }
                    ?: connectedTvAddress.ifBlank { RemotePrefs(ctx).hidDeviceAddress }
                if (savedAddr.isNotBlank()) checkA2dpAudioConflict(ctx, savedAddr)
                if (!pendingConnectAddress.isNullOrBlank()) {
                    connectInternal(adapter, pendingConnectAddress!!)
                } else if (isConnected()) {
                    updateStatus("Connected ($connectedTvName)", LinkState.CONNECTED)
                } else {
                    updateStatus("Ready • Keyboard + TV + Air Mouse", LinkState.READY)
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
        updateStatus("Registering 3-in-1 Bluetooth HID...", LinkState.REGISTERING)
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
                        updateStatus("HID profile disconnected", LinkState.IDLE)
                    }
                }
            }, BluetoothProfile.HID_DEVICE)
            if (!ok) {
                isProxyLoading = false
                updateStatus("HID profile unavailable on this phone", LinkState.IDLE)
            }
        } catch (e: Exception) {
            isProxyLoading = false
            updateStatus("HID init failed: ${e.message ?: "Retry"}", LinkState.IDLE)
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerHidApp(hid: BluetoothHidDevice, adapter: BluetoothAdapter) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (isRegistering) return
        isRegistering = true

        val sdp = BluetoothHidDeviceAppSdpSettings(
            "TV Remote Pro (HID)",
            "Universal Android TV Remote, Keyboard & Air Mouse",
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
                        updateStatus("HID ready • Connecting...", LinkState.CONNECTING)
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
                        updateStatus("Connected ($connectedTvName)", LinkState.CONNECTED)
                        appContext?.let { checkA2dpAudioConflict(it, pluggedDevice.address) }
                    } else {
                        updateStatus("Ready • Pair or pick TV (Keyboard + Mouse)", LinkState.READY)
                    }
                } else {
                    cancelPendingTimers()
                    connectedDevice = null
                    connectedTvName = ""
                    connectedTvAddress = ""
                    updateStatus("HID released (tap Reset HID to re-enable)", LinkState.IDLE)
                }
            }

            override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
                val devName = if (device != null) safeDeviceName(device) else activeConnectName.ifBlank { "TV" }
                val devAddr = device?.address.orEmpty()
                when (state) {
                    BluetoothProfile.STATE_CONNECTED -> {
                        cancelPendingTimers()
                        lastFailureNeedsRepair = false
                        userRequestedDisconnect = false
                        connectingStartedAtMs = 0L
                        lastConnectedAtMs = System.currentTimeMillis()
                        connectedDevice = device
                        connectedTvName = devName
                        connectedTvAddress = devAddr
                        activeConnectAddress = devAddr
                        activeConnectName = devName
                        pendingConnectAddress = null
                        updateStatus("Connected ($connectedTvName)", LinkState.CONNECTED)
                        appContext?.let { checkA2dpAudioConflict(it, devAddr) }
                    }
                    BluetoothProfile.STATE_CONNECTING -> {
                        connectingStartedAtMs = System.currentTimeMillis()
                        if (devAddr.isNotBlank()) activeConnectAddress = devAddr
                        activeConnectName = devName
                        appContext?.let { checkA2dpAudioConflict(it, devAddr) }
                        updateStatus("Connecting to $devName...", LinkState.CONNECTING)
                    }
                    BluetoothProfile.STATE_DISCONNECTED -> {
                        val now = System.currentTimeMillis()
                        val wasConnecting = connectingStartedAtMs > 0L
                        val connectElapsedMs = if (wasConnecting) now - connectingStartedAtMs else -1L
                        val connectedDurationMs = if (lastConnectedAtMs > 0L) now - lastConnectedAtMs else -1L
                        connectingStartedAtMs = 0L
                        lastConnectedAtMs = 0L
                        val wasRapidDrop = (wasConnecting && connectElapsedMs in 0..7000L) ||
                            (connectedDurationMs in 0..5500L)
                        val wasActive = connectedDevice?.address == devAddr || (connectedDevice == null && (wasConnecting || wasRapidDrop))
                        if (connectedDevice?.address == devAddr) {
                            connectedDevice = null
                            connectedTvName = ""
                            connectedTvAddress = ""
                        }
                        val checkAddr = devAddr.ifBlank { activeConnectAddress }
                        appContext?.let { if (checkAddr.isNotBlank()) checkA2dpAudioConflict(it, checkAddr) }

                        if (userRequestedDisconnect) {
                            userRequestedDisconnect = false
                            autoRetryCount = 0
                            pendingConnectAddress = null
                            updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected", if (isRegistered) LinkState.READY else LinkState.IDLE)
                            return
                        }

                        // Up to 2 automatic retries when there is NO A2DP conflict
                        if (wasRapidDrop && !isA2dpAudioConflict && devAddr.isNotBlank() && autoRetryCount < 2) {
                            autoRetryCount += 1
                            val delayMs = if (autoRetryCount == 1) 900L else 1800L
                            pendingConnectAddress = devAddr
                            updateStatus("Retrying $devName ($autoRetryCount/2)...", LinkState.RETRYING)
                            retryRunnable?.let { mainHandler.removeCallbacks(it) }
                            val r = Runnable {
                                if (!isConnected() && isRegistered) {
                                    connectInternal(adapter, devAddr)
                                }
                            }
                            retryRunnable = r
                            mainHandler.postDelayed(r, delayMs)
                            return
                        }

                        if (wasRapidDrop) {
                            pendingConnectAddress = null
                            lastFailureNeedsRepair = true
                            val msg = if (isA2dpAudioConflict) {
                                "$devName is using Media Audio (A2DP) • Turn OFF Media Audio & re-pair from TV Accessories"
                            } else {
                                "$devName dropped HID • Unpair & re-pair from TV Remotes & Accessories"
                            }
                            updateStatus(msg, LinkState.NEEDS_REPAIR)
                        } else if (wasActive && isRegistered) {
                            pendingConnectAddress = null
                            updateStatus("Disconnected from $devName • Tap Connect", LinkState.READY)
                        } else {
                            updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected", if (isRegistered) LinkState.READY else LinkState.IDLE)
                        }
                    }
                }
            }

            override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
                if (device == null) return
                try {
                    when (id.toInt()) {
                        REPORT_ID_KEYBOARD -> hid.replyReport(device, type, id, ByteArray(8))
                        REPORT_ID_CONSUMER -> hid.replyReport(device, type, id, ByteArray(2))
                        REPORT_ID_MOUSE -> hid.replyReport(device, type, id, ByteArray(4))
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
            // Null QoS allows ColorOS / One UI / MIUI / Android TV stacks to negotiate default L2CAP latency reliably
            val started = hid.registerApp(sdp, null, null, btExecutor, callback)
            if (!started) {
                isRegistering = false
                updateStatus("HID register failed • Close other remote apps & tap Reset HID", LinkState.NEEDS_REPAIR)
            }
        } catch (e: Exception) {
            isRegistering = false
            updateStatus("Register failed: ${e.message ?: "Check BT"}", LinkState.NEEDS_REPAIR)
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(ctx: Context, address: String, name: String) {
        if (address.isBlank()) {
            updateStatus("Pick a paired TV first", LinkState.READY)
            return
        }
        if (!isSupported()) {
            updateStatus("Requires Android 9+ (API 28+)", LinkState.IDLE)
            return
        }
        if (!hasConnectPermission(ctx)) {
            updateStatus("Bluetooth permission required", LinkState.IDLE)
            return
        }
        cancelPendingTimers()
        userRequestedDisconnect = false
        autoRetryCount = 0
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
                updateStatus("$name is not paired • Tap 1. Make Discoverable & pair on TV", LinkState.NEEDS_REPAIR)
                return
            }

            when (hid.getConnectionState(device)) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connectedDevice = device
                    connectedTvName = name
                    connectedTvAddress = device.address
                    pendingConnectAddress = null
                    lastFailureNeedsRepair = false
                    updateStatus("Connected ($name)", LinkState.CONNECTED)
                    appContext?.let { checkA2dpAudioConflict(it, device.address) }
                    return
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    updateStatus("Connecting to $name...", LinkState.CONNECTING)
                    return
                }
            }

            try { adapter.cancelDiscovery() } catch (_: SecurityException) {}

            connectingStartedAtMs = System.currentTimeMillis()
            updateStatus("Connecting to $name...", LinkState.CONNECTING)
            val ok = hid.connect(device)
            if (!ok) {
                connectingStartedAtMs = 0L
                pendingConnectAddress = null
                lastFailureNeedsRepair = true
                updateStatus("Connect refused • Unpair & re-pair $name from TV Settings", LinkState.NEEDS_REPAIR)
            }
        } catch (e: Exception) {
            connectingStartedAtMs = 0L
            pendingConnectAddress = null
            lastFailureNeedsRepair = true
            updateStatus("Connect failed: ${e.message ?: "Check TV"}", LinkState.NEEDS_REPAIR)
        }
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        cancelPendingTimers()
        userRequestedDisconnect = true
        pendingConnectAddress = null
        connectingStartedAtMs = 0L
        isA2dpAudioConflict = false
        val hid = hidDevice ?: return
        val dev = connectedDevice
        if (dev != null) {
            try { hid.disconnect(dev) } catch (_: Exception) {}
        }
        connectedDevice = null
        connectedTvName = ""
        connectedTvAddress = ""
        updateStatus(if (isRegistered) "Disconnected • Ready" else "Disconnected", if (isRegistered) LinkState.READY else LinkState.IDLE)
    }

    @SuppressLint("MissingPermission")
    fun sendKeyEvent(keyCode: Int, longPress: Boolean = false): Boolean {
        if (!isSupported()) return false
        if (!isConnected()) {
            val ctx = appContext
            if (ctx != null && !userRequestedDisconnect && !lastFailureNeedsRepair && activeConnectAddress.isNotBlank()) {
                val auto = RemotePrefs(ctx).autoReconnectHid
                if (auto) ensureRegistered(ctx, activeConnectAddress)
            }
            return false
        }

        // 16-bit Consumer Control usages for native Android TV system/media keys
        val consumerMask: Int = when (keyCode) {
            KeyEvent.KEYCODE_HOME -> CC_HOME
            KeyEvent.KEYCODE_BACK -> CC_BACK
            KeyEvent.KEYCODE_MENU -> CC_MENU
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> CC_PLAY_PAUSE
            KeyEvent.KEYCODE_VOLUME_UP -> CC_VOL_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> CC_VOL_DOWN
            KeyEvent.KEYCODE_VOLUME_MUTE -> CC_MUTE
            KeyEvent.KEYCODE_POWER -> CC_POWER
            KeyEvent.KEYCODE_CHANNEL_UP -> CC_CH_UP
            KeyEvent.KEYCODE_CHANNEL_DOWN -> CC_CH_DOWN
            KeyEvent.KEYCODE_MEDIA_NEXT -> CC_NEXT_TRACK
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> CC_PREV_TRACK
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> CC_FAST_FWD
            KeyEvent.KEYCODE_MEDIA_REWIND -> CC_REWIND
            KeyEvent.KEYCODE_MEDIA_STOP -> CC_STOP
            KeyEvent.KEYCODE_SEARCH -> CC_SEARCH
            else -> 0
        }
        if (consumerMask != 0) {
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
            KeyEvent.KEYCODE_PAGE_UP -> 0x4B.toByte()
            KeyEvent.KEYCODE_PAGE_DOWN -> 0x4E.toByte()
            KeyEvent.KEYCODE_TV_INPUT -> 0x3F.toByte()  // F6 / Input
            KeyEvent.KEYCODE_SETTINGS -> 0x40.toByte()  // F7 / Settings
            else -> return false
        }
        sendKeyboardReport(0, hidUsage, if (longPress) 550L else 35L)
        return true
    }

    fun sendTextChar(ch: String): Boolean {
        if (ch.isEmpty() || !isConnected()) return false
        when (ch) {
            "\b" -> {
                sendKeyboardReport(0, 0x2A, 28L)
                return true
            }
            "\n" -> {
                sendKeyboardReport(0, 0x28, 28L)
                return true
            }
            " " -> {
                sendKeyboardReport(0, 0x2C, 28L)
                return true
            }
        }
        val pair = charToHidUsage(ch[0]) ?: return false
        sendKeyboardReport(pair.first, pair.second, 24L)
        return true
    }

    /**
     * Real Bluetooth HID Air Mouse movement (Report ID 3).
     * Coalesces rapid touch events (~60Hz) and splits large deltas into <= 127px reports
     * so L2CAP buffers never overflow. Checks actual sendReport() return value.
     */
    @SuppressLint("MissingPermission")
    fun sendMouseMove(dx: Int, dy: Int, wheel: Int = 0): Boolean {
        if (!isSupported()) return false
        if (!isConnected()) {
            lastMouseError = "BT HID not connected"
            return false
        }
        if (dx == 0 && dy == 0 && wheel == 0) return false
        pendingMouseX.addAndGet(dx)
        pendingMouseY.addAndGet(dy)
        pendingMouseW.addAndGet(wheel)
        if (mouseFlushScheduled.compareAndSet(false, true)) {
            mainHandler.postDelayed({ flushPendingMouseReports() }, 14L)
        }
        return true
    }

    @SuppressLint("MissingPermission")
    private fun flushPendingMouseReports() {
        mouseFlushScheduled.set(false)
        var remX = pendingMouseX.getAndSet(0)
        var remY = pendingMouseY.getAndSet(0)
        var remW = pendingMouseW.getAndSet(0)
        if (remX == 0 && remY == 0 && remW == 0) return
        val hid = hidDevice ?: return
        val dev = connectedDevice ?: return
        btExecutor.execute {
            try {
                var steps = 0
                var anyFail = false
                while ((remX != 0 || remY != 0 || remW != 0) && steps < 6) {
                    val sx = remX.coerceIn(-127, 127)
                    val sy = remY.coerceIn(-127, 127)
                    val sw = remW.coerceIn(-127, 127)
                    val report = byteArrayOf(0x00, sx.toByte(), sy.toByte(), sw.toByte())
                    val ok = hid.sendReport(dev, REPORT_ID_MOUSE, report)
                    if (ok) {
                        txCounter.incrementAndGet()
                        mouseTxOkCounter.incrementAndGet()
                        if (lastMouseError.isNotEmpty()) lastMouseError = ""
                    } else {
                        txFailCounter.incrementAndGet()
                        mouseTxFailCounter.incrementAndGet()
                        lastMouseError = "TV rejected Mouse report (Forget & re-pair TV)"
                        anyFail = true
                    }
                    remX -= sx
                    remY -= sy
                    remW -= sw
                    steps++
                }
                if (anyFail || mouseTxOkCounter.get() == 1 || mouseTxOkCounter.get() % 20 == 0) {
                    mainHandler.post { onStatusChange?.invoke() }
                }
            } catch (e: Exception) {
                txFailCounter.incrementAndGet()
                mouseTxFailCounter.incrementAndGet()
                lastMouseError = e.message ?: "Mouse send failed"
                mainHandler.post { onStatusChange?.invoke() }
            }
        }
    }

    /**
     * Sends a visible diamond cursor nudge (+45, +45, -45, -45) over Report ID 3
     * to verify whether the TV displays the mouse pointer (helps detect stale SDP caches).
     */
    @SuppressLint("MissingPermission")
    fun sendMouseTestNudge(): Boolean {
        if (!isSupported()) return false
        if (!isConnected()) {
            lastMouseError = "BT HID not connected"
            mainHandler.post { onStatusChange?.invoke() }
            return false
        }
        val hid = hidDevice ?: return false
        val dev = connectedDevice ?: return false
        btExecutor.execute {
            val steps = arrayOf(
                byteArrayOf(0x00, 48, 0, 0),
                byteArrayOf(0x00, 0, 48, 0),
                byteArrayOf(0x00, (-48).toByte(), 0, 0),
                byteArrayOf(0x00, 0, (-48).toByte(), 0)
            )
            var okCount = 0
            try {
                for (rep in steps) {
                    val ok = hid.sendReport(dev, REPORT_ID_MOUSE, rep)
                    if (ok) {
                        okCount++
                        txCounter.incrementAndGet()
                        mouseTxOkCounter.incrementAndGet()
                    } else {
                        txFailCounter.incrementAndGet()
                        mouseTxFailCounter.incrementAndGet()
                    }
                    Thread.sleep(65L)
                }
                lastMouseError = if (okCount == 0) {
                    "TV rejected Mouse ID 3 — Forget & re-pair TV"
                } else {
                    ""
                }
            } catch (e: Exception) {
                txFailCounter.incrementAndGet()
                mouseTxFailCounter.incrementAndGet()
                lastMouseError = e.message ?: "Mouse test failed"
            }
            mainHandler.post { onStatusChange?.invoke() }
        }
        return true
    }

    @SuppressLint("MissingPermission")
    fun sendMouseClick(buttonMask: Byte = MOUSE_BTN_LEFT): Boolean {
        if (!isSupported()) return false
        if (!isConnected()) {
            val ctx = appContext
            if (ctx != null && !userRequestedDisconnect && !lastFailureNeedsRepair && activeConnectAddress.isNotBlank()) {
                if (RemotePrefs(ctx).autoReconnectHid) ensureRegistered(ctx, activeConnectAddress)
            }
            lastMouseError = "BT HID not connected"
            mainHandler.post { onStatusChange?.invoke() }
            return false
        }
        val hid = hidDevice ?: return false
        val dev = connectedDevice ?: return false
        btExecutor.execute {
            try {
                val okDown = hid.sendReport(dev, REPORT_ID_MOUSE, byteArrayOf(buttonMask, 0x00, 0x00, 0x00))
                if (okDown) {
                    txCounter.incrementAndGet()
                    mouseTxOkCounter.incrementAndGet()
                    lastMouseError = ""
                } else {
                    txFailCounter.incrementAndGet()
                    mouseTxFailCounter.incrementAndGet()
                    lastMouseError = "TV rejected Mouse click (Forget & re-pair TV)"
                }
                Thread.sleep(36L)
                hid.sendReport(dev, REPORT_ID_MOUSE, byteArrayOf(0x00, 0x00, 0x00, 0x00))
            } catch (e: Exception) {
                txFailCounter.incrementAndGet()
                mouseTxFailCounter.incrementAndGet()
                lastMouseError = e.message ?: "Click send failed"
            }
            mainHandler.post { onStatusChange?.invoke() }
        }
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
                if (hid.sendReport(dev, REPORT_ID_KEYBOARD, down)) txCounter.incrementAndGet()
                else txFailCounter.incrementAndGet()
                Thread.sleep(holdMs)
                hid.sendReport(dev, REPORT_ID_KEYBOARD, ByteArray(8))
            } catch (_: Exception) {
                txFailCounter.incrementAndGet()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendConsumerReport(mask: Int, holdMs: Long) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val hid = hidDevice ?: return
        val dev = connectedDevice ?: return
        btExecutor.execute {
            try {
                val lo = (mask and 0xFF).toByte()
                val hi = ((mask ushr 8) and 0xFF).toByte()
                if (hid.sendReport(dev, REPORT_ID_CONSUMER, byteArrayOf(lo, hi))) txCounter.incrementAndGet()
                else txFailCounter.incrementAndGet()
                Thread.sleep(holdMs)
                hid.sendReport(dev, REPORT_ID_CONSUMER, byteArrayOf(0x00, 0x00))
            } catch (_: Exception) {
                txFailCounter.incrementAndGet()
            }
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
            '!' -> SHIFT_MODIFIER to 0x1E.toByte()
            '@' -> SHIFT_MODIFIER to 0x1F.toByte()
            '#' -> SHIFT_MODIFIER to 0x20.toByte()
            '$' -> SHIFT_MODIFIER to 0x21.toByte()
            '%' -> SHIFT_MODIFIER to 0x22.toByte()
            '^' -> SHIFT_MODIFIER to 0x23.toByte()
            '&' -> SHIFT_MODIFIER to 0x24.toByte()
            '*' -> SHIFT_MODIFIER to 0x25.toByte()
            '(' -> SHIFT_MODIFIER to 0x26.toByte()
            ')' -> SHIFT_MODIFIER to 0x27.toByte()
            '-' -> 0.toByte() to 0x2D.toByte()
            '_' -> SHIFT_MODIFIER to 0x2D.toByte()
            '=' -> 0.toByte() to 0x2E.toByte()
            '+' -> SHIFT_MODIFIER to 0x2E.toByte()
            '[' -> 0.toByte() to 0x2F.toByte()
            '{' -> SHIFT_MODIFIER to 0x2F.toByte()
            ']' -> 0.toByte() to 0x30.toByte()
            '}' -> SHIFT_MODIFIER to 0x30.toByte()
            '\\' -> 0.toByte() to 0x31.toByte()
            '|' -> SHIFT_MODIFIER to 0x31.toByte()
            ';' -> 0.toByte() to 0x33.toByte()
            ':' -> SHIFT_MODIFIER to 0x33.toByte()
            '\'' -> 0.toByte() to 0x34.toByte()
            '"' -> SHIFT_MODIFIER to 0x34.toByte()
            ',' -> 0.toByte() to 0x36.toByte()
            '<' -> SHIFT_MODIFIER to 0x36.toByte()
            '.' -> 0.toByte() to 0x37.toByte()
            '>' -> SHIFT_MODIFIER to 0x37.toByte()
            '/' -> 0.toByte() to 0x38.toByte()
            '?' -> SHIFT_MODIFIER to 0x38.toByte()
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
