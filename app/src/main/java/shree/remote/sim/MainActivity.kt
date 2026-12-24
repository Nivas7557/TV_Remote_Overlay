package shree.remote.sim

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var prefs: RemotePrefs
    private lateinit var overlayStatusTv: TextView
    private lateinit var accessStatusTv: TextView
    private lateinit var imeStatusTv: TextView
    private lateinit var simToggleTv: TextView
    private lateinit var modeValueTv: TextView
    private lateinit var focusRingTv: TextView
    private lateinit var targetAppTv: TextView
    private lateinit var launchTargetBtn: View

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = RemotePrefs(this)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
        buildGlossySettingsUi()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
    private fun dpF(v: Float): Float = v * resources.displayMetrics.density

    private fun buildGlossySettingsUi() {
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
            setPadding(dp(20), dp(20), dp(20), dp(28))
        }

        root.addView(TextView(this).apply {
            text = "TV Remote Simulator"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        root.addView(TextView(this).apply {
            text = "Floating D-Pad, Hardware Key Injector & Visual Focus Simulator for Android TV"
            textSize = 12f
            setTextColor(Color.rgb(155, 195, 245))
            setPadding(0, dp(4), 0, dp(16))
        })

        simToggleTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("MASTER SIMULATOR SWITCH", simToggleTv, "Also controllable from Notification Panel & Quick Tile") {
            prefs.isSimulatorEnabled = !prefs.isSimulatorEnabled
            refreshStatus()
        })

        overlayStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("1. DISPLAY OVER OTHER APPS", overlayStatusTv, "Required to float the glossy remote above your TV app") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        })

        accessStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("2. ACCESSIBILITY D-PAD ENGINE", accessStatusTv, "Required for focus navigation, visual focus ring, auto-scroll & Back") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })

        imeStatusTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard(
            "3. HARDWARE KEY INJECTOR (RECOMMENDED FOR TV APPS)",
            imeStatusTv,
            "Sends real D-Pad KeyEvents (Leanback & Compose TV). Falls back to A11y Focus Ring if off."
        ) {
            if (!RemoteInputMethodService.isImeEnabled(this)) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            } else {
                val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.showInputMethodPicker()
            }
        })

        targetAppTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(92, 215, 255)) }
        root.addView(makeGlossyCard("TARGET APP LOCK", targetAppTv, "Includes Mobile + Android TV Leanback apps, or All Apps") {
            showTargetAppPicker()
        })

        modeValueTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD; setTextColor(Color.rgb(185, 145, 255)) }
        root.addView(makeGlossyCard("SIMULATION MODE", modeValueTv, "Switch between tactile D-Pad keys or Swipe Gesture pad") {
            prefs.overlayMode = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) RemotePrefs.MODE_GESTURE else RemotePrefs.MODE_DPAD
            refreshStatus()
        })

        focusRingTv = TextView(this).apply { textSize = 13f; typeface = Typeface.DEFAULT_BOLD }
        root.addView(makeGlossyCard("VISUAL FOCUS RING (ACCESSIBILITY MODE)", focusRingTv, "Draws a glowing cyan highlight box around the active element") {
            prefs.showFocusRing = !prefs.showFocusRing
            refreshStatus()
        })

        val opacityValueTv = TextView(this).apply {
            text = "${prefs.overlayOpacity}%"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 245, 215))
        }
        val opacitySeek = SeekBar(this).apply {
            max = 65
            progress = (prefs.overlayOpacity - 35).coerceIn(0, 65)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val pct = 35 + p
                    opacityValueTv.text = "$pct%"
                    if (fromUser) prefs.overlayOpacity = pct
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        root.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
            addView(TextView(this@MainActivity).apply {
                text = "OVERLAY OPACITY (35% - 100%)"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 190, 230))
            })
            addView(opacityValueTv, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(6) })
            addView(opacitySeek, LinearLayout.LayoutParams(-1, -2))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        val testTv = TextView(this).apply {
            text = "Open Built-in TV Focus Playground"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(92, 245, 215))
        }
        root.addView(makeGlossyCard("TEST & VERIFY", testTv, "Verify D-Pad KeyEvents, Focus Ring, and Scrolling on TV cards") {
            startActivity(Intent(this, TvTestActivity::class.java))
        })

        val launchTv = TextView(this).apply {
            text = "Launch Selected Target App"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        launchTargetBtn = makeGlossyCard("QUICK LAUNCH", launchTv, "Open your locked Target TV App immediately") {
            launchSelectedTargetApp()
        }
        root.addView(launchTargetBtn)

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeGlossyCard(title: String, valueView: TextView, subtitle: String, onClick: () -> Unit): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(28, 42, 82), Color.rgb(16, 24, 52))
            ).apply {
                cornerRadius = dpF(18f)
                setStroke(dp(1), Color.argb(130, 120, 195, 255))
            }
            addView(TextView(this@MainActivity).apply {
                text = title
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.rgb(165, 190, 230))
            })
            addView(valueView, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4); bottomMargin = dp(4) })
            addView(TextView(this@MainActivity).apply {
                text = subtitle
                textSize = 11f
                setTextColor(Color.argb(180, 210, 225, 245))
            })
            setOnClickListener { onClick() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        }
    }

    private fun refreshStatus() {
        val canOverlay = Settings.canDrawOverlays(this)
        overlayStatusTv.text = if (canOverlay) "✓ Granted" else "Tap to Grant Overlay Permission"
        overlayStatusTv.setTextColor(if (canOverlay) Color.rgb(88, 245, 165) else Color.rgb(255, 130, 130))

        val accessEnabled = isAccessibilityEnabled()
        accessStatusTv.text = if (accessEnabled) "✓ Active" else "Tap to Enable TV Remote D-Pad Engine"
        accessStatusTv.setTextColor(if (accessEnabled) Color.rgb(88, 245, 165) else Color.rgb(255, 195, 95))

        val imeEnabled = RemoteInputMethodService.isImeEnabled(this)
        val imeSelected = RemoteInputMethodService.isImeSelected(this)
        when {
            imeSelected -> {
                imeStatusTv.text = "✓ Active (Sending Real D-Pad KeyEvents)"
                imeStatusTv.setTextColor(Color.rgb(88, 245, 165))
            }
            imeEnabled -> {
                imeStatusTv.text = "Enabled • Tap to Select as Active Key Injector"
                imeStatusTv.setTextColor(Color.rgb(92, 215, 255))
            }
            else -> {
                imeStatusTv.text = "Tap to Enable TV Remote Key Injector (Optional)"
                imeStatusTv.setTextColor(Color.rgb(255, 195, 95))
            }
        }

        val enabled = prefs.isSimulatorEnabled
        simToggleTv.text = if (enabled) "● ON (Overlay Active)" else "○ OFF (Paused)"
        simToggleTv.setTextColor(if (enabled) Color.rgb(88, 245, 165) else Color.rgb(255, 165, 110))

        modeValueTv.text = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) {
            "Glossy D-Pad Buttons (Up / Down / Left / Right / OK)"
        } else {
            "Glossy Gesture Trackpad (Swipe / Tap OK / Hold Menu)"
        }

        focusRingTv.text = if (prefs.showFocusRing) "● ON (Glowing Cyan Box)" else "○ OFF"
        focusRingTv.setTextColor(if (prefs.showFocusRing) Color.rgb(92, 235, 255) else Color.rgb(180, 195, 220))

        if (prefs.isGlobalTarget()) {
            targetAppTv.text = "All Apps (Global Mode — Always Available)"
            launchTargetBtn.visibility = View.GONE
        } else {
            val pkg = prefs.targetPackage
            val appLabel = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
            } catch (_: Exception) {
                pkg
            }
            targetAppTv.text = "$appLabel ($pkg)"
            launchTargetBtn.visibility = View.VISIBLE
        }
    }

    private fun isAccessibilityEnabled(): Boolean {
        val expected = "$packageName/${RemoteAccessibilityService::class.java.name}"
        val enabledServices = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabledServices.contains(expected)
    }

    private fun launchSelectedTargetApp() {
        val pkg = prefs.targetPackage
        if (prefs.isGlobalTarget()) return
        val launchIntent = packageManager.getLaunchIntentForPackage(pkg)
            ?: packageManager.getLeanbackLaunchIntentForPackage(pkg)
        if (launchIntent != null) {
            startActivity(launchIntent)
        }
    }

    private fun showTargetAppPicker() {
        val mobileApps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0
        )
        val tvApps = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER), 0
        )

        val merged = (mobileApps + tvApps)
            .map { it.loadLabel(packageManager).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        val allEntries = listOf("★ All Apps (Global Mode)" to RemotePrefs.TARGET_ALL) + merged
        var filtered = allEntries

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(8))
        }
        val searchInput = EditText(this).apply {
            hint = "Search TV or mobile app..."
            setSingleLine(true)
        }
        val listView = ListView(this)
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_list_item_1,
            filtered.map { if (it.second == RemotePrefs.TARGET_ALL) it.first else "${it.first}\n(${it.second})" }.toMutableList()
        )
        listView.adapter = adapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase() ?: ""
                filtered = if (q.isEmpty()) {
                    allEntries
                } else {
                    allEntries.filter {
                        it.first.lowercase().contains(q) || it.second.lowercase().contains(q)
                    }
                }
                adapter.clear()
                adapter.addAll(filtered.map {
                    if (it.second == RemotePrefs.TARGET_ALL) it.first else "${it.first}\n(${it.second})"
                })
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        container.addView(searchInput, LinearLayout.LayoutParams(-1, -2))
        container.addView(listView, LinearLayout.LayoutParams(-1, dp(340)))

        val dialog = AlertDialog.Builder(this)
            .setTitle("Select Target App for TV Remote")
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in filtered.indices) {
                prefs.targetPackage = filtered[position].second
                refreshStatus()
            }
            dialog.dismiss()
        }
        dialog.show()
    }
}
