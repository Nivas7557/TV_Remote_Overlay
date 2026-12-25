package shree.tvremote

import android.Manifest
import android.animation.LayoutTransition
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
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.animation.OvershootInterpolator
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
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
        const val EXTRA_OPEN_SHORTCUTS = "open_shortcuts"
        const val EXTRA_EDIT_SHORTCUT_INDEX = "edit_shortcut_index"
    }

    private lateinit var prefs: RemotePrefs
    private lateinit var rootScroll: ScrollView
    private lateinit var tabBar: LinearLayout
    private lateinit var tabMobileTestTv: TextView
    private lateinit var tabUniversalTv: TextView
    private lateinit var tabWifiTv: TextView

    // Hero Connected Device Card
    private lateinit var heroCard: LinearLayout
    private lateinit var heroModeTagTv: TextView
    private lateinit var connectedDeviceTv: TextView
    private lateinit var readinessBannerTv: TextView
    private lateinit var disconnectTvBtn: TextView
    private lateinit var heroOpenRemoteBtn: TextView

    // Mode panels
    private lateinit var mobileTestPanel: LinearLayout
    private lateinit var universalPanel: LinearLayout
    private lateinit var wifiPanel: LinearLayout

    // Collapsible sections
    private lateinit var permsSectionContent: LinearLayout
    private lateinit var permsSummaryTv: TextView
    private lateinit var permsChevronTv: TextView
    private var permsExpanded = false
    private var permsUserToggled = false

    private lateinit var settingsSectionContent: LinearLayout
    private lateinit var settingsSummaryTv: TextView
    private lateinit var settingsChevronTv: TextView
    private var settingsExpanded = false

    // Status & config views
    private lateinit var simToggleTv: TextView
    private lateinit var overlayStatusTv: TextView
    private lateinit var accessStatusTv: TextView
    private lateinit var targetAppTv: TextView
    private lateinit var hidDeviceTv: TextView
    private lateinit var hidCapabilitiesTv: TextView
    private lateinit var hidStatusTv: TextView
    private lateinit var hidA2dpWarningCard: LinearLayout
    private lateinit var hidAutoReconnectSwitch: Switch
    private var suppressAutoReconnectSwitch = false
    private lateinit var hidFixTipCard: LinearLayout
    private lateinit var wifiStatusTv: TextView
    private lateinit var wifiSavedTvsLabel: TextView
    private lateinit var wifiSavedTvsRow: LinearLayout
    private lateinit var wifiHostInput: EditText
    private lateinit var wifiPortInput: EditText
    private lateinit var wifiPairInput: EditText
    private lateinit var modeValueTv: TextView
    private lateinit var qwertyDefaultTv: TextView
    private lateinit var autoQwertyTv: TextView
    private lateinit var overlayScaleTv: TextView
    private lateinit var layoutSummaryTv: TextView
    private lateinit var colorfulToggleTv: TextView
    private lateinit var colorfulSwitch: Switch
    private lateinit var launchTargetBtn: View
    private lateinit var mainShortcutsRow: LinearLayout
    private lateinit var shortcutsHintTv: TextView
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
        buildUi()
        handleShortcutIntent(intent)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent != null) {
            setIntent(intent)
            handleShortcutIntent(intent)
        }
    }

    private fun handleShortcutIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_SHORTCUTS, false) != true) return
        val editIdx = if (intent.hasExtra(EXTRA_EDIT_SHORTCUT_INDEX)) {
            intent.getIntExtra(EXTRA_EDIT_SHORTCUT_INDEX, -1).takeIf { it >= 0 }
        } else null
        intent.removeExtra(EXTRA_OPEN_SHORTCUTS)
        intent.removeExtra(EXTRA_EDIT_SHORTCUT_INDEX)
        rootScroll.post {
            if (editIdx != null) {
                QuickShortcuts.showEditorDialog(this, prefs, editIdx) { refreshMainShortcuts() }
            } else {
                QuickShortcuts.showManageShortcutsDialog(this, prefs) { refreshMainShortcuts() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        RemoteTransportManager.addStatusListener(transportStatusListener)
        if (prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID &&
            BluetoothHidController.isSupported() &&
            BluetoothHidController.hasConnectPermission(this)
        ) {
            BluetoothHidController.ensureRegistered(this)
            if (prefs.hidDeviceAddress.isNotBlank()) {
                BluetoothHidController.checkA2dpAudioConflict(this, prefs.hidDeviceAddress)
            }
        }
        refreshStatus()
    }

    override fun onPause() {
        super.onPause()
        BluetoothHidController.stopBleAdvertising()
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

    private fun modeAccentColor(engine: String = prefs.engineMode): Int = when (engine) {
        RemotePrefs.ENGINE_UNIVERSAL_HID -> Color.rgb(167, 139, 250) // Violet
        RemotePrefs.ENGINE_WIFI -> Color.rgb(0, 229, 255)            // Cyan
        else -> Color.rgb(52, 211, 153)                              // Emerald
    }

    private fun brighten(color: Int, factor: Float): Int = Color.rgb(
        (Color.red(color) * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor).toInt().coerceIn(0, 255)
    )

    private fun attachPressBounce(view: View, downScale: Float = 0.96f) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(downScale).scaleY(downScale).setDuration(70L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150L)
                        .setInterpolator(OvershootInterpolator(1.6f)).start()
            }
            false
        }
    }

    private fun makeSelectableBg(topCol: Int, botCol: Int, strokeCol: Int, cornerDp: Float): StateListDrawable {
        val r = dpF(cornerDp)
        val pressed = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(brighten(topCol, 1.24f), brighten(botCol, 1.24f))
        ).apply {
            cornerRadius = r
            setStroke(dp(1), Color.argb(230, 255, 255, 255))
        }
        val normal = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topCol, botCol)
        ).apply {
            cornerRadius = r
            setStroke(dp(1), strokeCol)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }
        rootScroll = scroll

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(26))
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                enableTransitionType(LayoutTransition.APPEARING)
                enableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(190L)
            }
        }

        // App Header
        root.addView(TextView(this).apply {
            text = "Universal TV Remote"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Floating Test Remote • Bluetooth HID • Wi-Fi Bridge"
            textSize = 11.5f
            setTextColor(Color.argb(180, 175, 200, 238))
            setPadding(0, dp(2), 0, dp(12))
        })

        // 1. CONNECTED DEVICE HERO CARD (Mode-colored glow + quick Open Remote & Disconnect)
        heroCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val heroTopRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroModeTagTv = TextView(this).apply {
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(7), dp(3), dp(7), dp(3))
        }
        disconnectTvBtn = TextView(this).apply {
            text = "Disconnect"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(190, 48, 66))
                cornerRadius = dpF(9f)
            }
            visibility = View.GONE
            setOnClickListener { RemoteTransportManager.disconnectActive(prefs.engineMode) }
        }
        attachPressBounce(disconnectTvBtn)
        heroTopRow.addView(heroModeTagTv)
        heroTopRow.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        heroTopRow.addView(disconnectTvBtn)
        heroCard.addView(heroTopRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        connectedDeviceTv = TextView(this).apply {
            textSize = 14.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        heroCard.addView(connectedDeviceTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        readinessBannerTv = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.argb(200, 212, 226, 248))
        }
        heroCard.addView(readinessBannerTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val heroActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heroOpenRemoteBtn = TextView(this).apply {
            text = "Open TV Remote"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener { startActivity(Intent(this@MainActivity, HandheldRemoteActivity::class.java)) }
        }
        attachPressBounce(heroOpenRemoteBtn)

        val heroOverlayToggle = TextView(this).apply {
            text = "Toggle Overlay"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(220, 232, 255))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = makeSelectableBg(Color.rgb(34, 44, 78), Color.rgb(20, 26, 50), Color.argb(120, 148, 197, 253), 12f)
            setOnClickListener {
                prefs.isSimulatorEnabled = !prefs.isSimulatorEnabled
                refreshStatus()
            }
        }
        attachPressBounce(heroOverlayToggle)

        heroActionsRow.addView(heroOpenRemoteBtn, LinearLayout.LayoutParams(0, -2, 1.25f).apply { rightMargin = dp(8) })
        heroActionsRow.addView(heroOverlayToggle, LinearLayout.LayoutParams(0, -2, 1f))
        heroCard.addView(heroActionsRow)

        root.addView(heroCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 2. Clean 3 Mode Tabs
        tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(15, 20, 42))
                cornerRadius = dpF(15f)
                setStroke(dp(1), Color.argb(95, 130, 185, 250))
            }
        }
        tabMobileTestTv = makeTabButton("Mobile Test") { selectEngineTab(RemotePrefs.ENGINE_BROADCAST) }
        tabUniversalTv = makeTabButton("Universal TV") { selectEngineTab(RemotePrefs.ENGINE_UNIVERSAL_HID) }
        tabWifiTv = makeTabButton("Wi-Fi TV") { selectEngineTab(RemotePrefs.ENGINE_WIFI) }
        tabBar.addView(tabMobileTestTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabUniversalTv, LinearLayout.LayoutParams(0, -2, 1f))
        tabBar.addView(tabWifiTv, LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(tabBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 3. Active Mode Setup Panel
        mobileTestPanel = buildMobileTestPanel()
        universalPanel = buildUniversalTvPanel()
        wifiPanel = buildWifiPanel()
        root.addView(mobileTestPanel)
        root.addView(universalPanel)
        root.addView(wifiPanel)

        // 3B. DEDICATED QUICK LAUNCH TV APPS CARD (Tap to launch • Long-press or Manage to map/add!)
        root.addView(buildQuickLaunchCard(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        // 4. COLLAPSIBLE PERMISSIONS CARD (auto-expands only when missing!)
        permsSummaryTv = TextView(this).apply { textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD }
        permsChevronTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(175, 200, 238)) }
        permsSectionContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }

        overlayStatusTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD }
        permsSectionContent.addView(makeInnerCard("DISPLAY OVER OTHER APPS", overlayStatusTv, "Required to float the remote overlay above apps") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        accessStatusTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD }
        permsSectionContent.addView(makeInnerCard("ACCESSIBILITY OVERLAY WATCHER", accessStatusTv, "Watches target app & auto-opens keyboard on EditText focus") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.apply { (layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = 0 })

        root.addView(makeCollapsibleSection("SYSTEM PERMISSIONS", permsSummaryTv, permsChevronTv, permsSectionContent) {
            permsUserToggled = true
            permsExpanded = !permsExpanded
            applyCollapsibleState(permsSectionContent, permsChevronTv, permsExpanded)
        })

        // 5. COLLAPSIBLE OVERLAY & DISPLAY SETTINGS
        settingsSummaryTv = TextView(this).apply { textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(165, 215, 255)) }
        settingsChevronTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(175, 200, 238)) }
        settingsSectionContent = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(10), 0, 0) }

        simToggleTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD }
        settingsSectionContent.addView(makeInnerCard("MASTER OVERLAY SWITCH", simToggleTv, "Also controllable from Notification Panel & Quick Tile") {
            prefs.isSimulatorEnabled = !prefs.isSimulatorEnabled
            refreshStatus()
        })

        targetAppTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 215, 255)) }
        settingsSectionContent.addView(makeInnerCard("TARGET TV APP LOCK (MOBILE TEST)", targetAppTv, "Floating remote auto-shows ONLY when this app is open") {
            showTargetAppPicker()
        })

        modeValueTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(185, 145, 255)) }
        settingsSectionContent.addView(makeInnerCard("COMPACT PAD MODE", modeValueTv, "Cycle between D-Pad ring, Swipe trackpad, and Air Mouse Cursor") {
            prefs.overlayMode = when (prefs.overlayMode) {
                RemotePrefs.MODE_DPAD -> RemotePrefs.MODE_GESTURE
                RemotePrefs.MODE_GESTURE -> RemotePrefs.MODE_CURSOR
                else -> RemotePrefs.MODE_DPAD
            }
            refreshStatus()
        })

        qwertyDefaultTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 235, 255)) }
        settingsSectionContent.addView(makeInnerCard("OVERLAY KEYBOARD STATE", qwertyDefaultTv, "Compact remote vs expanded keyboard below Play/Pause") {
            prefs.overlayExpandedQwerty = !prefs.overlayExpandedQwerty
            refreshStatus()
        })

        autoQwertyTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD }
        settingsSectionContent.addView(makeInnerCard("AUTO-OPEN KEYBOARD ON TEXT FOCUS", autoQwertyTv, "Auto-opens when Search/EditText is focused; closes on ↵ DONE") {
            prefs.autoQwertyOnTextFocus = !prefs.autoQwertyOnTextFocus
            refreshStatus()
        })

        overlayScaleTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(165, 215, 255)) }
        settingsSectionContent.addView(makeInnerCard("OVERLAY SIZE SCALE", overlayScaleTv, "Drag ◢ corner or pinch with 2 fingers (65%–150%). Tap to reset 100%.") {
            prefs.overlayScale = 1.0f
            refreshStatus()
        })

        layoutSummaryTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(196, 181, 253)) }
        settingsSectionContent.addView(makeInnerCard("CUSTOMIZE REMOTE LAYOUT", layoutSummaryTv, "Rearrange sections & buttons or hide unused controls") {
            RemoteLayoutConfig.showCustomizeDialog(this, prefs) {
                refreshStatus()
            }
        })

        // Colorful Theme Switch
        colorfulToggleTv = TextView(this).apply { textSize = 12.5f; typeface = Typeface.DEFAULT_BOLD }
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
            setPadding(dp(12), dp(10), dp(10), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 26, 34, 66))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.argb(95, 130, 185, 250))
            }
            val textCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "INTERFACE COLORFUL"
                    textSize = 9.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(165, 190, 230))
                })
                addView(colorfulToggleTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            addView(textCol, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
            addView(colorfulSwitch, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { colorfulSwitch.isChecked = !colorfulSwitch.isChecked }
        }
        settingsSectionContent.addView(colorfulCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Opacity Slider
        val opacityValueTv = TextView(this).apply {
            text = "Overlay Opacity: ${prefs.overlayOpacity}%"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 245, 215))
        }
        val opacitySeek = SeekBar(this).apply {
            max = 65
            progress = (prefs.overlayOpacity - 35).coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = 35 + p
                    opacityValueTv.text = "Overlay Opacity: $pct%"
                    if (fromUser) prefs.overlayOpacity = pct
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        settingsSectionContent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 26, 34, 66))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.argb(95, 130, 185, 250))
            }
            addView(opacityValueTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            addView(opacitySeek, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // Cursor Sensitivity Slider
        val sensValueTv = TextView(this).apply {
            text = "Air Mouse Sensitivity: ${"%.1f".format(prefs.cursorSensitivity)}x"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(125, 211, 252))
        }
        val sensSeek = SeekBar(this).apply {
            max = 29
            progress = ((prefs.cursorSensitivity - 0.6f) * 10f).toInt().coerceIn(0, 29)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val sens = 0.6f + p * 0.1f
                    sensValueTv.text = "Air Mouse Sensitivity: ${"%.1f".format(sens)}x"
                    if (fromUser) prefs.cursorSensitivity = sens
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        settingsSectionContent.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.argb(140, 26, 34, 66))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.argb(95, 130, 185, 250))
            }
            addView(sensValueTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            addView(sensSeek, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2))

        root.addView(makeCollapsibleSection("OVERLAY & DISPLAY SETTINGS", settingsSummaryTv, settingsChevronTv, settingsSectionContent) {
            settingsExpanded = !settingsExpanded
            applyCollapsibleState(settingsSectionContent, settingsChevronTv, settingsExpanded)
        })

        // 6. Side-by-side Quick Actions Footer
        val toolsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val playgroundBtn = makeActionPill("Focus Playground", false) {
            startActivity(Intent(this, TvTestActivity::class.java))
        }
        val launchBtn = makeActionPill("Launch Target App", false) {
            launchSelectedTargetApp()
        }
        launchTargetBtn = launchBtn
        toolsRow.addView(playgroundBtn, LinearLayout.LayoutParams(0, -2, 1f))
        toolsRow.addView(launchBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        root.addView(toolsRow, LinearLayout.LayoutParams(-1, -2))

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun buildQuickLaunchCard(): LinearLayout {
        val accent = modeAccentColor()
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(24, 30, 62), Color.rgb(13, 18, 38))
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(115, 130, 185, 250))
            }
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "QUICK LAUNCH TV APPS"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 195, 238))
            })
            shortcutsHintTv = TextView(this@MainActivity).apply {
                textSize = 10.5f
                setTextColor(Color.argb(185, 190, 212, 240))
            }
            addView(shortcutsHintTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        }

        val manageBtn = TextView(this).apply {
            text = "+ Map / Add"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = makeSelectableBg(
                brighten(accent, 0.72f),
                brighten(accent, 0.42f),
                Color.argb(180, Color.red(accent), Color.green(accent), Color.blue(accent)),
                10f
            )
            setOnClickListener {
                QuickShortcuts.showManageShortcutsDialog(this@MainActivity, prefs) {
                    refreshMainShortcuts()
                }
            }
        }
        attachPressBounce(manageBtn)

        headerRow.addView(titleCol, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        headerRow.addView(manageBtn)
        card.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        mainShortcutsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val stripScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(mainShortcutsRow, FrameLayout.LayoutParams(-1, -1))
        }
        card.addView(stripScroll, LinearLayout.LayoutParams(-1, dp(52)))
        refreshMainShortcuts()
        return card
    }

    private fun refreshMainShortcuts() {
        if (!::mainShortcutsRow.isInitialized) return
        mainShortcutsRow.removeAllViews()
        val shortcuts = prefs.quickShortcuts
        val useWeight = shortcuts.size <= 4

        if (::shortcutsHintTv.isInitialized) {
            shortcutsHintTv.text = when (prefs.engineMode) {
                RemotePrefs.ENGINE_WIFI -> "Tap to open on Wi-Fi TV • Long-press to edit"
                RemotePrefs.ENGINE_UNIVERSAL_HID -> "Map apps for Wi-Fi / Phone • Long-press to edit"
                else -> "Tap to open shortcut • Long-press to remap"
            }
        }

        if (shortcuts.isEmpty()) {
            val accent = modeAccentColor()
            val emptyBtn = TextView(this).apply {
                text = "+ Add Quick App (No hardcoded defaults)"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                gravity = Gravity.CENTER
                background = makeSelectableBg(
                    Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    Color.argb(140, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    11f
                )
                setOnClickListener {
                    QuickShortcuts.showEditorDialog(this@MainActivity, prefs, null) {
                        refreshMainShortcuts()
                    }
                }
            }
            attachPressBounce(emptyBtn, downScale = 0.96f)
            mainShortcutsRow.addView(emptyBtn, LinearLayout.LayoutParams(0, -1, 1f))
            return
        }

        shortcuts.forEachIndexed { idx, s ->
            val pill = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = QuickShortcuts.makeShortcutDrawable(s.color, dpF(11f), dp(1))
                addView(TextView(this@MainActivity).apply {
                    text = s.shortBadge
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                })
                addView(TextView(this@MainActivity).apply {
                    text = s.label
                    textSize = 9.5f
                    setTextColor(Color.argb(225, 240, 246, 255))
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                })
                setOnClickListener {
                    QuickShortcuts.launch(this@MainActivity, prefs, s, showToast = true)
                }
                setOnLongClickListener {
                    QuickShortcuts.showEditorDialog(this@MainActivity, prefs, idx) {
                        refreshMainShortcuts()
                    }
                    true
                }
            }
            attachPressBounce(pill, downScale = 0.94f)
            val lp = if (useWeight) {
                LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (idx < shortcuts.lastIndex) rightMargin = dp(8)
                }
            } else {
                LinearLayout.LayoutParams(dp(84), -1).apply { rightMargin = dp(8) }
            }
            mainShortcutsRow.addView(pill, lp)
        }
    }

    private fun makeCollapsibleSection(
        title: String,
        summaryTv: TextView,
        chevronTv: TextView,
        content: LinearLayout,
        onToggle: () -> Unit
    ): LinearLayout {
        val wrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(24, 30, 62), Color.rgb(13, 18, 38))
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(105, 130, 185, 250))
            }
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                enableTransitionType(LayoutTransition.APPEARING)
                enableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(190L)
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val leftCol = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.rgb(165, 190, 230))
                })
                addView(summaryTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
            }
            addView(leftCol, LinearLayout.LayoutParams(0, -2, 1f))
            addView(chevronTv, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            setOnClickListener { onToggle() }
        }
        attachPressBounce(header, 0.98f)
        wrapper.addView(header)
        wrapper.addView(content)
        return wrapper.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
        }
    }

    private fun applyCollapsibleState(content: View, chevronTv: TextView, expanded: Boolean) {
        content.visibility = if (expanded) View.VISIBLE else View.GONE
        chevronTv.text = if (expanded) "▾" else "▸"
    }

    private fun makeInnerCard(title: String, valueView: TextView, subtitle: String, onClick: () -> Unit): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = makeSelectableBg(Color.argb(150, 28, 38, 72), Color.argb(150, 18, 24, 48), Color.argb(90, 130, 185, 250), 12f)
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 190, 230))
            })
            addView(valueView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(2) })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 10.5f
                setTextColor(Color.argb(175, 205, 222, 245))
            })
            setOnClickListener { onClick() }
        }
        attachPressBounce(card, 0.98f)
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
        }
    }

    private fun buildMobileTestPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val infoTv = TextView(this).apply {
            text = "Gboard stays untouched • Direct Local Broadcast"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(52, 211, 153))
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = makeSelectableBg(Color.rgb(18, 36, 48), Color.rgb(12, 22, 34), Color.argb(145, 52, 211, 153), 16f)
            addView(TextView(this@MainActivity).apply {
                text = "MODE 1: MOBILE TEST BRIDGE"
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(110, 231, 183))
            })
            addView(infoTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3); bottomMargin = dp(3) })
            addView(TextView(this@MainActivity).apply {
                text = "Tap to view & copy TvRemoteBridge.kt for testing your TV app on this phone."
                textSize = 11f
                setTextColor(Color.argb(190, 208, 228, 240))
            })
            setOnClickListener { showTvBridgeCodeDialog() }
        }
        attachPressBounce(card, 0.98f)
        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return box
    }

    private fun buildUniversalTvPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(34, 28, 76), Color.rgb(16, 18, 48))
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(150, 167, 139, 250))
            }
        }
        card.addView(TextView(this).apply {
            text = "MODE 2: UNIVERSAL BLUETOOTH HID (3-IN-1)"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(196, 181, 253))
        })
        hidDeviceTv = TextView(this).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, dp(4), 0, dp(2))
        }
        card.addView(hidDeviceTv)
        hidCapabilitiesTv = TextView(this).apply {
            text = "Keyboard + 16-bit TV Keys + Air Mouse Cursor"
            textSize = 10.5f
            setTextColor(Color.rgb(196, 181, 253))
            setPadding(0, 0, 0, dp(3))
        }
        card.addView(hidCapabilitiesTv)
        hidStatusTv = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        }
        card.addView(hidStatusTv)

        // Amber A2DP Audio Conflict Warning Banner
        hidA2dpWarningCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(90, 217, 119, 6))
                cornerRadius = dpF(10f)
                setStroke(dp(1), Color.argb(200, 251, 191, 36))
            }
            addView(TextView(this@MainActivity).apply {
                text = "⚠ AUDIO PROFILE DETECTED (A2DP)"
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(254, 243, 199))
            })
            addView(TextView(this@MainActivity).apply {
                text = "TV is linked as a Media Audio speaker, so phone sound plays on TV. Turn off 'Media audio' in BT Settings, or Forget & re-pair from TV → Remotes & Accessories."
                textSize = 10.5f
                setTextColor(Color.rgb(255, 247, 224))
                setPadding(0, dp(3), 0, dp(6))
            })
            addView(TextView(this@MainActivity).apply {
                text = "Open BT Settings to Fix"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(45, 28, 4))
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = makeSelectableBg(Color.rgb(251, 191, 36), Color.rgb(217, 119, 6), Color.argb(220, 255, 255, 255), 8f)
                setOnClickListener {
                    try {
                        startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                    } catch (_: Exception) {
                        Toast.makeText(this@MainActivity, "Open Android Bluetooth Settings", Toast.LENGTH_SHORT).show()
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        card.addView(hidA2dpWarningCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(makeActionPill("1. Make Discoverable", false) {
            ensureBtDiscoverPermissionAndAdvertise()
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        row1.addView(makeActionPill("2. Pick Paired TV", false) {
            ensureBtConnectPermissionAndPick()
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(row1, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        card.addView(makeActionPill("3. Connect TV Remote", true, RemotePrefs.ENGINE_UNIVERSAL_HID) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), REQ_BT_CONNECT)
            } else {
                BluetoothHidController.connect(this, prefs.hidDeviceAddress, prefs.hidDeviceName)
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // Auto-Reconnect Toggle Row
        hidAutoReconnectSwitch = Switch(this).apply {
            isChecked = prefs.autoReconnectHid
            showText = false
            setOnCheckedChangeListener { _, checked ->
                if (!suppressAutoReconnectSwitch) {
                    prefs.autoReconnectHid = checked
                }
            }
        }
        val autoReconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.argb(95, 22, 26, 62))
                cornerRadius = dpF(10f)
                setStroke(dp(1), Color.argb(90, 167, 139, 250))
            }
            addView(LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@MainActivity).apply {
                    text = "Auto-Reconnect on Key Press"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.WHITE)
                })
                addView(TextView(this@MainActivity).apply {
                    text = "Wakes paired TV HID link automatically"
                    textSize = 9.5f
                    setTextColor(Color.argb(180, 210, 200, 255))
                })
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
            addView(hidAutoReconnectSwitch, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { hidAutoReconnectSwitch.isChecked = !hidAutoReconnectSwitch.isChecked }
        }
        card.addView(autoReconRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        val fixRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fixRow.addView(makeActionPill("BT Settings", false) {
            try {
                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "Open Android Bluetooth Settings", Toast.LENGTH_SHORT).show()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
        fixRow.addView(makeActionPill("Reset HID", false) {
            BluetoothHidController.ensureRegistered(this, forceReset = true)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        card.addView(fixRow, LinearLayout.LayoutParams(-1, -2))

        hidFixTipCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.argb(95, 190, 48, 66))
                cornerRadius = dpF(10f)
                setStroke(dp(1), Color.argb(180, 255, 140, 155))
            }
            addView(TextView(this@MainActivity).apply {
                text = "FIX INSTANT DISCONNECT / AUDIO MODE (3 STEPS)"
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(255, 200, 206))
            })
            addView(TextView(this@MainActivity).apply {
                text = "1. Unpair/Forget the TV in Phone BT Settings AND unpair phone on TV.\n2. Tap '1. Make Discoverable' here while HID is ready.\n3. On TV: Remotes & Accessories → Add accessory → pick this phone."
                textSize = 10.5f
                setTextColor(Color.rgb(255, 232, 235))
                setPadding(0, dp(3), 0, 0)
            })
        }
        card.addView(hidFixTipCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return box
    }

    private fun buildWifiPanel(): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(18, 38, 66), Color.rgb(12, 22, 46))
            ).apply {
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(150, 0, 229, 255))
            }
        }
        card.addView(TextView(this).apply {
            text = "MODE 3: WI-FI TV (NATIVE ANDROID TV v2 & BRIDGE)"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(125, 240, 255))
        })
        wifiStatusTv = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(4), 0, dp(4))
        }
        card.addView(wifiStatusTv)

        wifiSavedTvsLabel = TextView(this).apply {
            text = "SAVED RECENT TVS (TAP TO CONNECT • HOLD TO REMOVE)"
            textSize = 9f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.argb(175, 165, 215, 240))
            setPadding(0, dp(2), 0, dp(4))
            visibility = View.GONE
        }
        card.addView(wifiSavedTvsLabel)
        wifiSavedTvsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val savedScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(wifiSavedTvsRow)
        }
        card.addView(savedScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        wifiHostInput = EditText(this).apply {
            hint = "TV IP (or IP:Port)"
            setText(prefs.wifiHost)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(145, 180, 210, 245))
            setSingleLine(true)
            textSize = 12.5f
            inputType = InputType.TYPE_CLASS_TEXT
        }
        wifiPortInput = EditText(this).apply {
            hint = "Port"
            setText(prefs.wifiPort.toString())
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(145, 180, 210, 245))
            setSingleLine(true)
            textSize = 12.5f
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        wifiPairInput = EditText(this).apply {
            hint = "PIN"
            setText(prefs.wifiPairCode)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.argb(145, 180, 210, 245))
            setSingleLine(true)
            textSize = 12.5f
            inputType = InputType.TYPE_CLASS_TEXT
        }
        inputRow.addView(wifiHostInput, LinearLayout.LayoutParams(0, -2, 2.0f).apply { rightMargin = dp(6) })
        inputRow.addView(wifiPortInput, LinearLayout.LayoutParams(0, -2, 0.95f).apply { rightMargin = dp(6) })
        inputRow.addView(wifiPairInput, LinearLayout.LayoutParams(0, -2, 0.85f))
        card.addView(inputRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makeActionPill("Connect", true, RemotePrefs.ENGINE_WIFI) {
            saveWifiInputs()
            if (RemoteTransportManager.isNativeAtvPort(prefs.wifiPort) &&
                prefs.wifiHost.isNotBlank() &&
                !AndroidTvRemoteV2.isHostPaired(this, prefs.wifiHost)
            ) {
                startNativeAtvPairingFlow(prefs.wifiHost)
            } else {
                RemoteTransportManager.connectWifi(prefs.wifiHost, prefs.wifiPort, prefs.wifiPairCode, this)
            }
        }, LinearLayout.LayoutParams(0, -2, 1.0f).apply { rightMargin = dp(4) })
        btnRow.addView(makeActionPill("Auto Scan", false) {
            saveWifiInputs()
            showScanWifiTvDialog()
        }, LinearLayout.LayoutParams(0, -2, 1.0f).apply { rightMargin = dp(4) })
        btnRow.addView(makeActionPill("TV Code", false) {
            showTvBridgeCodeDialog()
        }, LinearLayout.LayoutParams(0, -2, 0.85f))
        card.addView(btnRow)

        card.addView(TextView(this).apply {
            text = "Native Android TV (6466/6467 TLS PIN — zero TV app) & Bridge (7079). Works over Hotspot & Wi-Fi."
            textSize = 10f
            setTextColor(Color.argb(165, 180, 222, 245))
            setPadding(0, dp(6), 0, 0)
        })

        box.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        return box
    }

    private fun refreshSavedWifiTvs() {
        if (!::wifiSavedTvsRow.isInitialized) return
        val saved = prefs.getSavedWifiTvs()
        wifiSavedTvsRow.removeAllViews()
        if (saved.isEmpty()) {
            wifiSavedTvsLabel.visibility = View.GONE
            return
        }
        wifiSavedTvsLabel.visibility = View.VISIBLE
        saved.forEach { tv ->
            val chip = TextView(this).apply {
                text = "${tv.name} • ${tv.host}:${tv.port}"
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(205, 245, 255))
                setPadding(dp(10), dp(7), dp(10), dp(7))
                background = makeSelectableBg(Color.rgb(20, 52, 82), Color.rgb(12, 32, 54), Color.argb(145, 0, 229, 255), 10f)
                setOnClickListener {
                    wifiHostInput.setText(tv.host)
                    wifiPortInput.setText(tv.port.toString())
                    wifiPairInput.setText(tv.pairCode)
                    saveWifiInputs()
                    if (RemoteTransportManager.isNativeAtvPort(tv.port) &&
                        !AndroidTvRemoteV2.isHostPaired(this@MainActivity, tv.host)
                    ) {
                        startNativeAtvPairingFlow(tv.host)
                    } else {
                        RemoteTransportManager.connectWifi(tv.host, tv.port, tv.pairCode, this@MainActivity)
                    }
                }
                setOnLongClickListener {
                    prefs.removeSavedWifiTv(tv.host, tv.port)
                    Toast.makeText(this@MainActivity, "Removed ${tv.name}", Toast.LENGTH_SHORT).show()
                    refreshSavedWifiTvs()
                    true
                }
            }
            attachPressBounce(chip, 0.94f)
            wifiSavedTvsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
        }
    }

    private fun makeTabButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(dp(6), dp(9), dp(6), dp(9))
        setOnClickListener { onClick() }
        attachPressBounce(this, 0.94f)
    }

    private fun makeActionPill(
        label: String,
        primary: Boolean,
        accentEngine: String = prefs.engineMode,
        onClick: () -> Unit
    ): TextView {
        val accent = modeAccentColor(accentEngine)
        return TextView(this).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = makeSelectableBg(
                topCol = if (primary) brighten(accent, 0.72f) else Color.rgb(34, 46, 82),
                botCol = if (primary) brighten(accent, 0.42f) else Color.rgb(20, 28, 52),
                strokeCol = if (primary) Color.argb(215, 255, 255, 255) else Color.argb(120, 148, 197, 253),
                cornerDp = 11f
            )
            setOnClickListener { onClick() }
            attachPressBounce(this, 0.95f)
        }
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

    private fun styleTab(tv: TextView, active: Boolean, accent: Int) {
        tv.setTextColor(if (active) Color.WHITE else Color.rgb(160, 185, 225))
        tv.background = if (active) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(brighten(accent, 0.72f), brighten(accent, 0.42f))
            ).apply {
                cornerRadius = dpF(11f)
                setStroke(dp(1), Color.argb(210, 255, 255, 255))
            }
        } else null
    }

    private fun refreshStatus() {
        val engine = prefs.engineMode
        val accent = modeAccentColor(engine)

        // Hero card mode styling
        heroCard.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(
                Color.argb(225, 24, 28, 60),
                Color.argb(225, 12, 16, 36)
            )
        ).apply {
            cornerRadius = dpF(20f)
            setStroke(dp(1), Color.argb(210, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        heroModeTagTv.text = when (engine) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> "UNIVERSAL BT HID"
            RemotePrefs.ENGINE_WIFI -> "WI-FI TV BRIDGE"
            else -> "MOBILE TEST MODE"
        }
        heroModeTagTv.setTextColor(accent)
        heroModeTagTv.background = GradientDrawable().apply {
            setColor(Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)))
            cornerRadius = dpF(7f)
            setStroke(dp(1), Color.argb(165, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }
        heroOpenRemoteBtn.background = makeSelectableBg(
            brighten(accent, 0.76f),
            brighten(accent, 0.44f),
            Color.argb(220, 255, 255, 255),
            12f
        )

        styleTab(tabMobileTestTv, engine == RemotePrefs.ENGINE_BROADCAST, modeAccentColor(RemotePrefs.ENGINE_BROADCAST))
        styleTab(tabUniversalTv, engine == RemotePrefs.ENGINE_UNIVERSAL_HID, modeAccentColor(RemotePrefs.ENGINE_UNIVERSAL_HID))
        styleTab(tabWifiTv, engine == RemotePrefs.ENGINE_WIFI, modeAccentColor(RemotePrefs.ENGINE_WIFI))

        mobileTestPanel.visibility = if (engine == RemotePrefs.ENGINE_BROADCAST) View.VISIBLE else View.GONE
        universalPanel.visibility = if (engine == RemotePrefs.ENGINE_UNIVERSAL_HID) View.VISIBLE else View.GONE
        wifiPanel.visibility = if (engine == RemotePrefs.ENGINE_WIFI) View.VISIBLE else View.GONE

        // Permissions state & smart auto-collapse
        val canOverlay = Settings.canDrawOverlays(this)
        val accessEnabled = isAccessibilityEnabled()
        val permCount = (if (canOverlay) 1 else 0) + (if (accessEnabled) 1 else 0)

        overlayStatusTv.text = if (canOverlay) "✓ Granted" else "Tap to Grant Overlay Permission"
        overlayStatusTv.setTextColor(if (canOverlay) Color.rgb(74, 240, 162) else Color.rgb(255, 130, 130))
        accessStatusTv.text = if (accessEnabled) "✓ Active" else "Tap to Enable Overlay Watcher"
        accessStatusTv.setTextColor(if (accessEnabled) Color.rgb(74, 240, 162) else Color.rgb(255, 195, 95))

        permsSummaryTv.text = if (permCount == 2) "✓ 2/2 Ready" else "⚠ $permCount/2 Granted — tap to set up"
        permsSummaryTv.setTextColor(if (permCount == 2) Color.rgb(74, 240, 162) else Color.rgb(255, 195, 95))
        if (!permsUserToggled) {
            permsExpanded = permCount < 2
        }
        applyCollapsibleState(permsSectionContent, permsChevronTv, permsExpanded)

        when {
            !canOverlay && engine == RemotePrefs.ENGINE_BROADCAST ->
                readinessBannerTv.text = "Grant Display Over Other Apps to show the floating remote."
            !accessEnabled && engine == RemotePrefs.ENGINE_BROADCAST ->
                readinessBannerTv.text = "Enable Accessibility Watcher for auto-show & auto-keyboard."
            engine == RemotePrefs.ENGINE_BROADCAST ->
                readinessBannerTv.text = "Gboard stays untouched • Ready for TvRemoteBridge.kt testing."
            engine == RemotePrefs.ENGINE_UNIVERSAL_HID ->
                readinessBannerTv.text = "3-in-1 BT HID: Keyboard + TV Keys + Air Mouse Cursor (no TV app)."
            else ->
                readinessBannerTv.text = "Tap Auto Scan to find Android TV over Wi-Fi or Hotspot (zero TV app needed)."
        }

        val enabled = prefs.isSimulatorEnabled
        simToggleTv.text = if (enabled) "● ON (Overlay Active)" else "○ OFF (Paused)"
        simToggleTv.setTextColor(if (enabled) Color.rgb(74, 240, 162) else Color.rgb(255, 165, 110))

        val padShort = when (prefs.overlayMode) {
            RemotePrefs.MODE_GESTURE -> "Swipe"
            RemotePrefs.MODE_CURSOR -> "Cursor"
            else -> "D-Pad"
        }
        modeValueTv.text = when (prefs.overlayMode) {
            RemotePrefs.MODE_GESTURE -> "Swipe Gesture Trackpad"
            RemotePrefs.MODE_CURSOR -> "Air Mouse / Cursor Pad"
            else -> "Circular D-Pad Ring (▲ ▼ ◀ ▶ OK)"
        }
        qwertyDefaultTv.text = if (prefs.overlayExpandedQwerty) "Expanded (Keyboard open below Play)" else "Compact (Tap Open Keyboard on remote)"
        autoQwertyTv.text = if (prefs.autoQwertyOnTextFocus) "● ON (Auto-Switch on Search / EditText)" else "○ OFF (Manual Toggle Only)"
        autoQwertyTv.setTextColor(if (prefs.autoQwertyOnTextFocus) Color.rgb(74, 240, 162) else Color.rgb(180, 195, 220))
        overlayScaleTv.text = "${(prefs.overlayScale * 100).toInt()}% Scale (Tap to Reset 100%)"
        layoutSummaryTv.text = "${prefs.layoutConfig.summaryText()} • Tap to edit"

        settingsSummaryTv.text = "$padShort • ${(prefs.overlayScale * 100).toInt()}% scale • ${prefs.overlayOpacity}% opacity • Overlay ${if (enabled) "ON" else "OFF"}"
        applyCollapsibleState(settingsSectionContent, settingsChevronTv, settingsExpanded)

        val isColorful = prefs.isColorfulTheme
        colorfulToggleTv.text = if (isColorful) "● ON (Vibrant Neon Remote)" else "○ OFF (Classic Dark Slate)"
        colorfulToggleTv.setTextColor(if (isColorful) accent else Color.rgb(190, 200, 220))
        if (::colorfulSwitch.isInitialized && colorfulSwitch.isChecked != isColorful) {
            suppressColorfulSwitch = true
            colorfulSwitch.isChecked = isColorful
            suppressColorfulSwitch = false
        }
        if (::rootScroll.isInitialized) {
            rootScroll.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) intArrayOf(Color.rgb(18, 16, 44), Color.rgb(7, 10, 24))
                else intArrayOf(Color.rgb(12, 16, 28), Color.rgb(6, 9, 18))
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
        refreshMainShortcuts()
        refreshConnectionStatuses()
    }

    private fun refreshConnectionStatuses() {
        val summary = RemoteTransportManager.getConnectionSummary(this, prefs)
        connectedDeviceTv.text = "● ${summary.fullBanner}"
        connectedDeviceTv.setTextColor(
            when (summary.mode) {
                RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> Color.rgb(251, 191, 36)
                RemoteTransportManager.ConnectionMode.WIFI_NATIVE_V2,
                RemoteTransportManager.ConnectionMode.WIFI_BRIDGE_V2,
                RemoteTransportManager.ConnectionMode.BT_HID_INPUT,
                RemoteTransportManager.ConnectionMode.MOBILE_TEST -> if (summary.isActive) Color.rgb(74, 240, 162) else Color.rgb(255, 195, 95)
                else -> Color.rgb(255, 195, 95)
            }
        )
        val col = summary.badgeColor
        heroModeTagTv.text = summary.modeBadge.ifBlank {
            when (prefs.engineMode) {
                RemotePrefs.ENGINE_UNIVERSAL_HID -> "UNIVERSAL BT HID"
                RemotePrefs.ENGINE_WIFI -> "WI-FI TV BRIDGE"
                else -> "MOBILE TEST MODE"
            }
        }
        heroModeTagTv.setTextColor(col)
        heroModeTagTv.background = GradientDrawable().apply {
            setColor(Color.argb(46, Color.red(col), Color.green(col), Color.blue(col)))
            cornerRadius = dpF(7f)
            setStroke(dp(1), Color.argb(165, Color.red(col), Color.green(col), Color.blue(col)))
        }
        disconnectTvBtn.visibility = if (RemoteTransportManager.isExternalConnected(prefs.engineMode)) View.VISIBLE else View.GONE

        hidDeviceTv.text = if (prefs.hidDeviceName.isNotBlank()) "Paired TV: ${prefs.hidDeviceName}" else "No TV Selected yet"
        if (::hidCapabilitiesTv.isInitialized) {
            val tx = BluetoothHidController.txPacketCount
            val mOk = BluetoothHidController.mouseTxOkCount
            val mFail = BluetoothHidController.mouseTxFailCount
            hidCapabilitiesTv.text = when {
                BluetoothHidController.isConnected() && mFail > 0 ->
                    "Mouse rejected ($mFail fail) • Unpair & re-pair TV for cursor"
                BluetoothHidController.isConnected() && tx > 0 ->
                    "Keyboard + TV + Mouse • TX:$tx (Mouse:$mOk)"
                else ->
                    "Keyboard + 16-bit TV Keys + Air Mouse Cursor"
            }
            hidCapabilitiesTv.setTextColor(
                if (mFail > 0) Color.rgb(255, 132, 148) else Color.rgb(196, 181, 253)
            )
        }
        hidStatusTv.text = "Status: ${BluetoothHidController.status}"
        hidStatusTv.setTextColor(
            when {
                BluetoothHidController.isConnected() -> Color.rgb(74, 240, 162)
                BluetoothHidController.lastFailureNeedsRepair || BluetoothHidController.mouseTxFailCount > 0 -> Color.rgb(255, 132, 148)
                else -> Color.rgb(255, 195, 95)
            }
        )
        if (::hidA2dpWarningCard.isInitialized) {
            hidA2dpWarningCard.visibility = if (BluetoothHidController.isA2dpAudioConflict) View.VISIBLE else View.GONE
        }
        if (::hidAutoReconnectSwitch.isInitialized && hidAutoReconnectSwitch.isChecked != prefs.autoReconnectHid) {
            suppressAutoReconnectSwitch = true
            hidAutoReconnectSwitch.isChecked = prefs.autoReconnectHid
            suppressAutoReconnectSwitch = false
        }
        if (::hidFixTipCard.isInitialized) {
            hidFixTipCard.visibility = if (BluetoothHidController.lastFailureNeedsRepair || BluetoothHidController.mouseTxFailCount > 0) View.VISIBLE else View.GONE
        }

        val useNativeStatus = AndroidTvRemoteV2.isConnected() ||
            AndroidTvRemoteV2.isPairingActive ||
            RemoteTransportManager.isNativeAtvPort(prefs.wifiPort)
        val displayStatus = if (useNativeStatus) AndroidTvRemoteV2.status else RemoteTransportManager.wifiStatus
        val activePing = if (AndroidTvRemoteV2.isConnected()) AndroidTvRemoteV2.pingMs else RemoteTransportManager.wifiPingMs
        val pingSuffix = if (RemoteTransportManager.isWifiConnected() && activePing >= 0) {
            " • ${activePing}ms"
        } else ""
        wifiStatusTv.text = "Status: $displayStatus$pingSuffix"
        wifiStatusTv.setTextColor(
            when {
                RemoteTransportManager.wifiAuthFailed ||
                    (useNativeStatus && AndroidTvRemoteV2.lastError.isNotEmpty() && !AndroidTvRemoteV2.isConnected()) ->
                    Color.rgb(255, 132, 148)
                RemoteTransportManager.isWifiConnected() -> Color.rgb(74, 240, 162)
                else -> Color.rgb(255, 195, 95)
            }
        )
        refreshSavedWifiTvs()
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
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth is not available on this phone.", Toast.LENGTH_LONG).show()
            return
        }
        if (!adapter.isEnabled) {
            try {
                startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                Toast.makeText(this, "Turn ON Bluetooth, then tap '1. Make Discoverable' again.", Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this, "Turn ON Bluetooth in Settings first.", Toast.LENGTH_LONG).show()
            }
            return
        }
        BluetoothHidController.ensureRegistered(this)
        BluetoothHidController.startBleAdvertising(this)
        val discoverIntent = Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 180)
        }
        try {
            startActivity(discoverIntent)
            Toast.makeText(this, "BLE HID + Bluetooth discoverable active (3 mins). On TV: Remotes & Accessories → Add accessory → pick this phone!", Toast.LENGTH_LONG).show()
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
        val pairedRaw = try {
            adapter.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
        if (pairedRaw.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth TV found. Tap '1. Make Discoverable' and pair from TV settings.", Toast.LENGTH_LONG).show()
            return
        }
        val paired = pairedRaw.sortedByDescending { BluetoothHidController.isLikelyTvDevice(it) }
        val labels = paired.map {
            val name = try { it.name } catch (_: SecurityException) { "TV Device" } ?: "TV Device"
            val cls = BluetoothHidController.describeDeviceClass(it)
            val sel = if (it.address.equals(prefs.hidDeviceAddress, ignoreCase = true)) "  (Selected)" else ""
            val tvTag = if (BluetoothHidController.isLikelyTvDevice(it)) "★ " else ""
            "$tvTag$name$sel\n$cls • ${it.address}"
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
            .setNegativeButton("Cancel", null)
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

    private fun showScanWifiTvDialog() {
        val foundList = mutableListOf<RemoteTransportManager.DiscoveredTv>()
        val displayItems = mutableListOf<String>()
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, displayItems)

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val statusHeader = TextView(this).apply {
            text = "Scanning Wi-Fi & Hotspot (Android TV 6466 + Bridge 7079)..."
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(0, 145, 190))
            setPadding(0, 0, 0, dp(8))
        }
        val listView = ListView(this).apply {
            this.adapter = adapter
        }
        container.addView(statusHeader, LinearLayout.LayoutParams(-1, -2))
        container.addView(listView, LinearLayout.LayoutParams(-1, dp(290)))

        val dialog = AlertDialog.Builder(this)
            .setTitle("Discover Wi-Fi TVs")
            .setView(container)
            .setNegativeButton("Close") { _, _ ->
                RemoteTransportManager.cancelWifiScan()
            }
            .create()

        dialog.setOnDismissListener {
            RemoteTransportManager.cancelWifiScan()
        }

        fun formatEntry(tv: RemoteTransportManager.DiscoveredTv): String {
            val tag = if (tv.isDirectBridge || tv.kind == RemoteTransportManager.DiscoveredKind.NATIVE_ATV) "★ " else ""
            return "$tag${tv.name}\n${tv.host}:${tv.port} • ${tv.source} • ${tv.badgeLabel}"
        }

        fun refreshList() {
            foundList.sortWith(compareBy<RemoteTransportManager.DiscoveredTv> {
                when (it.kind) {
                    RemoteTransportManager.DiscoveredKind.NATIVE_ATV -> 0
                    RemoteTransportManager.DiscoveredKind.BRIDGE -> 1
                    else -> 2
                }
            }.thenBy { it.name.lowercase() })
            displayItems.clear()
            foundList.forEach { displayItems.add(formatEntry(it)) }
            adapter.notifyDataSetChanged()
        }

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position !in foundList.indices) return@setOnItemClickListener
            val selected = foundList[position]
            RemoteTransportManager.cancelWifiScan()
            dialog.dismiss()
            when (selected.kind) {
                RemoteTransportManager.DiscoveredKind.NATIVE_ATV -> {
                    wifiHostInput.setText(selected.host)
                    wifiPortInput.setText(AndroidTvRemoteV2.PORT_REMOTE.toString())
                    saveWifiInputs()
                    if (AndroidTvRemoteV2.isHostPaired(this, selected.host)) {
                        AlertDialog.Builder(this)
                            .setTitle(selected.name)
                            .setMessage("${selected.host} is already paired with this phone.\n\nConnect directly on port 6466, or re-pair with a new 6-char PIN on TV?")
                            .setPositiveButton("Connect") { _, _ ->
                                RemoteTransportManager.connectWifi(selected.host, AndroidTvRemoteV2.PORT_REMOTE, "", this)
                            }
                            .setNeutralButton("Re-Pair PIN") { _, _ ->
                                startNativeAtvPairingFlow(selected.host)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        startNativeAtvPairingFlow(selected.host)
                    }
                }
                RemoteTransportManager.DiscoveredKind.BRIDGE -> {
                    wifiHostInput.setText(selected.host)
                    wifiPortInput.setText(selected.port.toString())
                    saveWifiInputs()
                    RemoteTransportManager.connectWifi(selected.host, selected.port, prefs.wifiPairCode, this)
                }
                else -> {
                    val reason = when (selected.kind) {
                        RemoteTransportManager.DiscoveredKind.CAST ->
                            "${selected.name} (${selected.host}:${selected.port}) exposes a Cast info port (not a D-Pad remote port).\n\nFor instant remote control with zero TV app, pick the Android TV (6466) entry or use Universal BT HID."
                        else ->
                            "${selected.name} (${selected.host}:${selected.port}) is an ADB debug port (requires ADB authentication).\n\nUse Android TV Native (6466) or Universal BT HID for remote control."
                    }
                    AlertDialog.Builder(this)
                        .setTitle(selected.badgeLabel)
                        .setMessage(reason)
                        .setPositiveButton("Use BT HID") { _, _ ->
                            selectEngineTab(RemotePrefs.ENGINE_UNIVERSAL_HID)
                        }
                        .setNeutralButton("TV Code (v2)") { _, _ ->
                            showTvBridgeCodeDialog()
                        }
                        .setNegativeButton("Fill IP Anyway") { _, _ ->
                            wifiHostInput.setText(selected.host)
                            wifiPortInput.setText(selected.port.toString())
                            saveWifiInputs()
                        }
                        .show()
                }
            }
        }

        dialog.show()

        RemoteTransportManager.scanLocalTvNetwork(
            this,
            onDeviceFound = { tv ->
                if (!dialog.isShowing) return@scanLocalTvNetwork
                val existingIdx = foundList.indexOfFirst { it.uniqueKey == tv.uniqueKey }
                if (existingIdx >= 0) {
                    foundList[existingIdx] = tv
                } else {
                    foundList.add(tv)
                }
                refreshList()
                statusHeader.text = "Scanning... Found ${foundList.size} device(s)"
            },
            onScanFinished = { total ->
                if (!dialog.isShowing) return@scanLocalTvNetwork
                statusHeader.text = if (total == 0) {
                    "No TV found. Check same Wi-Fi/Hotspot or use TV Code / BT HID."
                } else {
                    "Scan complete • $total device(s) found. Tap to select."
                }
            }
        )
    }

    private fun startNativeAtvPairingFlow(host: String) {
        val cleanHost = host.trim()
        if (cleanHost.isEmpty()) {
            Toast.makeText(this, "Enter TV IP address or tap Auto Scan first.", Toast.LENGTH_SHORT).show()
            return
        }
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("Pairing Android TV")
            .setMessage("Connecting to $cleanHost:${AndroidTvRemoteV2.PORT_PAIRING}...\nLook at your TV screen for the 6-character code.")
            .setCancelable(true)
            .setNegativeButton("Cancel") { _, _ ->
                RemoteTransportManager.cancelNativeAtvPairing()
            }
            .create()
        progressDialog.setOnCancelListener {
            RemoteTransportManager.cancelNativeAtvPairing()
        }
        progressDialog.show()

        RemoteTransportManager.startNativeAtvPairing(
            this,
            cleanHost,
            onPinPromptReady = {
                if (isFinishing || isDestroyed) return@startNativeAtvPairing
                if (progressDialog.isShowing) progressDialog.dismiss()

                val pinBox = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(10), dp(20), dp(4))
                }
                val pinInput = EditText(this).apply {
                    hint = "E.g. A1B2C3"
                    typeface = Typeface.MONOSPACE
                    textSize = 20f
                    gravity = Gravity.CENTER
                    setSingleLine(true)
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    filters = arrayOf(android.text.InputFilter.AllCaps(), android.text.InputFilter.LengthFilter(6))
                }
                pinBox.addView(pinInput, LinearLayout.LayoutParams(-1, -2))

                val pinDialog = AlertDialog.Builder(this)
                    .setTitle("Enter TV Pairing Code")
                    .setMessage("Type the 6-character HEX code (0–9, A–F) shown on your TV:")
                    .setView(pinBox)
                    .setCancelable(true)
                    .setPositiveButton("Pair & Connect") { _, _ ->
                        val code = pinInput.text.toString().trim()
                        RemoteTransportManager.submitNativeAtvPairingCode(
                            this,
                            code,
                            onPairedAndConnected = {
                                if (isFinishing || isDestroyed) return@submitNativeAtvPairingCode
                                prefs.rememberWifiTv("Android TV", cleanHost, AndroidTvRemoteV2.PORT_REMOTE, "")
                                Toast.makeText(this, "Paired & connected to Android TV ($cleanHost)!", Toast.LENGTH_LONG).show()
                                refreshConnectionStatuses()
                            },
                            onError = { errMsg ->
                                if (isFinishing || isDestroyed) return@submitNativeAtvPairingCode
                                Toast.makeText(this, "Pairing failed: $errMsg", Toast.LENGTH_LONG).show()
                                refreshConnectionStatuses()
                            }
                        )
                    }
                    .setNegativeButton("Cancel") { _, _ ->
                        RemoteTransportManager.cancelNativeAtvPairing()
                    }
                    .create()
                pinDialog.setOnCancelListener {
                    RemoteTransportManager.cancelNativeAtvPairing()
                }
                pinDialog.show()
            },
            onError = { errMsg ->
                if (isFinishing || isDestroyed) return@startNativeAtvPairing
                if (progressDialog.isShowing) progressDialog.dismiss()
                Toast.makeText(this, "Could not start TV pairing: $errMsg", Toast.LENGTH_LONG).show()
                refreshConnectionStatuses()
            }
        )
    }

    private fun saveWifiInputs() {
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
        if (launchIntent != null) startActivity(launchIntent)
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
                filtered = if (q.isEmpty()) allEntries else allEntries.filter {
                    it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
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
