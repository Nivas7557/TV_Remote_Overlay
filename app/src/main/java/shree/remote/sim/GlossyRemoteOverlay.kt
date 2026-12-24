package shree.remote.sim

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
    private val onToggleCollapse: () -> Unit,
    private val onHideOverlay: () -> Unit,
    private val getEngineBadgeLabel: () -> Pair<String, Int>
) {
    enum class RemoteAction { UP, DOWN, LEFT, RIGHT, OK, LONG_OK, BACK, HOME, MENU, PLAY_PAUSE }

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private var rootView: View? = null
    private var params: WindowManager.LayoutParams? = null
    private var engineBadgeView: TextView? = null
    private val density = ctx.resources.displayMetrics.density

    private fun dp(v: Int): Int = (v * density).toInt()
    private fun dpF(v: Float): Float = v * density

    fun isShowing(): Boolean = rootView != null

    fun updateOpacity(pct: Int) {
        rootView?.alpha = pct.coerceIn(35, 100) / 100f
    }

    fun refreshEngineBadge() {
        val badge = engineBadgeView ?: return
        val (label, accentColor) = getEngineBadgeLabel()
        badge.text = label
        badge.setTextColor(accentColor)
        (badge.background as? GradientDrawable)?.apply {
            setColor(Color.argb(65, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            setStroke(dp(1), accentColor)
        }
    }

    fun show() {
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

        val container = when {
            prefs.overlayCollapsed -> buildCollapsedPill()
            prefs.overlayExpandedQwerty -> buildExpandedQwertyShell()
            else -> buildCompactRemoteShell()
        }
        params = lp
        rootView = container
        try {
            wm.addView(container, lp)
            container.post { clampOverlayToScreen() }
        } catch (_: Exception) {
            rootView = null
        }
    }

    fun hide() {
        engineBadgeView = null
        rootView?.let { v ->
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        rootView = null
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
                val stroke = dpF(2f)
                val half = stroke / 2f
                val r = dpF(20f)

                rect.set(half, half, w - half, h - half)
                fillPaint.shader = LinearGradient(
                    0f, 0f, w * 0.4f, h,
                    intArrayOf(Color.rgb(24, 34, 68), Color.rgb(12, 17, 36)),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, fillPaint)

                sheenRect.set(stroke, stroke, w - stroke, h * 0.30f)
                sheenPaint.shader = LinearGradient(
                    0f, 0f, 0f, h * 0.30f,
                    intArrayOf(Color.argb(80, 255, 255, 255), Color.TRANSPARENT),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(sheenRect, r, r, sheenPaint)

                rimPaint.strokeWidth = stroke
                rimPaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(Color.WHITE, Color.rgb(72, 198, 255), Color.rgb(168, 92, 255), Color.WHITE),
                    null, Shader.TileMode.CLAMP
                )
                canvas.drawRoundRect(rect, r, r, rimPaint)
                super.onDraw(canvas)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setWillNotDraw(false)
            alpha = prefs.overlayOpacity / 100f
            setPadding(dp(padH), dp(padV), dp(padH), dp(padV))
        }
    }

    private fun buildTopHandle(showModeChip: Boolean, qwertyIcon: String): View {
        val topHandle = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        val dragGrip = TextView(ctx).apply {
            text = "⋮⋮"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(185, 220, 255))
            setPadding(dp(4), dp(2), dp(5), dp(2))
        }

        val engineBadge = TextView(ctx).apply {
            textSize = 8.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(6), dp(3), dp(6), dp(3))
            background = GradientDrawable().apply { cornerRadius = dpF(8f) }
        }
        engineBadgeView = engineBadge
        refreshEngineBadge()

        val qwertyChip = makeGlossyChip(qwertyIcon, accent = prefs.overlayExpandedQwerty) { onToggleQwerty() }
        val minChip = makeGlossyChip("—", accent = false) { onToggleCollapse() }
        val closeChip = makeGlossyChip("✕", accent = false) { onHideOverlay() }

        topHandle.addView(dragGrip, LinearLayout.LayoutParams(-2, -2))
        topHandle.addView(engineBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4) })
        topHandle.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        if (showModeChip) {
            val isGesture = prefs.overlayMode == RemotePrefs.MODE_GESTURE
            val modeBadge = makeGlossyChip(if (isGesture) "Swipe" else "D-Pad", accent = true) { onToggleMode() }
            topHandle.addView(modeBadge, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4) })
        }
        topHandle.addView(qwertyChip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4) })
        topHandle.addView(minChip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4) })
        topHandle.addView(closeChip, LinearLayout.LayoutParams(-2, -2))

        attachDragListener(topHandle)
        return topHandle
    }

    private fun buildCollapsedPill(): View {
        engineBadgeView = null
        val pill = TextView(ctx).apply {
            text = "📺 TV"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            alpha = prefs.overlayOpacity / 100f
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(34, 86, 178), Color.rgb(18, 28, 62))
            ).apply {
                cornerRadius = dpF(24f)
                setStroke(dp(2), Color.rgb(92, 215, 255))
            }
        }
        attachDragOrClickListener(pill, onClick = { onToggleCollapse() })
        return pill
    }

    private fun buildCompactRemoteShell(): View {
        val isLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val shell = createGlossyShellContainer(padH = 10, padV = 8)
        shell.addView(buildTopHandle(showModeChip = true, qwertyIcon = "⌨"), LinearLayout.LayoutParams(-1, -2))

        if (prefs.overlayMode == RemotePrefs.MODE_GESTURE) {
            shell.addView(buildGlossyGesturePad())
        } else {
            shell.addView(buildGlossyDpadButtons(isLandscape))
        }

        val utilRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val utilW = dp(if (isLandscape) 37 else 41)
        val utilH = dp(if (isLandscape) 32 else 36)
        val utilGap = dp(5)

        val backBtn = makeGlossyKey("‹", primary = false) { dispatchActionWithFeedback(it, RemoteAction.BACK) }
        val homeBtn = makeGlossyKey("⌂", primary = false) { dispatchActionWithFeedback(it, RemoteAction.HOME) }
        val menuBtn = makeGlossyKey("☰", primary = false) { dispatchActionWithFeedback(it, RemoteAction.MENU) }
        val playBtn = makeGlossyKey("⏯", primary = false) { dispatchActionWithFeedback(it, RemoteAction.PLAY_PAUSE) }

        utilRow.addView(backBtn, LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = utilGap })
        utilRow.addView(homeBtn, LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = utilGap })
        utilRow.addView(menuBtn, LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = utilGap })
        utilRow.addView(playBtn, LinearLayout.LayoutParams(utilW, utilH))

        shell.addView(utilRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(if (isLandscape) 6 else 8) })
        return shell
    }

    private fun buildExpandedQwertyShell(): View {
        val dm = ctx.resources.displayMetrics
        val isLandscape = ctx.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val maxTotalW = (dm.widthPixels - dp(16)).coerceAtMost(dp(if (isLandscape) 420 else 340))
        val keyGap = dp(2)
        val innerW = maxTotalW - dp(16)
        val keyW = ((innerW - keyGap * 9) / 10).coerceIn(dp(24), dp(38))
        val keyH = dp(if (isLandscape) 28 else 32)
        val rowGap = dp(if (isLandscape) 3 else 4)

        val shell = createGlossyShellContainer(padH = 8, padV = 6)
        shell.addView(buildTopHandle(showModeChip = false, qwertyIcon = "▾ D-Pad"), LinearLayout.LayoutParams(-1, -2))

        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
            listOf("Z", "X", "C", "V", "B", "N", "M", "⌫")
        )

        rows.forEachIndexed { idx, keys ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            keys.forEachIndexed { kIdx, label ->
                val isDel = label == "⌫"
                val w = if (isDel) (keyW * 1.4f).toInt() else keyW
                val btn = makeQwertyKey(label, accent = isDel) { v ->
                    dispatchTextWithFeedback(v, if (isDel) "\b" else label.lowercase())
                }
                row.addView(btn, LinearLayout.LayoutParams(w, keyH).apply {
                    if (kIdx < keys.lastIndex) rightMargin = keyGap
                })
            }
            shell.addView(row, LinearLayout.LayoutParams(-2, -2).apply {
                bottomMargin = rowGap
                if (idx == 0) topMargin = dp(2)
            })
        }

        // Bottom row: Space, Enter, Mini D-Pad Arrows, OK, Back
        val bottomRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val spaceW = (keyW * 2.2f).toInt()
        val navBtnW = keyW

        val spaceBtn = makeQwertyKey("SPACE", accent = false) { dispatchTextWithFeedback(it, " ") }
        val enterBtn = makeQwertyKey("↵", accent = true) { dispatchTextWithFeedback(it, "\n") }
        val leftBtn = makeRepeatableSmallKey("◀", RemoteAction.LEFT)
        val upBtn = makeRepeatableSmallKey("▲", RemoteAction.UP)
        val downBtn = makeRepeatableSmallKey("▼", RemoteAction.DOWN)
        val rightBtn = makeRepeatableSmallKey("▶", RemoteAction.RIGHT)
        val okBtn = makeQwertyKey("OK", accent = true) { dispatchActionWithFeedback(it, RemoteAction.OK) }
        val backBtn = makeQwertyKey("‹", accent = false) { dispatchActionWithFeedback(it, RemoteAction.BACK) }

        val items = listOf(
            spaceBtn to spaceW,
            enterBtn to navBtnW,
            leftBtn to navBtnW,
            upBtn to navBtnW,
            downBtn to navBtnW,
            rightBtn to navBtnW,
            okBtn to (navBtnW * 1.15f).toInt(),
            backBtn to navBtnW
        )
        items.forEachIndexed { idx, (view, w) ->
            bottomRow.addView(view, LinearLayout.LayoutParams(w, keyH).apply {
                if (idx < items.lastIndex) rightMargin = keyGap
            })
        }
        shell.addView(bottomRow, LinearLayout.LayoutParams(-2, -2))
        return shell
    }

    private fun buildGlossyDpadButtons(isLandscape: Boolean): View {
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val btnSize = dp(if (isLandscape) 42 else 48)
        val gap = dp(if (isLandscape) 5 else 6)

        val upBtn = makeRepeatableDpadKey("▲", RemoteAction.UP)
        box.addView(upBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { bottomMargin = gap })

        val midRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val leftBtn = makeRepeatableDpadKey("◀", RemoteAction.LEFT)
        val okBtn = makeGlossyKey("OK", primary = true) {
            dispatchActionWithFeedback(it, RemoteAction.OK)
        }.apply {
            setOnLongClickListener {
                dispatchActionWithFeedback(it, RemoteAction.LONG_OK)
                true
            }
        }
        val rightBtn = makeRepeatableDpadKey("▶", RemoteAction.RIGHT)

        midRow.addView(leftBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { rightMargin = gap })
        midRow.addView(okBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { rightMargin = gap })
        midRow.addView(rightBtn, LinearLayout.LayoutParams(btnSize, btnSize))
        box.addView(midRow)

        val downBtn = makeRepeatableDpadKey("▼", RemoteAction.DOWN)
        box.addView(downBtn, LinearLayout.LayoutParams(btnSize, btnSize).apply { topMargin = gap })
        return box
    }

    private fun makeRepeatableDpadKey(label: String, action: RemoteAction): TextView =
        attachRepeatTouch(makeGlossyKey(label, primary = false) { }, action)

    private fun makeRepeatableSmallKey(label: String, action: RemoteAction): TextView =
        attachRepeatTouch(makeQwertyKey(label, accent = false) { }, action)

    private fun attachRepeatTouch(view: TextView, action: RemoteAction): TextView {
        var repeatRunnable: Runnable? = null
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    dispatchActionWithFeedback(v, action)
                    val r = object : Runnable {
                        override fun run() {
                            if (v.isPressed) {
                                dispatchActionWithFeedback(v, action)
                                handler.postDelayed(this, 140L)
                            }
                        }
                    }
                    repeatRunnable = r
                    handler.postDelayed(r, 360L)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    repeatRunnable?.let { handler.removeCallbacks(it) }
                    repeatRunnable = null
                    true
                }
                else -> false
            }
        }
        return view
    }

    private fun buildGlossyGesturePad(): View {
        val padSize = dp(156)
        val swipeMin = ViewConfiguration.get(ctx).scaledTouchSlop * 2.0f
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
                intArrayOf(Color.rgb(34, 52, 98), Color.rgb(18, 28, 58))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.rgb(92, 205, 255))
            }
            addView(TextView(ctx).apply {
                text = "▲\n◀   SWIPE / TAP   ▶\n▼\nHold = Menu"
                textSize = 10f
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

    private fun makeGlossyKey(label: String, primary: Boolean, onClick: (View) -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (primary) intArrayOf(Color.rgb(58, 152, 255), Color.rgb(32, 96, 218))
                else intArrayOf(Color.rgb(44, 62, 112), Color.rgb(24, 34, 68))
            ).apply {
                cornerRadius = dpF(14f)
                setStroke(dp(1), if (primary) Color.WHITE else Color.argb(140, 175, 215, 255))
            }
            setOnClickListener { onClick(it) }
        }

    private fun makeQwertyKey(label: String, accent: Boolean, onClick: (View) -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = if (label.length > 2) 9f else 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (accent) intArrayOf(Color.rgb(54, 134, 240), Color.rgb(30, 82, 190))
                else intArrayOf(Color.rgb(40, 56, 102), Color.rgb(22, 32, 64))
            ).apply {
                cornerRadius = dpF(7f)
                setStroke(dp(1), Color.argb(120, 165, 210, 255))
            }
            setOnClickListener { onClick(it) }
        }

    private fun makeGlossyChip(label: String, accent: Boolean, onClick: () -> Unit): TextView =
        TextView(ctx).apply {
            text = label
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = GradientDrawable().apply {
                setColor(if (accent) Color.rgb(48, 132, 238) else Color.rgb(58, 42, 76))
                cornerRadius = dpF(10f)
                setStroke(dp(1), Color.argb(140, 255, 255, 255))
            }
            setOnClickListener { onClick() }
        }

    private fun attachDragListener(handle: View) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        handle.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            val rv = rootView ?: return@setOnTouchListener false
            val dm = ctx.resources.displayMetrics
            val maxX = (dm.widthPixels - rv.width).coerceAtLeast(0)
            val maxY = (dm.heightPixels - rv.height).coerceAtLeast(0)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    initX = lp.x
                    initY = lp.y
                    touchX = event.rawX
                    touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lp.x = (initX + (event.rawX - touchX).toInt()).coerceIn(0, maxX)
                    lp.y = (initY + (event.rawY - touchY).toInt()).coerceIn(0, maxY)
                    try {
                        wm.updateViewLayout(rv, lp)
                    } catch (_: Exception) {
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    prefs.overlayX = lp.x
                    prefs.overlayY = lp.y
                    true
                }
                else -> false
            }
        }
    }

    private fun attachDragOrClickListener(target: View, onClick: () -> Unit) {
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false
        target.setOnTouchListener { _, event ->
            val lp = params ?: return@setOnTouchListener false
            val rv = rootView ?: return@setOnTouchListener false
            val dm = ctx.resources.displayMetrics
            val maxX = (dm.widthPixels - rv.width).coerceAtLeast(0)
            val maxY = (dm.heightPixels - rv.height).coerceAtLeast(0)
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
                    val dx = event.rawX - touchX
                    val dy = event.rawY - touchY
                    if (abs(dx) > slop || abs(dy) > slop) moved = true
                    if (moved) {
                        lp.x = (initX + dx.toInt()).coerceIn(0, maxX)
                        lp.y = (initY + dy.toInt()).coerceIn(0, maxY)
                        try {
                            wm.updateViewLayout(rv, lp)
                        } catch (_: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (moved) {
                        prefs.overlayX = lp.x
                        prefs.overlayY = lp.y
                    } else {
                        onClick()
                    }
                    true
                }
                else -> false
            }
        }
    }
}
