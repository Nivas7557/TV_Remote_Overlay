package shree.tvremote

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class TvTestActivity : Activity() {

    private lateinit var logTv: TextView
    private lateinit var searchBox: EditText
    private var bridgeReceiver: BroadcastReceiver? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val d = resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun dpF(v: Float) = v * d

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(24))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(10, 16, 34), Color.rgb(5, 8, 18))
            )
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                v.setPadding(
                    dp(18),
                    dp(16) + insets.systemWindowInsetTop,
                    dp(18),
                    dp(16) + insets.systemWindowInsetBottom
                )
                insets
            }
        }

        root.addView(TextView(this).apply {
            text = "TV Focus Test Playground (Bridge Ready)"
            textSize = 19f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })

        logTv = TextView(this).apply {
            text = "Use the floating remote (D-Pad / Swipe / ⌨ QWERTY) to navigate cards or type below."
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 235, 255))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(20, 32, 64))
                cornerRadius = dpF(12f)
                setStroke(dp(1), Color.rgb(72, 180, 255))
            }
        }
        root.addView(logTv, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(10)
            bottomMargin = dp(10)
        })

        searchBox = EditText(this).apply {
            hint = "TV Search Box (Focus here & test ⌨ QWERTY)"
            setHintTextColor(Color.argb(160, 180, 210, 245))
            setTextColor(Color.WHITE)
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 38, 72))
                cornerRadius = dpF(10f)
                setStroke(dp(1), Color.argb(120, 130, 195, 255))
            }
        }
        root.addView(searchBox, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val vScroll = ScrollView(this)
        val rowsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        val sections = listOf(
            "Featured TV Channels" to listOf("Live News", "Sports HD", "Cinema 4K", "Kids Zone", "Music TV", "Documentary"),
            "Continue Watching" to listOf("Episode 1", "Episode 2", "Episode 3", "Episode 4", "Episode 5", "Episode 6"),
            "Apps & Settings" to listOf("Search", "Watchlist", "Audio Sync", "Display", "Network", "About TV")
        )

        sections.forEach { (title, items) ->
            rowsContainer.addView(TextView(this).apply {
                text = title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(180, 205, 245))
                setPadding(dp(4), dp(8), 0, dp(8))
            })

            val hScroll = HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
            }

            items.forEach { label ->
                row.addView(makeTvCard(label, dp(128), dp(76), dpF(14f), dp(2), dp(10)))
            }
            hScroll.addView(row)
            rowsContainer.addView(hScroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        }

        vScroll.addView(rowsContainer)
        root.addView(vScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        attachLocalBridgeReceiver()
    }

    override fun onDestroy() {
        super.onDestroy()
        bridgeReceiver?.let {
            try { unregisterReceiver(it) } catch (_: Exception) {}
        }
        bridgeReceiver = null
    }

    private fun attachLocalBridgeReceiver() {
        val rec = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                val code = intent?.getIntExtra(RemoteTransportManager.EXTRA_KEY_CODE, 0) ?: 0
                val longPress = intent?.getBooleanExtra(RemoteTransportManager.EXTRA_LONG_PRESS, false) ?: false
                val ch = intent?.getStringExtra(RemoteTransportManager.EXTRA_TEXT_CHAR)

                val focused = currentFocus
                if (!ch.isNullOrEmpty() && focused is EditText) {
                    when (ch) {
                        "\b" -> {
                            val start = focused.selectionStart
                            if (start > 0) focused.text.delete(start - 1, start)
                        }
                        "\n" -> {
                            logTv.text = "Search Submitted: ${focused.text}"
                        }
                        else -> {
                            focused.text.insert(focused.selectionStart.coerceAtLeast(0), ch)
                        }
                    }
                    return
                }
                if (code != 0) {
                    val now = SystemClock.uptimeMillis()
                    val flags = if (longPress) KeyEvent.FLAG_LONG_PRESS else 0
                    dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0, -1, 0, flags))
                    dispatchKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, code, 0, 0, -1, 0, 0))
                }
            }
        }
        bridgeReceiver = rec
        val filter = IntentFilter(RemoteTransportManager.ACTION_REMOTE_KEY).apply {
            addAction(RemoteTransportManager.LEGACY_ACTION_REMOTE_KEY)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(rec, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(rec, filter)
        }
    }

    private fun makeTvCard(
        label: String,
        w: Int,
        h: Int,
        radius: Float,
        strokeW: Int,
        marginEnd: Int
    ): TextView {
        fun styleCard(focused: Boolean) = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            if (focused) intArrayOf(Color.rgb(48, 128, 240), Color.rgb(26, 62, 145))
            else intArrayOf(Color.rgb(26, 38, 72), Color.rgb(16, 22, 46))
        ).apply {
            cornerRadius = radius
            setStroke(strokeW, if (focused) Color.WHITE else Color.argb(110, 120, 195, 255))
        }

        return TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            isFocusable = true
            isFocusableInTouchMode = false
            isClickable = true
            isLongClickable = true
            background = styleCard(false)

            onFocusChangeListener = View.OnFocusChangeListener { v, hasFocus ->
                v.background = styleCard(hasFocus)
                v.scaleX = if (hasFocus) 1.05f else 1.0f
                v.scaleY = if (hasFocus) 1.05f else 1.0f
                if (hasFocus) {
                    logTv.text = "Focused: $label"
                }
            }
            setOnClickListener {
                logTv.text = "OK Clicked: $label"
            }
            setOnLongClickListener {
                logTv.text = "Long-OK / Menu: $label"
                true
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(w, h).apply { rightMargin = marginEnd }
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        val keyName = KeyEvent.keyCodeToString(keyCode)
        logTv.text = "KeyEvent: $keyName (touchMode=${window.decorView.isInTouchMode})"
        return super.onKeyDown(keyCode, event)
    }
}
