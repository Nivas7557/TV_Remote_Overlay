package shree.tvremote

import android.animation.ValueAnimator
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.min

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

    companion object {
        private const val BASE_SHELL_W_DP = 236
        private const val SHELL_PAD_H_DP = 10
        private const val SHELL_PAD_V_DP = 8
        private const val MIN_SCALE = 0.65f
        private const val MAX_SCALE = 1.50f
    }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val density = ctx.resources.displayMetrics.density

    private var rootView: FrameLayout? = null
    private var shellView: LinearLayout? = null
    private var params: WindowManager.LayoutParams? = null

    private var engineBadgeView: TextView? = null
    private var devicePillView: TextView? = null
    private var modeChipView: TextView? = null
    private var padSlotView: FrameLayout? = null
    private var dpadView: View? = null
    private var swipePadView: View? = null
    private var keyboardToggleBtn: TextView? = null
    private var keyboardDrawerView: LinearLayout? = null
    private var resizeLabelView: TextView? = null

    private var baseWidthPx = 0
    private var baseClosedHeightPx = 0
    private var keyboardFullHeightPx = 0
    private var keyboardProgress = 0f
    private var currentScale = 1f

    private var builtCollapsed = false
    private var builtColorful = true
    private var builtLandscape = false
    private var currentMode = RemotePrefs.MODE_DPAD
    private var keyboardTargetOpen = false

    private var scaleAnimator: ValueAnimator? = null
    private var keyboardAnimator: ValueAnimator? = null
    private var isResizing = false

    private fun dp(v: Float): Float = v * density
    private fun dpI(v: Int): Int = (v * density).toInt()

    private fun applyFixedSp(tv: TextView, sp: Float) {
        // Keep remote typography locked to the shell's base coordinate grid so GPU scaling stays uniform.
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sp)
    }

    private fun currentUnscaledHeight(): Int =
        (baseClosedHeightPx + keyboardFullHeightPx * keyboardProgress).toInt().coerceAtLeast(1)

    private fun maxFitScale(unscaledW: Int, unscaledH: Int): Float {
        val dm = ctx.resources.displayMetrics
        val availW = (dm.widthPixels - dpI(12)).coerceAtLeast(dpI(120)).toFloat()
        val availH = (dm.heightPixels - dpI(32)).coerceAtLeast(dpI(160)).toFloat()
        val fitW = if (unscaledW > 0) availW / unscaledW else MAX_SCALE
        val fitH = if (unscaledH > 0) availH / unscaledH else MAX_SCALE
        return min(MAX_SCALE, min(fitW, fitH)).coerceAtLeast(MIN_SCALE)
    }

    fun isShowing(): Boolean = rootView != null

    fun updateOpacity(pct: Int) {
        shellView?.alpha = pct.coerceIn(35, 100) / 100f
    }

    fun refreshBadges() {
        val isColorful = prefs.isColorfulTheme
        engineBadgeView?.let { badge ->
            val (label, accentColor) = getEngineBadgeLabel()
            badge.text = label
            badge.setTextColor(accentColor)
            (badge.background as? GradientDrawable)?.apply {
                setColor(Color.argb(52, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                setStroke(dpI(1), Color.argb(185, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
        }
        devicePillView?.let { pill ->
            val info = getConnectionSummary()
            val dotColor = if (info.isActive) Color.rgb(74, 240, 162) else Color.rgb(255, 184, 96)
            pill.text = "● ${info.shortPill}"
            pill.setTextColor(if (isColorful) dotColor else Color.argb(230, Color.red(dotColor), Color.green(dotColor), Color.blue(dotColor)))
        }
    }

    fun show() {
        val wantCollapsed = prefs.overlayCollapsed
        val wantColorful = prefs.isColorfulTheme
        val wantLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wantMode = prefs.overlayMode
        val wantQwerty = prefs.overlayExpandedQwerty
        val wantScale = prefs.overlayScale.coerceIn(MIN_SCALE, MAX_SCALE)

        // Reuse existing window cleanly — zero removeView/addView flicker on resize, mode, or keyboard toggles!
        if (rootView != null &&
            builtCollapsed == wantCollapsed &&
            builtColorful == wantColorful &&
            builtLandscape == wantLandscape
        ) {
            updateOpacity(prefs.overlayOpacity)
            if (wantCollapsed) {
                refreshCollapsedPill()
                return
            }
            refreshBadges()
            if (currentMode != wantMode) {
                switchPadMode(wantMode)
            }
            if (keyboardTargetOpen != wantQwerty) {
                setKeyboardOpen(wantQwerty, animate = true)
            }
            if (!isResizing && abs(currentScale - wantScale) > 0.01f) {
                animateScaleTo(wantScale)
            }
            return
        }

        // Structural rebuild only on initial attach, collapse<->expand pill, theme change, or rotation.
        hide()

        builtCollapsed = wantCollapsed
        builtColorful = wantColorful
        builtLandscape = wantLandscape
        currentMode = wantMode
        keyboardTargetOpen = wantQwerty
        keyboardProgress = if (wantQwerty) 1f else 0f

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val container = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
        }

        val shell: View
        val lp: WindowManager.LayoutParams

        if (wantCollapsed) {
            shell = buildCollapsedPill()
            shellView = null
            lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = prefs.overlayX
                y = prefs.overlayY
            }
            container.addView(shell, FrameLayout.LayoutParams(-2, -2))
        } else {
            val builtShell = buildRemoteShell()
            shell = builtShell
            shellView = builtShell

            val drawer = keyboardDrawerView
            drawer?.visibility = View.GONE

            val wSpec = View.MeasureSpec.makeMeasureSpec(dpI(BASE_SHELL_W_DP), View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            builtShell.measure(wSpec, hSpec)
            baseWidthPx = dpI(BASE_SHELL_W_DP)
            baseClosedHeightPx = builtShell.measuredHeight.coerceAtLeast(1)

            if (drawer != null) {
                val innerW = baseWidthPx - dpI(SHELL_PAD_H_DP * 2)
                drawer.visibility = View.VISIBLE
                drawer.measure(
                    View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                )
                keyboardFullHeightPx = drawer.measuredHeight
            } else {
                keyboardFullHeightPx = 0
            }

            // Sync initial keyboard drawer visual state
            drawer?.let { d ->
                d.visibility = if (wantQwerty) View.VISIBLE else View.GONE
                d.alpha = keyboardProgress
                d.layoutParams = (d.layoutParams as LinearLayout.LayoutParams).apply {
                    height = if (wantQwerty) keyboardFullHeightPx else 0
                }
            }
            updateKeyboardToggleVisual(wantQwerty)

            val initUnscaledH = currentUnscaledHeight()
            currentScale = wantScale.coerceAtMost(maxFitScale(baseWidthPx, initUnscaledH))

            builtShell.pivotX = 0f
            builtShell.pivotY = 0f
            builtShell.scaleX = currentScale
            builtShell.scaleY = currentScale
            updateResizeLabel(currentScale, resizing = false)

            container.addView(
                builtShell,
                FrameLayout.LayoutParams(baseWidthPx, initUnscaledH, Gravity.TOP or Gravity.START)
            )

            lp = WindowManager.LayoutParams(
                ceil(baseWidthPx * currentScale).toInt(),
                ceil(initUnscaledH * currentScale).toInt(),
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = prefs.overlayX
                y = prefs.overlayY
            }
            clampLayoutParams(lp)
        }

        params = lp
        rootView = container

        try {
            wm.addView(container, lp)
            if (wantCollapsed) {
                container.post { clampOverlayToScreen() }
            } else {
                shell.alpha = 0f
                shell.animate()
                    .alpha(prefs.overlayOpacity.coerceIn(35, 100) / 100f)
                    .setDuration(150L)
                    .start()
            }
        } catch (_: Exception) {
            rootView = null
            shellView = null
            params = null
        }
    }

    fun hide() {
        scaleAnimator?.cancel()
        scaleAnimator = null
        keyboardAnimator?.cancel()
        keyboardAnimator = null
        isResizing = false

        engineBadgeView = null
        devicePillView = null
        modeChipView = null
        padSlotView = null
        dpadView = null
        swipePadView = null
        keyboardToggleBtn = null
        keyboardDrawerView = null
        resizeLabelView = null

        rootView?.let { v ->
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        rootView = null
        shellView = null
        params = null
    }

    private fun clampLayoutParams(lp: WindowManager.LayoutParams) {
        val dm = ctx.resources.displayMetrics
        val winW = if (lp.width > 0) lp.width else (rootView?.width ?: 0)
        val winH = if (lp.height > 0) lp.height else (rootView?.height ?: 0)
        val maxX = (dm.widthPixels - winW).coerceAtLeast(0)
        val maxY = (dm.heightPixels - winH).coerceAtLeast(0)
        lp.x = lp.x.coerceIn(0, maxX)
        lp.y = lp.y.coerceIn(0, maxY)
    }

    private fun clampOverlayToScreen() {
        val rv = rootView ?: return
        val lp = params ?: return
        val prevX = lp.x
        val prevY = lp.y
        clampLayoutParams(lp)
        if (lp.x != prevX || lp.y != prevY) {
            try {
                wm.updateViewLayout(rv, lp)
            } catch (_: Exception) {
            }
        }
    }

    private fun applyTransform(scale: Float, unscaledH: Int, clampPos: Boolean) {
        val rv = rootView ?: return
        val shell = shellView ?: return
        val lp = params ?: return

        val safeScale = scale.coerceIn(MIN_SCALE, maxFitScale(baseWidthPx, unscaledH))
        currentScale = safeScale

        shell.pivotX = 0f
        shell.pivotY = 0f
        shell.scaleX = safeScale
        shell.scaleY = safeScale

        val slp = shell.layoutParams as? FrameLayout.LayoutParams
        if (slp != null && (slp.width != baseWidthPx || slp.height != unscaledH)) {
            slp.width = baseWidthPx
            slp.height = unscaledH
            shell.layoutParams = slp
        }

        val newW = ceil(baseWidthPx * safeScale).toInt().coerceAtLeast(dpI(80))
        val newH = ceil(unscaledH * safeScale).toInt().coerceAtLeast(dpI(100))
        lp.width = newW
        lp.height = newH
        if (clampPos) clampLayoutParams(lp)

        try {
            wm.updateViewLayout(rv, lp)
        } catch (_: Exception) {
        }
    }

    private fun animateScaleTo(targetRaw: Float) {
        scaleAnimator?.cancel()
        val unscaledH = currentUnscaledHeight()
        val target = targetRaw.coerceIn(MIN_SCALE, maxFitScale(baseWidthPx, unscaledH))
        val start = currentScale
        if (abs(target - start) < 0.005f) {
            applyTransform(target, unscaledH, clampPos = true)
            updateResizeLabel(target, resizing = false)
            return
        }
        scaleAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = 190L
            interpolator = DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val v = anim.animatedValue as Float
                applyTransform(v, currentUnscaledHeight(), clampPos = true)
                updateResizeLabel(v, resizing = false)
            }
            start()
        }
    }

    private fun setKeyboardOpen(open: Boolean, animate: Boolean) {
        val drawer = keyboardDrawerView ?: return
        keyboardTargetOpen = open
        updateKeyboardToggleVisual(open)

        keyboardAnimator?.cancel()
        val start = keyboardProgress
        val end = if (open) 1f else 0f

        if (!animate || abs(end - start) < 0.01f) {
            keyboardProgress = end
            drawer.visibility = if (open) View.VISIBLE else View.GONE
            drawer.alpha = end
            drawer.translationY = 0f
            drawer.layoutParams = (drawer.layoutParams as LinearLayout.LayoutParams).apply {
                height = (keyboardFullHeightPx * end).toInt()
            }
            val newH = currentUnscaledHeight()
            val targetScale = prefs.overlayScale.coerceIn(MIN_SCALE, maxFitScale(baseWidthPx, newH))
            applyTransform(targetScale, newH, clampPos = true)
            updateResizeLabel(currentScale, resizing = false)
            return
        }

        drawer.visibility = View.VISIBLE
        val startScale = currentScale
        val endUnscaledH = (baseClosedHeightPx + keyboardFullHeightPx * end).toInt()
        val endScale = prefs.overlayScale.coerceIn(MIN_SCALE, maxFitScale(baseWidthPx, endUnscaledH))

        keyboardAnimator = ValueAnimator.ofFloat(start, end).apply {
            duration = 210L
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener { anim ->
                val p = anim.animatedValue as Float
                keyboardProgress = p
                drawer.alpha = p
                drawer.translationY = -dp(6f) * (1f - p)
                val dlp = drawer.layoutParams as LinearLayout.LayoutParams
                dlp.height = (keyboardFullHeightPx * p).toInt()
                drawer.layoutParams = dlp

                val frac = if (abs(end - start) > 0.001f) (p - start) / (end - start) else 1f
                val interpScale = startScale + (endScale - startScale) * frac
                applyTransform(interpScale, currentUnscaledHeight(), clampPos = true)
                updateResizeLabel(currentScale, resizing = false)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!keyboardTargetOpen) {
                        drawer.visibility = View.GONE
                    }
                    drawer.translationY = 0f
                    clampOverlayToScreen()
                }
            })
            start()
        }
    }

    private fun switchPadMode(newMode: String) {
        currentMode = newMode
        val isGesture = newMode == RemotePrefs.MODE_GESTURE
        modeChipView?.text = if (isGesture) "Swipe" else "Pad"
        val showView = if (isGesture) swipePadView else dpadView
        val hideView = if (isGesture) dpadView else swipePadView
        hideView?.animate()?.cancel()
        showView?.animate()?.cancel()
        hideView?.animate()?.alpha(0f)?.setDuration(110L)?.withEndAction {
            hideView.visibility = View.GONE
        }?.start()
        showView?.apply {
            alpha = 0f
            scaleX = 0.94f
            scaleY = 0.94f
            visibility = View.VISIBLE
            animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(160L).start()
        }
    }

    private fun updateKeyboardToggleVisual(isOpen: Boolean) {
        val btn = keyboardToggleBtn ?: return
        val isColorful = prefs.isColorfulTheme
        btn.text = if (isOpen) "▾  Hide Keyboard" else "⌨  Open Keyboard"
        btn.setTextColor(Color.WHITE)
        btn.background = makeSelectableRoundedBg(
            normalTop = when {
                isOpen && isColorful -> Color.rgb(0, 172, 212)
                isOpen -> Color.rgb(44, 118, 224)
                isColorful -> Color.rgb(44, 52, 98)
                else -> Color.rgb(36, 44, 66)
            },
            normalBot = when {
                isOpen && isColorful -> Color.rgb(109, 40, 217)
                isOpen -> Color.rgb(28, 78, 175)
                isColorful -> Color.rgb(22, 28, 58)
                else -> Color.rgb(20, 26, 42)
            },
            strokeColor = when {
                isOpen && isColorful -> Color.rgb(125, 249, 255)
                isOpen -> Color.rgb(147, 197, 253)
                isColorful -> Color.argb(160, 120, 190, 255)
                else -> Color.argb(120, 148, 163, 184)
            },
            cornerDp = 10f
        )
    }

    private fun updateResizeLabel(scale: Float, resizing: Boolean) {
        resizeLabelView?.let { label ->
            val pct = (scale * 100).toInt()
            label.text = "$pct%"
            label.setTextColor(
                if (resizing) Color.rgb(0, 242, 254) else Color.argb(155, 190, 212, 240)
            )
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

    // ==================== COLLAPSED PILL ====================
    private fun refreshCollapsedPill() {
        val pill = rootView?.getChildAt(0) as? TextView ?: return
        val info = getConnectionSummary()
        pill.text = if (info.isActive) "📺 ${info.shortPill}" else "📺 TV Remote"
        pill.alpha = prefs.overlayOpacity.coerceIn(35, 100) / 100f
        (pill.background as? GradientDrawable)?.setStroke(
            dpI(2),
            if (info.isActive) Color.rgb(74, 240, 162) else Color.rgb(92, 215, 255)
        )
    }

    private fun buildCollapsedPill(): View {
        val info = getConnectionSummary()
        val pill = TextView(ctx).apply {
            text = if (info.isActive) "📺 ${info.shortPill}" else "📺 TV Remote"
            applyFixedSp(this, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxWidth = dpI(164)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            alpha = prefs.overlayOpacity.coerceIn(35, 100) / 100f
            setPadding(dpI(14), dpI(10), dpI(14), dpI(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(34, 58, 148), Color.rgb(16, 22, 52))
            ).apply {
                cornerRadius = dp(22f)
                setStroke(dpI(2), if (info.isActive) Color.rgb(74, 240, 162) else Color.rgb(92, 215, 255))
            }
        }
        attachDragOrClickListener(pill, onClick = { onToggleCollapse() })
        return pill
    }

    // ==================== FULL MODERN REMOTE SHELL ====================
    private fun buildRemoteShell(): LinearLayout {
        val isColorful = prefs.isColorfulTheme
        val shell = createGlassShellContainer()

        // 1. COMPACT TOP HEADER BAR (Drag handle + Mode badge + Live status + Pad/—/✕)
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(2), 0, 0, dpI(6))
        }

        val grip = TextView(ctx).apply {
            text = "⋮⋮"
            applyFixedSp(this, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.argb(175, 195, 220, 255))
            setPadding(dpI(2), 0, dpI(4), 0)
        }

        val badge = TextView(ctx).apply {
            applyFixedSp(this, 7.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setPadding(dpI(5), dpI(2), dpI(5), dpI(2))
            background = GradientDrawable().apply { cornerRadius = dp(5f) }
        }
        engineBadgeView = badge

        val devicePill = TextView(ctx).apply {
            applyFixedSp(this, 8f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dpI(5), 0, dpI(4), 0)
        }
        devicePillView = devicePill
        refreshBadges()

        val modeChip = makeHeaderChip(
            if (currentMode == RemotePrefs.MODE_GESTURE) "Swipe" else "Pad",
            accent = true
        ) { onToggleMode() }
        modeChipView = modeChip

        val minChip = makeHeaderChip("—", accent = false) { onToggleCollapse() }
        val closeChip = makeHeaderChip("✕", accent = false) { onHideOverlay() }

        header.addView(grip, LinearLayout.LayoutParams(-2, -2))
        header.addView(badge, LinearLayout.LayoutParams(-2, -2))
        header.addView(devicePill, LinearLayout.LayoutParams(0, -2, 1f))
        header.addView(modeChip, LinearLayout.LayoutParams(-2, dpI(22)).apply { rightMargin = dpI(3) })
        header.addView(minChip, LinearLayout.LayoutParams(dpI(22), dpI(22)).apply { rightMargin = dpI(3) })
        header.addView(closeChip, LinearLayout.LayoutParams(dpI(22), dpI(22)))

        attachDragListener(header)
        shell.addView(header, LinearLayout.LayoutParams(-1, -2))

        // Subtle header divider
        shell.addView(View(ctx).apply {
            setBackgroundColor(Color.argb(40, 180, 210, 255))
        }, LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dpI(6) })

        // 2. POWER • INPUT • SETTINGS BAR (Clean & symmetrical — NO Keys button up top!)
        val topBtnRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val powerBtn = makeIconPill(
            label = "⏻",
            textSp = 12f,
            topCol = if (isColorful) Color.rgb(225, 29, 72) else Color.rgb(175, 38, 56),
            botCol = if (isColorful) Color.rgb(136, 19, 55) else Color.rgb(108, 22, 34),
            strokeCol = Color.argb(180, 255, 160, 180),
            cornerDp = 14f
        ) { dispatchActionWithFeedback(it, RemoteAction.POWER) }

        val inputBtn = makeIconPill(
            label = "INPUT",
            textSp = 8.5f,
            topCol = if (isColorful) Color.rgb(15, 118, 110) else Color.rgb(44, 58, 86),
            botCol = if (isColorful) Color.rgb(17, 66, 76) else Color.rgb(26, 34, 52),
            strokeCol = if (isColorful) Color.argb(175, 94, 234, 212) else Color.argb(120, 148, 163, 184),
            cornerDp = 14f
        ) { dispatchActionWithFeedback(it, RemoteAction.INPUT) }

        val settingsBtn = makeIconPill(
            label = "⚙",
            textSp = 12f,
            topCol = if (isColorful) Color.rgb(44, 54, 96) else Color.rgb(40, 48, 70),
            botCol = if (isColorful) Color.rgb(22, 28, 56) else Color.rgb(22, 28, 42),
            strokeCol = Color.argb(135, 148, 197, 253),
            cornerDp = 14f
        ) { dispatchActionWithFeedback(it, RemoteAction.SETTINGS) }

        topBtnRow.addView(powerBtn, LinearLayout.LayoutParams(dpI(30), dpI(28)))
        topBtnRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        topBtnRow.addView(inputBtn, LinearLayout.LayoutParams(dpI(64), dpI(26)))
        topBtnRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        topBtnRow.addView(settingsBtn, LinearLayout.LayoutParams(dpI(30), dpI(28)))
        shell.addView(topBtnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpI(8) })

        // 3. CIRCULAR MODERN D-PAD RING <-> SWIPE TRACKPAD (Smooth in-place swap!)
        val padSize = dpI(124)
        val padSlot = FrameLayout(ctx)
        val dpad = CircularDpadView(ctx).apply {
            visibility = if (currentMode == RemotePrefs.MODE_GESTURE) View.GONE else View.VISIBLE
        }
        val swipePad = buildSwipeTrackpad().apply {
            visibility = if (currentMode == RemotePrefs.MODE_GESTURE) View.VISIBLE else View.GONE
        }
        padSlot.addView(dpad, FrameLayout.LayoutParams(padSize, padSize, Gravity.CENTER))
        padSlot.addView(swipePad, FrameLayout.LayoutParams(padSize, padSize, Gravity.CENTER))
        padSlotView = padSlot
        dpadView = dpad
        swipePadView = swipePad
        shell.addView(padSlot, LinearLayout.LayoutParams(-1, padSize).apply { bottomMargin = dpI(8) })

        // 4. NAV TRIO: Back • Home • Menu
        val navRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val navGap = dpI(6)
        val backBtn = makeNavPill("‹", if (isColorful) Color.rgb(56, 189, 248) else Color.WHITE) {
            dispatchActionWithFeedback(it, RemoteAction.BACK)
            if (keyboardTargetOpen) onCloseQwerty()
        }
        val homeBtn = makeNavPill("⌂", if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE) {
            dispatchActionWithFeedback(it, RemoteAction.HOME)
        }
        val menuBtn = makeNavPill("☰", if (isColorful) Color.rgb(244, 114, 182) else Color.WHITE) {
            dispatchActionWithFeedback(it, RemoteAction.MENU)
        }
        navRow.addView(backBtn, LinearLayout.LayoutParams(0, dpI(30), 1f).apply { rightMargin = navGap })
        navRow.addView(homeBtn, LinearLayout.LayoutParams(0, dpI(30), 1f).apply { rightMargin = navGap })
        navRow.addView(menuBtn, LinearLayout.LayoutParams(0, dpI(30), 1f))
        shell.addView(navRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpI(8) })

        // 5. COMPACT MEDIA & DUAL ROCKERS: [ VOL ]  [ 🔇 / ⏯ ]  [ CH ]
        val mediaRow = buildCompactMediaRow()
        shell.addView(mediaRow, LinearLayout.LayoutParams(-1, dpI(66)).apply { bottomMargin = dpI(8) })

        // 6. OPEN KEYBOARD BUTTON (Directly below ⏯ row!)
        val kbBtn = TextView(ctx).apply {
            applyFixedSp(this, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setOnClickListener {
                if (prefs.hapticFeedback) {
                    it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
                onToggleQwerty()
            }
        }
        keyboardToggleBtn = kbBtn
        updateKeyboardToggleVisual(keyboardTargetOpen)
        shell.addView(kbBtn, LinearLayout.LayoutParams(-1, dpI(32)))

        // 7. SMOOTH EXPANDABLE QWERTY KEYBOARD DRAWER (Below "Open Keyboard")
        val kbDrawer = buildKeyboardDrawer()
        keyboardDrawerView = kbDrawer
        shell.addView(kbDrawer, LinearLayout.LayoutParams(-1, -2))

        // 8. CLEAN SLIM FOOTER: Scale % + Resize Handle (◢) — never overlaps buttons!
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(4), dpI(4), 0, 0)
        }
        val resizeInfo = TextView(ctx).apply {
            text = "${(currentScale * 100).toInt()}%"
            applyFixedSp(this, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.argb(155, 190, 212, 240))
        }
        resizeLabelView = resizeInfo

        val resizeHandle = TextView(ctx).apply {
            text = "◢"
            applyFixedSp(this, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(if (isColorful) Color.rgb(0, 242, 254) else Color.rgb(148, 197, 253))
            setPadding(dpI(18), dpI(2), dpI(2), dpI(2))
        }
        attachResizeListener(resizeHandle, resizeInfo)

        footer.addView(resizeInfo, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(resizeHandle, LinearLayout.LayoutParams(-2, dpI(20)))
        shell.addView(footer, LinearLayout.LayoutParams(-1, -2))

        return shell
    }

    private fun createGlassShellContainer(): LinearLayout {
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
                val stroke = dp(1.5f)
                val half = stroke / 2f
                val r = dp(18f)

                rect.set(half, half, w - half, h - half)
                fillPaint.shader = LinearGradient(
                    0f, 0f, w * 0.45f, h,
                    if (isColorful) intArrayOf(Color.rgb(22, 20, 52), Color.rgb(13, 18, 42), Color.rgb(8, 11, 26))
                    else intArrayOf(Color.rgb(26, 32, 48), Color.rgb(14, 18, 30)),
                    if (isColorful) floatArrayOf(0f, 0.52f, 1f) else null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, fillPaint)

                sheenRect.set(stroke, stroke, w - stroke, h * 0.22f)
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.22f,
                    intArrayOf(Color.argb(42, 255, 255, 255), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

                rimPaint.strokeWidth = stroke
                rimPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    if (isColorful) intArrayOf(
                        Color.argb(220, 0, 232, 255),
                        Color.argb(190, 168, 85, 247),
                        Color.argb(190, 244, 63, 94),
                        Color.argb(220, 0, 232, 255)
                    ) else intArrayOf(
                        Color.argb(200, 185, 210, 240),
                        Color.argb(120, 92, 145, 210),
                        Color.argb(180, 148, 163, 184)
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
            alpha = prefs.overlayOpacity.coerceIn(35, 100) / 100f
            setPadding(dpI(SHELL_PAD_H_DP), dpI(SHELL_PAD_V_DP), dpI(SHELL_PAD_H_DP), dpI(SHELL_PAD_V_DP))
        }
    }

    // ==================== COMPACT MEDIA & ROCKERS ====================
    private fun buildCompactMediaRow(): View {
        val isColorful = prefs.isColorfulTheme
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gap = dpI(8)

        val volCapsule = makeCompactRocker(
            topLabel = "+",
            midLabel = "VOL",
            botLabel = "−",
            topCol = if (isColorful) Color.rgb(29, 78, 216) else Color.rgb(40, 50, 74),
            botCol = if (isColorful) Color.rgb(14, 34, 72) else Color.rgb(20, 26, 40),
            strokeCol = if (isColorful) Color.argb(185, 56, 189, 248) else Color.argb(125, 148, 163, 184),
            midTextCol = if (isColorful) Color.rgb(125, 211, 252) else Color.rgb(180, 198, 224),
            topAction = RemoteAction.VOL_UP,
            midAction = RemoteAction.MUTE,
            botAction = RemoteAction.VOL_DOWN
        )

        val centerCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val muteBtn = makeIconPill(
            label = "🔇",
            textSp = 12f,
            topCol = if (isColorful) Color.rgb(46, 52, 92) else Color.rgb(40, 48, 70),
            botCol = if (isColorful) Color.rgb(22, 28, 54) else Color.rgb(22, 28, 42),
            strokeCol = Color.argb(135, 148, 197, 253),
            cornerDp = 10f
        ) { dispatchActionWithFeedback(it, RemoteAction.MUTE) }

        val playBtn = makeIconPill(
            label = "⏯",
            textSp = 12.5f,
            topCol = if (isColorful) Color.rgb(52, 62, 112) else Color.rgb(44, 54, 80),
            botCol = if (isColorful) Color.rgb(26, 32, 64) else Color.rgb(24, 30, 48),
            strokeCol = if (isColorful) Color.argb(170, 129, 140, 248) else Color.argb(135, 148, 163, 184),
            cornerDp = 10f
        ) { dispatchActionWithFeedback(it, RemoteAction.PLAY_PAUSE) }

        centerCol.addView(muteBtn, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dpI(6) })
        centerCol.addView(playBtn, LinearLayout.LayoutParams(-1, 0, 1f))

        val chCapsule = makeCompactRocker(
            topLabel = "P+",
            midLabel = "CH",
            botLabel = "P−",
            topCol = if (isColorful) Color.rgb(126, 34, 206) else Color.rgb(40, 50, 74),
            botCol = if (isColorful) Color.rgb(38, 18, 66) else Color.rgb(20, 26, 40),
            strokeCol = if (isColorful) Color.argb(185, 216, 110, 245) else Color.argb(125, 148, 163, 184),
            midTextCol = if (isColorful) Color.rgb(240, 171, 252) else Color.rgb(180, 198, 224),
            topAction = RemoteAction.CH_UP,
            midAction = RemoteAction.SETTINGS,
            botAction = RemoteAction.CH_DOWN
        )

        row.addView(volCapsule, LinearLayout.LayoutParams(dpI(52), -1).apply { rightMargin = gap })
        row.addView(centerCol, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = gap })
        row.addView(chCapsule, LinearLayout.LayoutParams(dpI(52), -1))
        return row
    }

    private fun makeCompactRocker(
        topLabel: String,
        midLabel: String,
        botLabel: String,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        midTextCol: Int,
        topAction: RemoteAction,
        midAction: RemoteAction,
        botAction: RemoteAction
    ): View {
        val capsule = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(topCol, botCol)
            ).apply {
                cornerRadius = dp(16f)
                setStroke(dpI(1), strokeCol)
            }
        }

        val topBtn = TextView(ctx).apply {
            text = topLabel
            applyFixedSp(this, if (topLabel.length > 1) 9f else 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(topBtn, topAction)

        val midTv = TextView(ctx).apply {
            text = midLabel
            applyFixedSp(this, 7.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(midTextCol)
            setOnClickListener { dispatchActionWithFeedback(it, midAction) }
        }

        val botBtn = TextView(ctx).apply {
            text = botLabel
            applyFixedSp(this, if (botLabel.length > 1) 9f else 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(botBtn, botAction)

        capsule.addView(topBtn, LinearLayout.LayoutParams(-1, 0, 1f))
        capsule.addView(midTv, LinearLayout.LayoutParams(-1, dpI(12)))
        capsule.addView(botBtn, LinearLayout.LayoutParams(-1, 0, 1f))
        return capsule
    }

    // ==================== COMPACT WEIGHTED KEYBOARD DRAWER ====================
    private fun buildKeyboardDrawer(): LinearLayout {
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = true
            clipToPadding = true
            setPadding(0, dpI(7), 0, dpI(2))
        }

        container.addView(View(ctx).apply {
            setBackgroundColor(Color.argb(65, 110, 195, 255))
        }, LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dpI(6) })

        val keyH = dpI(26)
        val keyGap = dpI(2)
        val rowGap = dpI(3)

        fun addKeyRow(keys: List<String>, sideSpacerWeight: Float = 0f, isNum: Boolean = false) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (sideSpacerWeight > 0f) {
                row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, sideSpacerWeight))
            }
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val w = if (isDel) 1.55f else 1f
                val btn = makeWeightedKey(
                    label = label,
                    textSp = if (isDel) 11f else 9.5f,
                    kind = when {
                        isDel -> KeyKind.DELETE
                        isNum -> KeyKind.NUM
                        else -> KeyKind.ALPHA
                    }
                ) { v ->
                    dispatchTextWithFeedback(v, if (isDel) "\b" else label.lowercase())
                }
                row.addView(btn, LinearLayout.LayoutParams(0, keyH, w).apply {
                    if (idx < keys.lastIndex) rightMargin = keyGap
                })
            }
            if (sideSpacerWeight > 0f) {
                row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, sideSpacerWeight))
            }
            container.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = rowGap })
        }

        addKeyRow(listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"), isNum = true)
        addKeyRow(listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"))
        addKeyRow(listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"), sideSpacerWeight = 0.45f)
        addKeyRow(listOf("Z", "X", "C", "V", "B", "N", "M", "⌫"), sideSpacerWeight = 0.35f)

        val bottomRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val spaceBtn = makeWeightedKey("SPACE", textSp = 9f, kind = KeyKind.SPACE) {
            dispatchTextWithFeedback(it, " ")
        }
        val doneBtn = makeWeightedKey("↵ DONE", textSp = 9f, kind = KeyKind.DONE) { v ->
            dispatchTextWithFeedback(v, "\n")
            onCloseQwerty()
        }
        bottomRow.addView(spaceBtn, LinearLayout.LayoutParams(0, keyH, 5.8f).apply { rightMargin = keyGap * 2 })
        bottomRow.addView(doneBtn, LinearLayout.LayoutParams(0, keyH, 4.2f))
        container.addView(bottomRow, LinearLayout.LayoutParams(-1, -2))

        return container
    }

    private enum class KeyKind { ALPHA, NUM, DELETE, SPACE, DONE }

    private fun makeWeightedKey(label: String, textSp: Float, kind: KeyKind, onClick: (View) -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        val (topCol, botCol, strokeCol) = when (kind) {
            KeyKind.DONE -> if (isColorful) {
                Triple(Color.rgb(16, 185, 129), Color.rgb(5, 130, 92), Color.argb(200, 110, 231, 183))
            } else {
                Triple(Color.rgb(48, 128, 224), Color.rgb(28, 82, 180), Color.argb(180, 147, 197, 253))
            }
            KeyKind.DELETE -> if (isColorful) {
                Triple(Color.rgb(225, 48, 72), Color.rgb(155, 22, 42), Color.argb(190, 255, 140, 160))
            } else {
                Triple(Color.rgb(165, 48, 60), Color.rgb(110, 28, 38), Color.argb(150, 240, 130, 145))
            }
            KeyKind.NUM -> if (isColorful) {
                Triple(Color.rgb(66, 60, 175), Color.rgb(38, 36, 108), Color.argb(135, 145, 160, 255))
            } else {
                Triple(Color.rgb(44, 56, 86), Color.rgb(24, 32, 54), Color.argb(115, 148, 163, 184))
            }
            KeyKind.SPACE -> if (isColorful) {
                Triple(Color.rgb(14, 116, 186), Color.rgb(12, 74, 134), Color.argb(155, 105, 210, 255))
            } else {
                Triple(Color.rgb(40, 56, 88), Color.rgb(22, 32, 56), Color.argb(120, 148, 163, 184))
            }
            KeyKind.ALPHA -> if (isColorful) {
                Triple(Color.rgb(34, 48, 88), Color.rgb(18, 26, 52), Color.argb(110, 130, 185, 250))
            } else {
                Triple(Color.rgb(38, 46, 68), Color.rgb(20, 26, 42), Color.argb(100, 148, 163, 184))
            }
        }
        return TextView(ctx).apply {
            text = label
            applyFixedSp(this, textSp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = makeSelectableRoundedBg(topCol, botCol, strokeCol, cornerDp = 6f)
            setOnClickListener { onClick(it) }
        }
    }

    // ==================== CIRCULAR GLOSSY D-PAD RING ====================
    private inner class CircularDpadView(ctx: Context) : View(ctx) {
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

        private var activeZone: RemoteAction? = null
        private var repeatRunnable: Runnable? = null
        private var longOkRunnable: Runnable? = null
        private var longOkFired = false

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val cx = w / 2f
            val cy = h / 2f
            val outerR = min(cx, cy) - dp(2f)
            val innerR = outerR * 0.43f
            val isColorful = prefs.isColorfulTheme

            // Outer ring body
            ringPaint.shader = RadialGradient(
                cx, cy - outerR * 0.25f, outerR * 1.15f,
                if (isColorful) intArrayOf(Color.rgb(44, 52, 102), Color.rgb(18, 24, 54), Color.rgb(10, 14, 34))
                else intArrayOf(Color.rgb(46, 56, 82), Color.rgb(22, 28, 44), Color.rgb(14, 18, 30)),
                floatArrayOf(0f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringPaint)

            // Active directional wedge highlight
            activeZone?.takeIf { it != RemoteAction.OK && it != RemoteAction.LONG_OK }?.let { dir ->
                val startAngle = when (dir) {
                    RemoteAction.RIGHT -> -45f
                    RemoteAction.DOWN -> 45f
                    RemoteAction.LEFT -> 135f
                    else -> 225f
                }
                val glowColor = if (isColorful) when (dir) {
                    RemoteAction.UP -> Color.argb(120, 0, 242, 254)
                    RemoteAction.RIGHT -> Color.argb(120, 52, 211, 153)
                    RemoteAction.DOWN -> Color.argb(120, 192, 132, 252)
                    else -> Color.argb(120, 251, 191, 36)
                } else Color.argb(90, 96, 165, 250)

                highlightPaint.color = glowColor
                wedgeRect.set(cx - outerR + dp(2f), cy - outerR + dp(2f), cx + outerR - dp(2f), cy + outerR - dp(2f))
                canvas.drawArc(wedgeRect, startAngle, 90f, true, highlightPaint)
            }

            // Crisp outer rim
            ringStroke.strokeWidth = dp(1.4f)
            ringStroke.shader = LinearGradient(
                0f, 0f, w, h,
                if (isColorful) intArrayOf(Color.argb(215, 0, 232, 255), Color.argb(175, 168, 85, 247))
                else intArrayOf(Color.argb(175, 180, 200, 230), Color.argb(120, 100, 125, 160)),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringStroke)

            // Crisp geometric directional triangles
            val midR = (outerR + innerR) / 2f
            val tri = outerR * 0.11f
            drawTriangle(canvas, cx, cy - midR, tri, 0f,
                if (isColorful) Color.rgb(0, 242, 254) else Color.WHITE, activeZone == RemoteAction.UP)
            drawTriangle(canvas, cx, cy + midR, tri, 180f,
                if (isColorful) Color.rgb(192, 132, 252) else Color.WHITE, activeZone == RemoteAction.DOWN)
            drawTriangle(canvas, cx - midR, cy, tri, 270f,
                if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE, activeZone == RemoteAction.LEFT)
            drawTriangle(canvas, cx + midR, cy, tri, 90f,
                if (isColorful) Color.rgb(52, 211, 153) else Color.WHITE, activeZone == RemoteAction.RIGHT)

            // Raised center OK dome
            val okPressed = activeZone == RemoteAction.OK || activeZone == RemoteAction.LONG_OK
            val okR = innerR * (if (okPressed) 0.90f else 0.94f)
            okPaint.shader = LinearGradient(
                cx, cy - okR, cx, cy + okR,
                when {
                    okPressed && isColorful -> intArrayOf(Color.rgb(0, 188, 224), Color.rgb(29, 78, 216))
                    okPressed -> intArrayOf(Color.rgb(38, 118, 214), Color.rgb(24, 72, 168))
                    isColorful -> intArrayOf(Color.rgb(0, 224, 255), Color.rgb(37, 99, 235))
                    else -> intArrayOf(Color.rgb(66, 150, 245), Color.rgb(34, 92, 200))
                },
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, okR, okPaint)

            // Specular highlight on OK dome
            okSheen.shader = LinearGradient(
                cx, cy - okR, cx, cy,
                intArrayOf(Color.argb(95, 255, 255, 255), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy - okR * 0.08f, okR * 0.85f, okSheen)

            okStroke.strokeWidth = dp(1.2f)
            okStroke.color = Color.argb(220, 255, 255, 255)
            canvas.drawCircle(cx, cy, okR, okStroke)

            okText.textSize = outerR * 0.25f
            val textY = cy - (okText.descent() + okText.ascent()) / 2f
            canvas.drawText("OK", cx, textY, okText)
        }

        private fun drawTriangle(
            canvas: Canvas,
            tx: Float,
            ty: Float,
            size: Float,
            angleDeg: Float,
            color: Int,
            active: Boolean
        ) {
            canvas.save()
            canvas.translate(tx, ty)
            canvas.rotate(angleDeg)
            arrowPath.reset()
            arrowPath.moveTo(0f, -size * 0.68f)
            arrowPath.lineTo(size * 0.92f, size * 0.56f)
            arrowPath.lineTo(-size * 0.92f, size * 0.56f)
            arrowPath.close()
            arrowPaint.color = if (active) Color.WHITE else color
            canvas.drawPath(arrowPath, arrowPaint)
            canvas.restore()
        }

        private fun resolveZone(x: Float, y: Float): RemoteAction? {
            val cx = width / 2f
            val cy = height / 2f
            val dx = x - cx
            val dy = y - cy
            val dist = hypot(dx, dy)
            val outerR = min(cx, cy)
            if (dist > outerR + dp(4f)) return null
            if (dist <= outerR * 0.43f) return RemoteAction.OK

            val angle = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble()))
            return when {
                angle >= -45 && angle < 45 -> RemoteAction.RIGHT
                angle >= 45 && angle < 135 -> RemoteAction.DOWN
                angle >= -135 && angle < -45 -> RemoteAction.UP
                else -> RemoteAction.LEFT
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
                    val zone = resolveZone(event.x, event.y) ?: return false
                    activeZone = zone
                    longOkFired = false
                    invalidate()
                    if (zone == RemoteAction.OK) {
                        val lr = Runnable {
                            if (activeZone == RemoteAction.OK) {
                                longOkFired = true
                                dispatchActionWithFeedback(this, RemoteAction.LONG_OK)
                            }
                        }
                        longOkRunnable = lr
                        handler.postDelayed(lr, 460L)
                    } else {
                        dispatchActionWithFeedback(this, zone)
                        val rr = object : Runnable {
                            override fun run() {
                                if (activeZone == zone) {
                                    dispatchActionWithFeedback(this@CircularDpadView, zone)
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
                    val zone = activeZone
                    cancelTimers()
                    activeZone = null
                    invalidate()
                    if (zone == RemoteAction.OK && !longOkFired) {
                        dispatchActionWithFeedback(this, RemoteAction.OK)
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelTimers()
                    activeZone = null
                    invalidate()
                    return true
                }
            }
            return super.onTouchEvent(event)
        }
    }

    // ==================== SWIPE TRACKPAD ====================
    private fun buildSwipeTrackpad(): View {
        val isColorful = prefs.isColorfulTheme
        val swipeMin = ViewConfiguration.get(ctx).scaledTouchSlop * 1.6f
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
                if (isColorful) intArrayOf(Color.rgb(34, 28, 72), Color.rgb(14, 22, 56))
                else intArrayOf(Color.rgb(32, 42, 66), Color.rgb(16, 22, 36))
            ).apply {
                cornerRadius = dp(18f)
                setStroke(
                    dpI(1),
                    if (isColorful) Color.argb(190, 0, 232, 255) else Color.argb(150, 110, 175, 240)
                )
            }
            addView(TextView(ctx).apply {
                text = "▲\n◀   SWIPE   ▶\n▼\nTap = OK • Hold = Menu"
                applyFixedSp(this, 8.5f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setLineSpacing(dp(2f), 1f)
                setTextColor(Color.rgb(210, 232, 255))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

            setOnTouchListener { _, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = ev.x
                        startY = ev.y
                        swiped = false
                        alpha = 0.88f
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
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        alpha = 1f
                    }
                }
                detector.onTouchEvent(ev)
                true
            }
        }
    }

    // ==================== REUSABLE BUTTON BUILDERS ====================
    private fun makeHeaderChip(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        return TextView(ctx).apply {
            text = label
            applyFixedSp(this, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(Color.WHITE)
            setPadding(dpI(6), 0, dpI(6), 0)
            background = makeSelectableRoundedBg(
                normalTop = when {
                    accent && isColorful -> Color.rgb(0, 178, 224)
                    accent -> Color.rgb(48, 128, 230)
                    isColorful -> Color.rgb(54, 44, 88)
                    else -> Color.rgb(44, 52, 74)
                },
                normalBot = when {
                    accent && isColorful -> Color.rgb(109, 40, 217)
                    accent -> Color.rgb(28, 82, 180)
                    isColorful -> Color.rgb(28, 24, 54)
                    else -> Color.rgb(24, 30, 46)
                },
                strokeColor = Color.argb(if (accent) 185 else 115, 255, 255, 255),
                cornerDp = 7f
            )
            setOnClickListener { onClick() }
        }
    }

    private fun makeIconPill(
        label: String,
        textSp: Float,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        cornerDp: Float,
        onClick: (View) -> Unit
    ): TextView = TextView(ctx).apply {
        text = label
        applyFixedSp(this, textSp)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        isSingleLine = true
        includeFontPadding = false
        setTextColor(Color.WHITE)
        background = makeSelectableRoundedBg(topCol, botCol, strokeCol, cornerDp)
        setOnClickListener { onClick(it) }
    }

    private fun makeNavPill(symbol: String, accentColor: Int, onClick: (View) -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        return TextView(ctx).apply {
            text = symbol
            applyFixedSp(this, 14f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            setTextColor(accentColor)
            background = makeSelectableRoundedBg(
                normalTop = if (isColorful) Color.rgb(34, 42, 78) else Color.rgb(36, 44, 66),
                normalBot = if (isColorful) Color.rgb(16, 22, 44) else Color.rgb(20, 24, 40),
                strokeColor = if (isColorful) Color.argb(175, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                else Color.argb(120, 148, 163, 184),
                cornerDp = 10f
            )
            setOnClickListener { onClick(it) }
        }
    }

    private fun makeSelectableRoundedBg(
        normalTop: Int,
        normalBot: Int,
        strokeColor: Int,
        cornerDp: Float
    ): StateListDrawable {
        val radius = dp(cornerDp)
        val pressed = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(brighten(normalTop, 1.28f), brighten(normalBot, 1.28f))
        ).apply {
            cornerRadius = radius
            setStroke(dpI(1), Color.argb(235, 255, 255, 255))
        }
        val normal = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(normalTop, normalBot)
        ).apply {
            cornerRadius = radius
            setStroke(dpI(1), strokeColor)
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

    // ==================== REPEATABLE HOLD TOUCH ====================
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
                    v.alpha = 1f
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    true
                }
                else -> false
            }
        }
        return view
    }

    // ==================== PURE GPU 60FPS RESIZE (ZERO RECREATION!) ====================
    private fun attachResizeListener(handle: View, labelView: TextView) {
        var startScale = 1f
        var startRawX = 0f
        var startRawY = 0f
        var targetScale = 1f
        var lastTapTime = 0L
        var dragged = false
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop

        handle.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    scaleAnimator?.cancel()
                    startScale = currentScale
                    targetScale = currentScale
                    startRawX = event.rawX
                    startRawY = event.rawY
                    dragged = false
                    isResizing = true
                    shellView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val dy = event.rawY - startRawY
                    if (!dragged && (abs(dx) > slop || abs(dy) > slop)) {
                        dragged = true
                    }
                    if (dragged) {
                        val delta = (dx + dy) / dp(210f)
                        val unscaledH = currentUnscaledHeight()
                        targetScale = (startScale + delta).coerceIn(MIN_SCALE, maxFitScale(baseWidthPx, unscaledH))
                        // Pure GPU matrix scaling — NO view rebuild, NO flicker, exact aspect ratio!
                        applyTransform(targetScale, unscaledH, clampPos = true)
                        updateResizeLabel(currentScale, resizing = true)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isResizing = false
                    shellView?.setLayerType(View.LAYER_TYPE_NONE, null)
                    val now = System.currentTimeMillis()
                    if (!dragged && event.actionMasked == MotionEvent.ACTION_UP && now - lastTapTime < 320L) {
                        lastTapTime = 0L
                        prefs.setOverlayScaleSilent(1.0f)
                        animateScaleTo(1.0f)
                    } else if (dragged) {
                        prefs.setOverlayScaleSilent(currentScale)
                        updateResizeLabel(currentScale, resizing = false)
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        lastTapTime = now
                        labelView.text = "${(currentScale * 100).toInt()}% • 2x=100%"
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ==================== DRAG MOVE LISTENERS ====================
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
                    lp.x = initX + (event.rawX - touchX).toInt()
                    lp.y = initY + (event.rawY - touchY).toInt()
                    clampLayoutParams(lp)
                    try {
                        wm.updateViewLayout(rv, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    clampOverlayToScreen()
                    prefs.overlayX = lp.x
                    prefs.overlayY = lp.y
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
                    if (moved) {
                        lp.x = initX + dx
                        lp.y = initY + dy
                        clampLayoutParams(lp)
                        try {
                            wm.updateViewLayout(rv, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) {
                        onClick()
                    } else {
                        clampOverlayToScreen()
                        prefs.overlayX = lp.x
                        prefs.overlayY = lp.y
                    }
                    true
                }
                else -> false
            }
        }
    }
}
