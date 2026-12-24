package shree.remote.sim

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager

class FocusHighlightOverlay(private val ctx: Context) {

    private val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val handler = Handler(Looper.getMainLooper())
    private val density = ctx.resources.displayMetrics.density
    private var ringView: RingView? = null
    private val targetRect = Rect()

    private val autoHideRunnable = Runnable { clear() }

    fun showBounds(bounds: Rect) {
        if (bounds.isEmpty) return
        targetRect.set(bounds)
        handler.removeCallbacks(autoHideRunnable)

        val currentView = ringView
        if (currentView == null) {
            val view = RingView(ctx)
            val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP_MR1) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_SYSTEM_OVERLAY
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                overlayType,
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
            }
            try {
                wm.addView(view, lp)
                ringView = view
                view.updateRect(targetRect)
            } catch (_: Exception) {
                ringView = null
            }
        } else {
            currentView.updateRect(targetRect)
        }

        handler.postDelayed(autoHideRunnable, 4000L)
    }

    fun clear() {
        handler.removeCallbacks(autoHideRunnable)
        ringView?.let { v ->
            try {
                wm.removeView(v)
            } catch (_: Exception) {
            }
        }
        ringView = null
    }

    private inner class RingView(context: Context) : View(context) {
        private val drawRect = RectF()
        private val loc = IntArray(2)
        private val rectOnScreen = Rect()

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.argb(115, 72, 215, 255)
            strokeWidth = 8f * density
        }
        private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.rgb(92, 235, 255)
            strokeWidth = 3f * density
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(28, 72, 215, 255)
        }

        fun updateRect(rect: Rect) {
            rectOnScreen.set(rect)
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (rectOnScreen.isEmpty) return
            getLocationOnScreen(loc)
            val pad = 3f * density
            drawRect.set(
                rectOnScreen.left - loc[0] - pad,
                rectOnScreen.top - loc[1] - pad,
                rectOnScreen.right - loc[0] + pad,
                rectOnScreen.bottom - loc[1] + pad
            )
            val radius = 12f * density
            canvas.drawRoundRect(drawRect, radius, radius, fillPaint)
            canvas.drawRoundRect(drawRect, radius, radius, glowPaint)
            canvas.drawRoundRect(drawRect, radius, radius, corePaint)
        }
    }
}
