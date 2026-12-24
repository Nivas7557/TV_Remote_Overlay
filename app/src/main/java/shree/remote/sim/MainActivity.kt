package shree.remote.sim

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: RemotePrefs
    private lateinit var readinessBannerTv: TextView

    // Top mode tabs
    private lateinit var tabBroadcastTv: TextView
    private lateinit var tabWifiTv: TextView
    private lateinit var tabBtTv: TextView
    private lateinit var tabA11yTv: TextView

    // Tab panels
    private lateinit var broadcastPanel: LinearLayout
    private lateinit var wifiPanel: LinearLayout
    private lateinit var btPanel: LinearLayout
    private lateinit var a11yPanel: LinearLayout

    // Status & config text views
    private lateinit var simToggleTv: TextView
    private lateinit var overlayStatusTv: TextView
    private lateinit var accessStatusTv: TextView
    private lateinit var targetAppTv: TextView
    private lateinit var wifiStatusTv: TextView
    private lateinit var wifiHostInput: EditText
    private lateinit var wifiPortInput: EditText
    private lateinit var wifiPairInput: EditText
    private lateinit var btDeviceTv: TextView
    private lateinit var btPairInput: EditText
    private lateinit var btStatusTv: TextView
    private lateinit var imeStatusTv: TextView
    private lateinit var focusRingTv: TextView
    private lateinit var modeValueTv: TextView
    private lateinit var qwertyDefaultTv: TextView
    private lateinit var launchTargetBtn: View

    private val transportStatusListener: () -> Unit = { refreshConnectionStatuses() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
        buildGlossySettingsUi()
    }

    override fun onResume() {
        super.onResume()
        RemoteTransportManager.addStatusListener(transportStatusListener)
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        RemoteTransportManager.removeStatusListener(transportStatusListener)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 102 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            showPairedBluetoothPicker()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun buildGlossySettingsUi() {
        val scroll = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(12, 18, 38), Color.rgb(6, 10, 22))
            )
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
        }

        root.addView(TextView(this).apply {
            text = "TV Remote Simulator"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Mobile TV App Testing + Wi-Fi & Bluetooth Android TV Remote"
            textSize = 12f
            setTextColor(Color.rgb(155, 195, 245))
            setPadding(0, dp(3), 0, dp(12))
        })

        // Top 4 Mode Tabs
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(16, 24, 50))
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(110, 120, 195, 255))
            }
        }
        tabBroadcastTv = makeTabButton("Broadcast") { selectEngineTab(RemotePrefs.ENGINE_BROADCAST) }
        tabWifiTv = makeTabButton("Wi-Fi TV") { selectEngineTab(RemotePrefs.ENGINE_WIFI) }
        tabBtTv = makeTabButton("Bluetooth") { selectEngineTab(RemotePrefs.ENGINE_BLUETOOTH) }
        tabA11yTv = makeTabButton("A11Y/IME") { selectEngineTab(RemotePrefs.ENGINE_A11Y) }

        tabBar.addView(tabBroadcastTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabWifiTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabBtTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabA11yTv, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Live Readiness Banner
        readinessBannerTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 36, 70))
                cornerRadius = dpF(14f)
                setStroke(dp(1), Color.rgb(72, 185, 255))
            }
        }
        root.addView(readinessBannerTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // --- TAB PANELS ---
        broadcastPanel = buildBroadcastPanel()
        wifiPanel = buildWifiPanel()
        btPanel = buildBluetoothPanel()
        a11yPanel = buildA11yPanel()

        root.addView(broadcastPanel)
        root.addView(wifiPanel)
        root.addView(btPanel)
        root.addView(a11yPanel)

        // --- COMMON CONTROLS ---
        simToggleTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("MASTER OVERLAY SWITCH", simToggleTv, "Also controllable from Notification Panel & Quick Tile") {
            prefs.isSimulatorEnabled = !prefs.isSimulatorEnabled
            refreshStatus()
        })

        overlayStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("PERMISSION 1: DISPLAY OVER OTHER APPS", overlayStatusTv, "Required to float the remote overlay above apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        accessStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("PERMISSION 2: ACCESSIBILITY WINDOW WATCHER", accessStatusTv, "Auto-shows overlay ONLY on your Target App & renders floating window") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        targetAppTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 215, 255)) }
        root.addView(makeGlossyCard("TARGET TV APP LOCK (MOBILE TESTING)", targetAppTv, "Overlay shows ONLY when this app is open (Mobile + Leanback apps)") {
            showTargetAppPicker()
        })

        modeValueTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(185, 145, 255)) }
        root.addView(makeGlossyCard("COMPACT PAD MODE", modeValueTv, "Switch between tactile D-Pad keys or Swipe Gesture pad") {
            prefs.overlayMode = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) RemotePrefs.MODE_GESTURE else RemotePrefs.MODE_DPAD
            refreshStatus()
        })

        qwertyDefaultTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 235, 255)) }
        root.addView(makeGlossyCard("OVERLAY KEYPAD STATE", qwertyDefaultTv, "Toggle Compact D-Pad vs Expanded QWERTY + 0-9 + Arrows (or tap ⌨ on overlay)") {
            prefs.overlayExpandedQwerty = !prefs.overlayExpandedQwerty
            refreshStatus()
        })

        val opacityValueTv = TextView(this).apply {
            text = "${prefs.overlayOpacity}%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 245, 215))
        }
        val opacitySeek = SeekBar(this).apply {
            max = 65
            progress = (prefs.overlayOpacity - 35).coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = 35 + p
                    opacityValueTv.text = "$pct%"
                    if (fromUser) prefs.overlayOpacity = pct
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
            addView(TextView(this@MainActivity).apply {
                text = "OVERLAY OPACITY (35% - 100%)"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 190, 230))
            })
            addView(opacityValueTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })
            addView(opacitySeek, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val testTv = TextView(this).apply {
            text = "Open TV Focus Test Playground"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 245, 215))
        }
        root.addView(makeGlossyCard("TEST & VERIFY", testTv, "Test Broadcast D-Pad, QWERTY Search typing, and Focus navigation now") {
            startActivity(Intent(this, TvTestActivity::class.java))
        })

        val launchTv = TextView(this).apply {
            text = "Launch Locked Target TV App"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        launchTargetBtn = makeGlossyCard("QUICK LAUNCH", launchTv, "Open your locked Target TV App immediately") {
            launchSelectedTargetApp()
        }
        root.addView(launchTargetBtn)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun buildBroadcastPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val infoTv = TextView(this).apply {
            text = "Active • Keeps your default phone keyboard untouched!"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(88, 245, 165))
        }
        box.addView(makeGlossyCard(
            "LOCAL BROADCAST MODE (MOBILE TV TESTING)",
            infoTv,
            "Sends D-Pad & QWERTY keys directly to your TV app via TvRemoteBridge. Tap to view & copy helper code."
        ) {
            showTvBridgeCodeDialog()
        })
        return box
    }

    private fun buildWifiPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
        }
        card.addView(TextView(this).apply {
            text = "WI-FI TV REMOTE (MANUAL PAIRING)"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(165, 190, 230))
        })

        wifiStatusTv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(8))
        }
        card.addView(wifiStatusTv)

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wifiHostInput = EditText(this).apply {
            hint = "TV IP (or IP:Port)"
            setText(prefs.wifiHost)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(150, 180, 210, 245))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        wifiPortInput = EditText(this).apply {
            hint = "Port"
            setText(prefs.wifiPort.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(150, 180, 210, 245))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        wifiPairInput = EditText(this).apply {
            hint = "Pair PIN"
            setText(prefs.wifiPairCode)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(150, 180, 210, 245))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        inputRow.addView(wifiHostInput, LinearLayout.LayoutParams(0, -2, 2.0f).apply { rightMargin = dp(6) })
        inputRow.addView(wifiPortInput, LinearLayout.LayoutParams(0, -2, 1.0f).apply { rightMargin = dp(6) })
        inputRow.addView(wifiPairInput, LinearLayout.LayoutParams(0, -2, 1.0f))
        card.addView(inputRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val saveWifiInputs = {
            var rawHost = wifiHostInput.text.toString().trim()
            var portVal = wifiPortInput.text.toString().toIntOrNull() ?: RemotePrefs.DEFAULT_WIFI_PORT
            if (rawHost.contains(":")) {
                val parts = rawHost.split(":", limit = 2)
                rawHost = parts[0].trim()
                parts.getOrNull(1)?.toIntOrNull()?.let { parsedPort ->
                    portVal = parsedPort
                    wifiHostInput.setText(rawHost)
                    wifiPortInput.setText(parsedPort.toString())
                }
            }
            prefs.wifiHost = rawHost
            prefs.wifiPort = portVal
            prefs.wifiPairCode = wifiPairInput.text.toString().trim()
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeActionPill("Connect Wi-Fi", true) {
            saveWifiInputs()
            RemoteTransportManager.connectWifi(prefs.wifiHost, prefs.wifiPort, prefs.wifiPairCode)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })

        btnRow.addView(makeActionPill("Handheld Remote", false) {
            saveWifiInputs()
            startActivity(Intent(this, HandheldRemoteActivity::class.java))
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })

        btnRow.addView(makeActionPill("TV Code", false) {
            showTvBridgeCodeDialog()
        }, LinearLayout.LayoutParams(-2, -2))

        card.addView(btnRow)
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return box
    }

    private fun buildBluetoothPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
        }
        card.addView(TextView(this).apply {
            text = "BLUETOOTH TV REMOTE (MANUAL PAIR CODE / UUID)"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(165, 190, 230))
        })

        btDeviceTv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(168, 175, 255))
            setPadding(0, dp(4), 0, dp(2))
        }
        card.addView(btDeviceTv)

        btStatusTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        }
        card.addView(btStatusTv)

        btPairInput = EditText(this).apply {
            hint = "TV Pair Code (e.g. 4829) or paste full UUID"
            setText(prefs.btPairCodeOrUuid)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(150, 180, 210, 245))
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
        }
        card.addView(btPairInput, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val saveBtInput = {
            prefs.btPairCodeOrUuid = btPairInput.text.toString().trim()
        }

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeActionPill("Pick Paired TV", false) {
            saveBtInput()
            ensureBluetoothPermissionAndPick()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })

        btnRow.addView(makeActionPill("Connect BT", true) {
            saveBtInput()
            val code = prefs.btPairCodeOrUuid
            val pin = if (code.isNotEmpty() && !code.contains("-")) code else prefs.wifiPairCode
            RemoteTransportManager.connectBluetooth(
                this,
                prefs.btDeviceAddress,
                prefs.btDeviceName,
                code,
                pin
            )
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })

        btnRow.addView(makeActionPill("Handheld", false) {
            saveBtInput()
            startActivity(Intent(this, HandheldRemoteActivity::class.java))
        }, LinearLayout.LayoutParams(-2, -2))

        card.addView(btnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        card.addView(makeActionPill("View & Copy TV Bridge Code (Required in TV App)", false) {
            showTvBridgeCodeDialog()
        }, LinearLayout.LayoutParams(-1, -2))

        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        return box
    }

    private fun buildA11yPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        focusRingTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        box.addView(makeGlossyCard("VISUAL FOCUS RING (ACCESSIBILITY MODE)", focusRingTv, "Draws a glowing cyan highlight box around focused items on third-party apps") {
            prefs.showFocusRing = !prefs.showFocusRing
            refreshStatus()
        })

        imeStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        box.addView(makeGlossyCard(
            "OPTIONAL HARDWARE KEY INJECTOR (IME)",
            imeStatusTv,
            "Only needed for third-party TV apps without TvRemoteBridge"
        ) {
            if (!RemoteInputMethodService.isImeEnabled(this)) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            } else {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        })
        return box
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(4), dp(10), dp(4), dp(10))
        setOnClickListener { onClick() }
    }

    private fun makeActionPill(label: String, primary: Boolean, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        background = GradientDrawable().apply {
            setColor(if (primary) Color.rgb(48, 132, 238) else Color.rgb(38, 56, 102))
            cornerRadius = dpF(12f)
            setStroke(dp(1), Color.argb(140, 165, 215, 255))
        }
        setOnClickListener { onClick() }
    }

    private fun selectEngineTab(engine: String) {
        prefs.engineMode = engine
        refreshStatus()
    }

    private fun makeGlossyCard(title: String, valueView: TextView, subtitle: String, onClick: () -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 190, 230))
            })
            addView(valueView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 11f
                setTextColor(Color.argb(180, 210, 225, 245))
            })
            setOnClickListener { onClick() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
    }

    private fun styleTab(tv: TextView, active: Boolean) {
        tv.setTextColor(if (active) Color.WHITE else Color.rgb(160, 185, 225))
        tv.background = if (active) {
            GradientDrawable().apply {
                setColor(Color.rgb(48, 132, 238))
                cornerRadius = dpF(12f)
            }
        } else {
            null
        }
    }

    private fun refreshStatus() {
        val engine = prefs.engineMode
        styleTab(tabBroadcastTv, engine == RemotePrefs.ENGINE_BROADCAST)
        styleTab(tabWifiTv, engine == RemotePrefs.ENGINE_WIFI)
        styleTab(tabBtTv, engine == RemotePrefs.ENGINE_BLUETOOTH)
        styleTab(tabA11yTv, engine == RemotePrefs.ENGINE_A11Y)

        broadcastPanel.visibility = if (engine == RemotePrefs.ENGINE_BROADCAST) View.VISIBLE else View.GONE
        wifiPanel.visibility = if (engine == RemotePrefs.ENGINE_WIFI) View.VISIBLE else View.GONE
        btPanel.visibility = if (engine == RemotePrefs.ENGINE_BLUETOOTH) View.VISIBLE else View.GONE
        a11yPanel.visibility = if (engine == RemotePrefs.ENGINE_A11Y) View.VISIBLE else View.GONE

        val canOverlay = Settings.canDrawOverlays(this)
        overlayStatusTv.text = if (canOverlay) "✓ Granted" else "Tap to Grant Overlay Permission"
        overlayStatusTv.setTextColor(if (canOverlay) Color.rgb(88, 245, 165) else Color.rgb(255, 130, 130))

        val accessEnabled = isAccessibilityEnabled()
        accessStatusTv.text = if (accessEnabled) "✓ Active" else "Tap to Enable TV Remote Window Watcher"
        accessStatusTv.setTextColor(if (accessEnabled) Color.rgb(88, 245, 165) else Color.rgb(255, 195, 95))

        val imeEnabled = RemoteInputMethodService.isImeEnabled(this)
        val imeSelected = RemoteInputMethodService.isImeSelected(this)
        when {
            imeSelected -> {
                imeStatusTv.text = "✓ Active (Hardware KeyEvents)"
                imeStatusTv.setTextColor(Color.rgb(88, 245, 165))
            }
            imeEnabled -> {
                imeStatusTv.text = "Enabled • Tap to Select as Keyboard"
                imeStatusTv.setTextColor(Color.rgb(92, 215, 255))
            }
            else -> {
                imeStatusTv.text = "Tap to Enable (Optional)"
                imeStatusTv.setTextColor(Color.rgb(255, 195, 95))
            }
        }

        when {
            !canOverlay && (engine == RemotePrefs.ENGINE_BROADCAST || engine == RemotePrefs.ENGINE_A11Y) -> {
                readinessBannerTv.text = "Step 1 needed: Grant Display Over Other Apps to show the floating remote."
                readinessBannerTv.setTextColor(Color.rgb(255, 165, 145))
            }
            !accessEnabled && (engine == RemotePrefs.ENGINE_BROADCAST || engine == RemotePrefs.ENGINE_A11Y) -> {
                readinessBannerTv.text = "Step 2 needed: Enable Accessibility Watcher so the remote shows on your TV app."
                readinessBannerTv.setTextColor(Color.rgb(255, 205, 115))
            }
            engine == RemotePrefs.ENGINE_BROADCAST -> {
                readinessBannerTv.text = "✓ Broadcast Mode Ready • Default keyboard stays Gboard. Add TvRemoteBridge.kt to your TV app!"
                readinessBannerTv.setTextColor(Color.rgb(88, 245, 165))
            }
            engine == RemotePrefs.ENGINE_WIFI -> {
                readinessBannerTv.text = "Wi-Fi TV Remote • Enter TV IP & tap Connect (or use Handheld Remote)."
                readinessBannerTv.setTextColor(Color.rgb(92, 225, 255))
            }
            engine == RemotePrefs.ENGINE_BLUETOOTH -> {
                readinessBannerTv.text = "Bluetooth TV Remote • Pick your paired Android TV & tap Connect BT."
                readinessBannerTv.setTextColor(Color.rgb(168, 175, 255))
            }
            else -> {
                readinessBannerTv.text = "A11Y / IME Fallback Mode Ready • Use Visual Focus Ring or IME Key Injector."
                readinessBannerTv.setTextColor(Color.rgb(92, 225, 255))
            }
        }

        val enabled = prefs.isSimulatorEnabled
        simToggleTv.text = if (enabled) "● ON (Overlay Active)" else "○ OFF (Paused)"
        simToggleTv.setTextColor(if (enabled) Color.rgb(88, 245, 165) else Color.rgb(255, 165, 110))

        modeValueTv.text = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) {
            "Glossy D-Pad Buttons (▲ ▼ ◀ ▶ OK)"
        } else {
            "Glossy Gesture Trackpad (Swipe / Tap OK)"
        }

        qwertyDefaultTv.text = if (prefs.overlayExpandedQwerty) {
            "Expanded (0-9 + QWERTY + Mini Arrows)"
        } else {
            "Compact D-Pad (Tap ⌨ on remote to expand QWERTY)"
        }

        focusRingTv.text = if (prefs.showFocusRing) "● ON (Glowing Cyan Box)" else "○ OFF"
        focusRingTv.setTextColor(if (prefs.showFocusRing) Color.rgb(92, 235, 255) else Color.rgb(180, 195, 220))

        if (prefs.isGlobalTarget()) {
            targetAppTv.text = "All Apps (Global Mode)"
            launchTargetBtn.visibility = View.GONE
        } else {
            val pkg = prefs.targetPackage
            val appLabel = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                pkg
            }
            targetAppTv.text = "$appLabel ($pkg)"
            launchTargetBtn.visibility = View.VISIBLE
        }
        refreshConnectionStatuses()
    }

    private fun refreshConnectionStatuses() {
        wifiStatusTv.text = "Status: ${RemoteTransportManager.wifiStatus}"
        wifiStatusTv.setTextColor(
            if (RemoteTransportManager.isWifiConnected()) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )

        btDeviceTv.text = if (prefs.btDeviceName.isNotBlank()) {
            "TV: ${prefs.btDeviceName} (${prefs.btDeviceAddress})"
        } else {
            "No Bluetooth TV Selected"
        }
        btStatusTv.text = "Status: ${RemoteTransportManager.btStatus}"
        btStatusTv.setTextColor(
            if (RemoteTransportManager.isBtConnected()) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )
    }

    private fun ensureBluetoothPermissionAndPick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 102)
            return
        }
        showPairedBluetoothPicker()
    }

    private fun showPairedBluetoothPicker() {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Turn ON Bluetooth and pair your Android TV first.", Toast.LENGTH_LONG).show()
            return
        }
        val paired = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
        if (paired.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices found. Pair your TV in Android Bluetooth settings.", Toast.LENGTH_LONG).show()
            return
        }
        val labels = paired.map {
            val name = try { it.name } catch (_: SecurityException) { "TV Device" } ?: "TV Device"
            "$name\n(${it.address})"
        }.toTypedArray()

        AlertDialog.Builder(this)
            .setTitle("Select Paired Android TV")
            .setItems(labels) { _, which ->
                val dev = paired[which]
                val name = try { dev.name } catch (_: SecurityException) { "Android TV" } ?: "Android TV"
                prefs.btDeviceName = name
                prefs.btDeviceAddress = dev.address
                refreshStatus()
            }
            .show()
    }

    private fun showTvBridgeCodeDialog() {
        val codeScroll = ScrollView(this)
        val codeTv = TextView(this).apply {
            text = RemoteTransportManager.TV_BRIDGE_CODE_SNIPPET
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }
        codeScroll.addView(codeTv)

        AlertDialog.Builder(this)
            .setTitle("Add TvRemoteBridge.kt to Main TV App")
            .setView(codeScroll)
            .setPositiveButton("Copy Code") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("TvRemoteBridge.kt", RemoteTransportManager.TV_BRIDGE_CODE_SNIPPET))
                Toast.makeText(this, "TvRemoteBridge.kt copied to clipboard!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${RemoteAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabledServices.contains(expected)
    }

    private fun launchSelectedTargetApp() {
        val pkg = prefs.targetPackage
        if (prefs.isGlobalTarget()) return
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            ?: packageManager.getLeanbackLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun showTargetAppPicker() {
        val mobileApps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val tvApps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0
        )

        val merged = (mobileApps + tvApps)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val allEntries = listOf("★ All Apps (Global Mode)" to RemotePrefs.TARGET_ALL) + merged
        var filtered = allEntries

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val searchInput = EditText(this).apply {
            hint = "Search TV or mobile app..."
            setSingleLine(true)
        }
        val listView = ListView(this)
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            filtered.map { if (it.second == RemotePrefs.TARGET_ALL) it.first else "${it.first}\n(${it.second})" }.toMutableList()
        )
        listView.adapter = adapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                filtered = if (q.isEmpty()) {
                    allEntries
                } else {
                    allEntries.filter {
                        it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
                    }
                }
                adapter.clear()
                adapter.addAll(filtered.map {
                    if (it.second == RemotePrefs.TARGET_ALL) it.first else "${it.first}\n(${it.second})"
                })
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        container.addView(searchInput, LinearLayout.LayoutParams(-1, -2))
        container.addView(listView, LinearLayout.LayoutParams(-1, dp(340)))

        val dialog = AlertDialog.Builder(this)
            .setTitle("Select Target App for TV Remote")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in filtered.indices) {
                prefs.targetPackage = filtered[position].second
                refreshStatus()
            }
            dialog.dismiss()
        }
        dialog.show()
    }
}
