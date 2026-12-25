package shree.tvremote

import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

class HandheldRemoteActivity : Activity() {

    private lateinit var prefs: RemotePrefs
    private lateinit var modeBadgeTv: TextView
    private lateinit var statusTv: TextView
    private lateinit var disconnectBtn: TextView
    private lateinit var modeToggleChip: TextView

    private var dpadSlot: FrameLayout? = null
    private var dpadView: CircularDpadView? = null
    private var swipePadView: SwipeTrackpadView? = null
    private var cursorPadView: CursorTouchpadView? = null
    private var cursorDiagTv: TextView? = null
    private var cursorFallbackAccX = 0f
    private var cursorFallbackAccY = 0f
    private var cursorFallbackLastAtMs = 0L
    private var rockerRow: LinearLayout? = null
    private var shortcutsRow: LinearLayout? = null
    private lateinit var keyboardToggleBtn: TextView
    private lateinit var keyboardDrawer: LinearLayout

    private var showQwerty = false
    private var currentMode = RemotePrefs.MODE_DPAD
    private var isLandscape = false
    private var kbTargetH = 0
    private var kbTargetW = 0
    private var kbAnimator: ValueAnimator? = null
    private val handler = Handler(Looper.getMainLooper())

    private val statusListener: () -> Unit = { updateStatusBanner() }
    private val textFocusListener: (Boolean) -> Unit = { focused ->
        if (prefs.autoQwertyOnTextFocus && prefs.engineMode == RemotePrefs.ENGINE_WIFI) {
            setQwertyVisible(focused, animate = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)
        currentMode = prefs.overlayMode
        isLandscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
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
            setQwertyVisible(true, animate = false)
        }
        updateStatusBanner()
        refreshShortcutsRow()
    }

    override fun onPause() {
        super.onPause()
        kbAnimator?.cancel()
        handler.removeCallbacksAndMessages(null)
        RemoteTransportManager.removeStatusListener(statusListener)
        RemoteTransportManager.removeTextFocusListener(textFocusListener)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun modeAccentColor(): Int = when (prefs.engineMode) {
        RemotePrefs.ENGINE_UNIVERSAL_HID -> Color.rgb(167, 139, 250) // Violet
        RemotePrefs.ENGINE_WIFI -> Color.rgb(0, 229, 255)            // Cyan
        else -> Color.rgb(52, 211, 153)                              // Emerald
    }

    private fun modeBadgeLabel(): String = when (prefs.engineMode) {
        RemotePrefs.ENGINE_UNIVERSAL_HID -> "TV"
        RemotePrefs.ENGINE_WIFI -> "WIFI"
        else -> "TEST"
    }

    private fun applyFixedDp(tv: TextView, sizeDp: Float) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
    }

    private fun buildUi() {
        val isColorful = prefs.isColorfulTheme
        val accent = modeAccentColor()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) intArrayOf(Color.rgb(18, 16, 44), Color.rgb(7, 10, 24))
                else intArrayOf(Color.rgb(14, 18, 30), Color.rgb(7, 10, 18))
            )
            setPadding(dp(14), dp(8), dp(14), dp(10))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                val top = insets.systemWindowInsetTop
                @Suppress("DEPRECATION")
                val bottom = insets.systemWindowInsetBottom
                v.setPadding(dp(14), top + dp(6), dp(14), bottom + dp(8))
                insets
            }
        }

        // 1. Slim Header Bar (NO Hide Keys button up top — Open Keyboard sits below Play/Pause!)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backLink = TextView(this).apply {
            text = "‹ Back"
            applyFixedDp(this, 13.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(4), dp(6), dp(10), dp(6))
            setOnClickListener { finish() }
        }
        attachPressBounce(backLink)

        val titleTv = TextView(this).apply {
            text = "TV Remote"
            applyFixedDp(this, 17f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }

        modeBadgeTv = TextView(this).apply {
            text = modeBadgeLabel()
            applyFixedDp(this, 9f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            setPadding(dp(7), dp(3), dp(7), dp(3))
            background = GradientDrawable().apply {
                setColor(Color.argb(46, Color.red(accent), Color.green(accent), Color.blue(accent)))
                cornerRadius = dpF(7f)
                setStroke(dp(1), Color.argb(175, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
        }

        modeToggleChip = TextView(this).apply {
            text = when (currentMode) {
                RemotePrefs.MODE_GESTURE -> "〰 Swipe"
                RemotePrefs.MODE_CURSOR -> "🖱 Cursor"
                else -> "🎯 Pad"
            }
            applyFixedDp(this, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = makeSelectableBg(
                topCol = if (isColorful) Color.rgb(38, 48, 92) else Color.rgb(36, 46, 70),
                botCol = if (isColorful) Color.rgb(20, 26, 56) else Color.rgb(20, 26, 42),
                strokeCol = Color.argb(175, Color.red(accent), Color.green(accent), Color.blue(accent)),
                cornerDp = 10f
            )
            setOnClickListener {
                val nextMode = when (currentMode) {
                    RemotePrefs.MODE_DPAD -> RemotePrefs.MODE_GESTURE
                    RemotePrefs.MODE_GESTURE -> RemotePrefs.MODE_CURSOR
                    else -> RemotePrefs.MODE_DPAD
                }
                switchPadMode(nextMode)
            }
        }
        attachPressBounce(modeToggleChip)

        val layoutChip = TextView(this).apply {
            text = "Layout"
            applyFixedDp(this, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = makeSelectableBg(
                topCol = if (isColorful) Color.rgb(46, 40, 96) else Color.rgb(34, 42, 66),
                botCol = if (isColorful) Color.rgb(24, 22, 58) else Color.rgb(18, 24, 40),
                strokeCol = Color.argb(145, 196, 181, 253),
                cornerDp = 10f
            )
            setOnClickListener {
                RemoteLayoutConfig.showCustomizeDialog(this@HandheldRemoteActivity, prefs) {
                    kbAnimator?.cancel()
                    showQwerty = false
                    buildUi()
                    updateStatusBanner()
                }
            }
        }
        attachPressBounce(layoutChip)

        header.addView(backLink)
        header.addView(titleTv)
        header.addView(modeBadgeTv, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        header.addView(layoutChip, LinearLayout.LayoutParams(-2, dp(32)))
        root.addView(header, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })

        // 2. Compact Status Strip
        val statusBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.argb(175, 18, 24, 48))
                cornerRadius = dpF(11f)
                setStroke(dp(1), Color.argb(115, Color.red(accent), Color.green(accent), Color.blue(accent)))
            }
        }
        statusTv = TextView(this).apply {
            applyFixedDp(this, 11f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
        }
        disconnectBtn = TextView(this).apply {
            text = "Disconnect"
            applyFixedDp(this, 10f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(190, 48, 66))
                cornerRadius = dpF(8f)
            }
            visibility = View.GONE
            setOnClickListener {
                RemoteTransportManager.disconnectActive(prefs.engineMode)
            }
        }
        attachPressBounce(disconnectBtn)
        statusBar.addView(statusTv, LinearLayout.LayoutParams(0, -2, 1f))
        statusBar.addView(disconnectBtn, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
        root.addView(statusBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        // 3. Full-height Vertical Matte-Glass Remote Body (NO ScrollView — fits cleanly on screen!)
        val maxBodyW = dp(380).coerceAtMost(resources.displayMetrics.widthPixels - dp(24))
        val bodyShell = object : LinearLayout(this) {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val rect = RectF()
            private val sheenRect = RectF()

            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                val stroke = dpF(1.5f)
                val half = stroke / 2f
                val r = dpF(26f)

                rect.set(half, half, w - half, h - half)
                fillPaint.shader = LinearGradient(
                    0f, 0f, w * 0.45f, h,
                    if (isColorful) intArrayOf(Color.rgb(22, 22, 52), Color.rgb(13, 18, 40), Color.rgb(8, 12, 26))
                    else intArrayOf(Color.rgb(24, 30, 46), Color.rgb(13, 17, 28)),
                    if (isColorful) floatArrayOf(0f, 0.55f, 1f) else null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, fillPaint)

                sheenRect.set(stroke, stroke, w - stroke, h * 0.16f)
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.16f,
                    intArrayOf(Color.argb(34, 255, 255, 255), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

                rimPaint.strokeWidth = stroke
                rimPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        Color.argb(215, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.argb(95, 168, 195, 240),
                        Color.argb(175, Color.red(accent), Color.green(accent), Color.blue(accent))
                    ),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, rimPaint)
                super.onDraw(canvas)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setWillNotDraw(false)
            setPadding(dp(14), dp(14), dp(14), dp(12))
        }

        // Reset optional section refs before rebuilding according to prefs.layoutConfig
        dpadSlot = null
        dpadView = null
        swipePadView = null
        cursorPadView = null
        cursorDiagTv = null
        rockerRow = null
        shortcutsRow = null

        val layoutCfg = prefs.layoutConfig
        val hasVisibleDpad = layoutCfg.isSectionVisible(RemoteLayoutConfig.SEC_DPAD)

        fun addTopActionsSection() {
            val visibleTop = layoutCfg.visibleTopButtons()
            if (visibleTop.isEmpty()) return
            val topBtnRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val topH = dp(if (isLandscape) 30 else 38)
            visibleTop.forEachIndexed { idx, id ->
                val (view, weight) = when (id) {
                    RemoteLayoutConfig.BTN_POWER -> makeIconLabelButton(
                        icon = PowerIconDrawable(Color.WHITE, dpF(1.8f)),
                        label = "POWER",
                        topCol = if (isColorful) Color.rgb(225, 29, 72) else Color.rgb(175, 38, 56),
                        botCol = if (isColorful) Color.rgb(136, 19, 55) else Color.rgb(108, 22, 34),
                        strokeCol = Color.argb(185, 255, 160, 180)
                    ) { sendKey(it, KeyEvent.KEYCODE_POWER) } to 1.12f
                    RemoteLayoutConfig.BTN_SETTINGS -> makeIconLabelButton(
                        icon = GearIconDrawable(Color.WHITE, dpF(1.6f)),
                        label = "SET",
                        topCol = if (isColorful) Color.rgb(66, 70, 138) else Color.rgb(42, 52, 76),
                        botCol = if (isColorful) Color.rgb(34, 38, 82) else Color.rgb(24, 30, 46),
                        strokeCol = Color.argb(145, 180, 198, 255)
                    ) { sendKey(it, KeyEvent.KEYCODE_SETTINGS) } to 0.90f
                    else -> makePillButton(
                        label = "INPUT",
                        sizeDp = 11.5f,
                        topCol = if (isColorful) Color.rgb(15, 138, 118) else Color.rgb(40, 58, 86),
                        botCol = if (isColorful) Color.rgb(12, 78, 76) else Color.rgb(22, 34, 54),
                        strokeCol = if (isColorful) Color.argb(180, 94, 234, 212) else Color.argb(130, 148, 163, 184)
                    ) { sendKey(it, KeyEvent.KEYCODE_TV_INPUT) } to 0.98f
                }
                topBtnRow.addView(view, LinearLayout.LayoutParams(0, topH, weight).apply {
                    if (idx < visibleTop.lastIndex) rightMargin = dp(8)
                })
            }
            bodyShell.addView(topBtnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isLandscape) 5 else 6) })
        }

        fun addModeToggleBarSection() {
            val modeBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(3), dp(4), dp(3))
                background = GradientDrawable().apply {
                    setColor(Color.argb(165, 18, 24, 48))
                    cornerRadius = dpF(12f)
                    setStroke(dp(1), Color.argb(110, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
            }

            fun makeModeTab(title: String, mode: String): TextView {
                val active = currentMode == mode
                return TextView(this@HandheldRemoteActivity).apply {
                    text = title
                    applyFixedDp(this, if (isLandscape) 10f else 11f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (active) Color.WHITE else Color.rgb(165, 185, 215))
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(5), dp(8), dp(5))
                    background = if (active) {
                        GradientDrawable(
                            GradientDrawable.Orientation.TOP_BOTTOM,
                            intArrayOf(brighten(accent, 0.75f), brighten(accent, 0.45f))
                        ).apply {
                            cornerRadius = dpF(9f)
                            setStroke(dp(1), Color.argb(220, 255, 255, 255))
                        }
                    } else null
                    setOnClickListener {
                        if (prefs.hapticFeedback) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        switchPadMode(mode)
                    }
                }
            }

            val t1 = makeModeTab("🎯 Pad", RemotePrefs.MODE_DPAD)
            val t2 = makeModeTab("〰 Swipe", RemotePrefs.MODE_GESTURE)
            val t3 = makeModeTab("🖱 Cursor", RemotePrefs.MODE_CURSOR)

            modeBar.addView(t1, LinearLayout.LayoutParams(0, -2, 1f))
            modeBar.addView(t2, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
            modeBar.addView(t3, LinearLayout.LayoutParams(0, -2, 1f))
            bodyShell.addView(modeBar, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isLandscape) 5 else 6) })
        }

        fun addShortcutsSection() {
            val sectionWrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val labelTv = TextView(this).apply {
                text = "QUICK APPS"
                applyFixedDp(this, if (isLandscape) 7.5f else 8.5f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(Color.argb(165, 190, 212, 245))
                setPadding(dp(2), 0, 0, dp(3))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            shortcutsRow = row
            val shortcutsScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                addView(row, FrameLayout.LayoutParams(-1, -1))
            }
            refreshShortcutsRow()
            sectionWrap.addView(labelTv, LinearLayout.LayoutParams(-1, -2))
            sectionWrap.addView(shortcutsScroll, LinearLayout.LayoutParams(-1, dp(if (isLandscape) 26 else 32)))
            bodyShell.addView(sectionWrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isLandscape) 5 else 8) })
        }

        fun addDpadSection() {
            val slot = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            val padContainer = object : FrameLayout(this) {
                override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
                    super.onSizeChanged(w, h, oldw, oldh)
                    val size = min(w, h).coerceIn(dp(110), dp(240))
                    if (size > 0) {
                        post {
                            (dpadView?.layoutParams as? LayoutParams)?.let { lp ->
                                if (lp.width != size || lp.height != size) {
                                    lp.width = size
                                    lp.height = size
                                    dpadView?.layoutParams = lp
                                }
                            }
                            (swipePadView?.layoutParams as? LayoutParams)?.let { lp ->
                                if (lp.width != size || lp.height != size) {
                                    lp.width = size
                                    lp.height = size
                                    swipePadView?.layoutParams = lp
                                }
                            }
                            (cursorPadView?.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                                if (lp.width != size || lp.height != size) {
                                    lp.width = size
                                    lp.height = size
                                    cursorPadView?.layoutParams = lp
                                }
                            }
                        }
                    }
                }
            }
            val dpv = CircularDpadView().apply { visibility = if (currentMode == RemotePrefs.MODE_DPAD) View.VISIBLE else View.GONE }
            val spv = SwipeTrackpadView().apply { visibility = if (currentMode == RemotePrefs.MODE_GESTURE) View.VISIBLE else View.GONE }
            val cpv = CursorTouchpadView(this@HandheldRemoteActivity,
                onCursorMove = { dx, dy ->
                    val sens = prefs.cursorSensitivity
                    when (prefs.engineMode) {
                        RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                            val mdx = (dx * sens).toInt().coerceIn(-127, 127)
                            val mdy = (dy * sens).toInt().coerceIn(-127, 127)
                            if (mdx != 0 || mdy != 0) {
                                RemoteTransportManager.sendUniversalHidMouseMove(mdx, mdy)
                            }
                        }
                        RemotePrefs.ENGINE_WIFI -> {
                            // Wi-Fi Bridge v2 steps D-Pad focus; accumulate so dragging feels crisp instead of spamming
                            cursorFallbackAccX += dx * sens
                            cursorFallbackAccY += dy * sens
                            val now = System.currentTimeMillis()
                            if ((abs(cursorFallbackAccX) >= 34f || abs(cursorFallbackAccY) >= 34f) && now - cursorFallbackLastAtMs >= 95L) {
                                val sx = cursorFallbackAccX.toInt()
                                val sy = cursorFallbackAccY.toInt()
                                cursorFallbackAccX = 0f
                                cursorFallbackAccY = 0f
                                cursorFallbackLastAtMs = now
                                RemoteTransportManager.sendWifiCursor(prefs, sx, sy, false)
                            }
                        }
                        else -> {
                            cursorFallbackAccX += dx * sens
                            cursorFallbackAccY += dy * sens
                            val now = System.currentTimeMillis()
                            if ((abs(cursorFallbackAccX) >= 24f || abs(cursorFallbackAccY) >= 24f) && now - cursorFallbackLastAtMs >= 65L) {
                                val sx = cursorFallbackAccX.toInt()
                                val sy = cursorFallbackAccY.toInt()
                                cursorFallbackAccX = 0f
                                cursorFallbackAccY = 0f
                                cursorFallbackLastAtMs = now
                                RemoteTransportManager.sendBroadcastCursor(this@HandheldRemoteActivity, prefs.targetPackage, sx, sy, false)
                            }
                        }
                    }
                },
                onClick = {
                    if (prefs.hapticFeedback) window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    sendCursorClick(rightClick = false)
                }
            ).apply { visibility = if (currentMode == RemotePrefs.MODE_CURSOR) View.VISIBLE else View.GONE }

            padContainer.addView(dpv, FrameLayout.LayoutParams(dp(180), dp(180), Gravity.CENTER))
            padContainer.addView(spv, FrameLayout.LayoutParams(dp(180), dp(180), Gravity.CENTER))
            padContainer.addView(cpv, FrameLayout.LayoutParams(dp(180), dp(180), Gravity.CENTER))

            dpadSlot = padContainer
            dpadView = dpv
            swipePadView = spv
            cursorPadView = cpv

            slot.addView(padContainer, LinearLayout.LayoutParams(-1, 0, 1f))

            if (currentMode == RemotePrefs.MODE_CURSOR) {
                val clickRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4), 0, 0)
                }
                val lClick = makePillButton("◀ L-Click", 10.5f, Color.rgb(44, 58, 106), Color.rgb(20, 28, 54), Color.argb(160, 125, 211, 252)) {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    sendCursorClick(rightClick = false)
                }
                val rClick = makePillButton("R-Click ▶", 10.5f, Color.rgb(64, 42, 96), Color.rgb(26, 20, 48), Color.argb(160, 196, 181, 253)) {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    sendCursorClick(rightClick = true)
                }
                clickRow.addView(lClick, LinearLayout.LayoutParams(0, dp(28), 1f).apply { rightMargin = dp(6) })
                clickRow.addView(rClick, LinearLayout.LayoutParams(0, dp(28), 1f))
                slot.addView(clickRow, LinearLayout.LayoutParams(-1, -2))

                val diagRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(4), dp(2), 0)
                }
                val diagTv = TextView(this).apply {
                    applyFixedDp(this, 8.8f)
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    ellipsize = TextUtils.TruncateAt.END
                }
                cursorDiagTv = diagTv
                diagRow.addView(diagTv, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(6) })
                if (prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID) {
                    val testBtn = makePillButton("Test Cursor", 8.8f, Color.rgb(52, 42, 110), Color.rgb(26, 20, 62), Color.argb(165, 167, 139, 250)) {
                        if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        RemoteTransportManager.sendUniversalHidMouseTestNudge()
                    }
                    diagRow.addView(testBtn, LinearLayout.LayoutParams(-2, dp(24)))
                }
                slot.addView(diagRow, LinearLayout.LayoutParams(-1, -2))
            }

            bodyShell.addView(slot, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
        }

        fun addNavSection() {
            val visibleNav = layoutCfg.visibleNavButtons()
            if (visibleNav.isEmpty()) return
            val navRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val navH = dp(if (isLandscape) 30 else 38)
            visibleNav.forEachIndexed { idx, id ->
                val btn = when (id) {
                    RemoteLayoutConfig.BTN_BACK -> makeNavButton("‹ Back", if (isColorful) Color.rgb(56, 189, 248) else Color.WHITE) {
                        sendKey(it, KeyEvent.KEYCODE_BACK)
                        if (showQwerty) setQwertyVisible(false, animate = true)
                    }
                    RemoteLayoutConfig.BTN_HOME -> makeNavButton("⌂ Home", if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE) {
                        sendKey(it, KeyEvent.KEYCODE_HOME)
                    }
                    else -> makeNavButton("☰ Menu", if (isColorful) Color.rgb(244, 114, 182) else Color.WHITE) {
                        sendKey(it, KeyEvent.KEYCODE_MENU)
                    }
                }
                navRow.addView(btn, LinearLayout.LayoutParams(0, navH, 1f).apply {
                    if (idx < visibleNav.lastIndex) rightMargin = dp(8)
                })
            }
            bodyShell.addView(navRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isLandscape) 5 else 8) })
        }

        fun addMediaSection() {
            val visibleMedia = layoutCfg.visibleMediaButtons()
            if (visibleMedia.isEmpty()) return
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            fun makeMute() = makePillButton(
                label = "🔇 Mute",
                sizeDp = 11.5f,
                topCol = if (isColorful) Color.rgb(44, 52, 92) else Color.rgb(38, 46, 68),
                botCol = if (isColorful) Color.rgb(22, 28, 54) else Color.rgb(20, 26, 42),
                strokeCol = Color.argb(135, 148, 197, 253)
            ) { sendKey(it, KeyEvent.KEYCODE_VOLUME_MUTE) }

            fun makePlay() = makePillButton(
                label = "⏯ Play",
                sizeDp = 11.5f,
                topCol = if (isColorful) Color.rgb(52, 62, 114) else Color.rgb(44, 54, 80),
                botCol = if (isColorful) Color.rgb(24, 32, 64) else Color.rgb(22, 28, 48),
                strokeCol = if (isColorful) Color.argb(175, 129, 140, 248) else Color.argb(135, 148, 163, 184)
            ) { sendKey(it, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) }

            val rockerW = dp(if (isLandscape) 64 else 74)
            var i = 0
            while (i < visibleMedia.size) {
                val id = visibleMedia[i]
                val nextId = visibleMedia.getOrNull(i + 1)
                val isCenterPair = (id == RemoteLayoutConfig.BTN_MUTE && nextId == RemoteLayoutConfig.BTN_PLAY) ||
                    (id == RemoteLayoutConfig.BTN_PLAY && nextId == RemoteLayoutConfig.BTN_MUTE)
                if (isCenterPair) {
                    val col = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        addView(if (id == RemoteLayoutConfig.BTN_MUTE) makeMute() else makePlay(), LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dp(8) })
                        addView(if (nextId == RemoteLayoutConfig.BTN_MUTE) makeMute() else makePlay(), LinearLayout.LayoutParams(-1, 0, 1f))
                    }
                    row.addView(col, LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (i + 2 < visibleMedia.size) rightMargin = dp(10)
                    })
                    i += 2
                } else {
                    val isLast = i == visibleMedia.lastIndex
                    when (id) {
                        RemoteLayoutConfig.BTN_VOL -> {
                            val vol = makeVerticalRocker(
                                "+", "VOL", "−",
                                if (isColorful) Color.rgb(29, 78, 216) else Color.rgb(42, 52, 76),
                                if (isColorful) Color.rgb(14, 34, 72) else Color.rgb(20, 26, 40),
                                if (isColorful) Color.argb(190, 56, 189, 248) else Color.argb(125, 148, 163, 184),
                                if (isColorful) Color.rgb(125, 211, 252) else Color.rgb(180, 198, 224),
                                KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.KEYCODE_VOLUME_DOWN
                            )
                            val useWeight = visibleMedia.none { it == RemoteLayoutConfig.BTN_MUTE || it == RemoteLayoutConfig.BTN_PLAY }
                            row.addView(vol, LinearLayout.LayoutParams(if (useWeight) 0 else rockerW, -1, if (useWeight) 1f else 0f).apply {
                                if (!isLast) rightMargin = dp(10)
                            })
                        }
                        RemoteLayoutConfig.BTN_CH -> {
                            val ch = makeVerticalRocker(
                                "P+", "CH", "P−",
                                if (isColorful) Color.rgb(126, 34, 206) else Color.rgb(42, 52, 76),
                                if (isColorful) Color.rgb(38, 18, 66) else Color.rgb(20, 26, 40),
                                if (isColorful) Color.argb(190, 216, 110, 245) else Color.argb(125, 148, 163, 184),
                                if (isColorful) Color.rgb(240, 171, 252) else Color.rgb(180, 198, 224),
                                KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_SETTINGS, KeyEvent.KEYCODE_CHANNEL_DOWN
                            )
                            val useWeight = visibleMedia.none { it == RemoteLayoutConfig.BTN_MUTE || it == RemoteLayoutConfig.BTN_PLAY }
                            row.addView(ch, LinearLayout.LayoutParams(if (useWeight) 0 else rockerW, -1, if (useWeight) 1f else 0f).apply {
                                if (!isLast) rightMargin = dp(10)
                            })
                        }
                        RemoteLayoutConfig.BTN_MUTE -> row.addView(makeMute(), LinearLayout.LayoutParams(0, -1, 1f).apply {
                            if (!isLast) rightMargin = dp(10)
                        })
                        RemoteLayoutConfig.BTN_PLAY -> row.addView(makePlay(), LinearLayout.LayoutParams(0, -1, 1f).apply {
                            if (!isLast) rightMargin = dp(10)
                        })
                    }
                    i += 1
                }
            }
            rockerRow = row
            val rockerH = dp(if (isLandscape) 60 else 104)
            bodyShell.addView(row, LinearLayout.LayoutParams(-1, rockerH).apply { bottomMargin = dp(if (isLandscape) 6 else 10) })
        }

        layoutCfg.sectionOrder.forEach { sec ->
            if (!layoutCfg.isSectionVisible(sec)) return@forEach
            when (sec) {
                RemoteLayoutConfig.SEC_TOP_ACTIONS -> addTopActionsSection()
                RemoteLayoutConfig.SEC_DPAD -> addDpadSection()
                RemoteLayoutConfig.SEC_SHORTCUTS -> {
                    addModeToggleBarSection()
                    addShortcutsSection()
                }
                RemoteLayoutConfig.SEC_NAV_ROW -> addNavSection()
                RemoteLayoutConfig.SEC_MEDIA_ROW -> addMediaSection()
            }
        }
        if (RemoteLayoutConfig.SEC_SHORTCUTS !in layoutCfg.sectionOrder || !layoutCfg.isSectionVisible(RemoteLayoutConfig.SEC_SHORTCUTS)) {
            addModeToggleBarSection()
        }
        if (!hasVisibleDpad) {
            bodyShell.addView(View(this), LinearLayout.LayoutParams(-1, 0, 1f))
        }

        // 3E. OPEN KEYBOARD BUTTON (Directly below media row!)
        keyboardToggleBtn = TextView(this).apply {
            applyFixedDp(this, if (isLandscape) 11f else 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setOnClickListener {
                if (prefs.hapticFeedback) {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                setQwertyVisible(!showQwerty, animate = true)
            }
        }
        attachPressBounce(keyboardToggleBtn)
        updateKeyboardButtonVisual(false)
        bodyShell.addView(keyboardToggleBtn, LinearLayout.LayoutParams(-1, dp(if (isLandscape) 32 else 40)))

        // 3F. Smooth In-Place Weighted Keyboard Drawer (Stacked below in Portrait, Side-by-Side right in Landscape!)
        keyboardDrawer = buildQwertyDrawer()
        keyboardDrawer.visibility = View.GONE

        if (isLandscape) {
            val contentRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val remoteW = (resources.displayMetrics.widthPixels * 0.44f).toInt().coerceIn(dp(236), dp(330))
            kbTargetW = (resources.displayMetrics.widthPixels * 0.48f).toInt().coerceIn(dp(260), dp(420))
            val sideCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isColorful) intArrayOf(Color.rgb(22, 22, 52), Color.rgb(9, 12, 28))
                    else intArrayOf(Color.rgb(24, 30, 46), Color.rgb(13, 17, 28))
                ).apply {
                    cornerRadius = dpF(24f)
                    setStroke(dp(1), Color.argb(180, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }
                addView(keyboardDrawer, LinearLayout.LayoutParams(-1, -2))
            }
            keyboardDrawer.visibility = View.VISIBLE
            sideCard.visibility = View.GONE
            sideCard.tag = "landscape_kb_card"
            contentRow.addView(bodyShell, LinearLayout.LayoutParams(remoteW, -1))
            contentRow.addView(sideCard, LinearLayout.LayoutParams(0, -1).apply { leftMargin = dp(10) })
            root.addView(contentRow, LinearLayout.LayoutParams(-1, 0, 1f))
            // Keep reference on keyboardDrawer's parent for smooth side-by-side width animation
            keyboardDrawer = sideCard
        } else {
            val innerW = (maxBodyW - dp(28)).coerceAtLeast(dp(240))
            keyboardDrawer.measure(
                View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            kbTargetH = keyboardDrawer.measuredHeight
            bodyShell.addView(keyboardDrawer, LinearLayout.LayoutParams(-1, 0))
            root.addView(bodyShell, LinearLayout.LayoutParams(maxBodyW, 0, 1f))
        }
        setContentView(root)
    }

    private fun updateKeyboardButtonVisual(isOpen: Boolean) {
        val accent = modeAccentColor()
        val isColorful = prefs.isColorfulTheme
        keyboardToggleBtn.text = if (isOpen) "▾  Hide Keyboard" else "⌨  Open Keyboard"
        keyboardToggleBtn.setTextColor(Color.WHITE)
        keyboardToggleBtn.background = makeSelectableBg(
            topCol = when {
                isOpen -> brighten(accent, 0.72f)
                isColorful -> Color.rgb(40, 48, 92)
                else -> Color.rgb(36, 44, 66)
            },
            botCol = when {
                isOpen -> brighten(accent, 0.42f)
                isColorful -> Color.rgb(22, 28, 56)
                else -> Color.rgb(20, 26, 42)
            },
            strokeCol = if (isOpen) Color.argb(230, 255, 255, 255)
            else Color.argb(165, Color.red(accent), Color.green(accent), Color.blue(accent)),
            cornerDp = 12f
        )
    }

    private fun setQwertyVisible(visible: Boolean, animate: Boolean) {
        if (!::keyboardDrawer.isInitialized) return
        if (showQwerty == visible && animate) return
        showQwerty = visible
        updateKeyboardButtonVisual(visible)

        kbAnimator?.cancel()
        if (isLandscape) {
            val startW = keyboardDrawer.layoutParams.width.coerceAtLeast(0)
            val endW = if (visible) kbTargetW else 0
            if (!animate) {
                keyboardDrawer.visibility = if (visible) View.VISIBLE else View.GONE
                keyboardDrawer.alpha = if (visible) 1f else 0f
                keyboardDrawer.layoutParams = (keyboardDrawer.layoutParams as LinearLayout.LayoutParams).apply {
                    width = endW
                }
                return
            }
            keyboardDrawer.visibility = View.VISIBLE
            kbAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (visible) 240L else 190L
                interpolator = if (visible) OvershootInterpolator(0.75f) else DecelerateInterpolator(1.6f)
                addUpdateListener { anim ->
                    val f = anim.animatedValue as Float
                    val dlp = keyboardDrawer.layoutParams as LinearLayout.LayoutParams
                    dlp.width = (startW + (endW - startW) * f.coerceIn(0f, 1.04f)).toInt().coerceAtLeast(0)
                    keyboardDrawer.layoutParams = dlp
                    keyboardDrawer.alpha = if (visible) f.coerceIn(0f, 1f) else (1f - f).coerceIn(0f, 1f)
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        if (!showQwerty) keyboardDrawer.visibility = View.GONE
                    }
                })
                start()
            }
            return
        }

        val startH = keyboardDrawer.layoutParams.height.coerceAtLeast(0)
        val endH = if (visible) kbTargetH else 0
        val rRow = rockerRow
        val startRockerH = rRow?.layoutParams?.height ?: 0
        val endRockerH = if (visible) dp(74) else dp(104)

        if (!animate) {
            keyboardDrawer.visibility = if (visible) View.VISIBLE else View.GONE
            keyboardDrawer.alpha = if (visible) 1f else 0f
            keyboardDrawer.layoutParams = (keyboardDrawer.layoutParams as LinearLayout.LayoutParams).apply {
                height = endH
            }
            if (rRow != null) {
                rRow.layoutParams = (rRow.layoutParams as LinearLayout.LayoutParams).apply {
                    height = endRockerH
                }
            }
            return
        }

        keyboardDrawer.visibility = View.VISIBLE
        kbAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (visible) 260L else 200L
            interpolator = if (visible) OvershootInterpolator(0.75f) else DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                val cf = f.coerceIn(0f, 1.04f)
                val newH = (startH + (endH - startH) * cf).toInt().coerceAtLeast(0)
                val newRH = (startRockerH + (endRockerH - startRockerH) * f.coerceIn(0f, 1f)).toInt()

                val dlp = keyboardDrawer.layoutParams as LinearLayout.LayoutParams
                dlp.height = newH
                keyboardDrawer.layoutParams = dlp

                if (rRow != null) {
                    val rlp = rRow.layoutParams as LinearLayout.LayoutParams
                    rlp.height = newRH
                    rRow.layoutParams = rlp
                }

                val alpha = if (visible) f.coerceIn(0f, 1f) else (1f - f).coerceIn(0f, 1f)
                keyboardDrawer.alpha = alpha
                keyboardDrawer.translationY = if (visible) dpF(8f) * (1f - f.coerceIn(0f, 1f)) else dpF(6f) * f
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!showQwerty) {
                        keyboardDrawer.visibility = View.GONE
                    }
                    keyboardDrawer.translationY = 0f
                }
            })
            start()
        }
    }

    private fun refreshShortcutsRow() {
        val row = shortcutsRow ?: return
        row.removeAllViews()
        val shortcuts = prefs.quickShortcuts
        val accent = modeAccentColor()
        val useWeight = shortcuts.size <= 4

        if (shortcuts.isEmpty()) {
            val emptyAdd = TextView(this).apply {
                text = "+ Add Quick App"
                applyFixedDp(this, if (isLandscape) 9.5f else 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                gravity = Gravity.CENTER
                background = makeSelectableBg(
                    topCol = Color.argb(70, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    botCol = Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    strokeCol = Color.argb(145, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    cornerDp = 10f
                )
                setOnClickListener {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    QuickShortcuts.showEditorDialog(this@HandheldRemoteActivity, prefs, null) {
                        refreshShortcutsRow()
                    }
                }
            }
            attachPressBounce(emptyAdd, downScale = 0.96f)
            row.addView(emptyAdd, LinearLayout.LayoutParams(0, -1, 1f))
            return
        }

        shortcuts.forEachIndexed { idx, s ->
            val pill = TextView(this).apply {
                text = if (isLandscape) QuickShortcuts.displayPillText(s) else s.label
                applyFixedDp(this, if (isLandscape) 9.5f else 10.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(8), 0, dp(8), 0)
                background = QuickShortcuts.makeShortcutDrawable(s.color, dpF(10f), dp(1))
                setOnClickListener {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    QuickShortcuts.launch(this@HandheldRemoteActivity, prefs, s, showToast = true)
                }
                setOnLongClickListener {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    QuickShortcuts.showEditorDialog(this@HandheldRemoteActivity, prefs, idx) {
                        refreshShortcutsRow()
                    }
                    true
                }
            }
            attachPressBounce(pill, downScale = 0.93f)
            val lp = if (useWeight) {
                LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(6) }
            } else {
                LinearLayout.LayoutParams(dp(74), -1).apply { rightMargin = dp(6) }
            }
            row.addView(pill, lp)
        }

        val addEditBtn = TextView(this).apply {
            text = if (shortcuts.size < QuickShortcuts.MAX_SHORTCUTS) "+" else "✎"
            applyFixedDp(this, if (isLandscape) 12f else 14f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            gravity = Gravity.CENTER
            background = makeSelectableBg(
                topCol = Color.argb(85, Color.red(accent), Color.green(accent), Color.blue(accent)),
                botCol = Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent)),
                strokeCol = Color.argb(150, Color.red(accent), Color.green(accent), Color.blue(accent)),
                cornerDp = 10f
            )
            setOnClickListener {
                if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                QuickShortcuts.showManageShortcutsDialog(this@HandheldRemoteActivity, prefs) {
                    refreshShortcutsRow()
                }
            }
        }
        attachPressBounce(addEditBtn, downScale = 0.93f)
        row.addView(addEditBtn, LinearLayout.LayoutParams(dp(if (isLandscape) 28 else 34), -1))
    }

    private fun switchPadMode(newMode: String) {
        currentMode = newMode
        prefs.overlayMode = newMode
        kbAnimator?.cancel()
        showQwerty = false
        buildUi()
        updateStatusBanner()
    }

    private fun makeVerticalRocker(
        topLabel: String,
        midLabel: String,
        botLabel: String,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        midCol: Int,
        topKeyCode: Int,
        midKeyCode: Int,
        botKeyCode: Int
    ): View {
        val capsule = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topCol, botCol)
            ).apply {
                cornerRadius = dpF(22f)
                setStroke(dp(1), strokeCol)
            }
        }

        val topBtn = TextView(this).apply {
            text = topLabel
            applyFixedDp(this, if (topLabel.length > 1) 12.5f else 19f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(topBtn, topKeyCode)

        val midTv = TextView(this).apply {
            text = midLabel
            applyFixedDp(this, 9.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(midCol)
            setOnClickListener { sendKey(it, midKeyCode) }
        }

        val botBtn = TextView(this).apply {
            text = botLabel
            applyFixedDp(this, if (botLabel.length > 1) 12.5f else 19f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(botBtn, botKeyCode)

        capsule.addView(topBtn, LinearLayout.LayoutParams(-1, 0, 1f))
        capsule.addView(midTv, LinearLayout.LayoutParams(-1, dp(16)))
        capsule.addView(botBtn, LinearLayout.LayoutParams(-1, 0, 1f))
        return capsule
    }

    private fun buildQwertyDrawer(): LinearLayout {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = true
            clipToPadding = true
            setPadding(0, dp(9), 0, dp(2))
        }
        val accent = modeAccentColor()
        container.addView(View(this).apply {
            setBackgroundColor(Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(8) })

        val keyH = dp(35)
        val keyGap = dp(3)
        val rowGap = dp(4)

        fun addRow(keys: List<String>, sideWeight: Float = 0f, isNum: Boolean = false) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (sideWeight > 0f) row.addView(View(this), LinearLayout.LayoutParams(0, 1, sideWeight))
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val w = if (isDel) 1.55f else 1f
                val btn = makeWeightedKey(
                    label = label,
                    sizeDp = if (isDel) 14f else 12f,
                    kind = when {
                        isDel -> KeyKind.DELETE
                        isNum -> KeyKind.NUM
                        else -> KeyKind.ALPHA
                    }
                ) { v -> sendText(v, if (isDel) "\b" else label.lowercase()) }
                row.addView(btn, LinearLayout.LayoutParams(0, keyH, w).apply {
                    if (idx < keys.lastIndex) rightMargin = keyGap
                })
            }
            if (sideWeight > 0f) row.addView(View(this), LinearLayout.LayoutParams(0, 1, sideWeight))
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = rowGap })
        }

        addRow(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), isNum = true)
        addRow(listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"))
        addRow(listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"), sideWeight = 0.45f)
        addRow(listOf("Z", "X", "C", "V", "B", "N", "M", "⌫"), sideWeight = 0.35f)

        val bottomRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val spaceBtn = makeWeightedKey("SPACE", 11f, KeyKind.SPACE) { sendText(it, " ") }
        val doneBtn = makeWeightedKey("↵ DONE", 11f, KeyKind.DONE) { v ->
            sendText(v, "\n")
            setQwertyVisible(false, animate = true)
        }
        bottomRow.addView(spaceBtn, LinearLayout.LayoutParams(0, keyH, 5.8f).apply { rightMargin = keyGap * 2 })
        bottomRow.addView(doneBtn, LinearLayout.LayoutParams(0, keyH, 4.2f))
        container.addView(bottomRow, LinearLayout.LayoutParams(-1, -2))
        return container
    }

    private enum class KeyKind { ALPHA, NUM, DELETE, SPACE, DONE }

    private fun makeWeightedKey(label: String, sizeDp: Float, kind: KeyKind, onClick: (View) -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        val (topCol, botCol, strokeCol) = when (kind) {
            KeyKind.DONE -> Triple(
                if (isColorful) Color.rgb(16, 185, 129) else Color.rgb(48, 128, 224),
                if (isColorful) Color.rgb(5, 130, 92) else Color.rgb(28, 82, 180),
                if (isColorful) Color.argb(200, 110, 231, 183) else Color.argb(180, 147, 197, 253)
            )
            KeyKind.DELETE -> Triple(
                if (isColorful) Color.rgb(225, 48, 72) else Color.rgb(165, 48, 60),
                if (isColorful) Color.rgb(155, 22, 42) else Color.rgb(110, 28, 38),
                Color.argb(185, 255, 140, 160)
            )
            KeyKind.NUM -> Triple(
                if (isColorful) Color.rgb(66, 60, 175) else Color.rgb(44, 56, 86),
                if (isColorful) Color.rgb(38, 36, 108) else Color.rgb(24, 32, 54),
                Color.argb(135, 145, 160, 255)
            )
            KeyKind.SPACE -> Triple(
                if (isColorful) Color.rgb(14, 116, 186) else Color.rgb(40, 56, 88),
                if (isColorful) Color.rgb(12, 74, 134) else Color.rgb(22, 32, 56),
                Color.argb(155, 105, 210, 255)
            )
            KeyKind.ALPHA -> Triple(
                if (isColorful) Color.rgb(34, 48, 88) else Color.rgb(38, 46, 68),
                if (isColorful) Color.rgb(18, 26, 52) else Color.rgb(20, 26, 42),
                Color.argb(110, 130, 185, 250)
            )
        }
        return TextView(this).apply {
            text = label
            applyFixedDp(this, sizeDp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = makeSelectableBg(topCol, botCol, strokeCol, cornerDp = 8f)
            setOnClickListener { onClick(it) }
            attachPressBounce(this, 0.90f)
        }
    }

    // ==================== CIRCULAR GLOSSY D-PAD RING ====================
    private inner class CircularDpadView : View(this@HandheldRemoteActivity) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val ringStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val okPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val okStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val okSheen = Paint(Paint.ANTI_ALIAS_FLAG)
        private val okText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.DEFAULT_BOLD
            textAlign = Paint.Align.CENTER
        }
        private val wedgeRect = RectF()
        private val arrowPath = Path()

        private var activeKey: Int? = null
        private var repeatRunnable: Runnable? = null
        private var longOkRunnable: Runnable? = null
        private var longOkFired = false

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val outerR = min(cx, cy) - dpF(3f)
            val innerR = outerR * 0.42f
            val isColorful = prefs.isColorfulTheme
            val accent = modeAccentColor()

            ringPaint.shader = RadialGradient(
                cx, cy - outerR * 0.25f, outerR * 1.15f,
                if (isColorful) intArrayOf(Color.rgb(44, 52, 102), Color.rgb(18, 24, 54), Color.rgb(10, 14, 34))
                else intArrayOf(Color.rgb(44, 54, 78), Color.rgb(20, 26, 42), Color.rgb(12, 16, 26)),
                floatArrayOf(0f, 0.72f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringPaint)

            activeKey?.takeIf { it != KeyEvent.KEYCODE_DPAD_CENTER }?.let { kc ->
                val startAngle = when (kc) {
                    KeyEvent.KEYCODE_DPAD_RIGHT -> -45f
                    KeyEvent.KEYCODE_DPAD_DOWN -> 45f
                    KeyEvent.KEYCODE_DPAD_LEFT -> 135f
                    else -> 225f
                }
                highlightPaint.color = Color.argb(125, Color.red(accent), Color.green(accent), Color.blue(accent))
                wedgeRect.set(cx - outerR + dpF(2f), cy - outerR + dpF(2f), cx + outerR - dpF(2f), cy + outerR - dpF(2f))
                canvas.drawArc(wedgeRect, startAngle, 90f, true, highlightPaint)
            }

            ringStroke.strokeWidth = dpF(1.6f)
            ringStroke.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(accent, Color.argb(150, 168, 195, 240), accent),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringStroke)

            val midR = (outerR + innerR) / 2f
            val tri = outerR * 0.105f
            drawTri(canvas, cx, cy - midR, tri, 0f, if (isColorful) Color.rgb(0, 242, 254) else Color.WHITE, activeKey == KeyEvent.KEYCODE_DPAD_UP)
            drawTri(canvas, cx, cy + midR, tri, 180f, if (isColorful) Color.rgb(192, 132, 252) else Color.WHITE, activeKey == KeyEvent.KEYCODE_DPAD_DOWN)
            drawTri(canvas, cx - midR, cy, tri, 270f, if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE, activeKey == KeyEvent.KEYCODE_DPAD_LEFT)
            drawTri(canvas, cx + midR, cy, tri, 90f, if (isColorful) Color.rgb(52, 211, 153) else Color.WHITE, activeKey == KeyEvent.KEYCODE_DPAD_RIGHT)

            val okPressed = activeKey == KeyEvent.KEYCODE_DPAD_CENTER
            val okR = innerR * (if (okPressed) 0.89f else 0.94f)
            okPaint.shader = LinearGradient(
                cx, cy - okR, cx, cy + okR,
                intArrayOf(
                    brighten(accent, if (okPressed) 0.80f else 1.05f),
                    brighten(accent, if (okPressed) 0.42f else 0.56f)
                ),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, okR, okPaint)

            okSheen.shader = LinearGradient(
                cx, cy - okR, cx, cy,
                intArrayOf(Color.argb(95, 255, 255, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy - okR * 0.08f, okR * 0.85f, okSheen)

            okStroke.strokeWidth = dpF(1.3f)
            okStroke.color = Color.argb(220, 255, 255, 255)
            canvas.drawCircle(cx, cy, okR, okStroke)

            okText.textSize = outerR * 0.24f
            canvas.drawText("OK", cx, cy - (okText.descent() + okText.ascent()) / 2f, okText)
        }

        private fun drawTri(canvas: Canvas, tx: Float, ty: Float, s: Float, deg: Float, col: Int, active: Boolean) {
            canvas.save()
            canvas.translate(tx, ty)
            canvas.rotate(deg)
            arrowPath.reset()
            arrowPath.moveTo(0f, -s * 0.68f)
            arrowPath.lineTo(s * 0.92f, s * 0.56f)
            arrowPath.lineTo(-s * 0.92f, s * 0.56f)
            arrowPath.close()
            arrowPaint.color = if (active) Color.WHITE else col
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()
        }

        private fun resolveKey(x: Float, y: Float): Int? {
            val cx = width / 2f
            val cy = height / 2f
            val dx = x - cx
            val dy = y - cy
            val dist = hypot(dx, dy)
            val outerR = min(cx, cy)
            if (dist > outerR + dpF(6f)) return null
            if (dist <= outerR * 0.42f) return KeyEvent.KEYCODE_DPAD_CENTER
            val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
            return when {
                angle >= -45 && angle < 45 -> KeyEvent.KEYCODE_DPAD_RIGHT
                angle >= 45 && angle < 135 -> KeyEvent.KEYCODE_DPAD_DOWN
                angle >= -135 && angle < -45 -> KeyEvent.KEYCODE_DPAD_UP
                else -> KeyEvent.KEYCODE_DPAD_LEFT
            }
        }

        private fun cancelTimers() {
            repeatRunnable?.let { handler.removeCallbacks(it) }
            repeatRunnable = null
            longOkRunnable?.let { handler.removeCallbacks(it) }
            longOkRunnable = null
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val kc = resolveKey(event.x, event.y) ?: return false
                    activeKey = kc
                    longOkFired = false
                    invalidate()
                    if (kc == KeyEvent.KEYCODE_DPAD_CENTER) {
                        val lr = Runnable {
                            if (activeKey == KeyEvent.KEYCODE_DPAD_CENTER) {
                                longOkFired = true
                                sendKey(this, kc, longPress = true)
                            }
                        }
                        longOkRunnable = lr
                        handler.postDelayed(lr, 460L)
                    } else {
                        sendKey(this, kc)
                        val rr = object : Runnable {
                            override fun run() {
                                if (activeKey == kc) {
                                    sendKey(this@CircularDpadView, kc)
                                    handler.postDelayed(this, 125L)
                                }
                            }
                        }
                        repeatRunnable = rr
                        handler.postDelayed(rr, 340L)
                    }
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    val kc = activeKey
                    cancelTimers()
                    activeKey = null
                    invalidate()
                    if (kc == KeyEvent.KEYCODE_DPAD_CENTER && !longOkFired) {
                        sendKey(this, kc)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelTimers()
                    activeKey = null
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    // ==================== SWIPE TRACKPAD WITH DIRECTIONAL GLOW PULSE ====================
    private inner class SwipeTrackpadView : View(this@HandheldRemoteActivity) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            color = Color.argb(215, 215, 234, 255)
        }
        private val rect = RectF()
        private var startX = 0f
        private var startY = 0f
        private var swiped = false
        private var glowDir: Int? = null
        private var glowAlpha = 0f
        private var glowAnim: ValueAnimator? = null
        private val swipeMin = ViewConfiguration.get(this@HandheldRemoteActivity).scaledTouchSlop * 1.6f

        private val detector = GestureDetector(this@HandheldRemoteActivity, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!swiped) {
                    triggerGlow(KeyEvent.KEYCODE_DPAD_CENTER)
                    sendKey(this@SwipeTrackpadView, KeyEvent.KEYCODE_DPAD_CENTER)
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (!swiped) {
                    triggerGlow(KeyEvent.KEYCODE_DPAD_CENTER)
                    sendKey(this@SwipeTrackpadView, KeyEvent.KEYCODE_DPAD_CENTER, longPress = true)
                }
            }
        })

        private fun triggerGlow(keyCode: Int) {
            glowDir = keyCode
            glowAnim?.cancel()
            glowAnim = ValueAnimator.ofFloat(1f, 0f).apply {
                duration = 280L
                addUpdateListener {
                    glowAlpha = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val accent = modeAccentColor()
            val r = dpF(24f)
            rect.set(dpF(2f), dpF(2f), w - dpF(2f), h - dpF(2f))

            bgPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.rgb(30, 28, 66), Color.rgb(14, 20, 48)),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, bgPaint)

            if (glowAlpha > 0.01f && glowDir != null) {
                val alphaInt = (glowAlpha * 165).toInt()
                val glowCol = Color.argb(alphaInt, Color.red(accent), Color.green(accent), Color.blue(accent))
                when (glowDir) {
                    KeyEvent.KEYCODE_DPAD_UP -> glowPaint.shader = LinearGradient(0f, 0f, 0f, h * 0.45f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    KeyEvent.KEYCODE_DPAD_DOWN -> glowPaint.shader = LinearGradient(0f, h, 0f, h * 0.55f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    KeyEvent.KEYCODE_DPAD_LEFT -> glowPaint.shader = LinearGradient(0f, 0f, w * 0.45f, 0f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> glowPaint.shader = LinearGradient(w, 0f, w * 0.55f, 0f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    else -> glowPaint.shader = RadialGradient(w / 2f, h / 2f, w * 0.48f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(rect, r, r, glowPaint)
            }

            borderPaint.strokeWidth = dpF(1.5f)
            borderPaint.color = Color.argb(180, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawRoundRect(rect, r, r, borderPaint)

            textPaint.textSize = dpF(12f)
            val cy = h / 2f
            canvas.drawText("▲", w / 2f, cy - dpF(26f), textPaint)
            canvas.drawText("◀   SWIPE   ▶", w / 2f, cy + dpF(4f), textPaint)
            canvas.drawText("▼", w / 2f, cy + dpF(32f), textPaint)
            textPaint.textSize = dpF(9.5f)
            textPaint.color = Color.argb(155, 210, 226, 250)
            canvas.drawText("Tap = OK • Hold = Menu", w / 2f, h - dpF(14f), textPaint)
            textPaint.color = Color.argb(215, 215, 234, 255)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                    swiped = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!swiped) {
                        val dx = event.x - startX
                        val dy = event.y - startY
                        if (abs(dx) >= swipeMin || abs(dy) >= swipeMin) {
                            swiped = true
                            val kc = if (abs(dx) > abs(dy)) {
                                if (dx > 0f) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                            } else {
                                if (dy > 0f) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
                            }
                            triggerGlow(kc)
                            sendKey(this, kc)
                        }
                    }
                }
            }
            detector.onTouchEvent(event)
            return true
        }
    }

    // ==================== CRISP VECTOR ICONS (NO MISSING TOFU GLYPHS!) ====================
    private class PowerIconDrawable(private val color: Int, private val strokePx: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = strokePx
            color = this@PowerIconDrawable.color
        }
        private val arcRect = RectF()
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = min(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY() + s * 0.04f
            val r = s * 0.36f
            arcRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(arcRect, -52f, 284f, false, paint)
            canvas.drawLine(cx, cy - r * 1.18f, cx, cy - r * 0.15f, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class GearIconDrawable(private val color: Int, private val strokePx: Float) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = strokePx
            color = this@GearIconDrawable.color
        }
        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = min(b.width(), b.height()).toFloat()
            val cx = b.exactCenterX()
            val cy = b.exactCenterY()
            val innerR = s * 0.18f
            val outerR = s * 0.31f
            canvas.drawCircle(cx, cy, innerR, paint)
            canvas.drawCircle(cx, cy, outerR, paint)
            for (i in 0 until 6) {
                val a = Math.toRadians((i * 60).toDouble())
                val x1 = cx + (Math.cos(a) * outerR * 0.92).toFloat()
                val y1 = cy + (Math.sin(a) * outerR * 0.92).toFloat()
                val x2 = cx + (Math.cos(a) * s * 0.43).toFloat()
                val y2 = cy + (Math.sin(a) * s * 0.43).toFloat()
                canvas.drawLine(x1, y1, x2, y2, paint)
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ==================== REUSABLE BUTTONS & PRESS BOUNCE ====================
    private fun makeIconLabelButton(
        icon: Drawable,
        label: String,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        onClick: (View) -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = makeSelectableBg(topCol, botCol, strokeCol, cornerDp = 12f)
            setOnClickListener { onClick(it) }
        }
        val iconSize = dp(16)
        val iconView = View(this).apply { background = icon }
        val tv = TextView(this).apply {
            text = label
            applyFixedDp(this, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isSingleLine = true
        }
        box.addView(iconView, LinearLayout.LayoutParams(iconSize, iconSize).apply { rightMargin = dp(5) })
        box.addView(tv)
        attachPressBounce(box)
        return box
    }

    private fun makePillButton(
        label: String,
        sizeDp: Float,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        onClick: (View) -> Unit
    ): TextView = TextView(this).apply {
        text = label
        applyFixedDp(this, sizeDp)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        isSingleLine = true
        includeFontPadding = false
        setTextColor(Color.WHITE)
        background = makeSelectableBg(topCol, botCol, strokeCol, cornerDp = 12f)
        setOnClickListener { onClick(it) }
        attachPressBounce(this)
    }

    private fun makeNavButton(label: String, accentCol: Int, onClick: (View) -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        return TextView(this).apply {
            text = label
            applyFixedDp(this, 12f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setTextColor(accentCol)
            background = makeSelectableBg(
                topCol = if (isColorful) Color.rgb(34, 42, 78) else Color.rgb(36, 44, 66),
                botCol = if (isColorful) Color.rgb(16, 22, 44) else Color.rgb(20, 24, 40),
                strokeCol = if (isColorful) Color.argb(175, Color.red(accentCol), Color.green(accentCol), Color.blue(accentCol))
                else Color.argb(120, 148, 163, 184),
                cornerDp = 12f
            )
            setOnClickListener { onClick(it) }
            attachPressBounce(this)
        }
    }

    private fun attachPressBounce(view: View, downScale: Float = 0.93f) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(downScale).scaleY(downScale).setDuration(70L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(150L)
                        .setInterpolator(OvershootInterpolator(1.8f)).start()
            }
            false
        }
    }

    private fun attachRepeatTouch(view: View, keyCode: Int) {
        var repeatRunnable: Runnable? = null
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.animate().scaleX(0.90f).scaleY(0.90f).alpha(0.65f).setDuration(60L).start()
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
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140L).start()
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    true
                }
                else -> false
            }
        }
    }

    private fun makeSelectableBg(topCol: Int, botCol: Int, strokeCol: Int, cornerDp: Float): StateListDrawable {
        val radius = dpF(cornerDp)
        val pressed = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(brighten(topCol, 1.25f), brighten(botCol, 1.25f))
        ).apply {
            cornerRadius = radius
            setStroke(dp(1), Color.argb(235, 255, 255, 255))
        }
        val normal = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(topCol, botCol)
        ).apply {
            cornerRadius = radius
            setStroke(dp(1), strokeCol)
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private fun brighten(color: Int, factor: Float): Int = Color.rgb(
        (Color.red(color) * factor).toInt().coerceIn(0, 255),
        (Color.green(color) * factor).toInt().coerceIn(0, 255),
        (Color.blue(color) * factor).toInt().coerceIn(0, 255)
    )

    // ==================== TRANSPORT HELPERS ====================
    private fun sendKey(view: View?, keyCode: Int, longPress: Boolean = false) {
        if (prefs.hapticFeedback) view?.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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

    private fun sendCursorClick(rightClick: Boolean) {
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> RemoteTransportManager.sendUniversalHidMouseClick(rightClick)
            RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCursor(prefs, 0, 0, click = !rightClick, rightClick = rightClick)
            else -> RemoteTransportManager.sendBroadcastCursor(this, prefs.targetPackage, 0, 0, click = !rightClick, rightClick = rightClick)
        }
    }

    private fun updateStatusBanner() {
        val summary = RemoteTransportManager.getConnectionSummary(this, prefs)
        statusTv.text = "● ${summary.fullBanner}"
        statusTv.setTextColor(
            when (summary.mode) {
                RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> Color.rgb(251, 191, 36)
                RemoteTransportManager.ConnectionMode.WIFI_NATIVE_V2,
                RemoteTransportManager.ConnectionMode.WIFI_BRIDGE_V2,
                RemoteTransportManager.ConnectionMode.BT_HID_INPUT,
                RemoteTransportManager.ConnectionMode.MOBILE_TEST -> if (summary.isActive) Color.rgb(74, 240, 162) else Color.rgb(255, 195, 95)
                else -> Color.rgb(255, 195, 95)
            }
        )
        modeBadgeTv?.let { mb ->
            val col = summary.badgeColor
            mb.text = summary.modeBadge.ifBlank { modeBadgeLabel() }
            mb.setTextColor(col)
            mb.background = GradientDrawable().apply {
                setColor(Color.argb(46, Color.red(col), Color.green(col), Color.blue(col)))
                cornerRadius = dpF(7f)
                setStroke(dp(1), Color.argb(175, Color.red(col), Color.green(col), Color.blue(col)))
            }
        }
        disconnectBtn.visibility = if (RemoteTransportManager.isExternalConnected(prefs.engineMode)) {
            View.VISIBLE
        } else {
            View.GONE
        }
        cursorDiagTv?.let { tv ->
            when (prefs.engineMode) {
                RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                    val ok = BluetoothHidController.mouseTxOkCount
                    val fail = BluetoothHidController.mouseTxFailCount
                    when {
                        !BluetoothHidController.isConnected() -> {
                            tv.text = "BT HID disconnected — connect first"
                            tv.setTextColor(Color.rgb(255, 195, 95))
                        }
                        fail > 0 -> {
                            tv.text = "Mouse ID3 failed ($fail) — Forget & re-pair TV!"
                            tv.setTextColor(Color.rgb(255, 132, 148))
                        }
                        ok > 0 -> {
                            tv.text = "HID Mouse TX: $ok ok • No arrow? Re-pair TV"
                            tv.setTextColor(Color.rgb(74, 240, 162))
                        }
                        else -> {
                            tv.text = "Drag pad or tap Test Cursor"
                            tv.setTextColor(Color.rgb(196, 181, 253))
                        }
                    }
                }
                RemotePrefs.ENGINE_WIFI -> {
                    tv.text = "Wi-Fi steps D-Pad focus • Use BT HID for arrow"
                    tv.setTextColor(Color.rgb(255, 205, 110))
                }
                else -> {
                    tv.text = "Broadcast cursor deltas (Mobile Test mode)"
                    tv.setTextColor(Color.rgb(148, 226, 195))
                }
            }
        }
    }
}

class CursorTouchpadView(
    context: android.content.Context,
    private val onCursorMove: (Float, Float) -> Unit,
    private val onClick: () -> Unit
) : View(context) {
    private var lastX = 0f
    private var lastY = 0f
    private var touchX = -1f
    private var touchY = -1f
    private var accX = 0f
    private var accY = 0f
    private var isDragging = false
    private var isDown = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private val density = resources.displayMetrics.density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 1.5f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(185, 0, 229, 255)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private var lastW = 0f
    private var lastH = 0f

    init {
        isClickable = true
        isFocusable = true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastX = event.x
                lastY = event.y
                touchX = event.x
                touchY = event.y
                downX = event.x
                downY = event.y
                accX = 0f
                accY = 0f
                isDragging = false
                isDown = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - lastX
                val dy = event.y - lastY
                lastX = event.x
                lastY = event.y
                touchX = event.x
                touchY = event.y
                if (hypot(event.x - downX, event.y - downY) > touchSlop) {
                    isDragging = true
                }
                accX += dx
                accY += dy
                val emitX = accX.toInt()
                val emitY = accY.toInt()
                if (emitX != 0 || emitY != 0) {
                    accX -= emitX
                    accY -= emitY
                    onCursorMove(emitX.toFloat(), emitY.toFloat())
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                isDown = false
                invalidate()
                if (!isDragging || hypot(event.x - downX, event.y - downY) < touchSlop * 1.5f) {
                    onClick()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                isDown = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (w != lastW || h != lastH) {
            lastW = w
            lastH = h
            fillPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.argb(50, 0, 229, 255), Color.argb(24, 167, 139, 250)),
                null, Shader.TileMode.CLAMP
            )
            strokePaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.argb(190, 0, 229, 255), Color.argb(135, 167, 139, 250)),
                null, Shader.TileMode.CLAMP
            )
        }

        val r = density * 20f
        canvas.drawRoundRect(0f, 0f, w, h, r, r, fillPaint)
        canvas.drawRoundRect(0f, 0f, w, h, r, r, strokePaint)

        if (isDown && touchX >= 0f && touchY >= 0f) {
            dotPaint.color = Color.argb(75, 0, 229, 255)
            canvas.drawCircle(touchX, touchY, density * 18f, dotPaint)
            dotPaint.color = Color.argb(215, 255, 255, 255)
            canvas.drawCircle(touchX, touchY, density * 5f, dotPaint)
        }

        val isCompact = w < density * 140f
        textPaint.color = Color.argb(180, 235, 245, 255)
        textPaint.textSize = density * (if (isCompact) 9.5f else 11f)
        canvas.drawText(if (isCompact) "CURSOR PAD" else "AIR MOUSE / CURSOR PAD", w / 2f, h / 2f, textPaint)
        textPaint.color = Color.argb(128, 210, 230, 255)
        textPaint.textSize = density * (if (isCompact) 7.5f else 9f)
        canvas.drawText("Drag = Move • Tap = Click", w / 2f, h / 2f + density * 14f, textPaint)
    }
}

