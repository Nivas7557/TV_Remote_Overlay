package shree.tvremote

import android.animation.LayoutTransition
import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class HandheldRemoteActivity : Activity() {

    private lateinit var prefs: RemotePrefs
    private lateinit var statusTv: TextView
    private lateinit var disconnectBtn: TextView
    private var showQwerty = false
    private lateinit var qwertyContainer: LinearLayout
    private lateinit var qwertyToggleBtn: TextView
    private val handler = Handler(Looper.getMainLooper())

    private val statusListener: () -> Unit = { updateStatusBanner() }
    private val textFocusListener: (Boolean) -> Unit = { focused ->
        if (prefs.autoQwertyOnTextFocus && prefs.engineMode == RemotePrefs.ENGINE_WIFI) {
            setQwertyVisible(focused)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        RemoteTransportManager.addStatusListener(statusListener)
        RemoteTransportManager.addTextFocusListener(textFocusListener)
        if (prefs.autoQwertyOnTextFocus &&
            RemoteTransportManager.remoteTextFieldFocused &&
            prefs.engineMode == RemotePrefs.ENGINE_WIFI
        ) {
            setQwertyVisible(true)
        }
        updateStatusBanner()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
        RemoteTransportManager.removeStatusListener(statusListener)
        RemoteTransportManager.removeTextFocusListener(textFocusListener)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun setQwertyVisible(visible: Boolean) {
        showQwerty = visible
        if (::qwertyContainer.isInitialized) {
            qwertyContainer.visibility = if (visible) View.VISIBLE else View.GONE
        }
        if (::qwertyToggleBtn.isInitialized) {
            qwertyToggleBtn.text = if (visible) "▾ Hide Keys" else "⌨ QWERTY"
        }
    }

    private fun buildUi() {
        val isColorful = prefs.isColorfulTheme

        val scroll = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) intArrayOf(Color.rgb(22, 16, 52), Color.rgb(8, 12, 28))
                else intArrayOf(Color.rgb(12, 18, 38), Color.rgb(6, 10, 22))
            )
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
                insets
            }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(18), dp(16), dp(18), dp(26))
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                enableTransitionType(LayoutTransition.APPEARING)
                enableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(220L)
            }
        }

        // Header
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "‹ Back"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isColorful) Color.rgb(0, 242, 254) else Color.rgb(155, 205, 255))
            setPadding(dp(6), dp(8), dp(12), dp(8))
            setOnClickListener { finish() }
        })
        headerRow.addView(TextView(this).apply {
            text = "TV Remote"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        qwertyToggleBtn = TextView(this).apply {
            text = "⌨ QWERTY"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isColorful) intArrayOf(Color.rgb(0, 198, 255), Color.rgb(124, 58, 237))
                else intArrayOf(Color.rgb(42, 96, 195), Color.rgb(30, 70, 155))
            ).apply {
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.argb(180, 255, 255, 255))
            }
            setOnClickListener {
                setQwertyVisible(!showQwerty)
            }
        }
        headerRow.addView(qwertyToggleBtn)
        root.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        // Status Card
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(if (isColorful) Color.rgb(26, 28, 66) else Color.rgb(22, 34, 68))
                cornerRadius = dpF(12f)
                setStroke(dp(1), if (isColorful) Color.rgb(0, 220, 255) else Color.rgb(80, 175, 255))
            }
        }
        statusTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
        }
        disconnectBtn = TextView(this).apply {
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
        statusCard.addView(statusTv, LinearLayout.LayoutParams(0, -2, 1f))
        statusCard.addView(disconnectBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        root.addView(statusCard, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        // Authentic Remote Body Shell
        val bodyShell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(16), dp(18), dp(16), dp(20))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isColorful) intArrayOf(Color.rgb(30, 24, 68), Color.rgb(14, 22, 54), Color.rgb(9, 13, 32))
                else intArrayOf(Color.rgb(26, 34, 56), Color.rgb(14, 18, 32))
            ).apply {
                cornerRadius = dpF(28f)
                setStroke(
                    dp(2),
                    if (isColorful) Color.rgb(0, 225, 255) else Color.argb(145, 148, 163, 184)
                )
            }
        }

        // 1. Top TV Action Strip: Power (Ruby) • Settings • Input (Emerald)
        val topBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val powerBtn = makePillKey(
            "⏻ POWER",
            if (isColorful) intArrayOf(Color.rgb(255, 42, 85), Color.rgb(180, 18, 52))
            else intArrayOf(Color.rgb(175, 42, 62), Color.rgb(112, 24, 38)),
            Color.argb(190, 255, 175, 190),
            12f
        ) { sendKey(it, KeyEvent.KEYCODE_POWER) }

        val settingsBtn = makePillKey(
            "⚙ SET",
            if (isColorful) intArrayOf(Color.rgb(99, 102, 241), Color.rgb(67, 56, 202))
            else intArrayOf(Color.rgb(42, 52, 78), Color.rgb(24, 30, 48)),
            if (isColorful) Color.rgb(199, 210, 254) else Color.argb(135, 160, 190, 225),
            11.5f
        ) { sendKey(it, KeyEvent.KEYCODE_SETTINGS) }

        val inputBtn = makePillKey(
            "INPUT",
            if (isColorful) intArrayOf(Color.rgb(16, 185, 129), Color.rgb(5, 118, 84))
            else intArrayOf(Color.rgb(42, 58, 86), Color.rgb(24, 34, 52)),
            if (isColorful) Color.rgb(167, 243, 208) else Color.argb(135, 160, 190, 225),
            12f
        ) { sendKey(it, KeyEvent.KEYCODE_TV_INPUT) }

        topBtnRow.addView(powerBtn, LinearLayout.LayoutParams(0, dp(42), 1.1f).apply { rightMargin = dp(8) })
        topBtnRow.addView(settingsBtn, LinearLayout.LayoutParams(0, dp(42), 0.9f).apply { rightMargin = dp(8) })
        topBtnRow.addView(inputBtn, LinearLayout.LayoutParams(0, dp(42), 1.0f))
        bodyShell.addView(topBtnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        // 2. Large Tactile D-Pad (with hold-to-repeat)
        val dpadBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val keySize = dp(70)
        val gap = dp(9)

        val upBtn = makeBigKey(
            "▲",
            primary = false,
            overrideTextColor = if (isColorful) Color.rgb(0, 242, 254) else Color.WHITE
        ) {}
        attachRepeatTouch(upBtn, KeyEvent.KEYCODE_DPAD_UP)
        dpadBox.addView(upBtn, LinearLayout.LayoutParams(keySize, keySize).apply { bottomMargin = gap })

        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val leftBtn = makeBigKey(
            "◀",
            primary = false,
            overrideTextColor = if (isColorful) Color.rgb(255, 183, 3) else Color.WHITE
        ) {}
        attachRepeatTouch(leftBtn, KeyEvent.KEYCODE_DPAD_LEFT)

        val okBtn = makeBigKey("OK", true) { sendKey(it, KeyEvent.KEYCODE_DPAD_CENTER) }.apply {
            setOnLongClickListener {
                sendKey(it, KeyEvent.KEYCODE_DPAD_CENTER, longPress = true)
                true
            }
        }

        val rightBtn = makeBigKey(
            "▶",
            primary = false,
            overrideTextColor = if (isColorful) Color.rgb(0, 230, 118) else Color.WHITE
        ) {}
        attachRepeatTouch(rightBtn, KeyEvent.KEYCODE_DPAD_RIGHT)

        midRow.addView(leftBtn, LinearLayout.LayoutParams(keySize, keySize).apply { rightMargin = gap })
        midRow.addView(okBtn, LinearLayout.LayoutParams(keySize, keySize).apply { rightMargin = gap })
        midRow.addView(rightBtn, LinearLayout.LayoutParams(keySize, keySize))
        dpadBox.addView(midRow)

        val downBtn = makeBigKey(
            "▼",
            primary = false,
            overrideTextColor = if (isColorful) Color.rgb(192, 132, 252) else Color.WHITE
        ) {}
        attachRepeatTouch(downBtn, KeyEvent.KEYCODE_DPAD_DOWN)
        dpadBox.addView(downBtn, LinearLayout.LayoutParams(keySize, keySize).apply { topMargin = gap })
        bodyShell.addView(dpadBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        // 3. Essential Navigation Row: Back, Home, Menu
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val navH = dp(46)
        navRow.addView(
            makeBigKey(
                "‹ Back",
                false,
                12.5f,
                overrideTextColor = if (isColorful) Color.rgb(56, 189, 248) else Color.WHITE,
                strokeOverride = if (isColorful) Color.rgb(56, 189, 248) else null
            ) {
                sendKey(it, KeyEvent.KEYCODE_BACK)
                if (showQwerty) setQwertyVisible(false)
            },
            LinearLayout.LayoutParams(0, navH, 1f).apply { rightMargin = dp(8) }
        )
        navRow.addView(
            makeBigKey(
                "⌂ Home",
                false,
                12.5f,
                overrideTextColor = if (isColorful) Color.rgb(255, 195, 45) else Color.WHITE,
                strokeOverride = if (isColorful) Color.rgb(255, 183, 3) else null
            ) {
                sendKey(it, KeyEvent.KEYCODE_HOME)
            },
            LinearLayout.LayoutParams(0, navH, 1f).apply { rightMargin = dp(8) }
        )
        navRow.addView(
            makeBigKey(
                "☰ Menu",
                false,
                12.5f,
                overrideTextColor = if (isColorful) Color.rgb(251, 113, 133) else Color.WHITE,
                strokeOverride = if (isColorful) Color.rgb(251, 113, 133) else null
            ) {
                sendKey(it, KeyEvent.KEYCODE_MENU)
            },
            LinearLayout.LayoutParams(0, navH, 1f)
        )
        bodyShell.addView(navRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        // 4. Authentic Dual Vertical Rockers: [ VOL +/− ]  [ Mute / Play ]  [ CH P+/P− ]
        val rockerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val rockerW = dp(76)
        val rockerH = dp(156)

        val volRocker = makeVerticalRocker(
            rockerW = rockerW,
            rockerH = rockerH,
            topLabel = "+",
            midLabel = "VOL",
            botLabel = "−",
            isVol = true,
            topKeyCode = KeyEvent.KEYCODE_VOLUME_UP,
            midKeyCode = KeyEvent.KEYCODE_VOLUME_MUTE,
            botKeyCode = KeyEvent.KEYCODE_VOLUME_DOWN
        )

        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        centerCol.addView(
            makeBigKey("🔇\nMute", false, 12f) { sendKey(it, KeyEvent.KEYCODE_VOLUME_MUTE) },
            LinearLayout.LayoutParams(dp(82), dp(68)).apply { bottomMargin = dp(14) }
        )
        centerCol.addView(
            makeBigKey("⏯\nPlay", false, 12f) { sendKey(it, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
            LinearLayout.LayoutParams(dp(82), dp(68))
        )

        val chRocker = makeVerticalRocker(
            rockerW = rockerW,
            rockerH = rockerH,
            topLabel = "P+",
            midLabel = "CH",
            botLabel = "P−",
            isVol = false,
            topKeyCode = KeyEvent.KEYCODE_CHANNEL_UP,
            midKeyCode = KeyEvent.KEYCODE_SETTINGS,
            botKeyCode = KeyEvent.KEYCODE_CHANNEL_DOWN
        )

        rockerRow.addView(volRocker, LinearLayout.LayoutParams(rockerW, rockerH).apply { rightMargin = dp(16) })
        rockerRow.addView(centerCol, LinearLayout.LayoutParams(dp(82), rockerH).apply { rightMargin = dp(16) })
        rockerRow.addView(chRocker, LinearLayout.LayoutParams(rockerW, rockerH))
        bodyShell.addView(rockerRow, LinearLayout.LayoutParams(-2, -2))

        root.addView(bodyShell, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        // 5. Expandable QWERTY + Numbers
        qwertyContainer = buildQwertySection().apply { visibility = View.GONE }
        root.addView(qwertyContainer, LinearLayout.LayoutParams(-1, -2))

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeVerticalRocker(
        rockerW: Int,
        rockerH: Int,
        topLabel: String,
        midLabel: String,
        botLabel: String,
        isVol: Boolean,
        topKeyCode: Int,
        midKeyCode: Int,
        botKeyCode: Int
    ): View {
        val isColorful = prefs.isColorfulTheme
        val rocker = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) {
                    if (isVol) intArrayOf(Color.rgb(29, 78, 216), Color.rgb(3, 105, 161), Color.rgb(15, 23, 42))
                    else intArrayOf(Color.rgb(124, 58, 237), Color.rgb(192, 38, 211), Color.rgb(15, 23, 42))
                } else {
                    intArrayOf(Color.rgb(42, 52, 78), Color.rgb(18, 24, 42))
                }
            ).apply {
                cornerRadius = rockerW / 2f
                setStroke(
                    dp(2),
                    if (isColorful) {
                        if (isVol) Color.rgb(0, 242, 254) else Color.rgb(236, 72, 153)
                    } else Color.argb(145, 160, 185, 220)
                )
            }
        }

        val btnH = (rockerH * 0.38f).toInt()
        val midH = rockerH - (btnH * 2)

        val topBtn = TextView(this).apply {
            text = topLabel
            textSize = if (topLabel.length > 1) 16f else 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(topBtn, topKeyCode)

        val midTv = TextView(this).apply {
            text = midLabel
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(
                if (isColorful) {
                    if (isVol) Color.rgb(125, 211, 252) else Color.rgb(240, 171, 252)
                } else Color.rgb(165, 180, 205)
            )
            setOnClickListener { sendKey(it, midKeyCode) }
        }

        val botBtn = TextView(this).apply {
            text = botLabel
            textSize = if (botLabel.length > 1) 16f else 24f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(botBtn, botKeyCode)

        rocker.addView(topBtn, LinearLayout.LayoutParams(-1, btnH))
        rocker.addView(midTv, LinearLayout.LayoutParams(-1, midH))
        rocker.addView(botBtn, LinearLayout.LayoutParams(-1, btnH))
        return rocker
    }

    private fun attachRepeatTouch(view: View, keyCode: Int) {
        var repeatRunnable: Runnable? = null
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.alpha = 0.65f
                    sendKey(v, keyCode)
                    val r = object : Runnable {
                        override fun run() {
                            if (v.isPressed) {
                                sendKey(v, keyCode)
                                handler.postDelayed(this, 130L)
                            }
                        }
                    }
                    repeatRunnable = r
                    handler.postDelayed(r, 340L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    v.alpha = 1.0f
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    true
                }
                else -> false
            }
        }
    }

    private fun buildQwertySection(): LinearLayout {
        val isColorful = prefs.isColorfulTheme
        val dm = resources.displayMetrics
        val keyGap = dp(3)
        val availW = (dm.widthPixels - dp(44)).coerceAtMost(dp(460))
        val keyW = ((availW - keyGap * 9) / 10).coerceIn(dp(28), dp(42))
        val keyH = dp(42)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(12), dp(8), dp(12))
            background = GradientDrawable().apply {
                setColor(if (isColorful) Color.rgb(24, 24, 60) else Color.rgb(18, 28, 56))
                cornerRadius = dpF(18f)
                setStroke(dp(1), if (isColorful) Color.rgb(0, 225, 255) else Color.argb(120, 120, 195, 255))
            }
        }

        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
            listOf("Z", "X", "C", "V", "B", "N", "M", "⌫")
        )
        rows.forEachIndexed { rIdx, keys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val isNum = rIdx == 0
                val w = if (isDel) (keyW * 1.45f).toInt() else keyW
                val colors = when {
                    isDel && isColorful -> intArrayOf(Color.rgb(239, 68, 68), Color.rgb(185, 28, 28))
                    isDel -> intArrayOf(Color.rgb(180, 50, 60), Color.rgb(120, 30, 40))
                    isNum && isColorful -> intArrayOf(Color.rgb(79, 70, 229), Color.rgb(49, 46, 129))
                    isColorful -> intArrayOf(Color.rgb(34, 48, 88), Color.rgb(18, 28, 56))
                    else -> intArrayOf(Color.rgb(36, 44, 66), Color.rgb(20, 26, 42))
                }
                val btn = makePillKey(label, colors, Color.argb(130, 147, 197, 253), 12.5f) { v ->
                    sendText(v, if (isDel) "\b" else label.lowercase())
                }
                row.addView(btn, LinearLayout.LayoutParams(w, keyH).apply {
                    if (idx < keys.lastIndex) rightMargin = keyGap
                })
            }
            box.addView(row, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(5) })
        }

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val spaceColors = if (isColorful) intArrayOf(Color.rgb(2, 132, 199), Color.rgb(3, 105, 161))
        else intArrayOf(Color.rgb(38, 54, 88), Color.rgb(20, 30, 52))
        val doneColors = if (isColorful) intArrayOf(Color.rgb(16, 185, 129), Color.rgb(5, 150, 105))
        else intArrayOf(Color.rgb(54, 134, 240), Color.rgb(30, 82, 190))

        bottomRow.addView(
            makePillKey("SPACE", spaceColors, Color.argb(140, 125, 211, 252), 11.5f) { sendText(it, " ") },
            LinearLayout.LayoutParams((keyW * 5.2f).toInt(), keyH).apply { rightMargin = keyGap }
        )
        bottomRow.addView(
            makePillKey("↵ DONE", doneColors, Color.rgb(110, 231, 183), 11.5f) {
                sendText(it, "\n")
                setQwertyVisible(false)
            },
            LinearLayout.LayoutParams((keyW * 3.4f).toInt(), keyH)
        )
        box.addView(bottomRow)
        return box
    }

    private fun makePillKey(
        label: String,
        gradientColors: IntArray,
        strokeColor: Int,
        sizeSp: Float,
        onClick: (View) -> Unit
    ): TextView = TextView(this).apply {
        text = label
        textSize = sizeSp
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, gradientColors).apply {
            cornerRadius = dpF(12f)
            setStroke(dp(1), strokeColor)
        }
        setOnClickListener { onClick(it) }
    }

    private fun makeBigKey(
        label: String,
        primary: Boolean,
        sizeSp: Float = 18f,
        overrideTextColor: Int? = null,
        strokeOverride: Int? = null,
        onClick: (View) -> Unit
    ): TextView = TextView(this).apply {
        val isColorful = prefs.isColorfulTheme
        text = label
        textSize = sizeSp
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(overrideTextColor ?: Color.WHITE)
        background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (primary) {
                if (isColorful) intArrayOf(Color.rgb(0, 242, 254), Color.rgb(37, 99, 235))
                else intArrayOf(Color.rgb(58, 152, 255), Color.rgb(32, 96, 218))
            } else {
                if (isColorful) intArrayOf(Color.rgb(38, 48, 88), Color.rgb(20, 28, 54))
                else intArrayOf(Color.rgb(38, 54, 98), Color.rgb(20, 30, 62))
            }
        ).apply {
            cornerRadius = dpF(16f)
            setStroke(
                dp(1),
                strokeOverride
                    ?: if (primary) Color.WHITE
                    else if (isColorful) Color.argb(140, 120, 205, 255)
                    else Color.argb(135, 160, 210, 255)
            )
        }
        setOnClickListener { onClick(it) }
    }

    private fun sendKey(view: View, keyCode: Int, longPress: Boolean = false) {
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> RemoteTransportManager.sendUniversalHidKey(keyCode, longPress)
            RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCommand(prefs, keyCode, longPress)
            else -> RemoteTransportManager.sendBroadcastCommand(this, prefs.targetPackage, keyCode, "KEY", longPress)
        }
    }

    private fun sendText(view: View, ch: String) {
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val keyCode = RemoteTransportManager.charToKeyCode(ch)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> RemoteTransportManager.sendUniversalHidText(ch)
            RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCommand(prefs, keyCode, false, ch)
            else -> RemoteTransportManager.sendBroadcastCommand(this, prefs.targetPackage, keyCode, "TEXT", false, ch)
        }
    }

    private fun updateStatusBanner() {
        val summary = RemoteTransportManager.getConnectionSummary(this, prefs)
        statusTv.text = "● ${summary.fullBanner}"
        statusTv.setTextColor(
            if (summary.isActive) Color.rgb(88, 245, 165)
            else Color.rgb(255, 195, 95)
        )
        disconnectBtn.visibility = if (RemoteTransportManager.isExternalConnected(prefs.engineMode)) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }
}
