package shree.tvremote

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.view.KeyEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.concurrent.Executors
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Pure-Kotlin Android TV Remote Protocol v2 (Polo v2) client with ZERO external dependencies.
 *
 * - Port 6467: TLS mutual-auth pairing (TV shows 6-character HEX code on screen)
 * - Port 6466: TLS remote control (RemoteConfigure, RemoteSetActive, Ping/Pong, KeyInject, AppLink)
 *
 * Works directly with Android TV / Google TV over Wi-Fi Router OR Mobile Hotspot
 * with NO helper app installed on the TV and NO Bluetooth A2DP audio conflict.
 */
object AndroidTvRemoteV2 {

    const val PORT_REMOTE = 6466
    const val PORT_PAIRING = 6467

    private const val PREF_CERT_NAME = "atv_remote_v2_cert_prefs"
    private const val KEY_PRIV_B64 = "client_priv_pkcs8"
    private const val KEY_CERT_B64 = "client_cert_der"
    private const val KEY_PAIRED_HOSTS = "paired_hosts_set"

    private const val FEATURE_MASK = 622 // KEY | POWER | VOLUME | APP_LINK | IME

    // PairingMessage status & enum values
    private const val PAIRING_STATUS_OK = 200
    private const val ENCODING_TYPE_HEX = 3
    private const val ROLE_TYPE_INPUT = 1

    // RemoteKeyInject Direction
    private const val DIR_START_LONG = 1
    private const val DIR_END_LONG = 2
    private const val DIR_SHORT = 3

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExec = Executors.newSingleThreadExecutor()
    private val readExec = Executors.newCachedThreadPool()

    @Volatile
    var status: String = "Disconnected"
        private set

    @Volatile
    var isPairingActive: Boolean = false
        private set

    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    var connectedHost: String = ""
        private set

    @Volatile
    var pingMs: Long = -1L
        private set

    @Volatile
    private var pairingSocket: SSLSocket? = null

    @Volatile
    private var pairingOut: OutputStream? = null

    @Volatile
    private var pairingServerCert: X509Certificate? = null

    @Volatile
    private var pairingClientCert: X509Certificate? = null

    @Volatile
    private var pairingHost: String = ""

    @Volatile
    private var remoteSocket: SSLSocket? = null

    @Volatile
    private var remoteOut: OutputStream? = null

    @Volatile
    private var lastPingAtMs: Long = 0L

    private var onStateChange: (() -> Unit)? = null
    private var onTextFocus: ((Boolean) -> Unit)? = null

    fun setCallbacks(stateCb: () -> Unit, textFocusCb: (Boolean) -> Unit) {
        onStateChange = stateCb
        onTextFocus = textFocusCb
    }

    private fun notifyState() {
        mainHandler.post { onStateChange?.invoke() }
    }

    fun isConnected(): Boolean {
        val s = remoteSocket
        return s != null && s.isConnected && !s.isClosed
    }

    fun isHostPaired(ctx: Context, host: String): Boolean {
        val sp = ctx.getSharedPreferences(PREF_CERT_NAME, Context.MODE_PRIVATE)
        val set = sp.getStringSet(KEY_PAIRED_HOSTS, emptySet()).orEmpty()
        return host.trim() in set
    }

    private fun markHostPaired(ctx: Context, host: String) {
        val sp = ctx.getSharedPreferences(PREF_CERT_NAME, Context.MODE_PRIVATE)
        val next = sp.getStringSet(KEY_PAIRED_HOSTS, emptySet()).orEmpty().toMutableSet()
        next.add(host.trim())
        sp.edit().putStringSet(KEY_PAIRED_HOSTS, next).apply()
    }

    // ===================== PUBLIC PAIRING API (PORT 6467) =====================

    fun startPairing(
        ctx: Context,
        host: String,
        onPinPromptReady: () -> Unit,
        onError: (String) -> Unit
    ) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            onError("Enter TV IP address first")
            return
        }
        val appCtx = ctx.applicationContext
        lastError = ""
        status = "Opening pairing on $cleanHost:$PORT_PAIRING..."
        notifyState()

        ioExec.execute {
            closePairingInternal()
            try {
                val (privKey, clientCert) = loadOrCreateClientIdentity(appCtx)
                val capturedCert = arrayOfNulls<X509Certificate>(1)
                val sslCtx = buildSslContext(privKey, clientCert, capturedCert)

                val sock = sslCtx.socketFactory.createSocket() as SSLSocket
                sock.connect(InetSocketAddress(cleanHost, PORT_PAIRING), 4000)
                sock.soTimeout = 15000
                sock.tcpNoDelay = true
                sock.startHandshake()

                val serverCert = capturedCert[0]
                    ?: (sock.session.peerCertificates.firstOrNull() as? X509Certificate)
                    ?: throw IllegalStateException("TV did not provide TLS certificate")

                val out = sock.outputStream
                val inp = sock.inputStream

                pairingSocket = sock
                pairingOut = out
                pairingServerCert = serverCert
                pairingClientCert = clientCert
                pairingHost = cleanHost
                isPairingActive = true

                // 1. Send PairingRequest
                val reqPayload = Proto.msg(
                    Proto.fieldVarint(1, 2), // protocol_version = 2
                    Proto.fieldVarint(2, PAIRING_STATUS_OK.toLong()),
                    Proto.fieldBytes(
                        10,
                        Proto.msg(
                            Proto.fieldString(1, "TV Remote"),
                            Proto.fieldString(2, "androidtv-remote")
                        )
                    )
                )
                sendFrame(out, reqPayload)
                val ack1 = readFrame(inp)
                if (!hasField(ack1, 11) && getStatusCode(ack1) != PAIRING_STATUS_OK) {
                    throw IllegalStateException("TV rejected PairingRequest")
                }

                // 2. Send PairingOption (HEX, length 6, INPUT role)
                val hexEncoding = Proto.msg(
                    Proto.fieldVarint(1, ENCODING_TYPE_HEX.toLong()),
                    Proto.fieldVarint(2, 6)
                )
                val optPayload = Proto.msg(
                    Proto.fieldVarint(1, 2),
                    Proto.fieldVarint(2, PAIRING_STATUS_OK.toLong()),
                    Proto.fieldBytes(
                        20,
                        Proto.msg(
                            Proto.fieldBytes(1, hexEncoding), // input_encodings
                            Proto.fieldVarint(3, ROLE_TYPE_INPUT.toLong()) // preferred_role
                        )
                    )
                )
                sendFrame(out, optPayload)
                val tvOpt = readFrame(inp)
                if (getStatusCode(tvOpt) != PAIRING_STATUS_OK) {
                    throw IllegalStateException("TV rejected PairingOption")
                }

                // 3. Send PairingConfiguration
                val cfgPayload = Proto.msg(
                    Proto.fieldVarint(1, 2),
                    Proto.fieldVarint(2, PAIRING_STATUS_OK.toLong()),
                    Proto.fieldBytes(
                        30,
                        Proto.msg(
                            Proto.fieldBytes(1, hexEncoding),
                            Proto.fieldVarint(2, ROLE_TYPE_INPUT.toLong())
                        )
                    )
                )
                sendFrame(out, cfgPayload)
                val cfgAck = readFrame(inp)
                if (getStatusCode(cfgAck) != PAIRING_STATUS_OK) {
                    throw IllegalStateException("TV rejected PairingConfiguration")
                }

                // TV is now displaying the 6-char HEX code on screen!
                sock.soTimeout = 90000
                status = "Enter 6-char PIN shown on TV"
                notifyState()
                mainHandler.post { onPinPromptReady() }
            } catch (e: Exception) {
                closePairingInternal()
                val msg = e.message ?: "Pairing failed"
                lastError = msg
                status = "Pairing failed: $msg"
                notifyState()
                mainHandler.post { onError(msg) }
            }
        }
    }

    fun submitPairingCode(
        ctx: Context,
        rawCode: String,
        onPairedAndConnected: () -> Unit,
        onError: (String) -> Unit
    ) {
        val code = rawCode.trim().uppercase().replace(" ", "").replace("-", "")
        if (code.length != 6 || !code.all { it in '0'..'9' || it in 'A'..'F' }) {
            onError("Enter the exact 6-character HEX code from your TV (0-9, A-F)")
            return
        }
        val appCtx = ctx.applicationContext
        ioExec.execute {
            val sock = pairingSocket
            val out = pairingOut
            val sCert = pairingServerCert
            val cCert = pairingClientCert
            val host = pairingHost
            if (sock == null || out == null || sCert == null || cCert == null || sock.isClosed) {
                val msg = "Pairing session expired. Tap Pair again."
                lastError = msg
                status = msg
                notifyState()
                mainHandler.post { onError(msg) }
                return@execute
            }
            try {
                val clientPub = cCert.publicKey as RSAPublicKey
                val serverPub = sCert.publicKey as RSAPublicKey
                val b0 = code.substring(0, 2).toInt(16).toByte()
                val b1 = code.substring(2, 4).toInt(16).toByte()
                val b2 = code.substring(4, 6).toInt(16).toByte()

                val md = MessageDigest.getInstance("SHA-256")
                md.update(stripLeadingZero(clientPub.modulus.toByteArray()))
                md.update(stripLeadingZero(clientPub.publicExponent.toByteArray()))
                md.update(stripLeadingZero(serverPub.modulus.toByteArray()))
                md.update(stripLeadingZero(serverPub.publicExponent.toByteArray()))
                md.update(b1)
                md.update(b2)
                val digest = md.digest()

                if (digest[0] != b0) {
                    throw IllegalStateException("Wrong PIN code (check characters on TV)")
                }

                val secretPayload = Proto.msg(
                    Proto.fieldVarint(1, 2),
                    Proto.fieldVarint(2, PAIRING_STATUS_OK.toLong()),
                    Proto.fieldBytes(40, Proto.msg(Proto.fieldBytes(1, digest)))
                )
                sendFrame(out, secretPayload)

                val secretAck = readFrame(sock.inputStream)
                if (!hasField(secretAck, 41) && getStatusCode(secretAck) != PAIRING_STATUS_OK) {
                    throw IllegalStateException("TV rejected pairing secret")
                }

                markHostPaired(appCtx, host)
                closePairingInternal()
                lastError = ""
                status = "Paired with $host! Connecting remote..."
                notifyState()

                // Auto-connect control channel on port 6466 after giving the TV a moment to persist the cert
                try { Thread.sleep(350L) } catch (_: InterruptedException) {}
                connectRemoteInternal(appCtx, host, PORT_REMOTE)
                mainHandler.post { onPairedAndConnected() }
            } catch (e: Exception) {
                val msg = e.message ?: "Pairing error"
                lastError = msg
                status = "Pairing failed: $msg"
                closePairingInternal()
                notifyState()
                mainHandler.post { onError(msg) }
            }
        }
    }

    fun cancelPairing() {
        val sock = pairingSocket
        closePairingInternal()
        if (sock != null) {
            Thread { try { sock.close() } catch (_: Exception) {} }.start()
        }
        if (!isConnected()) {
            status = "Pairing cancelled"
            notifyState()
        }
    }

    private fun closePairingInternal() {
        isPairingActive = false
        try { pairingSocket?.close() } catch (_: Exception) {}
        pairingSocket = null
        pairingOut = null
        pairingServerCert = null
        pairingClientCert = null
    }

    // ===================== PUBLIC REMOTE API (PORT 6466) =====================

    fun connect(ctx: Context, host: String, port: Int = PORT_REMOTE) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            status = "Enter TV IP or tap Auto Scan"
            notifyState()
            return
        }
        val appCtx = ctx.applicationContext
        lastError = ""
        status = "Connecting Native TV ($cleanHost:$PORT_REMOTE)..."
        notifyState()
        ioExec.execute {
            connectRemoteInternal(appCtx, cleanHost, PORT_REMOTE)
        }
    }

    private fun connectRemoteInternal(appCtx: Context, host: String, port: Int) {
        closeRemoteInternal()
        try {
            val (privKey, clientCert) = loadOrCreateClientIdentity(appCtx)
            val sslCtx = buildSslContext(privKey, clientCert, null)
            val sock = sslCtx.socketFactory.createSocket() as SSLSocket
            sock.connect(InetSocketAddress(host, port), 3500)
            sock.soTimeout = 0 // Long-lived session; TV drives Ping
            sock.tcpNoDelay = true
            sock.keepAlive = true
            sock.startHandshake()

            val out = sock.outputStream
            remoteSocket = sock
            remoteOut = out
            connectedHost = host
            lastError = ""
            status = "Connected (Android TV $host)"
            notifyState()

            startReadLoop(appCtx, sock, out)
        } catch (e: Exception) {
            closeRemoteInternal()
            val msg = e.message ?: "TLS connection failed"
            lastError = msg
            status = if (msg.contains("certificate", ignoreCase = true) || msg.contains("handshake", ignoreCase = true) || msg.contains("reset", ignoreCase = true)) {
                "Not paired yet • Tap 'Pair Native TV' for 6-char PIN"
            } else {
                "Connect failed: $msg"
            }
            notifyState()
        }
    }

    private fun startReadLoop(appCtx: Context, sock: SSLSocket, out: OutputStream) {
        readExec.execute {
            try {
                val inp = sock.inputStream
                while (remoteSocket === sock && !sock.isClosed) {
                    val frame = readFrame(inp)
                    val fields = Proto.parseTopLevel(frame)

                    // 1. TV sent RemoteConfigure -> reply with ours
                    if (fields.containsKey(1)) {
                        val deviceInfo = Proto.msg(
                            Proto.fieldString(1, "TV Remote"),
                            Proto.fieldString(2, "Android"),
                            Proto.fieldVarint(3, 1),
                            Proto.fieldString(4, "1"),
                            Proto.fieldString(5, "shree.tvremote"),
                            Proto.fieldString(6, "2.0")
                        )
                        val cfg = Proto.msg(
                            Proto.fieldBytes(
                                1,
                                Proto.msg(
                                    Proto.fieldVarint(1, FEATURE_MASK.toLong()),
                                    Proto.fieldBytes(2, deviceInfo)
                                )
                            )
                        )
                        sendFrame(out, cfg)
                    }

                    // 2. TV sent RemoteSetActive -> confirm active
                    if (fields.containsKey(2)) {
                        val active = Proto.msg(
                            Proto.fieldBytes(
                                2,
                                Proto.msg(Proto.fieldVarint(1, FEATURE_MASK.toLong()))
                            )
                        )
                        sendFrame(out, active)
                        markHostPaired(appCtx, connectedHost)
                        status = "Connected (Android TV $connectedHost)"
                        notifyState()
                    }

                    // 3. TV sent RemotePingRequest (field 8) -> answer with RemotePingResponse (field 9)
                    fields[8]?.firstOrNull()?.let { pingBody ->
                        val val1 = Proto.parseFirstVarint(pingBody, 1) ?: 0L
                        val now = System.currentTimeMillis()
                        if (lastPingAtMs > 0L) {
                            pingMs = (now - lastPingAtMs).coerceAtLeast(1L).coerceAtMost(999L)
                        }
                        lastPingAtMs = now
                        val pong = Proto.msg(
                            Proto.fieldBytes(9, Proto.msg(Proto.fieldVarint(1, val1)))
                        )
                        sendFrame(out, pong)
                    }

                    // 4. TV IME keyboard show request (field 22)
                    if (fields.containsKey(22)) {
                        mainHandler.post { onTextFocus?.invoke(true) }
                    }
                }
            } catch (_: Exception) {
            } finally {
                if (remoteSocket === sock) {
                    closeRemoteInternal()
                    if (lastError.isEmpty()) status = "Disconnected"
                    notifyState()
                }
            }
        }
    }

    fun disconnect() {
        ioExec.execute {
            lastError = ""
            closeRemoteInternal()
            status = "Disconnected"
            notifyState()
        }
    }

    private fun closeRemoteInternal() {
        try { remoteSocket?.close() } catch (_: Exception) {}
        remoteSocket = null
        remoteOut = null
        connectedHost = ""
        pingMs = -1L
        lastPingAtMs = 0L
    }

    fun sendKey(keyCode: Int, longPress: Boolean = false): Boolean {
        val out = remoteOut ?: return false
        if (remoteSocket?.isClosed == true) return false
        val code = if (keyCode <= 0) KeyEvent.KEYCODE_DPAD_CENTER else keyCode
        ioExec.execute {
            try {
                if (longPress) {
                    val startMsg = Proto.msg(
                        Proto.fieldBytes(
                            10,
                            Proto.msg(
                                Proto.fieldVarint(1, code.toLong()),
                                Proto.fieldVarint(2, DIR_START_LONG.toLong())
                            )
                        )
                    )
                    val endMsg = Proto.msg(
                        Proto.fieldBytes(
                            10,
                            Proto.msg(
                                Proto.fieldVarint(1, code.toLong()),
                                Proto.fieldVarint(2, DIR_END_LONG.toLong())
                            )
                        )
                    )
                    sendFrame(out, startMsg)
                    Thread.sleep(450L)
                    sendFrame(out, endMsg)
                } else {
                    val shortMsg = Proto.msg(
                        Proto.fieldBytes(
                            10,
                            Proto.msg(
                                Proto.fieldVarint(1, code.toLong()),
                                Proto.fieldVarint(2, DIR_SHORT.toLong())
                            )
                        )
                    )
                    sendFrame(out, shortMsg)
                }
            } catch (e: Exception) {
                closeRemoteInternal()
                lastError = e.message ?: "Send failed"
                status = "Lost connection: $lastError"
                notifyState()
            }
        }
        return true
    }

    fun packageToAppLink(appPackageOrUrl: String): String {
        val trimmed = appPackageOrUrl.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://") || trimmed.startsWith("intent:") || trimmed.contains("://")) {
            return trimmed
        }
        val lower = trimmed.lowercase()
        return when {
            lower.contains("youtube") || lower == "com.teamsmart.videomanager.tv" ->
                "https://www.youtube.com"
            lower.contains("netflix") ->
                "https://www.netflix.com/title"
            lower.contains("prime") || lower.contains("amazonvideo") || lower.contains("avod") ->
                "https://app.primevideo.com"
            lower.contains("hotstar") || lower.contains("disneyplus") ->
                "https://www.hotstar.com"
            lower.contains("jiocinema") || lower == "com.jio.media.ondemand" ->
                "https://www.jiocinema.com"
            lower.contains("aha") || lower == "ahaflix.tv" ->
                "https://www.aha.video"
            lower.contains("zee5") || lower.contains("graymatrix") ->
                "https://www.zee5.com"
            lower.contains("sonyliv") ->
                "https://www.sonyliv.com"
            lower.contains("sunnxt") ->
                "https://www.sunnxt.net"
            lower.contains("spotify") ->
                "spotify://"
            lower.contains("vending") || lower.contains("playstore") ->
                "https://play.google.com/store/apps"
            lower.contains("appletv") ->
                "https://tv.apple.com"
            lower.contains("mxplayer") || lower.contains("mxtech") ->
                "https://www.mxplayer.in"
            lower.contains("vlc") || lower.contains("videolan") ->
                "vlc://"
            lower.contains("kodi") || lower.contains("xbmc") ->
                "kodi://"
            lower.contains("jioplay") || lower.contains("jiotv") ->
                "https://www.jiotv.com"
            lower.contains("airtel") || lower.contains("xstream") ->
                "https://www.airtelxstream.in"
            lower.contains("discovery") ->
                "https://www.discoveryplus.in"
            lower.contains("fancode") ->
                "https://www.fancode.com"
            lower.contains("tvbro") || lower.contains("phlox") ->
                "https://www.google.com"
            lower.contains("plex") ->
                "plex://"
            lower.contains("crunchyroll") ->
                "https://www.crunchyroll.com"
            else ->
                "intent:#Intent;package=$trimmed;action=android.intent.action.MAIN;category=android.intent.category.LEANBACK_LAUNCHER;end"
        }
    }

    fun sendAppLink(appPackageOrUrl: String): Boolean {
        val out = remoteOut ?: return false
        if (remoteSocket?.isClosed == true || appPackageOrUrl.isBlank()) return false
        val link = packageToAppLink(appPackageOrUrl)
        if (link.isEmpty()) return false
        ioExec.execute {
            try {
                val msg = Proto.msg(
                    Proto.fieldBytes(90, Proto.msg(Proto.fieldString(1, link)))
                )
                sendFrame(out, msg)
                // If it's a generic intent URI, also send a market URI as fallback after 120ms
                if (link.startsWith("intent:#Intent;package=")) {
                    val rawPkg = appPackageOrUrl.trim()
                    try { Thread.sleep(120L) } catch (_: Exception) {}
                    val marketMsg = Proto.msg(
                        Proto.fieldBytes(90, Proto.msg(Proto.fieldString(1, "market://launch?id=$rawPkg")))
                    )
                    sendFrame(out, marketMsg)
                }
            } catch (e: Exception) {
                lastError = e.message ?: "Launch failed"
            }
        }
        return true
    }

    // ===================== FRAMING & SSL HELPERS =====================

    private fun sendFrame(out: OutputStream, payload: ByteArray) {
        synchronized(out) {
            writeVarint(out, payload.size)
            out.write(payload)
            out.flush()
        }
    }

    private fun readFrame(inp: InputStream): ByteArray {
        val len = readVarint(inp)
        if (len < 0 || len > 1024 * 1024) {
            throw IllegalStateException("Invalid frame length: $len")
        }
        val buf = ByteArray(len)
        var off = 0
        while (off < len) {
            val r = inp.read(buf, off, len - off)
            if (r < 0) throw EOFException("TV closed connection")
            off += r
        }
        return buf
    }

    private fun writeVarint(out: OutputStream, value: Int) {
        var v = value
        while ((v and 0x7F.inv()) != 0) {
            out.write((v and 0x7F) or 0x80)
            v = v ushr 7
        }
        out.write(v and 0x7F)
    }

    private fun readVarint(inp: InputStream): Int {
        var result = 0
        var shift = 0
        while (shift < 32) {
            val b = inp.read()
            if (b < 0) throw EOFException("TV closed stream")
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw IllegalStateException("Malformed varint")
    }

    private fun getStatusCode(frame: ByteArray): Int {
        return Proto.parseFirstVarint(frame, 2)?.toInt() ?: 0
    }

    private fun hasField(frame: ByteArray, fieldNum: Int): Boolean {
        return Proto.parseTopLevel(frame).containsKey(fieldNum)
    }

    private fun stripLeadingZero(bytes: ByteArray): ByteArray {
        var start = 0
        while (start < bytes.size - 1 && bytes[start] == 0.toByte()) start++
        return if (start == 0) bytes else bytes.copyOfRange(start, bytes.size)
    }

    private fun buildSslContext(
        privKey: PrivateKey,
        clientCert: X509Certificate,
        capturedServerCert: Array<X509Certificate?>?
    ): SSLContext {
        val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry("atv_client", privKey, CharArray(0), arrayOf(clientCert))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(ks, CharArray(0))
        }
        val trustAll = arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                if (capturedServerCert != null && !chain.isNullOrEmpty()) {
                    capturedServerCert[0] = chain[0]
                }
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        })
        return SSLContext.getInstance("TLS").apply {
            init(kmf.keyManagers, trustAll, SecureRandom())
        }
    }

    // ===================== PURE-KOTLIN X.509 v3 CERT GENERATOR =====================

    private fun loadOrCreateClientIdentity(ctx: Context): Pair<PrivateKey, X509Certificate> {
        val sp = ctx.getSharedPreferences(PREF_CERT_NAME, Context.MODE_PRIVATE)
        val privB64 = sp.getString(KEY_PRIV_B64, null)
        val certB64 = sp.getString(KEY_CERT_B64, null)
        if (!privB64.isNullOrEmpty() && !certB64.isNullOrEmpty()) {
            try {
                val privBytes = Base64.decode(privB64, Base64.NO_WRAP)
                val certBytes = Base64.decode(certB64, Base64.NO_WRAP)
                val priv = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(privBytes))
                val cert = CertificateFactory.getInstance("X.509")
                    .generateCertificate(ByteArrayInputStream(certBytes)) as X509Certificate
                return priv to cert
            } catch (_: Exception) {
                // Regenerate if corrupted
            }
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(2048, SecureRandom())
        val kp: KeyPair = kpg.generateKeyPair()
        val certDer = generateSelfSignedX509Der(kp)
        val cert = CertificateFactory.getInstance("X.509")
            .generateCertificate(ByteArrayInputStream(certDer)) as X509Certificate
        sp.edit()
            .putString(KEY_PRIV_B64, Base64.encodeToString(kp.private.encoded, Base64.NO_WRAP))
            .putString(KEY_CERT_B64, Base64.encodeToString(certDer, Base64.NO_WRAP))
            .apply()
        return kp.private to cert
    }

    private fun generateSelfSignedX509Der(kp: KeyPair): ByteArray {
        val version = derTlv(0xA0, derTlv(0x02, byteArrayOf(0x02))) // v3
        val serialBytes = ByteArray(8).apply { SecureRandom().nextBytes(this) }
        serialBytes[0] = (serialBytes[0].toInt() and 0x7F).toByte()
        if (serialBytes[0] == 0.toByte()) serialBytes[0] = 0x01
        val serial = derTlv(0x02, serialBytes)

        // OID 1.2.840.113549.1.1.11 (sha256WithRSAEncryption) + NULL
        val sha256RsaOid = byteArrayOf(
            0x2A, 0x86.toByte(), 0x48, 0x86.toByte(), 0xF7.toByte(), 0x0D, 0x01, 0x01, 0x0B
        )
        val algId = derSeq(derTlv(0x06, sha256RsaOid), byteArrayOf(0x05, 0x00))

        // CN=TVRemote
        val cnOid = byteArrayOf(0x55, 0x04, 0x03)
        val name = derSeq(
            derTlv(0x31, derSeq(derTlv(0x06, cnOid), derTlv(0x0C, "TVRemote".toByteArray(Charsets.UTF_8))))
        )

        // Valid 2024-01-01 to 2045-12-31
        val validity = derSeq(
            derTlv(0x17, "240101000000Z".toByteArray(Charsets.US_ASCII)),
            derTlv(0x17, "451231235959Z".toByteArray(Charsets.US_ASCII))
        )

        val spki = kp.public.encoded // Already DER SubjectPublicKeyInfo
        val tbs = derSeq(version, serial, algId, name, validity, name, spki)

        val sig = Signature.getInstance("SHA256withRSA").apply {
            initSign(kp.private)
            update(tbs)
        }.sign()

        val sigBitString = derTlv(0x03, byteArrayOf(0x00) + sig)
        return derSeq(tbs, algId, sigBitString)
    }

    private fun derSeq(vararg items: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        items.forEach { out.write(it) }
        return derTlv(0x30, out.toByteArray())
    }

    private fun derTlv(tag: Int, value: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        val len = value.size
        when {
            len < 128 -> out.write(len)
            len < 256 -> {
                out.write(0x81)
                out.write(len)
            }
            len < 65536 -> {
                out.write(0x82)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
            else -> {
                out.write(0x83)
                out.write((len shr 16) and 0xFF)
                out.write((len shr 8) and 0xFF)
                out.write(len and 0xFF)
            }
        }
        out.write(value)
        return out.toByteArray()
    }

    // ===================== TINY PROTOBUF WIRE HELPER =====================

    private object Proto {
        fun msg(vararg fields: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            fields.forEach { out.write(it) }
            return out.toByteArray()
        }

        fun fieldVarint(fieldNum: Int, value: Long): ByteArray {
            val out = ByteArrayOutputStream()
            writeVarintLong(out, ((fieldNum shl 3) or 0).toLong())
            writeVarintLong(out, value)
            return out.toByteArray()
        }

        fun fieldBytes(fieldNum: Int, value: ByteArray): ByteArray {
            val out = ByteArrayOutputStream()
            writeVarintLong(out, ((fieldNum shl 3) or 2).toLong())
            writeVarintLong(out, value.size.toLong())
            out.write(value)
            return out.toByteArray()
        }

        fun fieldString(fieldNum: Int, value: String): ByteArray {
            return fieldBytes(fieldNum, value.toByteArray(Charsets.UTF_8))
        }

        private fun writeVarintLong(out: ByteArrayOutputStream, raw: Long) {
            var v = raw
            while ((v and 0x7FL.inv()) != 0L) {
                out.write(((v and 0x7FL) or 0x80L).toInt())
                v = v ushr 7
            }
            out.write((v and 0x7FL).toInt())
        }

        fun parseTopLevel(bytes: ByteArray): Map<Int, List<ByteArray>> {
            val map = linkedMapOf<Int, MutableList<ByteArray>>()
            var i = 0
            while (i < bytes.size) {
                val (tag, nextI) = readVarintFrom(bytes, i) ?: break
                i = nextI
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07L).toInt()
                when (wireType) {
                    0 -> { // varint
                        val start = i
                        val (_, after) = readVarintFrom(bytes, i) ?: break
                        map.getOrPut(fieldNum) { mutableListOf() }.add(bytes.copyOfRange(start, after))
                        i = after
                    }
                    2 -> { // length-delimited
                        val (len, afterLen) = readVarintFrom(bytes, i) ?: break
                        val end = (afterLen + len.toInt()).coerceAtMost(bytes.size)
                        map.getOrPut(fieldNum) { mutableListOf() }.add(bytes.copyOfRange(afterLen, end))
                        i = end
                    }
                    5 -> { // 32-bit
                        val end = (i + 4).coerceAtMost(bytes.size)
                        i = end
                    }
                    1 -> { // 64-bit
                        val end = (i + 8).coerceAtMost(bytes.size)
                        i = end
                    }
                    else -> break
                }
            }
            return map
        }

        fun parseFirstVarint(bytes: ByteArray, targetField: Int): Long? {
            var i = 0
            while (i < bytes.size) {
                val (tag, nextI) = readVarintFrom(bytes, i) ?: break
                i = nextI
                val fieldNum = (tag ushr 3).toInt()
                val wireType = (tag and 0x07L).toInt()
                when (wireType) {
                    0 -> {
                        val (v, after) = readVarintFrom(bytes, i) ?: break
                        if (fieldNum == targetField) return v
                        i = after
                    }
                    2 -> {
                        val (len, afterLen) = readVarintFrom(bytes, i) ?: break
                        i = (afterLen + len.toInt()).coerceAtMost(bytes.size)
                    }
                    5 -> i = (i + 4).coerceAtMost(bytes.size)
                    1 -> i = (i + 8).coerceAtMost(bytes.size)
                    else -> break
                }
            }
            return null
        }

        private fun readVarintFrom(bytes: ByteArray, start: Int): Pair<Long, Int>? {
            var res = 0L
            var shift = 0
            var i = start
            while (i < bytes.size && shift < 64) {
                val b = bytes[i].toInt() and 0xFF
                i++
                res = res or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return res to i
                shift += 7
            }
            return null
        }
    }
}
