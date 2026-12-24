package shree.remote.sim

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class HandheldRemoteActivity : Activity() {

    private lateinit var prefs: RemotePrefs
    private lateinit var statusTv: TextView
    private var showQwerty = false
    private lateinit var qwertyContainer: LinearLayout
    private lateinit var qwertyToggleBtn: TextView

    private val statusListener: () -> Unit = { updateStatusBanner() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)
        buildUi()
    }

    override fun onResume() {
        super.onResume()
        RemoteTransportManager.addStatusListener(statusListener)
        updateStatusBanner()
    }

    override fun onPause() {
        super.onPause()
        RemoteTransportManager.removeStatusListener(statusListener)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(12, 18, 38), Color.rgb(6, 10, 22))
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
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headerRow.addView(TextView(this).apply {
            text = "‹ Back"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(155, 205, 255))
            setPadding(dp(8), dp(8), dp(12), dp(8))
            setOnClickListener { finish() }
        })
        headerRow.addView(TextView(this).apply {
            text = "Handheld TV Remote"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        qwertyToggleBtn = TextView(this).apply {
            text = "⌨ QWERTY"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(42, 96, 195))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.rgb(120, 205, 255))
            }
            setOnClickListener {
                showQwerty = !showQwerty
                qwertyContainer.visibility = if (showQwerty) View.VISIBLE else View.GONE
                text = if (showQwerty) "▾ Hide Keys" else "⌨ QWERTY"
            }
        }
        headerRow.addView(qwertyToggleBtn)
        root.addView(headerRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        statusTv = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(22, 34, 68))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.rgb(80, 175, 255))
            }
        }
        root.addView(statusTv, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        // Large D-Pad
        val dpadBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
        }
        val keySize = dp(74)
        val gap = dp(10)

        dpadBox.addView(makeBigKey("▲", false) { sendKey(it, KeyEvent.KEYCODE_DPAD_UP) },
            LinearLayout.LayoutParams(keySize, keySize).apply { bottomMargin = gap })

        val midRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val okBtn = makeBigKey("OK", true) { sendKey(it, KeyEvent.KEYCODE_DPAD_CENTER) }.apply {
            setOnLongClickListener {
                sendKey(it, KeyEvent.KEYCODE_DPAD_CENTER, longPress = true)
                true
            }
        }
        midRow.addView(makeBigKey("◀", false) { sendKey(it, KeyEvent.KEYCODE_DPAD_LEFT) },
            LinearLayout.LayoutParams(keySize, keySize).apply { rightMargin = gap })
        midRow.addView(okBtn, LinearLayout.LayoutParams(keySize, keySize).apply { rightMargin = gap })
        midRow.addView(makeBigKey("▶", false) { sendKey(it, KeyEvent.KEYCODE_DPAD_RIGHT) },
            LinearLayout.LayoutParams(keySize, keySize))
        dpadBox.addView(midRow)

        dpadBox.addView(makeBigKey("▼", false) { sendKey(it, KeyEvent.KEYCODE_DPAD_DOWN) },
            LinearLayout.LayoutParams(keySize, keySize).apply { topMargin = gap })
        root.addView(dpadBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(20) })

        // Utility Row
        val utilRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val utilW = dp(72)
        val utilH = dp(48)
        val uGap = dp(8)
        utilRow.addView(makeBigKey("‹ Back", false, 12f) { sendKey(it, KeyEvent.KEYCODE_BACK) },
            LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = uGap })
        utilRow.addView(makeBigKey("⌂ Home", false, 12f) { sendKey(it, KeyEvent.KEYCODE_HOME) },
            LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = uGap })
        utilRow.addView(makeBigKey("☰ Menu", false, 12f) { sendKey(it, KeyEvent.KEYCODE_MENU) },
            LinearLayout.LayoutParams(utilW, utilH).apply { rightMargin = uGap })
        utilRow.addView(makeBigKey("⏯ Play", false, 12f) { sendKey(it, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) },
            LinearLayout.LayoutParams(utilW, utilH))
        root.addView(utilRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(18) })

        // Expandable QWERTY + Numbers
        qwertyContainer = buildQwertySection().apply { visibility = View.GONE }
        root.addView(qwertyContainer, LinearLayout.LayoutParams(-1, -2))

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun buildQwertySection(): LinearLayout {
        val dm = resources.displayMetrics
        val keyGap = dp(3)
        val availW = (dm.widthPixels - dp(40)).coerceAtMost(dp(460))
        val keyW = ((availW - keyGap * 9) / 10).coerceIn(dp(26), dp(42))
        val keyH = dp(40)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(12), dp(8), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.rgb(18, 28, 56))
                cornerRadius = dpF(16f)
                setStroke(dp(1), Color.argb(120, 120, 195, 255))
            }
        }

        val rows = listOf(
            listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0"),
            listOf("Q", "W", "E", "R", "T", "Y", "U", "I", "O", "P"),
            listOf("A", "S", "D", "F", "G", "H", "J", "K", "L"),
            listOf("Z", "X", "C", "V", "B", "N", "M", "⌫")
        )
        rows.forEach { keys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            keys.forEachIndexed { idx, label ->
                val isDel = label == "⌫"
                val w = if (isDel) (keyW * 1.45f).toInt() else keyW
                val btn = makeBigKey(label, isDel, 12f) { v ->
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
        bottomRow.addView(makeBigKey("SPACE", false, 11f) { sendText(it, " ") },
            LinearLayout.LayoutParams((keyW * 4.5f).toInt(), keyH).apply { rightMargin = keyGap })
        bottomRow.addView(makeBigKey("SEARCH / ↵", true, 11f) { sendText(it, "\n") },
            LinearLayout.LayoutParams((keyW * 3.5f).toInt(), keyH))
        box.addView(bottomRow)
        return box
    }

    private fun makeBigKey(label: String, primary: Boolean, sizeSp: Float = 18f, onClick: (View) -> Unit): TextView =
        TextView(this).apply {
            text = label
            textSize = sizeSp
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (primary) intArrayOf(Color.rgb(58, 152, 255), Color.rgb(32, 96, 218))
                else intArrayOf(Color.rgb(38, 54, 98), Color.rgb(20, 30, 62))
            ).apply {
                cornerRadius = dpF(14f)
                setStroke(dp(1), if (primary) Color.WHITE else Color.argb(135, 160, 210, 255))
            }
            setOnClickListener { onClick(it) }
        }

    private fun sendKey(view: View, keyCode: Int, longPress: Boolean = false) {
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCommand(prefs, keyCode, longPress)
            RemotePrefs.ENGINE_BLUETOOTH -> RemoteTransportManager.sendBluetoothCommand(this, prefs, keyCode, longPress)
            else -> RemoteTransportManager.sendBroadcastCommand(this, prefs.targetPackage, keyCode, "KEY", longPress)
        }
    }

    private fun sendText(view: View, ch: String) {
        if (prefs.hapticFeedback) view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        val keyCode = RemoteTransportManager.charToKeyCode(ch)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_WIFI -> RemoteTransportManager.sendWifiCommand(prefs, keyCode, false, ch)
            RemotePrefs.ENGINE_BLUETOOTH -> RemoteTransportManager.sendBluetoothCommand(this, prefs, keyCode, false, ch)
            else -> RemoteTransportManager.sendBroadcastCommand(this, prefs.targetPackage, keyCode, "TEXT", false, ch)
        }
    }

    private fun updateStatusBanner() {
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_WIFI -> {
                statusTv.text = "Wi-Fi TV Mode • ${RemoteTransportManager.wifiStatus}"
                statusTv.setTextColor(if (RemoteTransportManager.isWifiConnected()) Color.rgb(88, 245, 165) else Color.rgb(255, 195, 95))
            }
            RemotePrefs.ENGINE_BLUETOOTH -> {
                statusTv.text = "Bluetooth TV Mode • ${RemoteTransportManager.btStatus}"
                statusTv.setTextColor(if (RemoteTransportManager.isBtConnected()) Color.rgb(88, 245, 165) else Color.rgb(255, 195, 95))
            }
            else -> {
                statusTv.text = "Local Broadcast Mode • Target: ${if (prefs.isGlobalTarget()) "All Apps" else prefs.targetPackage}"
                statusTv.setTextColor(Color.rgb(92, 225, 255))
            }
        }
    }
}
