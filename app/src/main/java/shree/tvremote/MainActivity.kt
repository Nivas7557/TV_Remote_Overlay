package shree.tvremote

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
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
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.animation.LayoutTransition
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    companion object {
        private const val REQ_NOTIF = 101
        private const val REQ_BT_PICK = 102
        private const val REQ_BT_DISCOVER = 103
        private const val REQ_BT_CONNECT = 104
    }

    private lateinit var prefs: RemotePrefs
    private lateinit var connectedDeviceTv: TextView
    private lateinit var disconnectTvBtn: TextView
    private lateinit var readinessBannerTv: TextView

    // Clean 3 Mode Tabs
    private lateinit var tabMobileTestTv: TextView
    private lateinit var tabUniversalTv: TextView
    private lateinit var tabWifiTv: TextView

    // Tab panels
    private lateinit var mobileTestPanel: LinearLayout
    private lateinit var universalPanel: LinearLayout
    private lateinit var wifiPanel: LinearLayout

    // Status & config text views
    private lateinit var simToggleTv: TextView
    private lateinit var overlayStatusTv: TextView
    private lateinit var accessStatusTv: TextView
    private lateinit var targetAppTv: TextView
    private lateinit var hidDeviceTv: TextView
    private lateinit var hidStatusTv: TextView
    private lateinit var wifiStatusTv: TextView
    private lateinit var wifiHostInput: EditText
    private lateinit var wifiPortInput: EditText
    private lateinit var wifiPairInput: EditText
    private lateinit var modeValueTv: TextView
    private lateinit var qwertyDefaultTv: TextView
    private lateinit var autoQwertyTv: TextView
    private lateinit var overlayScaleTv: TextView
    private lateinit var colorfulToggleTv: TextView
    private lateinit var colorfulSwitch: Switch
    private lateinit var rootScroll: ScrollView
    private lateinit var launchTargetBtn: View
    private var suppressColorfulSwitch = false

    private val transportStatusListener: () -> Unit = { refreshConnectionStatuses() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
            }
        }
        buildGlossySettingsUi()
    }

    override fun onResume() {
        super.onResume()
        RemoteTransportManager.addStatusListener(transportStatusListener)
        if (prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID &&
            BluetoothHidController.isSupported() &&
            BluetoothHidController.hasConnectPermission(this)
        ) {
            BluetoothHidController.ensureRegistered(this)
        }
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        RemoteTransportManager.removeStatusListener(transportStatusListener)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }
        if (!granted) return
        when (requestCode) {
            REQ_BT_PICK -> showPairedTvPicker()
            REQ_BT_DISCOVER -> makePhoneDiscoverable()
            REQ_BT_CONNECT -> BluetoothHidController.connect(this, prefs.hidDeviceAddress, prefs.hidDeviceName)
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun buildGlossySettingsUi() {
        val scroll = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (prefs.isColorfulTheme) intArrayOf(Color.rgb(20, 16, 48), Color.rgb(8, 12, 28))
                else intArrayOf(Color.rgb(12, 18, 38), Color.rgb(6, 10, 22))
            )
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
        rootScroll = scroll
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                enableTransitionType(LayoutTransition.APPEARING)
                enableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(180L)
            }
        }

        root.addView(TextView(this).apply {
            text = "Universal TV Remote"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Mobile TV App Testing + Universal Bluetooth HID TV Remote + Wi-Fi TV"
            textSize = 12f
            setTextColor(Color.rgb(155, 195, 245))
            setPadding(0, dp(3), 0, dp(12))
        })

        // Clean 3 Mode Tabs
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(16, 24, 50))
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(110, 120, 195, 255))
            }
        }
        tabMobileTestTv = makeTabButton("Mobile Test") { selectEngineTab(RemotePrefs.ENGINE_BROADCAST) }
        tabUniversalTv = makeTabButton("Universal TV") { selectEngineTab(RemotePrefs.ENGINE_UNIVERSAL_HID) }
        tabWifiTv = makeTabButton("Wi-Fi TV") { selectEngineTab(RemotePrefs.ENGINE_WIFI) }

        tabBar.addView(tabMobileTestTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabUniversalTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabWifiTv, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // Connected Device / TV Info Bar
        val connectedBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 30, 62))
                cornerRadius = dpF(14f)
                setStroke(dp(1), Color.argb(140, 100, 210, 255))
            }
        }
        connectedDeviceTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        disconnectTvBtn = TextView(this).apply {
            text = "Disconnect"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.rgb(175, 58, 72))
                cornerRadius = dpF(10f)
            }
            visibility = View.GONE
            setOnClickListener {
                RemoteTransportManager.disconnectActive(prefs.engineMode)
            }
        }
        connectedBar.addView(connectedDeviceTv, LinearLayout.LayoutParams(0, -2, 1f))
        connectedBar.addView(disconnectTvBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        root.addView(connectedBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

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
        mobileTestPanel = buildMobileTestPanel()
        universalPanel = buildUniversalTvPanel()
        wifiPanel = buildWifiPanel()

        root.addView(mobileTestPanel)
        root.addView(universalPanel)
        root.addView(wifiPanel)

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
        root.addView(makeGlossyCard("PERMISSION 2: ACCESSIBILITY OVERLAY WATCHER", accessStatusTv, "Shows overlay on your Target App & auto-opens QWERTY on EditText focus") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        targetAppTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 215, 255)) }
        root.addView(makeGlossyCard("TARGET TV APP LOCK (MOBILE TEST)", targetAppTv, "Floating remote auto-shows ONLY when this app is open") {
            showTargetAppPicker()
        })

        modeValueTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(185, 145, 255)) }
        root.addView(makeGlossyCard("COMPACT PAD MODE", modeValueTv, "Switch between tactile D-Pad keys or Swipe Gesture pad") {
            prefs.overlayMode = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) RemotePrefs.MODE_GESTURE else RemotePrefs.MODE_DPAD
            refreshStatus()
        })

        qwertyDefaultTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 235, 255)) }
        root.addView(makeGlossyCard("OVERLAY KEYPAD STATE", qwertyDefaultTv, "Toggle Compact D-Pad vs Split D-Pad + QWERTY (or tap ⌨ on overlay)") {
            prefs.overlayExpandedQwerty = !prefs.overlayExpandedQwerty
            refreshStatus()
        })

        autoQwertyTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("AUTO-OPEN QWERTY ON TEXT FOCUS", autoQwertyTv, "Slides D-Pad up & opens QWERTY when Search/EditText is focused; closes on ↵ DONE") {
            prefs.autoQwertyOnTextFocus = !prefs.autoQwertyOnTextFocus
            refreshStatus()
        })

        overlayScaleTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(165, 215, 255)) }
        root.addView(makeGlossyCard("OVERLAY SIZE SCALE", overlayScaleTv, "Drag bottom-right corner handle (◢) on overlay to resize (65% - 150%). Auto-expands large when Keypad opens. Tap to reset 100%.") {
            prefs.overlayScale = 1.0f
            refreshStatus()
        })

        // Interface Colorful ON/OFF Switch Card (compact slider toggle)
        colorfulToggleTv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
        }
        colorfulSwitch = Switch(this).apply {
            isChecked = prefs.isColorfulTheme
            showText = false
            setOnCheckedChangeListener { _, checked ->
                if (!suppressColorfulSwitch && prefs.isColorfulTheme != checked) {
                    prefs.isColorfulTheme = checked
                    refreshStatus()
                }
            }
        }
        val colorfulCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(14), dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(34, 28, 72), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(150, 0, 220, 255))
            }
            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "INTERFACE COLORFUL"
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(165, 190, 230))
                })
                addView(colorfulToggleTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(3) })
                addView(TextView(this@MainActivity).apply {
                    text = "ON: Vibrant neon TV remote • OFF: Classic dark slate"
                    textSize = 11f
                    setTextColor(Color.argb(180, 210, 225, 245))
                })
            }
            addView(textCol, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(10) })
            addView(colorfulSwitch, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener {
                colorfulSwitch.isChecked = !colorfulSwitch.isChecked
            }
        }
        root.addView(colorfulCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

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
        root.addView(makeGlossyCard("TEST & VERIFY", testTv, "Test Mobile Broadcast D-Pad, auto-QWERTY Search Box, and Focus cards now") {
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

    private fun buildMobileTestPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val infoTv = TextView(this).apply {
            text = "Active • Keeps Gboard untouched! Direct Local Broadcast."
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(88, 245, 165))
        }
        box.addView(makeGlossyCard(
            "MODE 1: MOBILE TEST (LOCAL BROADCAST)",
            infoTv,
            "Test your Android TV app directly on your phone using TvRemoteBridge.kt. Tap here to view & copy the helper code."
        ) {
            showTvBridgeCodeDialog()
        })
        return box
    }

    private fun buildUniversalTvPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(34, 38, 86), Color.rgb(18, 22, 54))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(145, 168, 175, 255))
            }
        }
        card.addView(TextView(this).apply {
            text = "MODE 2: UNIVERSAL TV REMOTE (BLUETOOTH HID • NO TV CODE)"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(185, 195, 255))
        })

        hidDeviceTv = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(2))
        }
        card.addView(hidDeviceTv)

        hidStatusTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(hidStatusTv)

        card.addView(TextView(this).apply {
            text = "Works like a real physical remote on the ENTIRE TV (Home, Settings, YouTube, Netflix, Volume, Power & Typing). Zero app code needed on TV! (Android 9+)"
            textSize = 11f
            setTextColor(Color.argb(195, 215, 225, 255))
            setPadding(0, 0, 0, dp(10))
        })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(makeActionPill("1. Make Discoverable", false) {
            ensureBtDiscoverPermissionAndAdvertise()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })

        row1.addView(makeActionPill("2. Pick Paired TV", false) {
            ensureBtConnectPermissionAndPick()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(makeActionPill("3. Connect TV Remote", true) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT_CONNECT)
            } else {
                BluetoothHidController.connect(this, prefs.hidDeviceAddress, prefs.hidDeviceName)
            }
        }, LinearLayout.LayoutParams(0, -2, 1.4f).apply { rightMargin = dp(6) })

        row2.addView(makeActionPill("Open Remote", false) {
            startActivity(Intent(this, HandheldRemoteActivity::class.java))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row2)

        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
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
            text = "MODE 3: WI-FI TV REMOTE (MANUAL PAIRING + AUTO-QWERTY)"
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

        btnRow.addView(makeActionPill("Open Remote", false) {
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

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(10), dp(6), dp(10))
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
        if (engine == RemotePrefs.ENGINE_UNIVERSAL_HID &&
            BluetoothHidController.isSupported() &&
            BluetoothHidController.hasConnectPermission(this)
        ) {
            BluetoothHidController.ensureRegistered(this)
        }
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
        styleTab(tabMobileTestTv, engine == RemotePrefs.ENGINE_BROADCAST)
        styleTab(tabUniversalTv, engine == RemotePrefs.ENGINE_UNIVERSAL_HID)
        styleTab(tabWifiTv, engine == RemotePrefs.ENGINE_WIFI)

        mobileTestPanel.visibility = if (engine == RemotePrefs.ENGINE_BROADCAST) View.VISIBLE else View.GONE
        universalPanel.visibility = if (engine == RemotePrefs.ENGINE_UNIVERSAL_HID) View.VISIBLE else View.GONE
        wifiPanel.visibility = if (engine == RemotePrefs.ENGINE_WIFI) View.VISIBLE else View.GONE

        val canOverlay = Settings.canDrawOverlays(this)
        overlayStatusTv.text = if (canOverlay) "✓ Granted" else "Tap to Grant Overlay Permission"
        overlayStatusTv.setTextColor(if (canOverlay) Color.rgb(88, 245, 165) else Color.rgb(255, 130, 130))

        val accessEnabled = isAccessibilityEnabled()
        accessStatusTv.text = if (accessEnabled) "✓ Active" else "Tap to Enable TV Remote Overlay Watcher"
        accessStatusTv.setTextColor(if (accessEnabled) Color.rgb(88, 245, 165) else Color.rgb(255, 195, 95))

        when {
            !canOverlay && engine == RemotePrefs.ENGINE_BROADCAST -> {
                readinessBannerTv.text = "Step 1 needed: Grant Display Over Other Apps to show the floating remote."
                readinessBannerTv.setTextColor(Color.rgb(255, 165, 145))
            }
            !accessEnabled && engine == RemotePrefs.ENGINE_BROADCAST -> {
                readinessBannerTv.text = "Step 2 needed: Enable Accessibility Watcher so the remote shows on your TV app."
                readinessBannerTv.setTextColor(Color.rgb(255, 205, 115))
            }
            engine == RemotePrefs.ENGINE_BROADCAST -> {
                readinessBannerTv.text = "✓ Mobile Test Ready • Gboard stays untouched. Add TvRemoteBridge.kt to your TV app!"
                readinessBannerTv.setTextColor(Color.rgb(88, 245, 165))
            }
            engine == RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                readinessBannerTv.text = "Universal TV Remote • Controls Home, YouTube, Netflix, Settings & Volume — zero TV code!"
                readinessBannerTv.setTextColor(Color.rgb(185, 195, 255))
            }
            else -> {
                readinessBannerTv.text = "Wi-Fi TV Mode • Enter TV IP, Port & PIN to connect with two-way auto-QWERTY."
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
            "Split Mode (Compact D-Pad Top + QWERTY Bottom)"
        } else {
            "Compact D-Pad (Tap ⌨ on remote to expand QWERTY)"
        }

        autoQwertyTv.text = if (prefs.autoQwertyOnTextFocus) {
            "● ON (Auto-Switch on Search / EditText)"
        } else {
            "○ OFF (Manual ⌨ Toggle Only)"
        }
        autoQwertyTv.setTextColor(if (prefs.autoQwertyOnTextFocus) Color.rgb(88, 245, 165) else Color.rgb(180, 195, 220))

        overlayScaleTv.text = "${(prefs.overlayScale * 100).toInt()}% Scale (Tap to Reset 100%)"

        val isColorful = prefs.isColorfulTheme
        colorfulToggleTv.text = if (isColorful) "● ON (Vibrant Neon Remote)" else "○ OFF (Classic Dark Slate)"
        colorfulToggleTv.setTextColor(if (isColorful) Color.rgb(0, 242, 254) else Color.rgb(190, 200, 220))
        if (::colorfulSwitch.isInitialized && colorfulSwitch.isChecked != isColorful) {
            suppressColorfulSwitch = true
            colorfulSwitch.isChecked = isColorful
            suppressColorfulSwitch = false
        }
        if (::rootScroll.isInitialized) {
            rootScroll.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) intArrayOf(Color.rgb(20, 16, 48), Color.rgb(8, 12, 28))
                else intArrayOf(Color.rgb(12, 18, 38), Color.rgb(6, 10, 22))
            )
        }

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
        val summary = RemoteTransportManager.getConnectionSummary(this, prefs)
        connectedDeviceTv.text = "● ${summary.fullBanner}"
        connectedDeviceTv.setTextColor(
            if (summary.isActive) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )
        disconnectTvBtn.visibility = if (RemoteTransportManager.isExternalConnected(prefs.engineMode)) {
            View.VISIBLE
        } else {
            View.GONE
        }

        hidDeviceTv.text = if (prefs.hidDeviceName.isNotBlank()) {
            "Paired TV: ${prefs.hidDeviceName} (${prefs.hidDeviceAddress})"
        } else {
            "No TV Selected (Pair once via TV Bluetooth Settings)"
        }
        hidStatusTv.text = "Status: ${BluetoothHidController.status}"
        hidStatusTv.setTextColor(
            if (BluetoothHidController.isConnected()) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )

        wifiStatusTv.text = "Status: ${RemoteTransportManager.wifiStatus}"
        wifiStatusTv.setTextColor(
            if (RemoteTransportManager.isWifiConnected()) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )
    }

    private fun ensureBtConnectPermissionAndPick() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT_PICK)
            return
        }
        showPairedTvPicker()
    }

    private fun ensureBtDiscoverPermissionAndAdvertise() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val missing = ArrayList<String>()
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) != PackageManager.PERMISSION_GRANTED) {
                missing.add(Manifest.permission.BLUETOOTH_ADVERTISE)
            }
            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), REQ_BT_DISCOVER)
                return
            }
        }
        makePhoneDiscoverable()
    }

    @SuppressLint("MissingPermission")
    private fun makePhoneDiscoverable() {
        BluetoothHidController.ensureRegistered(this)
        val discoverIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120)
        }
        try {
            startActivity(discoverIntent)
            Toast.makeText(this, "On your TV: Settings → Remotes & Accessories → Add accessory & pick this phone!", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Enable Bluetooth first: ${e.message ?: "Error"}", Toast.LENGTH_LONG).show()
        }
    }

    @SuppressLint("MissingPermission")
    private fun showPairedTvPicker() {
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            Toast.makeText(this, "Turn ON Bluetooth and pair your TV first.", Toast.LENGTH_LONG).show()
            return
        }
        val paired = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
        if (paired.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth TV found. Tap '1. Make Discoverable' and pair from TV settings.", Toast.LENGTH_LONG).show()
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
                prefs.hidDeviceName = name
                prefs.hidDeviceAddress = dev.address
                BluetoothHidController.connect(this, dev.address, name)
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
            .setTitle("Optional TvRemoteBridge.kt (Mobile Test & Wi-Fi)")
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
            .setTitle("Select Target App for Mobile Test")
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
