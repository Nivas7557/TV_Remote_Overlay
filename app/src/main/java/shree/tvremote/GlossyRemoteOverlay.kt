package shree.tvremote

import android.animation.LayoutTransition
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class GlossyRemoteOverlay(
    private val ctx: Context,
    private val prefs: RemotePrefs,
    private val onAction: (RemoteAction) -> Unit,
    private val onTextInput: (String) -> Unit,
    private val onToggleMode: () -> Unit,
    private val onToggleQwerty: () -> Unit,
    private val onCloseQwerty: () -> Unit,
    private val onToggleCollapse: () -> Unit,
    private val onHideOverlay: () -> Unit,
    private val getEngineBadgeLabel: () -> Pair<String, Int>,
    private val getConnectionSummary: () -> RemoteTransportManager.ConnectionSummary
) {
    enum class RemoteAction {
        UP, DOWN, LEFT, RIGHT, OK, LONG_OK,
        BACK, HOME, MENU, PLAY_PAUSE,
        VOL_UP, VOL_DOWN, MUTE,
        CH_UP, CH_DOWN,
        POWER, INPUT, SETTINGS
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: FrameLayout? = null
    private var currentShell: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var engineBadgeView: TextView? = null
    private var devicePillView: TextView? = null
    private var resizeLabelView: TextView? = null
    private val density = ctx.resources.displayMetrics.density

    private var isAnimatingSize = false
    private var lastWasQwerty = false

    private fun scaleFactor(): Float {
        val base = prefs.overlayScale.coerceIn(0.65f, 1.50f)
        // Auto-expand to comfortable large size when QWERTY keypad is open
        return if (!prefs.overlayCollapsed && prefs.overlayExpandedQwerty) {
            base.coerceAtLeast(1.0f)
        } else {
            base
        }
    }
    private fun dp(v: Int): Int = (v * density).toInt()
    private fun sDp(v: Int): Int = (v * density * scaleFactor()).toInt().coerceAtLeast(1)
    private fun sDpF(v: Float): Float = v * density * scaleFactor()
    private fun sSp(v: Float): Float = (v * scaleFactor()).coerceIn(8f, 22f)

    fun isShowing(): Boolean = rootView != null

    fun updateOpacity(pct: Int) {
        currentShell?.alpha = pct.coerceIn(35, 100) / 100f
    }

    fun refreshBadges() {
        engineBadgeView?.let { badge ->
            val (label, accentColor) = getEngineBadgeLabel()
            badge.text = label
            badge.setTextColor(accentColor)
            (badge.background as? GradientDrawable)?.apply {
                setColor(Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                setStroke(dp(1), accentColor)
            }
        }
        devicePillView?.let { pill ->
            val info = getConnectionSummary()
            val dotColor = if (info.isActive) Color.rgb(88, 245, 165) else Color.rgb(255, 175, 95)
            pill.text = "● ${info.shortPill}"
            pill.setTextColor(dotColor)
        }
    }

    fun show() {
        val hadPrev = rootView != null
        val expandingStateChanged = hadPrev && (lastWasQwerty != prefs.overlayExpandedQwerty)
        lastWasQwerty = prefs.overlayExpandedQwerty
        hide()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val screenW = ctx.resources.displayMetrics.widthPixels
        val screenH = ctx.resources.displayMetrics.heightPixels

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = prefs.overlayX.coerceIn(0, (screenW - dp(80)).coerceAtLeast(0))
            y = prefs.overlayY.coerceIn(0, (screenH - dp(80)).coerceAtLeast(0))
        }

        val container = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
        }
        val shell = if (prefs.overlayCollapsed) {
            buildCollapsedPill()
        } else {
            buildRemoteShell(includeQwerty = prefs.overlayExpandedQwerty)
        }

        val targetAlpha = prefs.overlayOpacity.coerceIn(35, 100) / 100f
        if (expandingStateChanged) {
            shell.alpha = 0.65f
            shell.scaleX = if (prefs.overlayExpandedQwerty) 0.90f else 1.08f
            shell.scaleY = if (prefs.overlayExpandedQwerty) 0.90f else 1.08f
        }

        container.addView(shell, FrameLayout.LayoutParams(-2, -2))
        currentShell = shell
        params = lp
        rootView = container

        try {
            wm.addView(container, lp)
            container.post {
                clampOverlayToScreen()
                if (expandingStateChanged) {
                    isAnimatingSize = true
                    shell.animate()
                        .alpha(targetAlpha)
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(220L)
                        .withEndAction {
                            isAnimatingSize = false
                            clampOverlayToScreen()
                        }
                        .start()
                }
            }
        } catch (_: Exception) {
            rootView = null
            currentShell = null
            isAnimatingSize = false
        }
    }

    fun hide() {
        engineBadgeView = null
        devicePillView = null
        resizeLabelView = null
        rootView?.let { v ->
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        rootView = null
        currentShell = null
        params = null
    }

    private fun clampOverlayToScreen() {
        val rv = rootView ?: return
        val lp = params ?: return
        val dm = ctx.resources.displayMetrics
        val maxX = (dm.widthPixels - rv.width).coerceAtLeast(0)
        val maxY = (dm.heightPixels - rv.height).coerceAtLeast(0)
        val clampedX = lp.x.coerceIn(0, maxX)
        val clampedY = lp.y.coerceIn(0, maxY)
        if (clampedX != lp.x || clampedY != lp.y) {
            lp.x = clampedX
            lp.y = clampedY
            try {
                wm.updateViewLayout(rv, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun dispatchActionWithFeedback(view: View, action: RemoteAction) {
        if (prefs.hapticFeedback) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        onAction(action)
    }

    private fun dispatchTextWithFeedback(view: View, text: String) {
        if (prefs.hapticFeedback) {
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        }
        onTextInput(text)
    }

    private fun createGlossyShellContainer(padH: Int, padV: Int): LinearLayout {
        val isColorful = prefs.isColorfulTheme
        return object : LinearLayout(ctx) {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val rect = RectF()
            private val sheenRect = RectF()

            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat()
                val h = height.toFloat()
                if (w <= 0f || h <= 0f) return
                val stroke = dp(2).toFloat()
                val half = stroke / 2f
                val r = sDpF(20f)

                rect.set(half, half, w - half, h - half)
                if (isColorful) {
                    fillPaint.shader = LinearGradient(
                        0f, 0f, w * 0.5f, h,
                        intArrayOf(Color.rgb(28, 24, 68), Color.rgb(16, 26, 62), Color.rgb(8, 12, 30)),
                        floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
                    )
                } else {
                    fillPaint.shader = LinearGradient(
                        0f, 0f, w * 0.4f, h,
                        intArrayOf(Color.rgb(24, 30, 48), Color.rgb(12, 16, 28)),
                        null, Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, r, r, fillPaint)

                sheenRect.set(stroke, stroke, w - stroke, h * 0.26f)
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.26f,
                    intArrayOf(Color.argb(70, 255, 255, 255), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

                rimPaint.strokeWidth = stroke
                if (isColorful) {
                    rimPaint.shader = LinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(
                            Color.rgb(0, 242, 254),
                            Color.rgb(217, 70, 239),
                            Color.rgb(124, 58, 237),
                            Color.rgb(255, 82, 82),
                            Color.rgb(0, 242, 254)
                        ),
                        floatArrayOf(0f, 0.3f, 0.6f, 0.85f, 1f),
                        Shader.TileMode.CLAMP
                    )
                } else {
                    rimPaint.shader = LinearGradient(
                        0f, 0f, w, h,
                        intArrayOf(Color.WHITE, Color.rgb(92, 175, 255), Color.rgb(148, 163, 184), Color.WHITE),
                        null, Shader.TileMode.CLAMP
                    )
                }
                canvas.drawRoundRect(rect, r, r, rimPaint)
                super.onDraw(canvas)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setWillNotDraw(false)
            alpha = prefs.overlayOpacity / 100f
            setPadding(sDp(padH), sDp(padV), sDp(padH), sDp(padV))
            layoutTransition = LayoutTransition().apply {
                enableTransitionType(LayoutTransition.CHANGING)
                enableTransitionType(LayoutTransition.APPEARING)
                enableTransitionType(LayoutTransition.DISAPPEARING)
                setDuration(220L)
            }
        }
    }

    private fun buildCollapsedPill(): View {
        engineBadgeView = null
        devicePillView = null
        resizeLabelView = null
        val info = getConnectionSummary()
        val pill = TextView(ctx).apply {
            text = if (info.isActive) "📺 ${info.shortPill}" else "📺 TV Remote"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxWidth = dp(160)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            alpha = prefs.overlayOpacity / 100f
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(38, 72, 178), Color.rgb(18, 24, 58))
            ).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(2), if (info.isActive) Color.rgb(88, 245, 165) else Color.rgb(92, 215, 255))
            }
        }
        attachDragOrClickListener(pill, onClick = { onToggleCollapse() })
        return pill
    }

    private fun buildRemoteShell(includeQwerty: Boolean): View {
        val isLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val shell = createGlossyShellContainer(padH = 8, padV = 8)

        // 1. TOP HEADER BAR: Clean draggable grip + badge + controls (no crowding!)
        val topSection = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val topHandle = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sDp(2), sDp(1), sDp(2), sDp(3))
        }

        val dragGrip = TextView(ctx).apply {
            text = "⋮⋮"
            textSize = sSp(11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(185, 220, 255))
            setPadding(sDp(2), sDp(1), sDp(4), sDp(1))
        }

        val engineBadge = TextView(ctx).apply {
            textSize = sSp(8.5f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(sDp(5), sDp(2), sDp(5), sDp(2))
            background = GradientDrawable().apply { cornerRadius = sDpF(7f) }
        }
        engineBadgeView = engineBadge

        val modeBadge = makeGlossyChip(
            if (prefs.overlayMode == RemotePrefs.MODE_GESTURE) "Swipe" else "Pad",
            accent = true
        ) { onToggleMode() }

        val minChip = makeGlossyChip("—", accent = false) { onToggleCollapse() }
        val closeChip = makeGlossyChip("✕", accent = false) { onHideOverlay() }

        topHandle.addView(dragGrip, LinearLayout.LayoutParams(-2, -2))
        topHandle.addView(engineBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = sDp(4) })
        topHandle.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        topHandle.addView(modeBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = sDp(3) })
        topHandle.addView(minChip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = sDp(3) })
        topHandle.addView(closeChip, LinearLayout.LayoutParams(-2, -2))

        val devicePill = TextView(ctx).apply {
            textSize = sSp(8.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            setPadding(sDp(6), sDp(1), sDp(6), sDp(4))
        }
        devicePillView = devicePill
        refreshBadges()

        topSection.addView(topHandle, LinearLayout.LayoutParams(-1, -2))
        topSection.addView(devicePill, LinearLayout.LayoutParams(-1, -2))
        attachDragListener(topSection)
        shell.addView(topSection, LinearLayout.LayoutParams(-1, -2))

        // 1B. AUTHENTIC TV TOP BUTTONS: Power (Left) • Keypad (Center) • Input (Right)
        val isColorful = prefs.isColorfulTheme
        val powerInputRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sDp(2), 0, sDp(2), sDp(if (includeQwerty) 4 else 6))
        }
        val powerBtn = makeRoundActionBtn(
            "⏻",
            if (isColorful) Color.rgb(255, 42, 85) else Color.rgb(185, 42, 62),
            if (isColorful) Color.rgb(180, 18, 52) else Color.rgb(115, 24, 38)
        ) {
            dispatchActionWithFeedback(it, RemoteAction.POWER)
        }
        val qwertyToggleBtn = makeGlossyChip(
            if (includeQwerty) "▾ Hide Keys" else "⌨ Keys",
            accent = includeQwerty
        ) { onToggleQwerty() }
        val inputBtn = makeRoundActionBtn(
            "INPUT",
            if (isColorful) Color.rgb(16, 185, 129) else Color.rgb(52, 66, 98),
            if (isColorful) Color.rgb(5, 118, 84) else Color.rgb(28, 36, 56),
            isText = true
        ) {
            dispatchActionWithFeedback(it, RemoteAction.INPUT)
        }

        powerInputRow.addView(powerBtn, LinearLayout.LayoutParams(sDp(28), sDp(26)))
        powerInputRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        powerInputRow.addView(qwertyToggleBtn, LinearLayout.LayoutParams(-2, -2))
        powerInputRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        powerInputRow.addView(inputBtn, LinearLayout.LayoutParams(sDp(40), sDp(26)))
        shell.addView(powerInputRow, LinearLayout.LayoutParams(-1, -2))

        // 2. D-PAD OR GESTURE PAD
        if (prefs.overlayMode == RemotePrefs.MODE_GESTURE) {
            shell.addView(buildGlossyGesturePad(compact = includeQwerty || isLandscape))
        } else {
            shell.addView(buildGlossyDpadButtons(compact = includeQwerty || isLandscape))
        }

        // 3. ESSENTIAL NAVIGATION ROW: Back, Home, Menu
        val navRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val navW = sDp(if (includeQwerty || isLandscape) 42 else 52)
        val navH = sDp(if (includeQwerty || isLandscape) 28 else 32)
        val navGap = sDp(6)

        val backBtn = makeNavKey("‹", "BACK", Color.rgb(56, 189, 248)) {
            dispatchActionWithFeedback(it, RemoteAction.BACK)
            if (includeQwerty) onCloseQwerty()
        }
        val homeBtn = makeNavKey("⌂", "HOME", Color.rgb(255, 183, 3)) {
            dispatchActionWithFeedback(it, RemoteAction.HOME)
        }
        val menuBtn = makeNavKey("☰", "MENU", Color.rgb(251, 113, 133)) {
            dispatchActionWithFeedback(it, RemoteAction.MENU)
        }

        navRow.addView(backBtn, LinearLayout.LayoutParams(navW, navH).apply { rightMargin = navGap })
        navRow.addView(homeBtn, LinearLayout.LayoutParams(navW, navH).apply { rightMargin = navGap })
        navRow.addView(menuBtn, LinearLayout.LayoutParams(navW, navH))
        shell.addView(navRow, LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = sDp(if (includeQwerty) 4 else 6)
            bottomMargin = sDp(if (includeQwerty) 4 else 6)
        })

        // 4. AUTHENTIC DUAL VERTICAL ROCKERS: [ VOL ] on left, [ Mute/Play ] center, [ CH ] on right!
        val rockersRow = buildDualRockerSection(compact = includeQwerty || isLandscape)
        shell.addView(rockersRow, LinearLayout.LayoutParams(-2, -2).apply {
            bottomMargin = sDp(if (includeQwerty) 4 else 6)
        })

        // 5. EXPANDABLE QWERTY SECTION (Below D-pad & rockers)
        if (includeQwerty) {
            val divider = View(ctx).apply {
                setBackgroundColor(Color.argb(85, 120, 200, 255))
            }
            shell.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply {
                topMargin = sDp(4)
                bottomMargin = sDp(6)
            })
            shell.addView(buildQwertyKeypadSection(isLandscape))
        }

        // 6. FOOTER: Scale % Indicator & Corner Resize Handle (◢)
        val footerRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sDp(4), sDp(2), 0, 0)
        }
        val resizeInfo = TextView(ctx).apply {
            text = "${(scaleFactor() * 100).toInt()}%"
            textSize = sSp(8.5f)
            setTextColor(Color.argb(160, 185, 215, 250))
        }
        resizeLabelView = resizeInfo

        val resizeHandle = TextView(ctx).apply {
            text = "◢"
            textSize = sSp(14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(0, 242, 254))
            setPadding(sDp(12), sDp(3), sDp(4), sDp(3))
        }
        attachResizeListener(resizeHandle, resizeInfo, shell)

        footerRow.addView(resizeInfo, LinearLayout.LayoutParams(0, -2, 1f))
        footerRow.addView(resizeHandle, LinearLayout.LayoutParams(-2, -2))
        shell.addView(footerRow, LinearLayout.LayoutParams(-1, -2))

        return shell
    }

    private fun buildDualRockerSection(compact: Boolean): View {
        val isColorful = prefs.isColorfulTheme
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val rockerW = sDp(if (compact) 42 else 48)
        val rockerH = sDp(if (compact) 82 else 96)
        val centerW = sDp(if (compact) 44 else 52)
        val gap = sDp(if (compact) 8 else 10)

        // LEFT ROCKER: VOLUME CAPSULE (holdable!)
        val volRocker = makeVerticalRocker(
            rockerW = rockerW,
            rockerH = rockerH,
            topLabel = "+",
            midLabel = "VOL",
            botLabel = "−",
            isVol = true,
            topAction = RemoteAction.VOL_UP,
            midAction = RemoteAction.MUTE,
            botAction = RemoteAction.VOL_DOWN
        )

        // CENTER PILLAR: MUTE & PLAY/PAUSE
        val centerPillar = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val btnH = sDp(if (compact) 36 else 42)

        val muteBtn = makeGlossyKey("🔇", primary = false, sizeSp = 11f) {
            dispatchActionWithFeedback(it, RemoteAction.MUTE)
        }
        val playBtn = makeGlossyKey("⏯", primary = false, sizeSp = 11f) {
            dispatchActionWithFeedback(it, RemoteAction.PLAY_PAUSE)
        }

        centerPillar.addView(muteBtn, LinearLayout.LayoutParams(centerW, btnH).apply { bottomMargin = sDp(6) })
        centerPillar.addView(playBtn, LinearLayout.LayoutParams(centerW, btnH))

        // RIGHT ROCKER: CHANNEL / PROGRAM CAPSULE (holdable!)
        val chRocker = makeVerticalRocker(
            rockerW = rockerW,
            rockerH = rockerH,
            topLabel = "P+",
            midLabel = "CH",
            botLabel = "P−",
            isVol = false,
            topAction = RemoteAction.CH_UP,
            midAction = RemoteAction.SETTINGS,
            botAction = RemoteAction.CH_DOWN
        )

        container.addView(volRocker, LinearLayout.LayoutParams(rockerW, rockerH).apply { rightMargin = gap })
        container.addView(centerPillar, LinearLayout.LayoutParams(centerW, rockerH).apply { rightMargin = gap })
        container.addView(chRocker, LinearLayout.LayoutParams(rockerW, rockerH))

        return container
    }

    private fun makeVerticalRocker(
        rockerW: Int,
        rockerH: Int,
        topLabel: String,
        midLabel: String,
        botLabel: String,
        isVol: Boolean,
        topAction: RemoteAction,
        midAction: RemoteAction,
        botAction: RemoteAction
    ): View {
        val isColorful = prefs.isColorfulTheme
        val rocker = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) {
                    if (isVol) intArrayOf(Color.rgb(29, 78, 216), Color.rgb(3, 105, 161), Color.rgb(15, 23, 42))
                    else intArrayOf(Color.rgb(124, 58, 237), Color.rgb(192, 38, 211), Color.rgb(15, 23, 42))
                } else {
                    intArrayOf(Color.rgb(38, 48, 72), Color.rgb(18, 24, 40))
                }
            ).apply {
                cornerRadius = rockerW / 2f
                setStroke(
                    dp(1),
                    if (isColorful) {
                        if (isVol) Color.rgb(0, 242, 254) else Color.rgb(236, 72, 153)
                    } else Color.argb(140, 160, 185, 220)
                )
            }
        }

        val btnH = (rockerH * 0.38f).toInt()
        val midH = rockerH - (btnH * 2)

        val topBtn = TextView(ctx).apply {
            text = topLabel
            textSize = sSp(if (topLabel.length > 1) 9.5f else 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(topBtn, topAction)

        val midTv = TextView(ctx).apply {
            text = midLabel
            textSize = sSp(8.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(
                if (isColorful) {
                    if (isVol) Color.rgb(125, 211, 252) else Color.rgb(240, 171, 252)
                } else Color.rgb(148, 163, 184)
            )
            setOnClickListener { dispatchActionWithFeedback(it, midAction) }
        }

        val botBtn = TextView(ctx).apply {
            text = botLabel
            textSize = sSp(if (botLabel.length > 1) 9.5f else 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(botBtn, botAction)

        rocker.addView(topBtn, LinearLayout.LayoutParams(-1, btnH))
        rocker.addView(midTv, LinearLayout.LayoutParams(-1, midH))
        rocker.addView(botBtn, LinearLayout.LayoutParams(-1, btnH))

        return rocker
    }

    private fun buildQwertyKeypadSection(isLandscape: Boolean): View {
        val dm = ctx.resources.displayMetrics
        // Guarantee large, thumb-friendly keypad even when mini-pad was scaled down
        val maxTotalW = (dm.widthPixels - dp(16)).coerceAtMost(sDp(if (isLandscape) 450 else 360))
        val keyGap = sDp(3).coerceAtLeast(dp(2))
        val innerW = maxTotalW - sDp(12)
        val keyW = ((innerW - keyGap * 9) / 10).coerceIn(dp(28), sDp(40))
        val keyH = sDp(if (isLandscape) 30 else 36).coerceAtLeast(dp(28))
        val rowGap = sDp(4).coerceAtLeast(dp(3))

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
            listOf("Z", "X", "C", "V", "B", "N", "M", "⌫")
        )

        rows.forEachIndexed { rIdx, keys ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val isNum = rIdx == 0
                val w = if (isDel) (keyW * 1.45f).toInt() else keyW
                val btn = makeQwertyKey(label, accent = isDel, isNum = isNum) { v ->
                    dispatchTextWithFeedback(v, if (isDel) "\b" else label.lowercase())
                }
                row.addView(btn, LinearLayout.LayoutParams(w, keyH).apply {
                    if (idx < keys.lastIndex) rightMargin = keyGap
                })
            }
            container.addView(row, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = rowGap })
        }

        // Bottom row: Space + Enter/Done (auto-closes QWERTY!)
        val bottomRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val spaceBtn = makeQwertyKey("SPACE", accent = false, isSpace = true) { dispatchTextWithFeedback(it, " ") }
        val doneBtn = makeQwertyKey("↵ DONE", accent = true, isDone = true) { v ->
            dispatchTextWithFeedback(v, "\n")
            onCloseQwerty()
        }
        bottomRow.addView(spaceBtn, LinearLayout.LayoutParams((keyW * 5.6f).toInt(), keyH).apply { rightMargin = keyGap })
        bottomRow.addView(doneBtn, LinearLayout.LayoutParams((keyW * 3.4f).toInt(), keyH))
        container.addView(bottomRow, LinearLayout.LayoutParams(-2, -2))
        return container
    }

    private fun buildGlossyDpadButtons(compact: Boolean): View {
        val isColorful = prefs.isColorfulTheme
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val btnSize = sDp(if (compact) 36 else 44)
        val gap = sDp(if (compact) 3 else 5)

        val upBtn = makeRepeatableDpadKey("▲", RemoteAction.UP, if (isColorful) Color.rgb(0, 242, 254) else Color.WHITE)
        box.addView(upBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { bottomMargin = gap })

        val midRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val leftBtn = makeRepeatableDpadKey("◀", RemoteAction.LEFT, if (isColorful) Color.rgb(255, 183, 3) else Color.WHITE)
        val okBtn = makeGlossyKey("OK", primary = true) {
            dispatchActionWithFeedback(it, RemoteAction.OK)
        }.apply {
            setOnLongClickListener {
                dispatchActionWithFeedback(it, RemoteAction.LONG_OK)
                true
            }
        }
        val rightBtn = makeRepeatableDpadKey("▶", RemoteAction.RIGHT, if (isColorful) Color.rgb(0, 230, 118) else Color.WHITE)

        midRow.addView(leftBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { rightMargin = gap })
        midRow.addView(okBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { rightMargin = gap })
        midRow.addView(rightBtn, LinearLayout.LayoutParams(btnSize, btnSize))
        box.addView(midRow)

        val downBtn = makeRepeatableDpadKey("▼", RemoteAction.DOWN, if (isColorful) Color.rgb(192, 132, 252) else Color.WHITE)
        box.addView(downBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { topMargin = gap })
        return box
    }

    private fun makeRepeatableDpadKey(label: String, action: RemoteAction, textColor: Int): TextView =
        attachRepeatTouch(makeGlossyKey(label, primary = false, overrideColor = textColor) { }, action)

    private fun attachRepeatTouch(view: TextView, action: RemoteAction): TextView {
        var repeatRunnable: Runnable? = null
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.alpha = 0.65f
                    dispatchActionWithFeedback(v, action)
                    val r = object : Runnable {
                        override fun run() {
                            if (v.isPressed) {
                                dispatchActionWithFeedback(v, action)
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
        return view
    }

    private fun buildGlossyGesturePad(compact: Boolean): View {
        val padSize = sDp(if (compact) 120 else 150)
        val swipeMin = ViewConfiguration.get(ctx).scaledTouchSlop * 1.8f
        var startX = 0f
        var startY = 0f
        var swiped = false

        val pad = FrameLayout(ctx)
        val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!swiped) dispatchActionWithFeedback(pad, RemoteAction.OK)
                return true
            }

            override fun onLongPress(e: MotionEvent) {
                if (!swiped) dispatchActionWithFeedback(pad, RemoteAction.LONG_OK)
            }
        })

        return pad.apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (prefs.isColorfulTheme) intArrayOf(Color.rgb(38, 28, 78), Color.rgb(16, 26, 68))
                else intArrayOf(Color.rgb(32, 42, 68), Color.rgb(16, 22, 38))
            ).apply {
                cornerRadius = sDpF(16f)
                setStroke(dp(1), if (prefs.isColorfulTheme) Color.rgb(0, 242, 254) else Color.rgb(92, 175, 255))
            }
            addView(TextView(ctx).apply {
                text = "▲\n◀   SWIPE / TAP   ▶\n▼\nHold = Menu"
                textSize = sSp(9.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.rgb(215, 236, 255))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.x
                        startY = ev.y
                        swiped = false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (!swiped) {
                            val dx = ev.x - startX
                            val dy = ev.y - startY
                            if (abs(dx) >= swipeMin || abs(dy) >= swipeMin) {
                                swiped = true
                                val act = if (abs(dx) > abs(dy)) {
                                    if (dx > 0f) RemoteAction.RIGHT else RemoteAction.LEFT
                                } else {
                                    if (dy > 0f) RemoteAction.DOWN else RemoteAction.UP
                                }
                                dispatchActionWithFeedback(this, act)
                            }
                        }
                    }
                }
                detector.onTouchEvent(ev)
                true
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(padSize, padSize)
        }
    }

    private fun makeGlossyKey(
        label: String,
        primary: Boolean,
        sizeSp: Float = 12.5f,
        overrideColor: Int? = null,
        onClick: (View) -> Unit
    ): TextView =
        TextView(ctx).apply {
            val isColorful = prefs.isColorfulTheme
            text = label
            textSize = sSp(sizeSp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(overrideColor ?: Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (primary) {
                    if (isColorful) intArrayOf(Color.rgb(0, 242, 254), Color.rgb(37, 99, 235))
                    else intArrayOf(Color.rgb(58, 152, 255), Color.rgb(32, 96, 218))
                } else {
                    if (isColorful) intArrayOf(Color.rgb(38, 48, 88), Color.rgb(20, 28, 54))
                    else intArrayOf(Color.rgb(38, 46, 68), Color.rgb(20, 26, 40))
                }
            ).apply {
                cornerRadius = sDpF(12f)
                setStroke(
                    dp(1),
                    if (primary) Color.WHITE
                    else if (isColorful) Color.argb(135, 120, 205, 255)
                    else Color.argb(120, 160, 185, 220)
                )
            }
            setOnClickListener { onClick(it) }
        }

    private fun makeNavKey(symbol: String, subtext: String, accentColor: Int, onClick: (View) -> Unit): View {
        val isColorful = prefs.isColorfulTheme
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (isColorful) intArrayOf(Color.rgb(34, 42, 78), Color.rgb(18, 24, 46))
                else intArrayOf(Color.rgb(32, 38, 58), Color.rgb(18, 22, 36))
            ).apply {
                cornerRadius = sDpF(10f)
                setStroke(dp(1), if (isColorful) accentColor else Color.argb(120, 148, 163, 184))
            }
            addView(TextView(ctx).apply {
                text = symbol
                textSize = sSp(13f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(if (isColorful) accentColor else Color.WHITE)
            })
            setOnClickListener { onClick(it) }
        }
    }

    private fun makeRoundActionBtn(
        label: String,
        topColor: Int,
        botColor: Int,
        isText: Boolean = false,
        onClick: (View) -> Unit
    ): View =
        TextView(ctx).apply {
            text = label
            textSize = sSp(if (isText) 7.5f else 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topColor, botColor)
            ).apply {
                cornerRadius = if (isText) sDpF(7f) else sDpF(12f)
                setStroke(dp(1), Color.argb(180, 255, 255, 255))
            }
            setOnClickListener { onClick(it) }
        }

    private fun makeQwertyKey(
        label: String,
        accent: Boolean,
        isNum: Boolean = false,
        isSpace: Boolean = false,
        isDone: Boolean = false,
        onClick: (View) -> Unit
    ): TextView =
        TextView(ctx).apply {
            val isColorful = prefs.isColorfulTheme
            text = label
            textSize = sSp(if (label.length > 2) 9f else 11f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                when {
                    isDone -> {
                        if (isColorful) intArrayOf(Color.rgb(16, 185, 129), Color.rgb(5, 150, 105))
                        else intArrayOf(Color.rgb(54, 134, 240), Color.rgb(30, 82, 190))
                    }
                    accent -> {
                        if (isColorful) intArrayOf(Color.rgb(239, 68, 68), Color.rgb(185, 28, 28))
                        else intArrayOf(Color.rgb(180, 50, 60), Color.rgb(120, 30, 40))
                    }
                    isNum -> {
                        if (isColorful) intArrayOf(Color.rgb(79, 70, 229), Color.rgb(49, 46, 129))
                        else intArrayOf(Color.rgb(44, 58, 92), Color.rgb(24, 34, 58))
                    }
                    isSpace -> {
                        if (isColorful) intArrayOf(Color.rgb(2, 132, 199), Color.rgb(3, 105, 161))
                        else intArrayOf(Color.rgb(38, 54, 88), Color.rgb(20, 30, 52))
                    }
                    else -> {
                        if (isColorful) intArrayOf(Color.rgb(34, 48, 88), Color.rgb(18, 28, 56))
                        else intArrayOf(Color.rgb(36, 44, 66), Color.rgb(20, 26, 42))
                    }
                }
            ).apply {
                cornerRadius = sDpF(7f)
                setStroke(
                    dp(1),
                    if (isDone) Color.rgb(110, 231, 183)
                    else if (isColorful) Color.argb(125, 147, 197, 253)
                    else Color.argb(100, 148, 163, 184)
                )
            }
            setOnClickListener { onClick(it) }
        }

    private fun makeGlossyChip(label: String, accent: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            val isColorful = prefs.isColorfulTheme
            text = label
            textSize = sSp(9f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(sDp(7), sDp(3), sDp(7), sDp(3))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                when {
                    accent && isColorful -> intArrayOf(Color.rgb(0, 198, 255), Color.rgb(124, 58, 237))
                    accent -> intArrayOf(Color.rgb(48, 128, 230), Color.rgb(32, 86, 185))
                    isColorful -> intArrayOf(Color.rgb(66, 48, 96), Color.rgb(34, 28, 62))
                    else -> intArrayOf(Color.rgb(46, 54, 76), Color.rgb(28, 34, 50))
                }
            ).apply {
                cornerRadius = sDpF(8f)
                setStroke(dp(1), Color.argb(if (accent) 190 else 120, 255, 255, 255))
            }
            setOnClickListener { onClick() }
        }

    // ==================== LIVE RESIZE LISTENER ====================
    private fun attachResizeListener(handle: View, labelView: TextView, shell: View) {
        var startScale = 1.0f
        var startRawX = 0f
        var startRawY = 0f
        var startWidth = 0f
        var startHeight = 0f
        var targetScale = 1.0f
        var lastTapTime = 0L
        var dragged = false
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startScale = scaleFactor()
                    targetScale = startScale
                    startRawX = event.rawX
                    startRawY = event.rawY
                    startWidth = shell.width.toFloat().coerceAtLeast(shell.measuredWidth.toFloat())
                    startHeight = shell.height.toFloat().coerceAtLeast(shell.measuredHeight.toFloat())
                    dragged = false
                    shell.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (abs(dx) > slop || abs(dy) > slop) dragged = true
                    if (dragged && startWidth > 0f && startHeight > 0f) {
                        val delta = (dx + dy) / dp(220)
                        targetScale = (startScale + delta).coerceIn(0.65f, 1.50f)
                        val factor = targetScale / startScale

                        // LIVE GPU SCALE TRANSFORM: 60 FPS buttery smooth real-time resize!
                        shell.pivotX = 0f
                        shell.pivotY = 0f
                        shell.scaleX = factor
                        shell.scaleY = factor

                        params?.let { lp ->
                            lp.width = (startWidth * factor).toInt().coerceAtLeast(dp(120))
                            lp.height = (startHeight * factor).toInt().coerceAtLeast(dp(140))
                            rootView?.let { rv ->
                                try {
                                    wm.updateViewLayout(rv, lp)
                                } catch (_: Exception) {}
                            }
                        }

                        labelView.text = "Size: ${(targetScale * 100).toInt()}%"
                        labelView.setTextColor(Color.rgb(0, 242, 254))
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    shell.setLayerType(View.LAYER_TYPE_NONE, null)
                    val now = System.currentTimeMillis()
                    if (!dragged && event.actionMasked == MotionEvent.ACTION_UP && now - lastTapTime < 320L) {
                        // Double-tap resets scale to 100% silently (single rebuild)
                        prefs.setOverlayScaleSilent(1.0f)
                        lastTapTime = 0L
                        show()
                    } else if (dragged) {
                        // Persist silently and rebuild once cleanly (no flicker!)
                        prefs.setOverlayScaleSilent(targetScale)
                        show()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        lastTapTime = now
                        labelView.text = "${(scaleFactor() * 100).toInt()}% (Drag ◢ / 2x Reset)"
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun attachDragListener(handle: View) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, event ->
            val rv = rootView ?: return@setOnTouchListener false
            val lp = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    lp.x = initX + dx
                    lp.y = initY + dy
                    try {
                        wm.updateViewLayout(rv, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.overlayX = lp.x
                    prefs.overlayY = lp.y
                    clampOverlayToScreen()
                    true
                }
                else -> false
            }
        }
    }

    private fun attachDragOrClickListener(view: View, onClick: () -> Unit) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        view.setOnTouchListener { _, event ->
            val rv = rootView ?: return@setOnTouchListener false
            val lp = params ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    lp.x = initX + dx
                    lp.y = initY + dy
                    try {
                        wm.updateViewLayout(rv, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick()
                    } else {
                        prefs.overlayX = lp.x
                        prefs.overlayY = lp.y
                        clampOverlayToScreen()
                    }
                    true
                }
                else -> false
            }
        }
    }
}
