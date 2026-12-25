package shree.tvremote

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.widget.EditText
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.Executors

object RemoteTransportManager {

    const val ACTION_REMOTE_KEY = "shree.tvremote.ACTION_REMOTE_KEY"
    const val LEGACY_ACTION_REMOTE_KEY = "shree.remote.sim.ACTION_REMOTE_KEY"
    const val EXTRA_KEY_CODE = "key_code"
    const val EXTRA_ACTION_NAME = "remote_action"
    const val EXTRA_LONG_PRESS = "long_press"
    const val EXTRA_TEXT_CHAR = "text_char"
    const val EXTRA_APP_PACKAGE = "app_package"
    const val ACTION_NAME_LAUNCH_APP = "LAUNCH_APP"

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val readPool = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var wifiStatus: String = "Disconnected"
        private set

    @Volatile
    var connectedTvName: String = ""
        private set

    @Volatile
    var connectedTvPackage: String = ""
        private set

    @Volatile
    var remoteTextFieldFocused: Boolean = false
        private set

    @Volatile
    var tvInstalledApps: List<Pair<String, String>> = emptyList()
        private set

    private var wifiSocket: Socket? = null
    private var wifiWriter: BufferedWriter? = null

    private val statusListeners = LinkedHashSet<() -> Unit>()
    private val textFocusListeners = LinkedHashSet<(Boolean) -> Unit>()
    private val tvAppsListeners = LinkedHashSet<(List<Pair<String, String>>) -> Unit>()

    init {
        BluetoothHidController.setStatusCallback {
            notifyStatusChanged()
        }
    }

    fun addStatusListener(listener: () -> Unit) {
        statusListeners.add(listener)
    }

    fun removeStatusListener(listener: () -> Unit) {
        statusListeners.remove(listener)
    }

    fun addTextFocusListener(listener: (Boolean) -> Unit) {
        textFocusListeners.add(listener)
    }

    fun removeTextFocusListener(listener: (Boolean) -> Unit) {
        textFocusListeners.remove(listener)
    }

    fun addTvAppsListener(listener: (List<Pair<String, String>>) -> Unit) {
        tvAppsListeners.add(listener)
    }

    fun removeTvAppsListener(listener: (List<Pair<String, String>>) -> Unit) {
        tvAppsListeners.remove(listener)
    }

    private fun notifyTvAppsLoaded(apps: List<Pair<String, String>>) {
        tvInstalledApps = apps
        mainHandler.post {
            tvAppsListeners.toList().forEach { it(apps) }
        }
    }

    private fun notifyStatusChanged() {
        mainHandler.post {
            statusListeners.toList().forEach { it() }
        }
    }

    private fun notifyTextFocus(focused: Boolean) {
        remoteTextFieldFocused = focused
        mainHandler.post {
            textFocusListeners.toList().forEach { it(focused) }
        }
    }

    fun isWifiConnected(): Boolean = wifiSocket?.isConnected == true && wifiSocket?.isClosed == false

    fun isHidConnected(): Boolean = BluetoothHidController.isConnected()

    fun isExternalConnected(engineMode: String): Boolean = when (engineMode) {
        RemotePrefs.ENGINE_WIFI -> isWifiConnected()
        RemotePrefs.ENGINE_UNIVERSAL_HID -> isHidConnected()
        else -> false
    }

    fun disconnectActive(engineMode: String) {
        when (engineMode) {
            RemotePrefs.ENGINE_WIFI -> disconnectWifi()
            RemotePrefs.ENGINE_UNIVERSAL_HID -> BluetoothHidController.disconnect()
        }
    }

    data class ConnectionSummary(
        val isActive: Boolean,
        val shortPill: String,
        val fullBanner: String
    )

    fun getConnectionSummary(ctx: Context, prefs: RemotePrefs): ConnectionSummary {
        return when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                if (isHidConnected()) {
                    val label = BluetoothHidController.connectedTvName.ifBlank {
                        prefs.hidDeviceName.ifBlank { "Universal TV" }
                    }
                    ConnectionSummary(true, label, "Connected: $label • Universal BT HID")
                } else {
                    val target = prefs.hidDeviceName.ifBlank { "No TV paired" }
                    ConnectionSummary(false, "TV: Off", "Universal TV ($target): ${BluetoothHidController.status}")
                }
            }
            RemotePrefs.ENGINE_WIFI -> {
                if (isWifiConnected()) {
                    val label = connectedTvName.ifBlank { prefs.wifiHost }
                    ConnectionSummary(true, label, "Connected: $label (${prefs.wifiHost}:${prefs.wifiPort}) • Wi-Fi")
                } else {
                    val target = if (prefs.wifiHost.isNotBlank()) "${prefs.wifiHost}:${prefs.wifiPort}" else "No TV IP"
                    ConnectionSummary(false, "Wi-Fi: Off", "Wi-Fi TV: $wifiStatus ($target)")
                }
            }
            else -> {
                val targetName = if (prefs.isGlobalTarget()) {
                    "All Apps"
                } else {
                    try {
                        ctx.packageManager.getApplicationLabel(
                            ctx.packageManager.getApplicationInfo(prefs.targetPackage, 0)
                        ).toString()
                    } catch (_: Exception) {
                        prefs.targetPackage
                    }
                }
                ConnectionSummary(true, targetName, "Mobile Test • Target: $targetName")
            }
        }
    }

    // --- Mode 1: Mobile Test (Local Broadcast) ---
    fun sendBroadcastCommand(
        ctx: Context,
        targetPkg: String,
        keyCode: Int,
        actionName: String,
        longPress: Boolean = false,
        textChar: String? = null
    ) {
        val makeIntent = { action: String ->
            Intent(action).apply {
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
        }
        ctx.sendBroadcast(makeIntent(ACTION_REMOTE_KEY))
        ctx.sendBroadcast(makeIntent(LEGACY_ACTION_REMOTE_KEY))
    }

    fun sendBroadcastLaunchApp(
        ctx: Context,
        targetPkg: String,
        appPackage: String,
        label: String
    ) {
        val makeIntent = { action: String ->
            Intent(action).apply {
                if (targetPkg.isNotBlank() && targetPkg != RemotePrefs.TARGET_ALL) {
                    setPackage(targetPkg)
                }
                putExtra(EXTRA_KEY_CODE, 0)
                putExtra(EXTRA_ACTION_NAME, ACTION_NAME_LAUNCH_APP)
                putExtra(EXTRA_LONG_PRESS, false)
                putExtra(EXTRA_APP_PACKAGE, appPackage)
                putExtra(EXTRA_TEXT_CHAR, label)
            }
        }
        ctx.sendBroadcast(makeIntent(ACTION_REMOTE_KEY))
        ctx.sendBroadcast(makeIntent(LEGACY_ACTION_REMOTE_KEY))
    }

    fun sendBroadcastCursor(
        ctx: Context,
        targetPkg: String,
        dx: Int,
        dy: Int,
        click: Boolean
    ) {
        val makeIntent = { action: String ->
            Intent(action).apply {
                if (targetPkg.isNotBlank() && targetPkg != RemotePrefs.TARGET_ALL) {
                    setPackage(targetPkg)
                }
                putExtra(EXTRA_KEY_CODE, if (click) KeyEvent.KEYCODE_DPAD_CENTER else 0)
                putExtra(EXTRA_ACTION_NAME, if (click) "CURSOR_CLICK" else "CURSOR_MOVE")
                putExtra(EXTRA_TEXT_CHAR, "$dx,$dy")
            }
        }
        ctx.sendBroadcast(makeIntent(ACTION_REMOTE_KEY))
        ctx.sendBroadcast(makeIntent(LEGACY_ACTION_REMOTE_KEY))
    }

    // --- Mode 2: Universal TV (Bluetooth HID) ---
    fun sendUniversalHidKey(keyCode: Int, longPress: Boolean = false) {
        BluetoothHidController.sendKeyEvent(keyCode, longPress)
    }

    fun sendUniversalHidText(ch: String) {
        BluetoothHidController.sendTextChar(ch)
    }

    // --- Mode 3: Wi-Fi TV (Manual IP:Port:PIN + Two-Way Focus Sync) ---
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
                startWifiReadLoop(sock.getInputStream())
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
        connectedTvName = ""
        connectedTvPackage = ""
        tvInstalledApps = emptyList()
    }

    private fun startWifiReadLoop(stream: InputStream) {
        readPool.execute {
            try {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).forEachLine { line ->
                    when {
                        line.startsWith("HELLO:") -> {
                            val parts = line.split(":", limit = 3)
                            connectedTvName = parts.getOrNull(1)?.trim().orEmpty()
                            connectedTvPackage = parts.getOrNull(2)?.trim().orEmpty()
                            notifyStatusChanged()
                        }
                        line.startsWith("APPS:") -> {
                            val payload = line.removePrefix("APPS:").trim()
                            val parsed = if (payload.isEmpty()) emptyList() else payload
                                .split(";")
                                .mapNotNull { entry ->
                                    val idx = entry.lastIndexOf('|')
                                    if (idx <= 0 || idx >= entry.lastIndex) null
                                    else entry.substring(0, idx).trim() to entry.substring(idx + 1).trim()
                                }
                                .filter { it.first.isNotEmpty() && it.second.isNotEmpty() }
                                .distinctBy { it.second }
                                .sortedBy { it.first.lowercase() }
                            notifyTvAppsLoaded(parsed)
                        }
                        line == "FOCUS:TEXT_ON" -> notifyTextFocus(true)
                        line == "FOCUS:TEXT_OFF" -> notifyTextFocus(false)
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (isWifiConnected()) {
                    closeWifiInternal()
                    wifiStatus = "Disconnected"
                    notifyStatusChanged()
                }
            }
        }
    }

    fun requestWifiAppList(prefs: RemotePrefs) {
        sendWifiRaw(prefs, "LIST_APPS\n")
    }

    fun sendWifiLaunchApp(prefs: RemotePrefs, appPackage: String, label: String) {
        if (appPackage.isBlank()) return
        sendWifiRaw(prefs, "APP:${appPackage.trim()}\n")
    }

    fun sendWifiCursor(prefs: RemotePrefs, dx: Int, dy: Int, click: Boolean) {
        val line = if (click) "MOUSE:CLICK\n" else "MOUSE:$dx:$dy\n"
        sendWifiRaw(prefs, line)
    }

    fun sendWifiCommand(prefs: RemotePrefs, keyCode: Int, longPress: Boolean = false, textChar: String? = null) {
        val line = if (!textChar.isNullOrEmpty() && keyCode == 0) {
            "TEXT:$textChar\n"
        } else {
            val lp = if (longPress) 1 else 0
            "KEY:$keyCode:$lp:${textChar ?: ""}\n"
        }
        sendWifiRaw(prefs, line)
    }

    private fun sendWifiRaw(prefs: RemotePrefs, line: String) {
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
                    startWifiReadLoop(sock.getInputStream())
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

    const val TV_BRIDGE_CODE_SNIPPET = """// Optional helper ONLY for Mobile Test (Local Broadcast) & Wi-Fi TV (Two-Way Auto-QWERTY).
// NOTE: Universal TV (Bluetooth HID) mode needs ZERO code on the TV!
//
// Drop TvRemoteBridge.kt into your Main Android TV App:
// Call TvRemoteBridge.attach(this) { info -> /* display info.ip, info.wifiPort, info.pairCode */ }
// Call TvRemoteBridge.detach(this) inside onDestroy().

package your.tv.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.view.KeyEvent
import android.view.ViewTreeObserver
import android.widget.EditText
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

data class PairingInfo(
    val ip: String,
    val wifiPort: Int,
    val pairCode: String
)

object TvRemoteBridge {
    private const val ACTION_REMOTE = "shree.tvremote.ACTION_REMOTE_KEY"
    private const val LEGACY_ACTION_REMOTE = "shree.remote.sim.ACTION_REMOTE_KEY"
    private var receiver: BroadcastReceiver? = null
    private var focusListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null
    @Volatile private var running = false
    @Volatile private var lastTextFocus = false
    private val pool = Executors.newCachedThreadPool()
    private val clientWriters = CopyOnWriteArrayList<BufferedWriter>()

    @Volatile var activePairCode: String = ""
        private set
    @Volatile var activeWifiPort: Int = 0
        private set

    fun attach(activity: Activity, onPairingReady: ((PairingInfo) -> Unit)? = null) {
        running = true
        val pin = (1000..9999).random().toString()
        activePairCode = pin

        // 1. Local Broadcast (Mobile Test — keeps phone keyboard as Gboard)
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val code = intent?.getIntExtra("key_code", 0) ?: 0
                val longPress = intent?.getBooleanExtra("long_press", false) ?: false
                val ch = intent?.getStringExtra("text_char")
                dispatchToActivity(activity, code, longPress, ch)
            }
        }
        receiver = rec
        val filter = IntentFilter(ACTION_REMOTE).apply {
            addAction(LEGACY_ACTION_REMOTE)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
        } else {
            activity.registerReceiver(rec, filter)
        }

        // Watch text input focus so remote auto-opens QWERTY below D-Pad
        val fl = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            val isText = newFocus is EditText || (newFocus?.onCheckIsTextEditor() == true)
            if (isText != lastTextFocus) {
                lastTextFocus = isText
                broadcastToClients(if (isText) "FOCUS:TEXT_ON\n" else "FOCUS:TEXT_OFF\n")
            }
        }
        focusListener = fl
        activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(fl)

        // 2. Dynamic Wi-Fi TCP Server (OS picks any free port)
        pool.execute {
            try {
                ServerSocket(0).use { server ->
                    activeWifiPort = server.localPort
                    val ip = getLocalIpv4()
                    activity.runOnUiThread {
                        onPairingReady?.invoke(PairingInfo(ip, activeWifiPort, pin))
                    }
                    while (running) {
                        val client = server.accept()
                        pool.execute { handleClient(activity, client.getInputStream(), client.getOutputStream()) }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    fun detach(activity: Activity) {
        running = false
        receiver?.let { try { activity.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
        focusListener?.let {
            try { activity.window.decorView.viewTreeObserver.removeOnGlobalFocusChangeListener(it) } catch (_: Exception) {}
        }
        focusListener = null
        clientWriters.clear()
    }

    private fun handleClient(activity: Activity, input: InputStream, output: OutputStream) {
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        clientWriters.add(writer)
        try {
            writer.write("HELLO:" + Build.MODEL + ":" + activity.packageName + "\n")
            if (lastTextFocus) writer.write("FOCUS:TEXT_ON\n")
            writer.flush()

            var authorized = activePairCode.isEmpty()
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).forEachLine { line ->
                if (line.startsWith("PAIR:")) {
                    authorized = line.removePrefix("PAIR:").trim() == activePairCode
                    return@forEachLine
                }
                if (!authorized) return@forEachLine
                if (line == "LIST_APPS") {
                    pool.execute {
                        try {
                            val pm = activity.packageManager
                            val leanback = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0)
                            val mobile = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                            val encoded = (leanback + mobile)
                                .map { ri ->
                                    val label = ri.loadLabel(pm).toString().replace("|", " ").replace(";", " ").trim()
                                    val pkg = ri.activityInfo.packageName
                                    label.ifEmpty { pkg } to pkg
                                }
                                .distinctBy { it.second }
                                .sortedBy { it.first.lowercase() }
                                .joinToString(";") { "${'$'}{it.first}|${'$'}{it.second}" }
                            writer.write("APPS:${'$'}encoded\n")
                            writer.flush()
                        } catch (_: Exception) {}
                    }
                    return@forEachLine
                }
                if (line.startsWith("APP:")) {
                    val pkg = line.removePrefix("APP:").trim()
                    if (pkg.isNotEmpty()) {
                        activity.runOnUiThread {
                            val pm = activity.packageManager
                            val launch = pm.getLeanbackLaunchIntentForPackage(pkg) ?: pm.getLaunchIntentForPackage(pkg)
                            if (launch != null) activity.startActivity(launch)
                        }
                    }
                    return@forEachLine
                }
                if (line.startsWith("MOUSE:")) {
                    val payload = line.removePrefix("MOUSE:").trim()
                    activity.runOnUiThread {
                        if (payload == "CLICK") {
                            val now = SystemClock.uptimeMillis()
                            activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_CENTER, 0, 0, -1, 0, 0))
                            activity.dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER, 0, 0, -1, 0, 0))
                        } else {
                            val parts = payload.split(":")
                            val dx = parts.getOrNull(0)?.toIntOrNull() ?: 0
                            val dy = parts.getOrNull(1)?.toIntOrNull() ?: 0
                            // Dispatch directional nudge if dx/dy exceeds threshold
                            val code = when {
                                abs(dx) > abs(dy) -> if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                                else -> if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            }
                            val now = SystemClock.uptimeMillis()
                            activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, 0))
                            activity.dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0))
                        }
                    }
                    return@forEachLine
                }
                if (line.startsWith("KEY:")) {
                    val parts = line.split(":", limit = 4)
                    val code = parts.getOrNull(1)?.toIntOrNull() ?: 0
                    val lp = parts.getOrNull(2) == "1"
                    val ch = parts.getOrNull(3)?.ifEmpty { null }
                    dispatchToActivity(activity, code, lp, ch)
                }
            }
        } catch (_: Exception) {
        } finally {
            clientWriters.remove(writer)
        }
    }
"""
    private fun getLocalIpv4(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .firstOrNull { !it.isLoopbackAddress && it is Inet4Address }
                ?.hostAddress ?: "0.0.0.0"
        } catch (_: Exception) { "0.0.0.0" }
    }

    fun scanLocalTvNetwork(
        ctx: Context,
        onDeviceFound: (String, Int) -> Unit,
        onScanFinished: (Int) -> Unit
    ) {
        Thread {
            val foundCount = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                val ipInt = wm?.connectionInfo?.ipAddress ?: 0
                val prefix = if (ipInt != 0) {
                    String.format(
                        "%d.%d.%d.",
                        ipInt and 0xff,
                        ipInt shr 8 and 0xff,
                        ipInt shr 16 and 0xff
                    )
                } else {
                    "192.168.1."
                }

                val commonPorts = intArrayOf(6464, 5555, 8008, 8009)
                val pool = Executors.newFixedThreadPool(20)
                val tasks = mutableListOf<java.util.concurrent.Future<*>>()

                for (i in 1 until 255) {
                    val p = prefix
                    val host = "$p$i"
                    tasks.add(pool.submit {
                        for (port in commonPorts) {
                            try {
                                Socket().use { socket ->
                                    socket.connect(InetSocketAddress(host, port), 180)
                                    if (socket.isConnected) {
                                        foundCount.incrementAndGet()
                                        onDeviceFound(host, port)
                                        return@submit
                                    }
                                }
                            } catch (_: Exception) {}
                        }
                    })
                }
                tasks.forEach { try { it.get(1500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: Exception) {} }
                pool.shutdownNow()
                onScanFinished(foundCount.get())
            } catch (e: Exception) {
                onScanFinished(foundCount.get())
            }
        }.start()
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
}

