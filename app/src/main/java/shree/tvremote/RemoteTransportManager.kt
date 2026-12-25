package shree.tvremote

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

object RemoteTransportManager {

    const val ACTION_REMOTE_KEY = "shree.tvremote.ACTION_REMOTE_KEY"
    const val LEGACY_ACTION_REMOTE_KEY = "shree.remote.sim.ACTION_REMOTE_KEY"
    const val EXTRA_KEY_CODE = "key_code"
    const val EXTRA_ACTION_NAME = "remote_action"
    const val EXTRA_LONG_PRESS = "long_press"
    const val EXTRA_TEXT_CHAR = "text_char"
    const val EXTRA_APP_PACKAGE = "app_package"
    const val ACTION_NAME_LAUNCH_APP = "LAUNCH_APP"

    const val SERVICE_TYPE_BRIDGE = "_tvremote._tcp."
    const val SERVICE_TYPE_ATV_REMOTE = "_androidtvremote2._tcp."
    const val SERVICE_TYPE_CAST = "_googlecast._tcp."

    enum class DiscoveredKind { BRIDGE, NATIVE_ATV, CAST, ADB }

    data class DiscoveredTv(
        val name: String,
        val host: String,
        val port: Int,
        val kind: DiscoveredKind,
        val source: String
    ) {
        val uniqueKey: String get() = "$host:$port"
        val isDirectBridge: Boolean get() = kind == DiscoveredKind.BRIDGE
        val badgeLabel: String
            get() = when (kind) {
                DiscoveredKind.BRIDGE -> "Ready (Bridge)"
                DiscoveredKind.NATIVE_ATV -> "Android TV Native"
                DiscoveredKind.CAST -> "Cast / TV Info"
                DiscoveredKind.ADB -> "ADB Debug Port"
            }
    }

    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val readPool = Executors.newCachedThreadPool()
    private val heartbeatScheduler = Executors.newSingleThreadScheduledExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    var wifiStatus: String = "Disconnected"
        private set

    @Volatile
    var wifiAuthFailed: Boolean = false
        private set

    @Volatile
    var wifiPingMs: Long = -1L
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

    @Volatile
    private var wifiSocket: Socket? = null

    @Volatile
    private var wifiWriter: BufferedWriter? = null

    @Volatile
    private var lastPingSentAtMs: Long = 0L

    @Volatile
    private var activeWifiHost: String = ""

    @Volatile
    private var activeWifiPort: Int = RemotePrefs.DEFAULT_WIFI_PORT

    @Volatile
    private var activeWifiPin: String = ""

    private var heartbeatTask: ScheduledFuture<*>? = null
    private var activeScanCancel: AtomicBoolean? = null

    private val statusListeners = LinkedHashSet<() -> Unit>()
    private val textFocusListeners = LinkedHashSet<(Boolean) -> Unit>()
    private val tvAppsListeners = LinkedHashSet<(List<Pair<String, String>>) -> Unit>()

    init {
        BluetoothHidController.setStatusCallback {
            notifyStatusChanged()
        }
        AndroidTvRemoteV2.setCallbacks(
            stateCb = { notifyStatusChanged() },
            textFocusCb = { notifyTextFocus(it) }
        )
    }

    fun isNativeAtvPort(port: Int): Boolean =
        port == AndroidTvRemoteV2.PORT_REMOTE || port == AndroidTvRemoteV2.PORT_PAIRING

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

    fun isWifiConnected(): Boolean =
        AndroidTvRemoteV2.isConnected() || (wifiSocket?.isConnected == true && wifiSocket?.isClosed == false)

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

    enum class ConnectionMode {
        WIFI_NATIVE_V2,
        WIFI_BRIDGE_V2,
        BT_HID_INPUT,
        BT_AUDIO_CONFLICT,
        MOBILE_TEST,
        DISCONNECTED
    }

    data class ConnectionSummary(
        val isActive: Boolean,
        val shortPill: String,
        val fullBanner: String,
        val mode: ConnectionMode = ConnectionMode.DISCONNECTED,
        val modeBadge: String = "",
        val badgeColor: Int = Color.WHITE
    )

    fun getConnectionSummary(ctx: Context, prefs: RemotePrefs): ConnectionSummary {
        val hasAudioConflict = BluetoothHidController.isA2dpAudioConflict
        return when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                if (hasAudioConflict) {
                    val label = BluetoothHidController.connectedTvName.ifBlank { prefs.hidDeviceName.ifBlank { "TV" } }
                    ConnectionSummary(
                        isActive = false,
                        shortPill = "BT Audio ⚠",
                        fullBanner = "⚠ TV linked as Media Audio speaker (phone sound on TV) • Need BT HID Remote",
                        mode = ConnectionMode.BT_AUDIO_CONFLICT,
                        modeBadge = "BT AUDIO ONLY (A2DP)",
                        badgeColor = Color.rgb(245, 158, 11)
                    )
                } else if (isHidConnected()) {
                    val label = BluetoothHidController.connectedTvName.ifBlank {
                        prefs.hidDeviceName.ifBlank { "Universal TV" }
                    }
                    val tx = BluetoothHidController.txPacketCount
                    val txTag = if (tx > 0) " • TX:$tx" else ""
                    ConnectionSummary(
                        isActive = true,
                        shortPill = label,
                        fullBanner = "Connected: $label • 3-in-1 BT HID (Input Remote)$txTag",
                        mode = ConnectionMode.BT_HID_INPUT,
                        modeBadge = "BT HID (INPUT REMOTE)",
                        badgeColor = Color.rgb(167, 139, 250)
                    )
                } else {
                    val target = prefs.hidDeviceName.ifBlank { "No TV paired" }
                    ConnectionSummary(
                        isActive = false,
                        shortPill = "TV: Off",
                        fullBanner = "Universal TV ($target): ${BluetoothHidController.status}",
                        mode = ConnectionMode.DISCONNECTED,
                        modeBadge = "OFFLINE",
                        badgeColor = Color.rgb(156, 163, 175)
                    )
                }
            }
            RemotePrefs.ENGINE_WIFI -> {
                if (AndroidTvRemoteV2.isConnected()) {
                    val host = AndroidTvRemoteV2.connectedHost.ifBlank { prefs.wifiHost }
                    val lat = if (AndroidTvRemoteV2.pingMs >= 0) " • ${AndroidTvRemoteV2.pingMs}ms" else ""
                    ConnectionSummary(
                        isActive = true,
                        shortPill = "Android TV",
                        fullBanner = "Connected: Android TV ($host:6466)$lat • Native TV v2 (Zero TV App)",
                        mode = ConnectionMode.WIFI_NATIVE_V2,
                        modeBadge = "WI-FI (NATIVE TV v2)",
                        badgeColor = Color.rgb(0, 229, 255)
                    )
                } else if (isWifiConnected()) {
                    val label = connectedTvName.ifBlank { prefs.wifiHost }
                    val lat = if (wifiPingMs >= 0) " • ${wifiPingMs}ms" else ""
                    ConnectionSummary(
                        isActive = true,
                        shortPill = label,
                        fullBanner = "Connected: $label (${prefs.wifiHost}:${prefs.wifiPort})$lat • Wi-Fi Bridge",
                        mode = ConnectionMode.WIFI_BRIDGE_V2,
                        modeBadge = "WI-FI (BRIDGE v2)",
                        badgeColor = Color.rgb(0, 229, 255)
                    )
                } else {
                    val target = if (prefs.wifiHost.isNotBlank()) "${prefs.wifiHost}:${prefs.wifiPort}" else "No TV IP"
                    val st = if (isNativeAtvPort(prefs.wifiPort) || AndroidTvRemoteV2.isPairingActive) {
                        AndroidTvRemoteV2.status
                    } else {
                        wifiStatus
                    }
                    ConnectionSummary(
                        isActive = false,
                        shortPill = "Wi-Fi: Off",
                        fullBanner = "Wi-Fi TV: $st ($target)",
                        mode = ConnectionMode.DISCONNECTED,
                        modeBadge = "OFFLINE",
                        badgeColor = Color.rgb(156, 163, 175)
                    )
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
                ConnectionSummary(
                    isActive = true,
                    shortPill = targetName,
                    fullBanner = "Mobile Test • Target: $targetName",
                    mode = ConnectionMode.MOBILE_TEST,
                    modeBadge = "MOBILE TEST",
                    badgeColor = Color.rgb(52, 211, 153)
                )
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
        click: Boolean,
        rightClick: Boolean = false
    ) {
        val actionName = when {
            rightClick -> "CURSOR_RCLICK"
            click -> "CURSOR_CLICK"
            else -> "CURSOR_MOVE"
        }
        val makeIntent = { action: String ->
            Intent(action).apply {
                if (targetPkg.isNotBlank() && targetPkg != RemotePrefs.TARGET_ALL) {
                    setPackage(targetPkg)
                }
                putExtra(
                    EXTRA_KEY_CODE,
                    when {
                        rightClick -> KeyEvent.KEYCODE_BACK
                        click -> KeyEvent.KEYCODE_DPAD_CENTER
                        else -> 0
                    }
                )
                putExtra(EXTRA_ACTION_NAME, actionName)
                putExtra(EXTRA_TEXT_CHAR, "$dx,$dy")
            }
        }
        ctx.sendBroadcast(makeIntent(ACTION_REMOTE_KEY))
        ctx.sendBroadcast(makeIntent(LEGACY_ACTION_REMOTE_KEY))
    }

    // --- Mode 2: Universal TV (3-in-1 Bluetooth HID) ---
    fun sendUniversalHidKey(keyCode: Int, longPress: Boolean = false) {
        BluetoothHidController.sendKeyEvent(keyCode, longPress)
    }

    fun sendUniversalHidText(ch: String) {
        BluetoothHidController.sendTextChar(ch)
    }

    fun sendUniversalHidMouseMove(dx: Int, dy: Int, wheel: Int = 0) {
        BluetoothHidController.sendMouseMove(dx, dy, wheel)
    }

    fun sendUniversalHidMouseClick(rightClick: Boolean = false) {
        BluetoothHidController.sendMouseClick(
            if (rightClick) BluetoothHidController.MOUSE_BTN_RIGHT else BluetoothHidController.MOUSE_BTN_LEFT
        )
    }

    fun sendUniversalHidMouseTestNudge(): Boolean = BluetoothHidController.sendMouseTestNudge()

    // --- Mode 3: Wi-Fi TV (Native Android TV v2 TLS 6466/6467 + Bridge v2 TCP 7079) ---
    fun startNativeAtvPairing(
        ctx: Context,
        host: String,
        onPinPromptReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        ioExecutor.execute { closeWifiInternal() }
        AndroidTvRemoteV2.startPairing(ctx, host, onPinPromptReady, onError)
    }

    fun submitNativeAtvPairingCode(
        ctx: Context,
        code: String,
        onPairedAndConnected: () -> Unit,
        onError: (String) -> Unit
    ) {
        AndroidTvRemoteV2.submitPairingCode(ctx, code, onPairedAndConnected, onError)
    }

    fun cancelNativeAtvPairing() {
        AndroidTvRemoteV2.cancelPairing()
    }

    fun connectWifi(host: String, port: Int, pairCode: String = "", ctx: Context? = null) {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) {
            wifiStatus = "Enter TV IP or tap Auto Scan"
            notifyStatusChanged()
            return
        }
        activeWifiHost = cleanHost
        activeWifiPort = port
        activeWifiPin = pairCode.trim()
        wifiAuthFailed = false
        wifiPingMs = -1L

        if (isNativeAtvPort(port) && ctx != null) {
            ioExecutor.execute { closeWifiInternal() }
            AndroidTvRemoteV2.connect(ctx, cleanHost, AndroidTvRemoteV2.PORT_REMOTE)
            return
        }

        AndroidTvRemoteV2.disconnect()
        wifiStatus = "Connecting to $cleanHost:$port..."
        notifyStatusChanged()
        ioExecutor.execute {
            closeWifiInternal()
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanHost, port), 2600)
                sock.tcpNoDelay = true
                sock.keepAlive = true
                sock.soTimeout = 14000
                val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                if (activeWifiPin.isNotBlank()) {
                    writer.write("PAIR:$activeWifiPin\n")
                    writer.flush()
                }
                wifiSocket = sock
                wifiWriter = writer
                wifiStatus = "Connected ($cleanHost:$port)"
                lastPingSentAtMs = System.currentTimeMillis()
                try {
                    writer.write("PING\n")
                    writer.flush()
                } catch (_: Exception) {}
                startHeartbeatLoop()
                startWifiReadLoop(sock, ctx?.applicationContext)
            } catch (e: Exception) {
                closeWifiInternal()
                wifiStatus = "Failed: ${e.message ?: "Check TV IP, Port & PIN"}"
            }
            notifyStatusChanged()
        }
    }

    fun disconnectWifi() {
        AndroidTvRemoteV2.disconnect()
        ioExecutor.execute {
            closeWifiInternal()
            wifiAuthFailed = false
            wifiStatus = "Disconnected"
            notifyStatusChanged()
        }
    }

    private fun startHeartbeatLoop() {
        heartbeatTask?.cancel(false)
        heartbeatTask = heartbeatScheduler.scheduleAtFixedRate({
            val sock = wifiSocket
            val writer = wifiWriter
            if (sock == null || writer == null || sock.isClosed) {
                heartbeatTask?.cancel(false)
                return@scheduleAtFixedRate
            }
            try {
                lastPingSentAtMs = System.currentTimeMillis()
                synchronized(writer) {
                    writer.write("PING\n")
                    writer.flush()
                }
            } catch (_: Exception) {
                closeWifiInternal()
                wifiStatus = "Connection lost (timeout)"
                notifyStatusChanged()
            }
        }, 4500L, 4500L, TimeUnit.MILLISECONDS)
    }

    private fun closeWifiInternal() {
        heartbeatTask?.cancel(false)
        heartbeatTask = null
        try { wifiWriter?.close() } catch (_: Exception) {}
        try { wifiSocket?.close() } catch (_: Exception) {}
        wifiWriter = null
        wifiSocket = null
        wifiPingMs = -1L
        connectedTvName = ""
        connectedTvPackage = ""
        tvInstalledApps = emptyList()
    }

    private fun startWifiReadLoop(sock: Socket, appCtx: Context?) {
        readPool.execute {
            try {
                BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8)).forEachLine { line ->
                    when {
                        line.startsWith("HELLO:") -> {
                            val parts = line.split(":", limit = 3)
                            connectedTvName = parts.getOrNull(1)?.trim().orEmpty()
                            connectedTvPackage = parts.getOrNull(2)?.trim().orEmpty()
                            if (appCtx != null && activeWifiHost.isNotBlank()) {
                                RemotePrefs(appCtx).rememberWifiTv(
                                    connectedTvName.ifBlank { activeWifiHost },
                                    activeWifiHost,
                                    activeWifiPort,
                                    activeWifiPin
                                )
                            }
                            wifiStatus = "Connected (${connectedTvName.ifBlank { activeWifiHost }})"
                            notifyStatusChanged()
                        }
                        line == "AUTH_OK" -> {
                            wifiAuthFailed = false
                            wifiStatus = "Paired (${connectedTvName.ifBlank { activeWifiHost }})"
                            if (appCtx != null && activeWifiHost.isNotBlank()) {
                                RemotePrefs(appCtx).rememberWifiTv(
                                    connectedTvName.ifBlank { activeWifiHost },
                                    activeWifiHost,
                                    activeWifiPort,
                                    activeWifiPin
                                )
                            }
                            notifyStatusChanged()
                        }
                        line == "AUTH_FAIL" -> {
                            wifiAuthFailed = true
                            wifiStatus = "Wrong PIN • Check PIN shown on TV"
                            notifyStatusChanged()
                        }
                        line == "PONG" -> {
                            if (lastPingSentAtMs > 0L) {
                                wifiPingMs = (System.currentTimeMillis() - lastPingSentAtMs).coerceAtLeast(1L)
                                notifyStatusChanged()
                            }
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
                if (wifiSocket === sock) {
                    closeWifiInternal()
                    if (!wifiAuthFailed) {
                        wifiStatus = "Disconnected"
                    }
                    notifyStatusChanged()
                }
            }
        }
    }

    fun requestWifiAppList(prefs: RemotePrefs) {
        if (AndroidTvRemoteV2.isConnected() || isNativeAtvPort(prefs.wifiPort)) return
        sendWifiRaw(prefs, "LIST_APPS\n")
    }

    fun sendWifiLaunchApp(prefs: RemotePrefs, appPackage: String, label: String) {
        if (appPackage.isBlank()) return
        if (AndroidTvRemoteV2.isConnected()) {
            AndroidTvRemoteV2.sendAppLink(appPackage)
            return
        }
        sendWifiRaw(prefs, "APP:${appPackage.trim()}\n")
    }

    fun sendWifiCursor(prefs: RemotePrefs, dx: Int, dy: Int, click: Boolean, rightClick: Boolean = false, scroll: Int = 0) {
        if (AndroidTvRemoteV2.isConnected() || isNativeAtvPort(prefs.wifiPort)) {
            val code = when {
                rightClick -> KeyEvent.KEYCODE_BACK
                click -> KeyEvent.KEYCODE_DPAD_CENTER
                scroll != 0 -> if (scroll > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                kotlin.math.abs(dx) < 24 && kotlin.math.abs(dy) < 24 -> return
                kotlin.math.abs(dx) > kotlin.math.abs(dy) ->
                    if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                else -> if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
            }
            AndroidTvRemoteV2.sendKey(code, false)
            return
        }
        val line = when {
            rightClick -> "MOUSE:RCLICK\n"
            click -> "MOUSE:CLICK\n"
            scroll != 0 -> "MOUSE:SCROLL:$scroll\n"
            else -> "MOUSE:$dx:$dy\n"
        }
        sendWifiRaw(prefs, line)
    }

    fun sendWifiCommand(prefs: RemotePrefs, keyCode: Int, longPress: Boolean = false, textChar: String? = null) {
        if (AndroidTvRemoteV2.isConnected() || isNativeAtvPort(prefs.wifiPort)) {
            val resolved = if (keyCode != 0) keyCode else charToKeyCode(textChar.orEmpty())
            if (resolved != 0) {
                AndroidTvRemoteV2.sendKey(resolved, longPress)
            }
            return
        }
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
                    activeWifiHost = host
                    activeWifiPort = prefs.wifiPort
                    activeWifiPin = prefs.wifiPairCode
                    val sock = Socket()
                    sock.connect(InetSocketAddress(host, prefs.wifiPort), 1900)
                    sock.tcpNoDelay = true
                    sock.keepAlive = true
                    sock.soTimeout = 14000
                    val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    if (prefs.wifiPairCode.isNotBlank()) {
                        writer.write("PAIR:${prefs.wifiPairCode}\n")
                        writer.flush()
                    }
                    wifiSocket = sock
                    wifiWriter = writer
                    wifiStatus = "Connected ($host:${prefs.wifiPort})"
                    startHeartbeatLoop()
                    startWifiReadLoop(sock, null)
                    notifyStatusChanged()
                }
                wifiWriter?.let { w ->
                    synchronized(w) {
                        w.write(line)
                        w.flush()
                    }
                }
            } catch (e: Exception) {
                closeWifiInternal()
                wifiStatus = "Lost connection: ${e.message ?: "Retry"}"
                notifyStatusChanged()
            }
        }
    }

    fun cancelWifiScan() {
        activeScanCancel?.set(true)
    }

    /**
     * Hybrid TV Discovery (Wi-Fi Router + Mobile Hotspot):
     *   1. Android NSD / mDNS (`_tvremote._tcp.`, `_androidtvremote2._tcp.`, `_googlecast._tcp.`)
     *   2. Direct ARP cache clients (instant Hotspot client detection)
     *   3. Bounded multi-threaded TCP scan including Bridge port 7079, Android TV 6466/6467, Cast 8008/8009, ADB 5555
     */
    fun scanLocalTvNetwork(
        ctx: Context,
        onDeviceFound: (DiscoveredTv) -> Unit,
        onScanFinished: (Int) -> Unit
    ) {
        activeScanCancel?.set(true)
        val cancelled = AtomicBoolean(false)
        activeScanCancel = cancelled

        val appCtx = ctx.applicationContext
        val seen = ConcurrentHashMap<String, DiscoveredTv>()
        val emittedCount = java.util.concurrent.atomic.AtomicInteger(0)

        fun emit(tv: DiscoveredTv) {
            if (cancelled.get()) return
            val existing = seen.putIfAbsent(tv.uniqueKey, tv)
            if (existing == null) {
                emittedCount.incrementAndGet()
                mainHandler.post { if (!cancelled.get()) onDeviceFound(tv) }
            } else if (existing.name == existing.host && tv.name != tv.host) {
                seen[tv.uniqueKey] = tv
            }
        }

        Thread {
            val nsd = appCtx.getSystemService(Context.NSD_SERVICE) as? NsdManager
            val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val mLock = try {
                wm?.createMulticastLock("tvremote_mdns_lock")?.apply {
                    setReferenceCounted(false)
                    acquire()
                }
            } catch (_: Exception) {
                null
            }

            val listeners = mutableListOf<NsdManager.DiscoveryListener>()
            val serviceTypes = listOf(
                SERVICE_TYPE_BRIDGE to DiscoveredKind.BRIDGE,
                SERVICE_TYPE_ATV_REMOTE to DiscoveredKind.NATIVE_ATV,
                SERVICE_TYPE_CAST to DiscoveredKind.CAST
            )

            if (nsd != null) {
                serviceTypes.forEach { (type, kind) ->
                    val listener = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(regType: String?) {}
                        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                            if (cancelled.get()) return
                            try {
                                nsd.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(info: NsdServiceInfo?, errorCode: Int) {}
                                    override fun onServiceResolved(info: NsdServiceInfo) {
                                        val host = info.host?.hostAddress ?: return
                                        val port = info.port
                                        val rawName = info.serviceName ?: host
                                        emit(DiscoveredTv(rawName, host, port, kind, "mDNS"))
                                    }
                                })
                            } catch (_: Exception) {}
                        }
                        override fun onServiceLost(serviceInfo: NsdServiceInfo?) {}
                        override fun onDiscoveryStopped(serviceType: String?) {}
                        override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                        override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
                    }
                    try {
                        nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                        listeners.add(listener)
                    } catch (_: Exception) {}
                }
            }

            // Collect ARP table entries (direct Hotspot clients) + active IPv4 subnet prefixes
            val targetHosts = linkedSetOf<String>()
            RemotePrefs(appCtx).getSavedWifiTvs().forEach { saved ->
                if (saved.host.isNotBlank()) targetHosts.add(saved.host.trim())
            }
            if (activeWifiHost.isNotBlank()) targetHosts.add(activeWifiHost.trim())
            targetHosts.add("10.67.130.1")
            targetHosts.add("192.168.43.1")
            try {
                val arp = File("/proc/net/arp")
                if (arp.exists() && arp.canRead()) {
                    arp.forEachLine { line ->
                        val parts = line.trim().split(Regex("\\s+"))
                        if (parts.size >= 4 && parts[0] != "IP" && parts[0].contains(".")) {
                            val ip = parts[0]
                            val mac = parts[3]
                            if (mac != "00:00:00:00:00:00" && !ip.startsWith("0.")) {
                                targetHosts.add(ip)
                            }
                        }
                    }
                }
            } catch (_: Exception) {}

            val prefixes = linkedSetOf<String>()
            val ownIps = mutableSetOf<String>()
            try {
                NetworkInterface.getNetworkInterfaces()?.toList().orEmpty().forEach { iface ->
                    if (iface.isUp && !iface.isLoopback) {
                        iface.inetAddresses.toList().forEach { addr ->
                            if (!addr.isLoopbackAddress && addr is Inet4Address) {
                                val ip = addr.hostAddress ?: ""
                                ownIps.add(ip)
                                val lastDot = ip.lastIndexOf('.')
                                if (lastDot > 0) {
                                    val prefix = ip.substring(0, lastDot + 1)
                                    prefixes.add(prefix)
                                    targetHosts.add("${prefix}1")
                                    for (i in 2..15) targetHosts.add("$prefix$i")
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {}

            try {
                @Suppress("DEPRECATION")
                val ipInt = wm?.connectionInfo?.ipAddress ?: 0
                if (ipInt != 0) {
                    val wifiIp = String.format(
                        "%d.%d.%d.%d",
                        ipInt and 0xff,
                        ipInt shr 8 and 0xff,
                        ipInt shr 16 and 0xff,
                        ipInt shr 24 and 0xff
                    )
                    ownIps.add(wifiIp)
                    prefixes.add(wifiIp.substringBeforeLast('.') + ".")
                }
            } catch (_: Exception) {}

            if (prefixes.isEmpty()) {
                prefixes.add("192.168.43.")
                prefixes.add("192.168.1.")
                prefixes.add("192.168.0.")
            } else {
                // Always include common Android hotspot prefix if not already scanning it
                prefixes.add("192.168.43.")
            }

            // Always scan our own Bridge default port (7079) first!
            val commonPorts = intArrayOf(
                RemotePrefs.DEFAULT_WIFI_PORT, // 7079 - TvRemoteBridge v2!
                6466,                          // Android TV Remote v2 TLS
                6467,                          // Android TV Remote v2 Pairing
                6464,                          // Legacy / custom bridge
                8008,                          // Cast HTTP
                8009,                          // Cast TLS
                5555                           // ADB over TCP
            )

            val deadlineMs = System.currentTimeMillis() + 3600L
            val scanPool = Executors.newFixedThreadPool(28)

            fun probeHost(host: String, timeoutMs: Int) {
                if (cancelled.get() || System.currentTimeMillis() > deadlineMs) return
                for (port in commonPorts) {
                    if (cancelled.get() || System.currentTimeMillis() > deadlineMs) return
                    try {
                        Socket().use { sock ->
                            sock.connect(InetSocketAddress(host, port), timeoutMs)
                            if (!sock.isConnected) return@use
                            val (label, kind) = when (port) {
                                RemotePrefs.DEFAULT_WIFI_PORT, 6464 -> {
                                    val helloName = tryProbeBridgeHello(sock)
                                    (helloName ?: host) to DiscoveredKind.BRIDGE
                                }
                                6466, 6467 -> "Android TV ($host)" to DiscoveredKind.NATIVE_ATV
                                8008, 8009 -> "Smart TV / Cast ($host)" to DiscoveredKind.CAST
                                5555 -> "TV ADB ($host)" to DiscoveredKind.ADB
                                else -> host to DiscoveredKind.BRIDGE
                            }
                            emit(DiscoveredTv(label, host, port, kind, "LAN"))
                            return
                        }
                    } catch (_: Exception) {}
                }
            }

            // Priority 1: Direct ARP hotspot clients
            targetHosts.filter { it !in ownIps }.forEach { host ->
                scanPool.submit { probeHost(host, 240) }
            }

            // Priority 2: Active Wi-Fi & Hotspot subnets
            prefixes.forEach { prefix ->
                for (i in 1 until 255) {
                    val host = "$prefix$i"
                    if (host in ownIps || host in targetHosts) continue
                    scanPool.submit { probeHost(host, 150) }
                }
            }

            // Wait cleanly until the single hard deadline
            while (!cancelled.get() && System.currentTimeMillis() < deadlineMs) {
                try { Thread.sleep(120L) } catch (_: InterruptedException) { break }
            }

            scanPool.shutdownNow()
            listeners.forEach { l ->
                try { nsd?.stopServiceDiscovery(l) } catch (_: Exception) {}
            }
            try { if (mLock?.isHeld == true) mLock.release() } catch (_: Exception) {}

            mainHandler.post {
                if (!cancelled.get()) {
                    onScanFinished(emittedCount.get())
                }
            }
        }.start()
    }

    private fun tryProbeBridgeHello(sock: Socket): String? {
        return try {
            sock.soTimeout = 220
            val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
            val firstLine = reader.readLine() ?: return null
            if (firstLine.startsWith("HELLO:")) {
                firstLine.split(":", limit = 3).getOrNull(1)?.trim()?.ifBlank { null }
            } else null
        } catch (_: Exception) {
            null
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

    const val TV_BRIDGE_CODE_SNIPPET = """// TvRemoteBridge.kt v2 — Auto-Discovery (mDNS), Port 7079, PIN Auth, Heartbeat, TV Apps & Cursor
// NOTE: Universal TV (Bluetooth HID) mode needs ZERO code on the TV!
//
// Drop into your Android TV App:
// Call TvRemoteBridge.attach(this) { info -> /* show info.ip, info.wifiPort, info.pairCode */ }
// Call TvRemoteBridge.detach(this) inside onDestroy().

package your.tv.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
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
import kotlin.math.abs

data class PairingInfo(
    val ip: String,
    val wifiPort: Int,
    val pairCode: String
)

object TvRemoteBridge {
    private const val ACTION_REMOTE = "shree.tvremote.ACTION_REMOTE_KEY"
    private const val LEGACY_ACTION_REMOTE = "shree.remote.sim.ACTION_REMOTE_KEY"
    private const val DEFAULT_PORT = 7079
    private const val SERVICE_TYPE = "_tvremote._tcp."
    private var receiver: BroadcastReceiver? = null
    private var focusListener: ViewTreeObserver.OnGlobalFocusChangeListener? = null
    private var nsdManager: NsdManager? = null
    private var nsdRegListener: NsdManager.RegistrationListener? = null
    private var serverSocket: ServerSocket? = null
    @Volatile private var running = false
    @Volatile private var lastTextFocus = false
    private val pool = Executors.newCachedThreadPool()
    private val clientWriters = CopyOnWriteArrayList<BufferedWriter>()

    @Volatile var activePairCode: String = ""
        private set
    @Volatile var activeWifiPort: Int = DEFAULT_PORT
        private set

    fun attach(activity: Activity, onPairingReady: ((PairingInfo) -> Unit)? = null) {
        running = true
        val pin = (1000..9999).random().toString()
        activePairCode = pin

        // 1. Local Broadcast (Mobile Test)
        val rec = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                val code = intent?.getIntExtra("key_code", 0) ?: 0
                val longPress = intent?.getBooleanExtra("long_press", false) ?: false
                val ch = intent?.getStringExtra("text_char")
                dispatchToActivity(activity, code, longPress, ch)
            }
        }
        receiver = rec
        val filter = IntentFilter(ACTION_REMOTE).apply { addAction(LEGACY_ACTION_REMOTE) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            activity.registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
        } else {
            activity.registerReceiver(rec, filter)
        }

        // Watch text input focus so remote auto-opens QWERTY
        val fl = ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
            val isText = newFocus is EditText || (newFocus?.onCheckIsTextEditor() == true)
            if (isText != lastTextFocus) {
                lastTextFocus = isText
                broadcastToClients(if (isText) "FOCUS:TEXT_ON\n" else "FOCUS:TEXT_OFF\n")
            }
        }
        focusListener = fl
        activity.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(fl)

        // 2. Fixed Port 7079 TCP Server + mDNS Auto-Discovery Broadcast
        pool.execute {
            try {
                val server = try { ServerSocket(DEFAULT_PORT) } catch (_: Exception) { ServerSocket(0) }
                serverSocket = server
                activeWifiPort = server.localPort
                val ip = getLocalIpv4()
                registerNsdService(activity, Build.MODEL, activeWifiPort)
                activity.runOnUiThread {
                    onPairingReady?.invoke(PairingInfo(ip, activeWifiPort, pin))
                }
                while (running) {
                    val client = server.accept()
                    client.tcpNoDelay = true
                    pool.execute { handleClient(activity, client.getInputStream(), client.getOutputStream()) }
                }
            } catch (_: Exception) {}
        }
    }

    fun detach(activity: Activity) {
        running = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        unregisterNsdService()
        receiver?.let { try { activity.unregisterReceiver(it) } catch (_: Exception) {} }
        receiver = null
        focusListener?.let {
            try { activity.window.decorView.viewTreeObserver.removeOnGlobalFocusChangeListener(it) } catch (_: Exception) {}
        }
        focusListener = null
        clientWriters.clear()
    }

    private fun registerNsdService(ctx: Context, tvName: String, port: Int) {
        try {
            val mgr = ctx.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
            nsdManager = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "TV-${'$'}tvName"
                serviceType = SERVICE_TYPE
                setPort(port)
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(serviceInfo: NsdServiceInfo?) {}
                override fun onRegistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
                override fun onServiceUnregistered(serviceInfo: NsdServiceInfo?) {}
                override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) {}
            }
            nsdRegListener = l
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {}
    }

    private fun unregisterNsdService() {
        val l = nsdRegListener ?: return
        try { nsdManager?.unregisterService(l) } catch (_: Exception) {}
        nsdRegListener = null
    }

    private fun handleClient(activity: Activity, input: InputStream, output: OutputStream) {
        val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
        clientWriters.add(writer)
        try {
            synchronized(writer) {
                writer.write("HELLO:" + Build.MODEL + ":" + activity.packageName + "\n")
                if (lastTextFocus) writer.write("FOCUS:TEXT_ON\n")
                writer.flush()
            }

            var authorized = activePairCode.isEmpty()
            BufferedReader(InputStreamReader(input, Charsets.UTF_8)).forEachLine { line ->
                if (line == "PING") {
                    synchronized(writer) {
                        writer.write("PONG\n")
                        writer.flush()
                    }
                    return@forEachLine
                }
                if (line.startsWith("PAIR:")) {
                    authorized = line.removePrefix("PAIR:").trim() == activePairCode
                    synchronized(writer) {
                        writer.write(if (authorized) "AUTH_OK\n" else "AUTH_FAIL\n")
                        writer.flush()
                    }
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
                            synchronized(writer) {
                                writer.write("APPS:${'$'}encoded\n")
                                writer.flush()
                            }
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
                    // NOTE: Android apps cannot draw a system-wide mouse arrow via dispatchKeyEvent.
                    // For a true TV mouse pointer, use Universal BT HID (Report ID 3).
                    // Here we accumulate dx/dy into clean D-Pad focus steps so Wi-Fi never spams keys.
                    val payload = line.removePrefix("MOUSE:").trim()
                    activity.runOnUiThread {
                        val code = when {
                            payload == "CLICK" -> KeyEvent.KEYCODE_DPAD_CENTER
                            payload == "RCLICK" -> KeyEvent.KEYCODE_BACK
                            payload.startsWith("SCROLL:") -> {
                                val s = payload.removePrefix("SCROLL:").toIntOrNull() ?: 0
                                if (s > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            }
                            else -> {
                                val parts = payload.split(":")
                                val dx = parts.getOrNull(0)?.toIntOrNull() ?: 0
                                val dy = parts.getOrNull(1)?.toIntOrNull() ?: 0
                                if (abs(dx) < 24 && abs(dy) < 24) return@runOnUiThread
                                when {
                                    abs(dx) > abs(dy) -> if (dx > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                                    else -> if (dy > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                                }
                            }
                        }
                        val now = SystemClock.uptimeMillis()
                        activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, 0))
                        activity.dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0))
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

    private fun broadcastToClients(msg: String) {
        pool.execute {
            clientWriters.forEach { w ->
                try {
                    synchronized(w) {
                        w.write(msg)
                        w.flush()
                    }
                } catch (_: Exception) {
                    clientWriters.remove(w)
                }
            }
        }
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
