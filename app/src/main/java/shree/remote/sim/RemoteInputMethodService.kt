package shree.remote.sim

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.SystemClock
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView

class RemoteInputMethodService : InputMethodService() {

    companion object {
        @Volatile
        private var activeInstance: RemoteInputMethodService? = null

        fun isInjectorBound(): Boolean {
            val ime = activeInstance ?: return false
            return isImeSelected(ime) && ime.currentInputConnection != null
        }

        fun injectKeyEvent(keyCode: Int, longPress: Boolean = false): Boolean {
            val ime = activeInstance ?: return false
            if (!isImeSelected(ime)) return false
            val ic = ime.currentInputConnection ?: return false
            val now = SystemClock.uptimeMillis()
            return try {
                // Intentionally omit FLAG_KEEP_TOUCH_MODE so ViewRootImpl exits touch mode
                // and routes real D-Pad/Center focus & key events to TV views.
                val down = KeyEvent(
                    now, now, KeyEvent.ACTION_DOWN, keyCode,
                    0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0
                )
                ic.sendKeyEvent(down)
                if (longPress) {
                    val hold = KeyEvent(
                        now, now + 450, KeyEvent.ACTION_DOWN, keyCode,
                        1, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS
                    )
                    ic.sendKeyEvent(hold)
                }
                val upTime = if (longPress) now + 500 else now + 18
                val up = KeyEvent(
                    now, upTime, KeyEvent.ACTION_UP, keyCode,
                    0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0
                )
                ic.sendKeyEvent(up)
                // BaseInputConnection.sendKeyEvent dispatches via IMM.dispatchKeyEventFromInputMethod
                // and returns false by AOSP design; returning true avoids double-triggering Engine 2.
                true
            } catch (_: Exception) {
                false
            }
        }

        fun isImeEnabled(context: Context): Boolean {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                ?: return false
            val pkg = context.packageName
            return imm.enabledInputMethodList.any { it.packageName == pkg }
        }

        fun isImeSelected(context: Context): Boolean {
            val current = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.DEFAULT_INPUT_METHOD
            ) ?: ""
            return current.startsWith("${context.packageName}/")
        }
    }

    override fun onCreate() {
        super.onCreate()
        activeInstance = this
    }

    override fun onBindInput() {
        super.onBindInput()
        activeInstance = this
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        activeInstance = this
    }

    override fun onDestroy() {
        if (activeInstance === this) {
            activeInstance = null
        }
        super.onDestroy()
    }

    override fun onEvaluateInputViewShown(): Boolean {
        val info = currentInputEditorInfo ?: return false
        val inputClass = info.inputType and InputType.TYPE_MASK_CLASS
        return inputClass != InputType.TYPE_NULL
    }

    override fun onCreateInputView(): View {
        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(12))
            setBackgroundColor(Color.rgb(12, 18, 38))
        }

        val label = TextView(this).apply {
            text = "TV Remote Key Injector Active"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(185, 220, 255))
        }

        val switchBtn = TextView(this).apply {
            text = "Switch Keyboard"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(48, 132, 238))
                cornerRadius = 12f * d
            }
            setOnClickListener {
                val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        }

        val hideBtn = TextView(this).apply {
            text = "Hide"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(52, 62, 92))
                cornerRadius = 12f * d
            }
            setOnClickListener { requestHideSelf(0) }
        }

        bar.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
        bar.addView(switchBtn, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        bar.addView(hideBtn, LinearLayout.LayoutParams(-2, -2))
        return bar
    }
}
