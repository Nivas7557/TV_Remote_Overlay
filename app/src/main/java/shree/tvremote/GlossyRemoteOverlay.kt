package shree.tvremote

import android.animation.ValueAnimator
import android.content.Context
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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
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
    private val onLaunchShortcut: (QuickShortcut) -> Unit,
    private val onManageShortcut: (Int?) -> Unit,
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
        private const val IDLE_DIM_DELAY_MS = 4500L
        private const val IDLE_DIM_ALPHA = 0.42f
        private const val EDGE_SNAP_THRESHOLD_DP = 28
        private const val EDGE_SNAP_MARGIN_DP = 6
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
    private var dpadView: View? = null
    private var swipePadView: View? = null
    private var cursorPadView: View? = null
    private var keyboardToggleBtn: TextView? = null
    private var keyboardDrawerView: LinearLayout? = null
    private var resizeLabelView: TextView? = null

    private var baseWidthPx = 0
    private var baseClosedHeightPx = 0
    private var keyboardFullHeightPx = 0
    private var sideKbWidthPx = 0
    private var keyboardProgress = 0f
    private var currentScale = 1f

    private var builtCollapsed = false
    private var builtColorful = true
    private var builtLandscape = false
    private var builtEngineMode = ""
    private var builtShortcutsHash = 0
    private var builtLayoutHash = 0
    private var currentMode = RemotePrefs.MODE_DPAD
    private var keyboardTargetOpen = false

    private var scaleAnimator: ValueAnimator? = null
    private var keyboardAnimator: ValueAnimator? = null
    private var snapAnimator: ValueAnimator? = null
    private var isResizing = false
    private var isDragging = false

    private val idleDimRunnable = Runnable {
        if (!isResizing && !isDragging) {
            val activeView: View? = shellView ?: rootView?.getChildAt(0)
            val target = min(activeViewAlpha(), IDLE_DIM_ALPHA)
            activeView?.animate()?.alpha(target)?.setDuration(420L)?.start()
        }
    }

    private fun dp(v: Float): Float = v * density
    private fun dpI(v: Int): Int = (v * density).toInt()
    private fun activeViewAlpha(): Float = prefs.overlayOpacity.coerceIn(35, 100) / 100f

    private fun modeAccentColor(): Int = when (prefs.engineMode) {
        RemotePrefs.ENGINE_UNIVERSAL_HID -> Color.rgb(167, 139, 250) // Violet
        RemotePrefs.ENGINE_WIFI -> Color.rgb(0, 229, 255)            // Cyan
        else -> Color.rgb(52, 211, 153)                              // Emerald
    }

    private fun applyFixedDp(tv: TextView, sizeDp: Float) {
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp)
    }

    private fun pokeIdleTimer() {
        handler.removeCallbacks(idleDimRunnable)
        val activeView: View? = shellView ?: rootView?.getChildAt(0)
        val fullAlpha = activeViewAlpha()
        if (activeView != null && activeView.alpha < fullAlpha - 0.02f) {
            activeView.animate().cancel()
            activeView.animate().alpha(fullAlpha).setDuration(140L).start()
        }
        handler.postDelayed(idleDimRunnable, IDLE_DIM_DELAY_MS)
    }

    private fun currentUnscaledWidth(): Int =
        if (builtLandscape) (baseWidthPx + sideKbWidthPx * keyboardProgress).toInt().coerceAtLeast(1)
        else baseWidthPx.coerceAtLeast(1)

    private fun currentUnscaledHeight(): Int =
        if (builtLandscape) baseClosedHeightPx.coerceAtLeast(1)
        else (baseClosedHeightPx + keyboardFullHeightPx * keyboardProgress).toInt().coerceAtLeast(1)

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
        val a = pct.coerceIn(35, 100) / 100f
        (shellView ?: rootView?.getChildAt(0))?.alpha = a
        pokeIdleTimer()
    }

    fun refreshBadges() {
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
            val dotColor = when {
                info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> Color.rgb(251, 191, 36)
                info.isActive -> Color.rgb(74, 240, 162)
                else -> Color.rgb(255, 184, 96)
            }
            val prefix = if (info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT) "⚠" else "●"
            pill.text = "$prefix ${info.shortPill}"
            pill.setTextColor(dotColor)
        }
    }

    fun show() {
        val wantCollapsed = prefs.overlayCollapsed
        val wantColorful = prefs.isColorfulTheme
        val wantLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val wantEngine = prefs.engineMode
        val wantShortcuts = prefs.quickShortcuts
        val wantShortcutsHash = wantShortcuts.hashCode()
        val wantLayout = prefs.layoutConfig
        val wantLayoutHash = wantLayout.hashCode()
        val wantMode = prefs.overlayMode
        val wantQwerty = prefs.overlayExpandedQwerty
        val wantScale = prefs.overlayScale.coerceIn(MIN_SCALE, MAX_SCALE)

        // Reuse existing window cleanly — zero removeView/addView flicker!
        if (rootView != null &&
            builtCollapsed == wantCollapsed &&
            builtColorful == wantColorful &&
            builtLandscape == wantLandscape &&
            builtEngineMode == wantEngine &&
            builtShortcutsHash == wantShortcutsHash &&
            builtLayoutHash == wantLayoutHash
        ) {
            updateOpacity(prefs.overlayOpacity)
            if (wantCollapsed) {
                refreshCollapsedPill()
                return
            }
            refreshBadges()
            if (currentMode != wantMode) switchPadMode(wantMode)
            if (keyboardTargetOpen != wantQwerty) setKeyboardOpen(wantQwerty, animate = true)
            if (!isResizing && abs(currentScale - wantScale) > 0.01f) animateScaleTo(wantScale)
            return
        }

        // Full rebuild only on initial attach, collapse<->expand pill, theme/mode/layout change, or rotation.
        hide()

        builtCollapsed = wantCollapsed
        builtColorful = wantColorful
        builtLandscape = wantLandscape
        builtEngineMode = wantEngine
        builtShortcutsHash = wantShortcutsHash
        builtLayoutHash = wantLayoutHash
        currentMode = wantMode
        keyboardTargetOpen = wantQwerty
        keyboardProgress = if (wantQwerty) 1f else 0f

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val container = object : FrameLayout(ctx) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE) {
                    pokeIdleTimer()
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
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

            baseWidthPx = dpI(BASE_SHELL_W_DP)
            sideKbWidthPx = if (wantLandscape) dpI(238) else 0

            val wSpec = View.MeasureSpec.makeMeasureSpec(baseWidthPx, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            builtShell.measure(wSpec, hSpec)
            baseClosedHeightPx = builtShell.measuredHeight.coerceAtLeast(1)

            if (drawer != null) {
                if (wantLandscape) {
                    keyboardFullHeightPx = 0
                    drawer.visibility = if (wantQwerty) View.VISIBLE else View.GONE
                    drawer.alpha = keyboardProgress
                    drawer.layoutParams = (drawer.layoutParams as LinearLayout.LayoutParams).apply {
                        width = if (wantQwerty) sideKbWidthPx else 0
                        height = LinearLayout.LayoutParams.MATCH_PARENT
                    }
                } else {
                    val innerW = baseWidthPx - dpI(SHELL_PAD_H_DP * 2)
                    drawer.visibility = View.VISIBLE
                    drawer.measure(
                        View.MeasureSpec.makeMeasureSpec(innerW, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
                    )
                    keyboardFullHeightPx = drawer.measuredHeight
                    drawer.visibility = if (wantQwerty) View.VISIBLE else View.GONE
                    drawer.alpha = keyboardProgress
                    drawer.layoutParams = (drawer.layoutParams as LinearLayout.LayoutParams).apply {
                        height = if (wantQwerty) keyboardFullHeightPx else 0
                    }
                }
            } else {
                keyboardFullHeightPx = 0
            }
            updateKeyboardToggleVisual(wantQwerty)

            val initUnscaledW = currentUnscaledWidth()
            val initUnscaledH = currentUnscaledHeight()
            currentScale = wantScale.coerceAtMost(maxFitScale(initUnscaledW, initUnscaledH))

            builtShell.pivotX = 0f
            builtShell.pivotY = 0f
            builtShell.scaleX = currentScale
            builtShell.scaleY = currentScale
            updateResizeLabel(currentScale, resizing = false)

            container.addView(
                builtShell,
                FrameLayout.LayoutParams(initUnscaledW, initUnscaledH, Gravity.TOP or Gravity.START)
            )

            lp = WindowManager.LayoutParams(
                ceil(initUnscaledW * currentScale).toInt(),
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
                shell.alpha = 0f
                shell.scaleX = 0.86f
                shell.scaleY = 0.86f
                shell.animate()
                    .alpha(activeViewAlpha())
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(OvershootInterpolator(1.2f))
                    .start()
                container.post { clampOverlayToScreen() }
            } else {
                shell.alpha = 0f
                val targetS = currentScale
                shell.scaleX = targetS * 0.90f
                shell.scaleY = targetS * 0.90f
                shell.animate()
                    .alpha(activeViewAlpha())
                    .scaleX(targetS)
                    .scaleY(targetS)
                    .setDuration(210L)
                    .setInterpolator(OvershootInterpolator(0.9f))
                    .start()
            }
            pokeIdleTimer()
        } catch (_: Exception) {
            rootView = null
            shellView = null
            params = null
        }
    }

    fun hide() {
        handler.removeCallbacks(idleDimRunnable)
        scaleAnimator?.cancel()
        scaleAnimator = null
        keyboardAnimator?.cancel()
        keyboardAnimator = null
        snapAnimator?.cancel()
        snapAnimator = null
        isResizing = false
        isDragging = false

        engineBadgeView = null
        devicePillView = null
        modeChipView = null
        dpadView = null
        swipePadView = null
        cursorPadView = null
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

    private fun snapToNearestEdgeIfClose() {
        val rv = rootView ?: return
        val lp = params ?: return
        val dm = ctx.resources.displayMetrics
        val winW = if (lp.width > 0) lp.width else rv.width
        val maxX = (dm.widthPixels - winW).coerceAtLeast(0)
        val threshold = dpI(EDGE_SNAP_THRESHOLD_DP)
        val margin = dpI(EDGE_SNAP_MARGIN_DP).coerceAtMost(maxX)

        val targetX = when {
            lp.x <= threshold -> margin
            lp.x >= maxX - threshold -> (maxX - margin).coerceAtLeast(0)
            else -> {
                clampOverlayToScreen()
                prefs.overlayX = lp.x
                prefs.overlayY = lp.y
                return
            }
        }

        snapAnimator?.cancel()
        val startX = lp.x
        snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 190L
            interpolator = DecelerateInterpolator(1.7f)
            addUpdateListener { anim ->
                lp.x = anim.animatedValue as Int
                clampLayoutParams(lp)
                try {
                    wm.updateViewLayout(rv, lp)
                } catch (_: Exception) {
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    prefs.overlayX = lp.x
                    prefs.overlayY = lp.y
                }
            })
            start()
        }
    }

    private fun applyTransform(scale: Float, unscaledH: Int, clampPos: Boolean) {
        val rv = rootView ?: return
        val shell = shellView ?: return
        val lp = params ?: return

        val unscaledW = currentUnscaledWidth()
        val safeScale = scale.coerceIn(MIN_SCALE, maxFitScale(unscaledW, unscaledH))
        currentScale = safeScale

        shell.pivotX = 0f
        shell.pivotY = 0f
        shell.scaleX = safeScale
        shell.scaleY = safeScale

        val slp = shell.layoutParams as? FrameLayout.LayoutParams
        if (slp != null && (slp.width != unscaledW || slp.height != unscaledH)) {
            slp.width = unscaledW
            slp.height = unscaledH
            shell.layoutParams = slp
        }

        lp.width = ceil(unscaledW * safeScale).toInt().coerceAtLeast(dpI(80))
        lp.height = ceil(unscaledH * safeScale).toInt().coerceAtLeast(dpI(100))
        if (clampPos) clampLayoutParams(lp)

        try {
            wm.updateViewLayout(rv, lp)
        } catch (_: Exception) {
        }
    }

    private fun animateScaleTo(targetRaw: Float) {
        scaleAnimator?.cancel()
        val unscaledW = currentUnscaledWidth()
        val unscaledH = currentUnscaledHeight()
        val target = targetRaw.coerceIn(MIN_SCALE, maxFitScale(unscaledW, unscaledH))
        val start = currentScale
        if (abs(target - start) < 0.005f) {
            applyTransform(target, unscaledH, clampPos = true)
            updateResizeLabel(target, resizing = false)
            return
        }
        scaleAnimator = ValueAnimator.ofFloat(start, target).apply {
            duration = 210L
            interpolator = OvershootInterpolator(0.85f)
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
                if (builtLandscape) width = (sideKbWidthPx * end).toInt()
                else height = (keyboardFullHeightPx * end).toInt()
            }
            val newW = currentUnscaledWidth()
            val newH = currentUnscaledHeight()
            applyTransform(prefs.overlayScale.coerceIn(MIN_SCALE, maxFitScale(newW, newH)), newH, clampPos = true)
            updateResizeLabel(currentScale, resizing = false)
            return
        }

        drawer.visibility = View.VISIBLE
        val startScale = currentScale
        val endUnscaledW = if (builtLandscape) (baseWidthPx + sideKbWidthPx * end).toInt() else baseWidthPx
        val endUnscaledH = if (builtLandscape) baseClosedHeightPx else (baseClosedHeightPx + keyboardFullHeightPx * end).toInt()
        val endScale = prefs.overlayScale.coerceIn(MIN_SCALE, maxFitScale(endUnscaledW, endUnscaledH))

        keyboardAnimator = ValueAnimator.ofFloat(start, end).apply {
            duration = if (open) 240L else 190L
            interpolator = if (open) OvershootInterpolator(0.65f) else DecelerateInterpolator(1.6f)
            addUpdateListener { anim ->
                val p = (anim.animatedValue as Float).coerceIn(0f, 1.03f)
                keyboardProgress = p.coerceIn(0f, 1f)
                drawer.alpha = p.coerceIn(0f, 1f)
                val dlp = drawer.layoutParams as LinearLayout.LayoutParams
                if (builtLandscape) {
                    dlp.width = (sideKbWidthPx * keyboardProgress).toInt().coerceAtLeast(0)
                } else {
                    drawer.translationY = -dp(6f) * (1f - keyboardProgress)
                    dlp.height = (keyboardFullHeightPx * p).toInt().coerceAtLeast(0)
                }
                drawer.layoutParams = dlp

                val frac = if (abs(end - start) > 0.001f) ((p - start) / (end - start)).coerceIn(0f, 1f) else 1f
                val interpScale = startScale + (endScale - startScale) * frac
                applyTransform(interpScale, currentUnscaledHeight(), clampPos = true)
                updateResizeLabel(currentScale, resizing = false)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!keyboardTargetOpen) drawer.visibility = View.GONE
                    drawer.translationY = 0f
                    clampOverlayToScreen()
                }
            })
            start()
        }
    }

    private fun modeChipLabel(mode: String): String = when (mode) {
        RemotePrefs.MODE_GESTURE -> "Swipe"
        RemotePrefs.MODE_CURSOR -> "Mouse"
        else -> "Pad"
    }

    private fun switchPadMode(newMode: String) {
        currentMode = newMode
        modeChipView?.text = modeChipLabel(newMode)
        val showView = when (newMode) {
            RemotePrefs.MODE_GESTURE -> swipePadView
            RemotePrefs.MODE_CURSOR -> cursorPadView
            else -> dpadView
        }
        listOfNotNull(dpadView, swipePadView, cursorPadView).forEach { v ->
            v.animate()?.cancel()
            if (v === showView) {
                v.alpha = 0f
                v.scaleX = 0.90f
                v.scaleY = 0.90f
                v.visibility = View.VISIBLE
                v.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(190L)
                    .setInterpolator(OvershootInterpolator(1.1f))
                    .start()
            } else if (v.visibility == View.VISIBLE) {
                v.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setDuration(110L).withEndAction {
                    v.visibility = View.GONE
                }.start()
            } else {
                v.visibility = View.GONE
            }
        }
    }

    private fun updateKeyboardToggleVisual(isOpen: Boolean) {
        val btn = keyboardToggleBtn ?: return
        val accent = modeAccentColor()
        val isColorful = prefs.isColorfulTheme
        btn.text = if (isOpen) "▾  Hide Keyboard" else "⌨  Open Keyboard"
        btn.setTextColor(Color.WHITE)
        btn.background = makeSelectableRoundedBg(
            normalTop = when {
                isOpen -> brighten(accent, 0.72f)
                isColorful -> Color.rgb(42, 50, 96)
                else -> Color.rgb(36, 44, 66)
            },
            normalBot = when {
                isOpen -> brighten(accent, 0.42f)
                isColorful -> Color.rgb(22, 28, 56)
                else -> Color.rgb(20, 26, 42)
            },
            strokeColor = if (isOpen) Color.argb(230, 255, 255, 255)
            else Color.argb(165, Color.red(accent), Color.green(accent), Color.blue(accent)),
            cornerDp = 10f
        )
    }

    private fun updateResizeLabel(scale: Float, resizing: Boolean) {
        resizeLabelView?.let { label ->
            val pct = (scale * 100).toInt()
            label.text = "$pct%"
            label.setTextColor(if (resizing) modeAccentColor() else Color.argb(155, 190, 212, 240))
        }
    }

    private fun dispatchActionWithFeedback(view: View, action: RemoteAction) {
        pokeIdleTimer()
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        onAction(action)
    }

    private fun dispatchTextWithFeedback(view: View, text: String) {
        pokeIdleTimer()
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        onTextInput(text)
    }

    // ==================== COLLAPSED PILL ====================
    private fun refreshCollapsedPill() {
        val pill = rootView?.getChildAt(0) as? TextView ?: return
        val info = getConnectionSummary()
        pill.text = when {
            info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> "⚠ Audio Only"
            info.isActive -> "📺 ${info.shortPill}"
            else -> "📺 TV Remote"
        }
        pill.alpha = activeViewAlpha()
        val strokeCol = if (info.isActive || info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT) info.badgeColor else modeAccentColor()
        (pill.background as? GradientDrawable)?.setStroke(dpI(2), strokeCol)
    }

    private fun buildCollapsedPill(): View {
        val info = getConnectionSummary()
        val strokeCol = if (info.isActive || info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT) info.badgeColor else modeAccentColor()
        val pill = TextView(ctx).apply {
            text = when {
                info.mode == RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> "⚠ Audio Only"
                info.isActive -> "📺 ${info.shortPill}"
                else -> "📺 TV Remote"
            }
            applyFixedDp(this, 12f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            maxWidth = dpI(164)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            alpha = activeViewAlpha()
            setPadding(dpI(14), dpI(10), dpI(14), dpI(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(30, 42, 92), Color.rgb(14, 20, 46))
            ).apply {
                cornerRadius = dp(22f)
                setStroke(dpI(2), strokeCol)
            }
        }
        attachDragOrClickListener(pill, onClick = { onToggleCollapse() })
        return pill
    }

    // ==================== FULL MODERN REMOTE SHELL ====================
    private fun buildRemoteShell(): LinearLayout {
        val isColorful = prefs.isColorfulTheme
        val accent = modeAccentColor()
        val shell = createGlassShellContainer()
        val remoteCol: LinearLayout
        if (builtLandscape) {
            shell.orientation = LinearLayout.HORIZONTAL
            shell.gravity = Gravity.CENTER_VERTICAL
            remoteCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
            }
            shell.addView(remoteCol, LinearLayout.LayoutParams(dpI(BASE_SHELL_W_DP - SHELL_PAD_H_DP * 2), -2))
        } else {
            remoteCol = shell
        }

        // 1. COMPACT TOP HEADER BAR
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(2), 0, 0, dpI(6))
        }

        val grip = TextView(ctx).apply {
            text = "⋮⋮"
            applyFixedDp(this, 11f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.argb(175, 195, 220, 255))
            setPadding(dpI(2), 0, dpI(4), 0)
        }

        val badge = TextView(ctx).apply {
            applyFixedDp(this, 7.5f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            setPadding(dpI(5), dpI(2), dpI(5), dpI(2))
            background = GradientDrawable().apply { cornerRadius = dp(5f) }
        }
        engineBadgeView = badge

        val devicePill = TextView(ctx).apply {
            applyFixedDp(this, 8f)
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dpI(5), 0, dpI(4), 0)
        }
        devicePillView = devicePill
        refreshBadges()

        val modeChip = makeHeaderChip(
            modeChipLabel(currentMode),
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
        remoteCol.addView(header, LinearLayout.LayoutParams(-1, -2))

        remoteCol.addView(View(ctx).apply {
            setBackgroundColor(Color.argb(44, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }, LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dpI(6) })

        // Dynamic customizable sections (rearrange or hide unused buttons/sections!)
        val layoutCfg = prefs.layoutConfig
        dpadView = null
        swipePadView = null
        cursorPadView = null

        fun addOverlayTopActions() {
            val visibleTop = layoutCfg.visibleTopButtons()
            if (visibleTop.isEmpty()) return
            val topBtnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            visibleTop.forEachIndexed { idx, id ->
                val (v, lp) = when (id) {
                    RemoteLayoutConfig.BTN_POWER -> makeVectorCircleBtn(
                        icon = PowerIconDrawable(Color.WHITE, dp(1.5f)),
                        topCol = if (isColorful) Color.rgb(225, 29, 72) else Color.rgb(175, 38, 56),
                        botCol = if (isColorful) Color.rgb(136, 19, 55) else Color.rgb(108, 22, 34),
                        strokeCol = Color.argb(180, 255, 160, 180)
                    ) { dispatchActionWithFeedback(it, RemoteAction.POWER) } to LinearLayout.LayoutParams(dpI(30), dpI(28))
                    RemoteLayoutConfig.BTN_SETTINGS -> makeVectorCircleBtn(
                        icon = GearIconDrawable(Color.WHITE, dp(1.4f)),
                        topCol = if (isColorful) Color.rgb(44, 54, 96) else Color.rgb(40, 48, 70),
                        botCol = if (isColorful) Color.rgb(22, 28, 56) else Color.rgb(22, 28, 42),
                        strokeCol = Color.argb(135, 148, 197, 253)
                    ) { dispatchActionWithFeedback(it, RemoteAction.SETTINGS) } to LinearLayout.LayoutParams(dpI(30), dpI(28))
                    else -> makeIconPill(
                        label = "INPUT",
                        textSp = 8.5f,
                        topCol = if (isColorful) Color.rgb(15, 118, 110) else Color.rgb(44, 58, 86),
                        botCol = if (isColorful) Color.rgb(17, 66, 76) else Color.rgb(26, 34, 52),
                        strokeCol = if (isColorful) Color.argb(175, 94, 234, 212) else Color.argb(120, 148, 163, 184),
                        cornerDp = 14f
                    ) { dispatchActionWithFeedback(it, RemoteAction.INPUT) } to LinearLayout.LayoutParams(dpI(64), dpI(26))
                }
                if (visibleTop.size == 1) {
                    topBtnRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                    topBtnRow.addView(v, lp)
                    topBtnRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                } else {
                    topBtnRow.addView(v, lp)
                    if (idx < visibleTop.lastIndex) topBtnRow.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                }
            }
            remoteCol.addView(topBtnRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpI(6) })
        }

        fun addOverlayShortcuts() {
            val wrap = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            wrap.addView(TextView(ctx).apply {
                text = "QUICK APPS"
                applyFixedDp(this, 6.5f)
                typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.08f
                setTextColor(Color.argb(150, 190, 212, 245))
                setPadding(dpI(2), 0, 0, dpI(2))
            }, LinearLayout.LayoutParams(-1, -2))
            wrap.addView(buildShortcutsStrip(), LinearLayout.LayoutParams(-1, dpI(24)))
            remoteCol.addView(wrap, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpI(6) })
        }

        fun dispatchCursorClick(rightClick: Boolean) {
            pokeIdleTimer()
            when (prefs.engineMode) {
                RemotePrefs.ENGINE_UNIVERSAL_HID -> RemoteTransportManager.sendUniversalHidMouseClick(rightClick)
                RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCursor(prefs, 0, 0, click = !rightClick, rightClick = rightClick)
                else -> RemoteTransportManager.sendBroadcastCursor(ctx, prefs.targetPackage, 0, 0, click = !rightClick, rightClick = rightClick)
            }
        }

        fun addOverlayDpad() {
            val padSize = dpI(116)
            val padSlot = FrameLayout(ctx)
            val dpad = CircularDpadView(ctx).apply {
                visibility = if (currentMode == RemotePrefs.MODE_DPAD) View.VISIBLE else View.GONE
            }
            val swipePad = SwipeTrackpadView(ctx).apply {
                visibility = if (currentMode == RemotePrefs.MODE_GESTURE) View.VISIBLE else View.GONE
            }
            val cursorBox = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (currentMode == RemotePrefs.MODE_CURSOR) View.VISIBLE else View.GONE
                var overlayAccX = 0f
                var overlayAccY = 0f
                var overlayLastMs = 0L
                val pad = CursorTouchpadView(
                    ctx,
                    onCursorMove = { dx, dy ->
                        pokeIdleTimer()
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
                                overlayAccX += dx * sens
                                overlayAccY += dy * sens
                                val now = System.currentTimeMillis()
                                if ((abs(overlayAccX) >= 34f || abs(overlayAccY) >= 34f) && now - overlayLastMs >= 95L) {
                                    val sx = overlayAccX.toInt()
                                    val sy = overlayAccY.toInt()
                                    overlayAccX = 0f
                                    overlayAccY = 0f
                                    overlayLastMs = now
                                    RemoteTransportManager.sendWifiCursor(prefs, sx, sy, false)
                                }
                            }
                            else -> {
                                overlayAccX += dx * sens
                                overlayAccY += dy * sens
                                val now = System.currentTimeMillis()
                                if ((abs(overlayAccX) >= 24f || abs(overlayAccY) >= 24f) && now - overlayLastMs >= 65L) {
                                    val sx = overlayAccX.toInt()
                                    val sy = overlayAccY.toInt()
                                    overlayAccX = 0f
                                    overlayAccY = 0f
                                    overlayLastMs = now
                                    RemoteTransportManager.sendBroadcastCursor(ctx, prefs.targetPackage, sx, sy, false)
                                }
                            }
                        }
                    },
                    onClick = {
                        if (prefs.hapticFeedback) this.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        dispatchCursorClick(rightClick = false)
                    }
                )
                addView(pad, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dpI(4) })
                val lrRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
                val lBtn = makeIconPill(
                    label = "L-Click", textSp = 8f,
                    topCol = Color.rgb(36, 58, 108), botCol = Color.rgb(18, 28, 56),
                    strokeCol = Color.argb(165, 125, 211, 252), cornerDp = 8f
                ) {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    dispatchCursorClick(rightClick = false)
                }
                val rBtn = makeIconPill(
                    label = "R-Click", textSp = 8f,
                    topCol = Color.rgb(66, 40, 102), botCol = Color.rgb(28, 18, 52),
                    strokeCol = Color.argb(165, 196, 181, 253), cornerDp = 8f
                ) {
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    dispatchCursorClick(rightClick = true)
                }
                lrRow.addView(lBtn, LinearLayout.LayoutParams(0, dpI(22), 1f).apply { rightMargin = dpI(4) })
                lrRow.addView(rBtn, LinearLayout.LayoutParams(0, dpI(22), 1f))
                addView(lrRow, LinearLayout.LayoutParams(-1, -2))
            }
            padSlot.addView(dpad, FrameLayout.LayoutParams(padSize, padSize, Gravity.CENTER))
            padSlot.addView(swipePad, FrameLayout.LayoutParams(padSize, padSize, Gravity.CENTER))
            padSlot.addView(cursorBox, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, padSize, Gravity.CENTER))
            dpadView = dpad
            swipePadView = swipePad
            cursorPadView = cursorBox
            remoteCol.addView(padSlot, LinearLayout.LayoutParams(-1, padSize).apply { bottomMargin = dpI(6) })
        }

        fun addOverlayNav() {
            val visibleNav = layoutCfg.visibleNavButtons()
            if (visibleNav.isEmpty()) return
            val navRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val navGap = dpI(6)
            visibleNav.forEachIndexed { idx, id ->
                val btn = when (id) {
                    RemoteLayoutConfig.BTN_BACK -> makeNavPill("‹", if (isColorful) Color.rgb(56, 189, 248) else Color.WHITE) {
                        dispatchActionWithFeedback(it, RemoteAction.BACK)
                        if (keyboardTargetOpen) onCloseQwerty()
                    }
                    RemoteLayoutConfig.BTN_HOME -> makeNavPill("⌂", if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE) {
                        dispatchActionWithFeedback(it, RemoteAction.HOME)
                    }
                    else -> makeNavPill("☰", if (isColorful) Color.rgb(244, 114, 182) else Color.WHITE) {
                        dispatchActionWithFeedback(it, RemoteAction.MENU)
                    }
                }
                navRow.addView(btn, LinearLayout.LayoutParams(0, dpI(28), 1f).apply {
                    if (idx < visibleNav.lastIndex) rightMargin = navGap
                })
            }
            remoteCol.addView(navRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dpI(6) })
        }

        fun addOverlayMedia() {
            val mediaView = buildCompactMediaRow(layoutCfg) ?: return
            remoteCol.addView(mediaView, LinearLayout.LayoutParams(-1, dpI(60)).apply { bottomMargin = dpI(7) })
        }

        layoutCfg.sectionOrder.forEach { sec ->
            if (!layoutCfg.isSectionVisible(sec)) return@forEach
            when (sec) {
                RemoteLayoutConfig.SEC_TOP_ACTIONS -> addOverlayTopActions()
                RemoteLayoutConfig.SEC_SHORTCUTS -> addOverlayShortcuts()
                RemoteLayoutConfig.SEC_DPAD -> addOverlayDpad()
                RemoteLayoutConfig.SEC_NAV_ROW -> addOverlayNav()
                RemoteLayoutConfig.SEC_MEDIA_ROW -> addOverlayMedia()
            }
        }

        // 6. OPEN KEYBOARD BUTTON (Directly below ⏯ row!)
        val kbBtn = TextView(ctx).apply {
            applyFixedDp(this, 10f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setOnClickListener {
                pokeIdleTimer()
                if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onToggleQwerty()
            }
        }
        attachPressBounce(kbBtn)
        keyboardToggleBtn = kbBtn
        updateKeyboardToggleVisual(keyboardTargetOpen)
        remoteCol.addView(kbBtn, LinearLayout.LayoutParams(-1, dpI(32)))

        // 7. SMOOTH EXPANDABLE QWERTY KEYBOARD DRAWER (Below in Portrait, Side-by-Side right in Landscape!)
        val kbDrawer = buildKeyboardDrawer()
        if (builtLandscape) {
            val sideWrap = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = true
                clipToPadding = true
                addView(View(ctx).apply {
                    setBackgroundColor(Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent)))
                }, LinearLayout.LayoutParams(1, -1).apply { leftMargin = dpI(8); rightMargin = dpI(8) })
                addView(kbDrawer, LinearLayout.LayoutParams(0, -2, 1f))
            }
            keyboardDrawerView = sideWrap
            shell.addView(sideWrap, LinearLayout.LayoutParams(0, -1))
        } else {
            keyboardDrawerView = kbDrawer
            remoteCol.addView(kbDrawer, LinearLayout.LayoutParams(-1, -2))
        }

        // 8. CLEAN SLIM FOOTER
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpI(4), dpI(4), 0, 0)
        }
        val resizeInfo = TextView(ctx).apply {
            text = "${(currentScale * 100).toInt()}%"
            applyFixedDp(this, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.argb(155, 190, 212, 240))
        }
        resizeLabelView = resizeInfo

        val resizeHandle = TextView(ctx).apply {
            text = "◢"
            applyFixedDp(this, 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setTextColor(accent)
            setPadding(dpI(18), dpI(2), dpI(2), dpI(2))
        }
        attachResizeListener(resizeHandle, resizeInfo)

        footer.addView(resizeInfo, LinearLayout.LayoutParams(0, -2, 1f))
        footer.addView(resizeHandle, LinearLayout.LayoutParams(-2, dpI(20)))
        remoteCol.addView(footer, LinearLayout.LayoutParams(-1, -2))

        return shell
    }

    private fun createGlassShellContainer(): LinearLayout {
        val isColorful = prefs.isColorfulTheme
        val accent = modeAccentColor()
        var pinchStartScale = 1f

        val pinchDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                scaleAnimator?.cancel()
                pinchStartScale = currentScale
                isResizing = true
                shellView?.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val unscaledW = currentUnscaledWidth()
                val unscaledH = currentUnscaledHeight()
                val next = (pinchStartScale * detector.scaleFactor).coerceIn(MIN_SCALE, maxFitScale(unscaledW, unscaledH))
                applyTransform(next, unscaledH, clampPos = true)
                updateResizeLabel(currentScale, resizing = true)
                return true
            }

            override fun onScaleEnd(detector: ScaleGestureDetector) {
                isResizing = false
                shellView?.setLayerType(View.LAYER_TYPE_NONE, null)
                prefs.setOverlayScaleSilent(currentScale)
                updateResizeLabel(currentScale, resizing = false)
            }
        })

        return object : LinearLayout(ctx) {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
            private val rect = RectF()
            private val sheenRect = RectF()

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                if (ev.pointerCount >= 2) {
                    pinchDetector.onTouchEvent(ev)
                    return true
                }
                return super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                if (event.pointerCount >= 2 || isResizing) {
                    pinchDetector.onTouchEvent(event)
                    return true
                }
                return super.onTouchEvent(event)
            }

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
                    if (isColorful) intArrayOf(Color.rgb(20, 20, 48), Color.rgb(12, 16, 38), Color.rgb(7, 10, 24))
                    else intArrayOf(Color.rgb(24, 30, 46), Color.rgb(12, 16, 28)),
                    if (isColorful) floatArrayOf(0f, 0.52f, 1f) else null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, fillPaint)

                sheenRect.set(stroke, stroke, w - stroke, h * 0.20f)
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.20f,
                    intArrayOf(Color.argb(38, 255, 255, 255), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

                rimPaint.strokeWidth = stroke
                rimPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        Color.argb(225, Color.red(accent), Color.green(accent), Color.blue(accent)),
                        Color.argb(105, 168, 195, 240),
                        Color.argb(190, Color.red(accent), Color.green(accent), Color.blue(accent))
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
            alpha = activeViewAlpha()
            setPadding(dpI(SHELL_PAD_H_DP), dpI(SHELL_PAD_V_DP), dpI(SHELL_PAD_H_DP), dpI(SHELL_PAD_V_DP))
        }
    }

    // ==================== QUICK-LAUNCH STREAMING SHORTCUTS ====================
    private fun buildShortcutsStrip(): View {
        val shortcuts = prefs.quickShortcuts
        val accent = modeAccentColor()
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val addCompactButton = { s: QuickShortcut, idx: Int, useWeight: Boolean ->
            val pill = TextView(ctx).apply {
                text = if (shortcuts.size <= 4) QuickShortcuts.displayPillText(s) else s.shortBadge
                applyFixedDp(this, if (text.length <= 2) 8.5f else 7.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dpI(4), 0, dpI(4), 0)
                background = QuickShortcuts.makeShortcutDrawable(s.color, dp(8f), dpI(1))
                setOnClickListener {
                    pokeIdleTimer()
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onLaunchShortcut(s)
                }
                setOnLongClickListener {
                    pokeIdleTimer()
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    onManageShortcut(idx)
                    true
                }
            }
            attachPressBounce(pill, downScale = 0.92f)
            val lp = if (useWeight) {
                LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dpI(4) }
            } else {
                LinearLayout.LayoutParams(dpI(42), -1).apply { rightMargin = dpI(4) }
            }
            inner.addView(pill, lp)
        }

        if (shortcuts.isEmpty()) {
            val emptyAdd = TextView(ctx).apply {
                text = "+ Add Quick App"
                applyFixedDp(this, 8.5f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(accent)
                gravity = Gravity.CENTER
                background = makeSelectableRoundedBg(
                    normalTop = Color.argb(72, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    normalBot = Color.argb(30, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    strokeColor = Color.argb(145, Color.red(accent), Color.green(accent), Color.blue(accent)),
                    cornerDp = 8f
                )
                setOnClickListener {
                    pokeIdleTimer()
                    if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    onManageShortcut(null)
                }
            }
            attachPressBounce(emptyAdd, downScale = 0.94f)
            inner.addView(emptyAdd, LinearLayout.LayoutParams(0, -1, 1f))
            return inner
        }

        val useWeight = shortcuts.size <= 4
        shortcuts.forEachIndexed { idx, s -> addCompactButton(s, idx, useWeight) }

        val editChip = TextView(ctx).apply {
            text = if (shortcuts.size < QuickShortcuts.MAX_SHORTCUTS) "+" else "✎"
            applyFixedDp(this, 10.5f)
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accent)
            gravity = Gravity.CENTER
            background = makeSelectableRoundedBg(
                normalTop = Color.argb(85, Color.red(accent), Color.green(accent), Color.blue(accent)),
                normalBot = Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent)),
                strokeColor = Color.argb(145, Color.red(accent), Color.green(accent), Color.blue(accent)),
                cornerDp = 8f
            )
            setOnClickListener {
                pokeIdleTimer()
                if (prefs.hapticFeedback) it.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                onManageShortcut(null)
            }
        }
        attachPressBounce(editChip, downScale = 0.92f)
        inner.addView(editChip, LinearLayout.LayoutParams(dpI(24), -1))

        if (useWeight) return inner
        return HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(inner, FrameLayout.LayoutParams(-2, -1))
        }
    }

    // ==================== COMPACT MEDIA & ROCKERS ====================
    private fun buildCompactMediaRow(layoutCfg: RemoteLayoutData): View? {
        val visibleMedia = layoutCfg.visibleMediaButtons()
        if (visibleMedia.isEmpty()) return null
        val isColorful = prefs.isColorfulTheme
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val gap = dpI(8)

        fun makeMuteBtn() = makeIconPill(
            label = "🔇",
            textSp = 12f,
            topCol = if (isColorful) Color.rgb(46, 52, 92) else Color.rgb(40, 48, 70),
            botCol = if (isColorful) Color.rgb(22, 28, 54) else Color.rgb(22, 28, 42),
            strokeCol = Color.argb(135, 148, 197, 253),
            cornerDp = 10f
        ) { dispatchActionWithFeedback(it, RemoteAction.MUTE) }

        fun makePlayBtn() = makeIconPill(
            label = "⏯",
            textSp = 12.5f,
            topCol = if (isColorful) Color.rgb(52, 62, 112) else Color.rgb(44, 54, 80),
            botCol = if (isColorful) Color.rgb(26, 32, 64) else Color.rgb(24, 30, 48),
            strokeCol = if (isColorful) Color.argb(170, 129, 140, 248) else Color.argb(135, 148, 163, 184),
            cornerDp = 10f
        ) { dispatchActionWithFeedback(it, RemoteAction.PLAY_PAUSE) }

        val useWeightForRockers = visibleMedia.none { it == RemoteLayoutConfig.BTN_MUTE || it == RemoteLayoutConfig.BTN_PLAY }
        var i = 0
        while (i < visibleMedia.size) {
            val id = visibleMedia[i]
            val nextId = visibleMedia.getOrNull(i + 1)
            val isPair = (id == RemoteLayoutConfig.BTN_MUTE && nextId == RemoteLayoutConfig.BTN_PLAY) ||
                (id == RemoteLayoutConfig.BTN_PLAY && nextId == RemoteLayoutConfig.BTN_MUTE)
            if (isPair) {
                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(if (id == RemoteLayoutConfig.BTN_MUTE) makeMuteBtn() else makePlayBtn(), LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = dpI(6) })
                    addView(if (nextId == RemoteLayoutConfig.BTN_MUTE) makeMuteBtn() else makePlayBtn(), LinearLayout.LayoutParams(-1, 0, 1f))
                }
                row.addView(col, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (i + 2 < visibleMedia.size) rightMargin = gap
                })
                i += 2
            } else {
                val isLast = i == visibleMedia.lastIndex
                when (id) {
                    RemoteLayoutConfig.BTN_VOL -> {
                        val vol = makeCompactRocker(
                            "+", "VOL", "−",
                            if (isColorful) Color.rgb(29, 78, 216) else Color.rgb(40, 50, 74),
                            if (isColorful) Color.rgb(14, 34, 72) else Color.rgb(20, 26, 40),
                            if (isColorful) Color.argb(185, 56, 189, 248) else Color.argb(125, 148, 163, 184),
                            if (isColorful) Color.rgb(125, 211, 252) else Color.rgb(180, 198, 224),
                            RemoteAction.VOL_UP, RemoteAction.MUTE, RemoteAction.VOL_DOWN
                        )
                        row.addView(vol, LinearLayout.LayoutParams(if (useWeightForRockers) 0 else dpI(52), -1, if (useWeightForRockers) 1f else 0f).apply {
                            if (!isLast) rightMargin = gap
                        })
                    }
                    RemoteLayoutConfig.BTN_CH -> {
                        val ch = makeCompactRocker(
                            "P+", "CH", "P−",
                            if (isColorful) Color.rgb(126, 34, 206) else Color.rgb(40, 50, 74),
                            if (isColorful) Color.rgb(38, 18, 66) else Color.rgb(20, 26, 40),
                            if (isColorful) Color.argb(185, 216, 110, 245) else Color.argb(125, 148, 163, 184),
                            if (isColorful) Color.rgb(240, 171, 252) else Color.rgb(180, 198, 224),
                            RemoteAction.CH_UP, RemoteAction.SETTINGS, RemoteAction.CH_DOWN
                        )
                        row.addView(ch, LinearLayout.LayoutParams(if (useWeightForRockers) 0 else dpI(52), -1, if (useWeightForRockers) 1f else 0f).apply {
                            if (!isLast) rightMargin = gap
                        })
                    }
                    RemoteLayoutConfig.BTN_MUTE -> row.addView(makeMuteBtn(), LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (!isLast) rightMargin = gap
                    })
                    RemoteLayoutConfig.BTN_PLAY -> row.addView(makePlayBtn(), LinearLayout.LayoutParams(0, -1, 1f).apply {
                        if (!isLast) rightMargin = gap
                    })
                }
                i += 1
            }
        }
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
            applyFixedDp(this, if (topLabel.length > 1) 9f else 13f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
        }
        attachRepeatTouch(topBtn, topAction)

        val midTv = TextView(ctx).apply {
            text = midLabel
            applyFixedDp(this, 7.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(midTextCol)
            setOnClickListener { dispatchActionWithFeedback(it, midAction) }
        }

        val botBtn = TextView(ctx).apply {
            text = botLabel
            applyFixedDp(this, if (botLabel.length > 1) 9f else 13f)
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
        val accent = modeAccentColor()
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = true
            clipToPadding = true
            setPadding(0, dpI(7), 0, dpI(2))
        }

        container.addView(View(ctx).apply {
            setBackgroundColor(Color.argb(65, Color.red(accent), Color.green(accent), Color.blue(accent)))
        }, LinearLayout.LayoutParams(-1, 1).apply { bottomMargin = dpI(6) })

        val keyH = dpI(26)
        val keyGap = dpI(2)
        val rowGap = dpI(3)

        fun addKeyRow(keys: List<String>, sideSpacerWeight: Float = 0f, isNum: Boolean = false) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (sideSpacerWeight > 0f) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, sideSpacerWeight))
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val w = if (isDel) 1.55f else 1f
                val btn = makeWeightedKey(
                    label = label,
                    textDp = if (isDel) 11f else 9.5f,
                    kind = when {
                        isDel -> KeyKind.DELETE
                        isNum -> KeyKind.NUM
                        else -> KeyKind.ALPHA
                    }
                ) { v -> dispatchTextWithFeedback(v, if (isDel) "\b" else label.lowercase()) }
                row.addView(btn, LinearLayout.LayoutParams(0, keyH, w).apply {
                    if (idx < keys.lastIndex) rightMargin = keyGap
                })
            }
            if (sideSpacerWeight > 0f) row.addView(View(ctx), LinearLayout.LayoutParams(0, 1, sideSpacerWeight))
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
        val spaceBtn = makeWeightedKey("SPACE", textDp = 9f, kind = KeyKind.SPACE) {
            dispatchTextWithFeedback(it, " ")
        }
        val doneBtn = makeWeightedKey("↵ DONE", textDp = 9f, kind = KeyKind.DONE) { v ->
            dispatchTextWithFeedback(v, "\n")
            onCloseQwerty()
        }
        bottomRow.addView(spaceBtn, LinearLayout.LayoutParams(0, keyH, 5.8f).apply { rightMargin = keyGap * 2 })
        bottomRow.addView(doneBtn, LinearLayout.LayoutParams(0, keyH, 4.2f))
        container.addView(bottomRow, LinearLayout.LayoutParams(-1, -2))
        return container
    }

    private enum class KeyKind { ALPHA, NUM, DELETE, SPACE, DONE }

    private fun makeWeightedKey(label: String, textDp: Float, kind: KeyKind, onClick: (View) -> Unit): TextView {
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
            applyFixedDp(this, textDp)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(Color.WHITE)
            background = makeSelectableRoundedBg(topCol, botCol, strokeCol, cornerDp = 6f)
            setOnClickListener { onClick(it) }
            attachPressBounce(this, 0.89f)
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
            val accent = modeAccentColor()

            ringPaint.shader = RadialGradient(
                cx, cy - outerR * 0.25f, outerR * 1.15f,
                if (isColorful) intArrayOf(Color.rgb(44, 52, 102), Color.rgb(18, 24, 54), Color.rgb(10, 14, 34))
                else intArrayOf(Color.rgb(46, 56, 82), Color.rgb(22, 28, 44), Color.rgb(14, 18, 30)),
                floatArrayOf(0f, 0.7f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringPaint)

            activeZone?.takeIf { it != RemoteAction.OK && it != RemoteAction.LONG_OK }?.let { dir ->
                val startAngle = when (dir) {
                    RemoteAction.RIGHT -> -45f
                    RemoteAction.DOWN -> 45f
                    RemoteAction.LEFT -> 135f
                    else -> 225f
                }
                highlightPaint.color = Color.argb(128, Color.red(accent), Color.green(accent), Color.blue(accent))
                wedgeRect.set(cx - outerR + dp(2f), cy - outerR + dp(2f), cx + outerR - dp(2f), cy + outerR - dp(2f))
                canvas.drawArc(wedgeRect, startAngle, 90f, true, highlightPaint)
            }

            ringStroke.strokeWidth = dp(1.4f)
            ringStroke.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(accent, Color.argb(150, 168, 195, 240), accent),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, outerR, ringStroke)

            val midR = (outerR + innerR) / 2f
            val tri = outerR * 0.11f
            drawTriangle(canvas, cx, cy - midR, tri, 0f, if (isColorful) Color.rgb(0, 242, 254) else Color.WHITE, activeZone == RemoteAction.UP)
            drawTriangle(canvas, cx, cy + midR, tri, 180f, if (isColorful) Color.rgb(192, 132, 252) else Color.WHITE, activeZone == RemoteAction.DOWN)
            drawTriangle(canvas, cx - midR, cy, tri, 270f, if (isColorful) Color.rgb(251, 191, 36) else Color.WHITE, activeZone == RemoteAction.LEFT)
            drawTriangle(canvas, cx + midR, cy, tri, 90f, if (isColorful) Color.rgb(52, 211, 153) else Color.WHITE, activeZone == RemoteAction.RIGHT)

            val okPressed = activeZone == RemoteAction.OK || activeZone == RemoteAction.LONG_OK
            val okR = innerR * (if (okPressed) 0.90f else 0.94f)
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

            okStroke.strokeWidth = dp(1.2f)
            okStroke.color = Color.argb(220, 255, 255, 255)
            canvas.drawCircle(cx, cy, okR, okStroke)

            okText.textSize = outerR * 0.25f
            canvas.drawText("OK", cx, cy - (okText.descent() + okText.ascent()) / 2f, okText)
        }

        private fun drawTriangle(canvas: Canvas, tx: Float, ty: Float, size: Float, angleDeg: Float, color: Int, active: Boolean) {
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

    // ==================== SWIPE TRACKPAD WITH DIRECTIONAL GLOW PULSE ====================
    private inner class SwipeTrackpadView(ctx: Context) : View(ctx) {
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
            color = Color.argb(215, 210, 232, 255)
        }
        private val rect = RectF()
        private var startX = 0f
        private var startY = 0f
        private var swiped = false
        private var glowAction: RemoteAction? = null
        private var glowAlpha = 0f
        private var glowAnim: ValueAnimator? = null
        private val swipeMin = ViewConfiguration.get(ctx).scaledTouchSlop * 1.6f

        private val detector = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (!swiped) {
                    triggerGlow(RemoteAction.OK)
                    dispatchActionWithFeedback(this@SwipeTrackpadView, RemoteAction.OK)
                }
                return true
            }
            override fun onLongPress(e: MotionEvent) {
                if (!swiped) {
                    triggerGlow(RemoteAction.OK)
                    dispatchActionWithFeedback(this@SwipeTrackpadView, RemoteAction.LONG_OK)
                }
            }
        })

        private fun triggerGlow(action: RemoteAction) {
            glowAction = action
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
            val r = dp(18f)
            rect.set(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f))

            bgPaint.shader = LinearGradient(
                0f, 0f, w, h,
                intArrayOf(Color.rgb(32, 28, 70), Color.rgb(14, 22, 54)),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rect, r, r, bgPaint)

            if (glowAlpha > 0.01f && glowAction != null) {
                val glowCol = Color.argb((glowAlpha * 165).toInt(), Color.red(accent), Color.green(accent), Color.blue(accent))
                when (glowAction) {
                    RemoteAction.UP -> glowPaint.shader = LinearGradient(0f, 0f, 0f, h * 0.45f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    RemoteAction.DOWN -> glowPaint.shader = LinearGradient(0f, h, 0f, h * 0.55f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    RemoteAction.LEFT -> glowPaint.shader = LinearGradient(0f, 0f, w * 0.45f, 0f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    RemoteAction.RIGHT -> glowPaint.shader = LinearGradient(w, 0f, w * 0.55f, 0f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                    else -> glowPaint.shader = RadialGradient(w / 2f, h / 2f, w * 0.48f, glowCol, Color.TRANSPARENT, Shader.TileMode.CLAMP)
                }
                canvas.drawRoundRect(rect, r, r, glowPaint)
            }

            borderPaint.strokeWidth = dp(1.2f)
            borderPaint.color = Color.argb(185, Color.red(accent), Color.green(accent), Color.blue(accent))
            canvas.drawRoundRect(rect, r, r, borderPaint)

            val cy = h / 2f
            textPaint.textSize = dp(9.5f)
            canvas.drawText("▲", w / 2f, cy - dp(19f), textPaint)
            canvas.drawText("◀  SWIPE  ▶", w / 2f, cy + dp(3f), textPaint)
            canvas.drawText("▼", w / 2f, cy + dp(23f), textPaint)
            textPaint.textSize = dp(7.5f)
            textPaint.color = Color.argb(155, 210, 228, 250)
            canvas.drawText("Tap = OK • Hold = Menu", w / 2f, h - dp(10f), textPaint)
            textPaint.color = Color.argb(215, 210, 232, 255)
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
                            val act = if (abs(dx) > abs(dy)) {
                                if (dx > 0f) RemoteAction.RIGHT else RemoteAction.LEFT
                            } else {
                                if (dy > 0f) RemoteAction.DOWN else RemoteAction.UP
                            }
                            triggerGlow(act)
                            dispatchActionWithFeedback(this, act)
                        }
                    }
                }
            }
            detector.onTouchEvent(event)
            return true
        }
    }

    // ==================== CRISP VECTOR ICONS ====================
    private class PowerIconDrawable(private val color: Int, strokePx: Float) : Drawable() {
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
            val r = s * 0.34f
            arcRect.set(cx - r, cy - r, cx + r, cy + r)
            canvas.drawArc(arcRect, -52f, 284f, false, paint)
            canvas.drawLine(cx, cy - r * 1.18f, cx, cy - r * 0.14f, paint)
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    private class GearIconDrawable(private val color: Int, strokePx: Float) : Drawable() {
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
            val innerR = s * 0.17f
            val outerR = s * 0.30f
            canvas.drawCircle(cx, cy, innerR, paint)
            canvas.drawCircle(cx, cy, outerR, paint)
            for (i in 0 until 6) {
                val a = Math.toRadians((i * 60).toDouble())
                canvas.drawLine(
                    cx + (Math.cos(a) * outerR * 0.92).toFloat(),
                    cy + (Math.sin(a) * outerR * 0.92).toFloat(),
                    cx + (Math.cos(a) * s * 0.42).toFloat(),
                    cy + (Math.sin(a) * s * 0.42).toFloat(),
                    paint
                )
            }
        }
        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(cf: ColorFilter?) { paint.colorFilter = cf }
        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ==================== REUSABLE BUTTONS & PRESS BOUNCE ====================
    private fun makeVectorCircleBtn(
        icon: Drawable,
        topCol: Int,
        botCol: Int,
        strokeCol: Int,
        onClick: (View) -> Unit
    ): View {
        val box = FrameLayout(ctx).apply {
            background = makeSelectableRoundedBg(topCol, botCol, strokeCol, cornerDp = 14f)
            addView(View(ctx).apply { background = icon }, FrameLayout.LayoutParams(dpI(16), dpI(16), Gravity.CENTER))
            setOnClickListener { onClick(it) }
        }
        attachPressBounce(box)
        return box
    }

    private fun makeHeaderChip(label: String, accent: Boolean, onClick: () -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        val modeCol = modeAccentColor()
        return TextView(ctx).apply {
            text = label
            applyFixedDp(this, 8.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(Color.WHITE)
            setPadding(dpI(6), 0, dpI(6), 0)
            background = makeSelectableRoundedBg(
                normalTop = when {
                    accent -> brighten(modeCol, 0.72f)
                    isColorful -> Color.rgb(54, 44, 88)
                    else -> Color.rgb(44, 52, 74)
                },
                normalBot = when {
                    accent -> brighten(modeCol, 0.42f)
                    isColorful -> Color.rgb(28, 24, 54)
                    else -> Color.rgb(24, 30, 46)
                },
                strokeColor = Color.argb(if (accent) 190 else 115, 255, 255, 255),
                cornerDp = 7f
            )
            setOnClickListener { onClick() }
            attachPressBounce(this)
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
        applyFixedDp(this, textSp)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        isSingleLine = true
        includeFontPadding = false
        setTextColor(Color.WHITE)
        background = makeSelectableRoundedBg(topCol, botCol, strokeCol, cornerDp)
        setOnClickListener { onClick(it) }
        attachPressBounce(this)
    }

    private fun makeNavPill(symbol: String, accentColor: Int, onClick: (View) -> Unit): TextView {
        val isColorful = prefs.isColorfulTheme
        return TextView(ctx).apply {
            text = symbol
            applyFixedDp(this, 14f)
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
            attachPressBounce(this)
        }
    }

    private fun attachPressBounce(view: View, downScale: Float = 0.92f) {
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> v.animate().scaleX(downScale).scaleY(downScale).setDuration(65L).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).setDuration(145L)
                        .setInterpolator(OvershootInterpolator(1.8f)).start()
            }
            false
        }
    }

    private fun makeSelectableRoundedBg(normalTop: Int, normalBot: Int, strokeColor: Int, cornerDp: Float): StateListDrawable {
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
                    v.animate().scaleX(0.90f).scaleY(0.90f).alpha(0.65f).setDuration(60L).start()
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
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(140L).start()
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    true
                }
                else -> false
            }
        }
        return view
    }

    // ==================== PURE GPU 60FPS RESIZE ====================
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
                    snapAnimator?.cancel()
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
                    if (!dragged && (abs(dx) > slop || abs(dy) > slop)) dragged = true
                    if (dragged) {
                        val delta = (dx + dy) / dp(210f)
                        val unscaledW = currentUnscaledWidth()
                        val unscaledH = currentUnscaledHeight()
                        targetScale = (startScale + delta).coerceIn(MIN_SCALE, maxFitScale(unscaledW, unscaledH))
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

    // ==================== DRAG MOVE + MAGNETIC EDGE SNAP ====================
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
                    snapAnimator?.cancel()
                    isDragging = true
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
                    isDragging = false
                    snapToNearestEdgeIfClose()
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
                    snapAnimator?.cancel()
                    isDragging = true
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
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isDragging = false
                    if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                        onClick()
                    } else {
                        snapToNearestEdgeIfClose()
                    }
                    true
                }
                else -> false
            }
        }
    }
}
