package shree.remote.sim

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.UUID
import java.util.concurrent.Executors

object RemoteTransportManager {

    const val ACTION_REMOTE_KEY = "shree.remote.sim.ACTION_REMOTE_KEY"
    const val EXTRA_KEY_CODE = "key_code"
    const val EXTRA_ACTION_NAME = "remote_action"
    const val EXTRA_LONG_PRESS = "long_press"
    const val EXTRA_TEXT_CHAR = "text_char"

    val BT_REMOTE_UUID: UUID = UUID.fromString("8a4f2d10-5b3c-4e8a-9c12-707952656d6f")

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var wifiStatus: String = "Disconnected"
        private set

    @Volatile
    var btStatus: String = "Disconnected"
        private set

    private var wifiSocket: Socket? = null
    private var wifiWriter: BufferedWriter? = null

    private var btSocket: BluetoothSocket? = null
    private var btWriter: BufferedWriter? = null

    private val statusListeners = LinkedHashSet<() -> Unit>()

    fun addStatusListener(listener: () -> Unit) {
        statusListeners.add(listener)
    }

    fun removeStatusListener(listener: () -> Unit) {
        statusListeners.remove(listener)
    }

    private fun notifyStatusChanged() {
        mainHandler.post {
            statusListeners.toList().forEach { it() }
        }
    }

    fun isWifiConnected(): Boolean = wifiSocket?.isConnected == true && wifiSocket?.isClosed == false

    fun isBtConnected(): Boolean = btSocket?.isConnected == true

    fun resolveBluetoothUuid(codeOrUuid: String): UUID {
        val trimmed = codeOrUuid.trim()
        if (trimmed.isEmpty()) return BT_REMOTE_UUID
        return try {
            UUID.fromString(trimmed)
        } catch (_: IllegalArgumentException) {
            UUID.nameUUIDFromBytes("TVREMOTE-$trimmed".toByteArray(Charsets.UTF_8))
        }
    }

    fun connectWifi(host: String, port: Int, pairCode: String = "") {
        if (host.isBlank()) {
            wifiStatus = "Enter TV IP address"
            notifyStatusChanged()
            return
        }
        wifiStatus = "Connecting to $host:$port..."
        notifyStatusChanged()
        ioExecutor.execute {
            closeWifiInternal()
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(host, port), 2500)
                sock.tcpNoDelay = true
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                if (pairCode.isNotBlank()) {
                    writer.write("PAIR:${pairCode.trim()}\n")
                    writer.flush()
                }
                wifiSocket = sock
                wifiWriter = writer
                wifiStatus = "Connected ($host:$port)"
            } catch (e: Exception) {
                closeWifiInternal()
                wifiStatus = "Failed: ${e.message ?: "Check TV IP, Port & PIN"}"
            }
            notifyStatusChanged()
        }
    }

    fun disconnectWifi() {
        ioExecutor.execute {
            closeWifiInternal()
            wifiStatus = "Disconnected"
            notifyStatusChanged()
        }
    }

    private fun closeWifiInternal() {
        try { wifiWriter?.close() } catch (_: Exception) {}
        try { wifiSocket?.close() } catch (_: Exception) {}
        wifiWriter = null
        wifiSocket = null
    }

    fun connectBluetooth(
        ctx: Context,
        address: String,
        name: String,
        btCodeOrUuid: String = "",
        pairCode: String = ""
    ) {
        if (address.isBlank()) {
            btStatus = "Select paired TV first"
            notifyStatusChanged()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            btStatus = "Bluetooth permission required"
            notifyStatusChanged()
            return
        }
        btStatus = "Connecting to $name..."
        notifyStatusChanged()
        ioExecutor.execute {
            closeBtInternal()
            try {
                val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter: BluetoothAdapter? = bm?.adapter
                val device = adapter?.getRemoteDevice(address)
                    ?: throw IllegalStateException("Bluetooth adapter unavailable")
                val targetUuid = resolveBluetoothUuid(btCodeOrUuid)
                val sock = device.createRfcommSocketToServiceRecord(targetUuid)
                try { adapter.cancelDiscovery() } catch (_: SecurityException) {}
                sock.connect()
                val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))
                if (pairCode.isNotBlank()) {
                    writer.write("PAIR:${pairCode.trim()}\n")
                    writer.flush()
                }
                btSocket = sock
                btWriter = writer
                btStatus = "Connected ($name)"
            } catch (e: Exception) {
                closeBtInternal()
                btStatus = "Failed: ${e.message ?: "Check BT Pair Code / TV App"}"
            }
            notifyStatusChanged()
        }
    }

    fun disconnectBluetooth() {
        ioExecutor.execute {
            closeBtInternal()
            btStatus = "Disconnected"
            notifyStatusChanged()
        }
    }

    private fun closeBtInternal() {
        try { btWriter?.close() } catch (_: Exception) {}
        try { btSocket?.close() } catch (_: Exception) {}
        btWriter = null
        btSocket = null
    }

    fun sendBroadcastCommand(
        ctx: Context,
        targetPkg: String,
        keyCode: Int,
        actionName: String,
        longPress: Boolean = false,
        textChar: String? = null
    ) {
        val intent = Intent(ACTION_REMOTE_KEY).apply {
            if (targetPkg.isNotBlank() && targetPkg != RemotePrefs.TARGET_ALL) {
                setPackage(targetPkg)
            }
            putExtra(EXTRA_KEY_CODE, keyCode)
            putExtra(EXTRA_ACTION_NAME, actionName)
            putExtra(EXTRA_LONG_PRESS, longPress)
            if (textChar != null) {
                putExtra(EXTRA_TEXT_CHAR, textChar)
            }
        }
        ctx.sendBroadcast(intent)
    }

    fun sendWifiCommand(prefs: RemotePrefs, keyCode: Int, longPress: Boolean = false, textChar: String? = null) {
        val line = if (!textChar.isNullOrEmpty() && keyCode == 0) {
            "TEXT:$textChar\n"
        } else {
            val lp = if (longPress) 1 else 0
            "KEY:$keyCode:$lp:${textChar ?: ""}\n"
        }
        ioExecutor.execute {
            try {
                if (wifiWriter == null || wifiSocket?.isClosed == true) {
                    val host = prefs.wifiHost
                    if (host.isBlank()) return@execute
                    val sock = Socket()
                    sock.connect(InetSocketAddress(host, prefs.wifiPort), 1800)
                    sock.tcpNoDelay = true
                    val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    if (prefs.wifiPairCode.isNotBlank()) {
                        writer.write("PAIR:${prefs.wifiPairCode}\n")
                    }
                    wifiSocket = sock
                    wifiWriter = writer
                    wifiStatus = "Connected ($host:${prefs.wifiPort})"
                    notifyStatusChanged()
                }
                wifiWriter?.apply {
                    write(line)
                    flush()
                }
            } catch (e: Exception) {
                closeWifiInternal()
                wifiStatus = "Lost connection: ${e.message ?: "Retry"}"
                notifyStatusChanged()
            }
        }
    }

    fun sendBluetoothCommand(ctx: Context, prefs: RemotePrefs, keyCode: Int, longPress: Boolean = false, textChar: String? = null) {
        val line = if (!textChar.isNullOrEmpty() && keyCode == 0) {
            "TEXT:$textChar\n"
        } else {
            val lp = if (longPress) 1 else 0
            "KEY:$keyCode:$lp:${textChar ?: ""}\n"
        }
        ioExecutor.execute {
            try {
                if (btWriter == null || btSocket?.isConnected != true) {
                    val addr = prefs.btDeviceAddress
                    if (addr.isBlank()) return@execute
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
                    ) {
                        return@execute
                    }
                    val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                    val device = bm?.adapter?.getRemoteDevice(addr) ?: return@execute
                    val targetUuid = resolveBluetoothUuid(prefs.btPairCodeOrUuid)
                    val sock = device.createRfcommSocketToServiceRecord(targetUuid)
                    sock.connect()
                    val writer = BufferedWriter(OutputStreamWriter(sock.outputStream, Charsets.UTF_8))
                    val pin = prefs.btPairCodeOrUuid.trim().takeIf { it.isNotEmpty() && !it.contains("-") }
                        ?: prefs.wifiPairCode
                    if (pin.isNotBlank()) {
                        writer.write("PAIR:$pin\n")
                    }
                    btSocket = sock
                    btWriter = writer
                    btStatus = "Connected (${prefs.btDeviceName})"
                    notifyStatusChanged()
                }
                btWriter?.apply {
                    write(line)
                    flush()
                }
            } catch (e: Exception) {
                closeBtInternal()
                btStatus = "Lost BT: ${e.message ?: "Reconnect"}"
                notifyStatusChanged()
            }
        }
    }

    fun charToKeyCode(ch: String): Int = when (ch.lowercase()) {
        "a" -> KeyEvent.KEYCODE_A
        "b" -> KeyEvent.KEYCODE_B
        "c" -> KeyEvent.KEYCODE_C
        "d" -> KeyEvent.KEYCODE_D
        "e" -> KeyEvent.KEYCODE_E
        "f" -> KeyEvent.KEYCODE_F
        "g" -> KeyEvent.KEYCODE_G
        "h" -> KeyEvent.KEYCODE_H
        "i" -> KeyEvent.KEYCODE_I
        "j" -> KeyEvent.KEYCODE_J
        "k" -> KeyEvent.KEYCODE_K
        "l" -> KeyEvent.KEYCODE_L
        "m" -> KeyEvent.KEYCODE_M
        "n" -> KeyEvent.KEYCODE_N
        "o" -> KeyEvent.KEYCODE_O
        "p" -> KeyEvent.KEYCODE_P
        "q" -> KeyEvent.KEYCODE_Q
        "r" -> KeyEvent.KEYCODE_R
        "s" -> KeyEvent.KEYCODE_S
        "t" -> KeyEvent.KEYCODE_T
        "u" -> KeyEvent.KEYCODE_U
        "v" -> KeyEvent.KEYCODE_V
        "w" -> KeyEvent.KEYCODE_W
        "x" -> KeyEvent.KEYCODE_X
        "y" -> KeyEvent.KEYCODE_Y
        "z" -> KeyEvent.KEYCODE_Z
        "0" -> KeyEvent.KEYCODE_0
        "1" -> KeyEvent.KEYCODE_1
        "2" -> KeyEvent.KEYCODE_2
        "3" -> KeyEvent.KEYCODE_3
        "4" -> KeyEvent.KEYCODE_4
        "5" -> KeyEvent.KEYCODE_5
        "6" -> KeyEvent.KEYCODE_6
        "7" -> KeyEvent.KEYCODE_7
        "8" -> KeyEvent.KEYCODE_8
        "9" -> KeyEvent.KEYCODE_9
        " " -> KeyEvent.KEYCODE_SPACE
        "\b" -> KeyEvent.KEYCODE_DEL
        "\n" -> KeyEvent.KEYCODE_ENTER
        else -> 0
    }

    const val TV_BRIDGE_CODE_SNIPPET = """// Drop TvRemoteBridge.kt into your Main Android TV App
// Call TvRemoteBridge.attach(this) { info -> /* display info.ip, info.wifiPort, info.pairCode */ }

package your.tv.app

import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.EditText
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.Executors

data class PairingInfo(
    val ip: String,
    val wifiPort: Int,
    val pairCode: String,
    val btUuid: String
)

object TvRemoteBridge {
    private const val ACTION_REMOTE = "shree.remote.sim.ACTION_REMOTE_KEY"
    private var receiver: BroadcastReceiver? = null
    @Volatile private var running = false
    private val pool = Executors.newCachedThreadPool()

    @Volatile var activePairCode: String = ""
        private set
    @Volatile var activeWifiPort: Int = 0
        private set
    @Volatile var activeBtUuid: String = ""
        private set

    fun attach(activity: Activity, onPairingReady: ((PairingInfo) -> Unit)? = null) {
        running = true
        val pin = (1000..9999).random().toString()
        val btUuid = UUID.nameUUIDFromBytes(("TVREMOTE-" + pin).toByteArray(Charsets.UTF_8))
        activePairCode = pin
        activeBtUuid = btUuid.toString()

        // 1. Local Broadcast (Mobile Testing without changing keyboard)
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val code = intent?.getIntExtra("key_code", 0) ?: 0
                val longPress = intent?.getBooleanExtra("long_press", false) ?: false
                val ch = intent?.getStringExtra("text_char")
                dispatchToActivity(activity, code, longPress, ch)
            }
        }
        receiver = rec
        val filter = IntentFilter(ACTION_REMOTE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
        } else {
            activity.registerReceiver(rec, filter)
        }

        // 2. Dynamic Wi-Fi TCP Server (OS picks any free port)
        pool.execute {
            try {
                ServerSocket(0).use { server ->
                    activeWifiPort = server.localPort
                    val ip = getLocalIpv4()
                    activity.runOnUiThread {
                        onPairingReady?.invoke(PairingInfo(ip, activeWifiPort, pin, activeBtUuid))
                    }
                    while (running) {
                        val client = server.accept()
                        pool.execute { readStream(activity, client.getInputStream()) }
                    }
                }
            } catch (_: Exception) {}
        }

        // 3. Dynamic Bluetooth SPP Server (UUID derived from Pair Code)
        pool.execute {
            try {
                val bm = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
                val adapter = bm?.adapter ?: return@execute
                val server = adapter.listenUsingRfcommWithServiceRecord("TVRemoteBridge", btUuid)
                while (running) {
                    val sock = server.accept()
                    pool.execute { readStream(activity, sock.inputStream) }
                }
            } catch (_: Exception) {}
        }
    }

    fun detach(activity: Activity) {
        running = false
        receiver?.let { try { activity.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
    }

    private fun readStream(activity: Activity, stream: java.io.InputStream) {
        try {
            var authorized = activePairCode.isEmpty()
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).forEachLine { line ->
                if (line.startsWith("PAIR:")) {
                    authorized = line.removePrefix("PAIR:").trim() == activePairCode
                    return@forEachLine
                }
                if (!authorized) return@forEachLine
                if (line.startsWith("KEY:")) {
                    val parts = line.split(":", limit = 4)
                    val code = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val lp = parts.getOrNull(2) == "1"
                    val ch = parts.getOrNull(3)?.ifEmpty { null }
                    dispatchToActivity(activity, code, lp, ch)
                }
            }
        } catch (_: Exception) {}
    }

    private fun getLocalIpv4(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress ?: "0.0.0.0"
        } catch (_: Exception) { "0.0.0.0" }
    }

    private fun dispatchToActivity(activity: Activity, keyCode: Int, longPress: Boolean, ch: String?) {
        activity.runOnUiThread {
            val focused = activity.currentFocus
            if (!ch.isNullOrEmpty() && focused is EditText) {
                when (ch) {
                    "\b" -> {
                        val start = focused.selectionStart
                        if (start > 0) focused.text.delete(start - 1, start)
                    }
                    "\n" -> activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                    else -> focused.text.insert(focused.selectionStart.coerceAtLeast(0), ch)
                }
                return@runOnUiThread
            }
            if (keyCode != 0) {
                val now = SystemClock.uptimeMillis()
                val flags = if (longPress) KeyEvent.FLAG_LONG_PRESS else 0
                activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0, -1, 0, flags))
                activity.dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, keyCode, 0, 0, -1, 0, 0))
            }
        }
    }
}"""
}
