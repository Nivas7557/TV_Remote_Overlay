package shree.tvremote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject

data class QuickShortcut(
    val id: String,
    val label: String,
    val shortBadge: String,
    val tvPackage: String,
    val mobilePackage: String,
    val color: Int
)

object QuickShortcuts {

    const val MAX_SHORTCUTS = 6

    val DEFAULT_SHORTCUTS: List<QuickShortcut> = listOf(
        QuickShortcut("netflix", "Netflix", "N", "com.netflix.ninja", "com.netflix.mediaclient", 0xFFE50914.toInt()),
        QuickShortcut("youtube", "YouTube", "YT", "com.google.android.youtube.tv", "com.google.android.youtube", 0xFFFF0033.toInt()),
        QuickShortcut("prime", "Prime", "P", "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", 0xFF00A8E1.toInt()),
        QuickShortcut("hotstar", "Hotstar", "H", "in.startv.hotstar", "in.startv.hotstar", 0xFF2563EB.toInt())
    )

    val PRESET_SHORTCUTS: List<QuickShortcut> = listOf(
        QuickShortcut("netflix", "Netflix", "N", "com.netflix.ninja", "com.netflix.mediaclient", 0xFFE50914.toInt()),
        QuickShortcut("youtube", "YouTube", "YT", "com.google.android.youtube.tv", "com.google.android.youtube", 0xFFFF0033.toInt()),
        QuickShortcut("prime", "Prime Video", "P", "com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", 0xFF00A8E1.toInt()),
        QuickShortcut("hotstar", "Hotstar", "H", "in.startv.hotstar", "in.startv.hotstar", 0xFF2563EB.toInt()),
        QuickShortcut("disney", "Disney+", "D+", "com.disney.disneyplus", "com.disney.disneyplus", 0xFF1D4ED8.toInt()),
        QuickShortcut("sonyliv", "SonyLIV", "SL", "com.sonyliv", "com.sonyliv", 0xFF8B5CF6.toInt()),
        QuickShortcut("zee5", "ZEE5", "Z5", "com.graymatrix.did", "com.graymatrix.did", 0xFFA855F7.toInt()),
        QuickShortcut("jiocinema", "JioCinema", "JC", "com.jio.media.ondemand", "com.jio.media.ondemand", 0xFFEC4899.toInt()),
        QuickShortcut("spotify", "Spotify", "SP", "com.spotify.tv.android", "com.spotify.music", 0xFF1DB954.toInt()),
        QuickShortcut("plex", "Plex", "PX", "com.plexapp.android", "com.plexapp.android", 0xFFE5A00D.toInt()),
        QuickShortcut("kodi", "Kodi", "KD", "org.xbmc.kodi", "org.xbmc.kodi", 0xFF17B2E7.toInt()),
        QuickShortcut("crunchyroll", "Crunchyroll", "CR", "com.crunchyroll.crunchyroid", "com.crunchyroll.crunchyroid", 0xFFF47521.toInt())
    )

    val COLOR_PALETTE: List<Pair<String, Int>> = listOf(
        "Red" to 0xFFE50914.toInt(),
        "Blue" to 0xFF00A8E1.toInt(),
        "Indigo" to 0xFF2563EB.toInt(),
        "Emerald" to 0xFF1DB954.toInt(),
        "Violet" to 0xFF8B5CF6.toInt(),
        "Pink" to 0xFFEC4899.toInt(),
        "Amber" to 0xFFF59E0B.toInt(),
        "Cyan" to 0xFF06B6D4.toInt()
    )

    fun toJson(list: List<QuickShortcut>): String {
        val arr = JSONArray()
        list.take(MAX_SHORTCUTS).forEach { s ->
            arr.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("label", s.label)
                    put("badge", s.shortBadge)
                    put("tvPkg", s.tvPackage)
                    put("mobPkg", s.mobilePackage)
                    put("color", s.color)
                }
            )
        }
        return arr.toString()
    }

    fun fromJson(raw: String?): List<QuickShortcut> {
        if (raw.isNullOrBlank()) return DEFAULT_SHORTCUTS
        return try {
            val arr = JSONArray(raw)
            val result = mutableListOf<QuickShortcut>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val label = o.optString("label").trim()
                val tvPkg = o.optString("tvPkg").trim()
                if (label.isEmpty() || tvPkg.isEmpty()) continue
                result.add(
                    QuickShortcut(
                        id = o.optString("id").ifBlank { "custom_$i" },
                        label = label,
                        shortBadge = o.optString("badge").ifBlank { deriveBadge(label) },
                        tvPackage = tvPkg,
                        mobilePackage = o.optString("mobPkg").ifBlank { tvPkg },
                        color = o.optInt("color", 0xFF38BDF8.toInt())
                    )
                )
            }
            if (result.isEmpty()) DEFAULT_SHORTCUTS else result.take(MAX_SHORTCUTS)
        } catch (_: Exception) {
            DEFAULT_SHORTCUTS
        }
    }

    fun deriveBadge(label: String): String {
        val words = label.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> "?"
            words.size >= 2 -> "${words[0][0]}${words[1][0]}".uppercase()
            words[0].length <= 2 -> words[0].uppercase()
            else -> words[0].take(2).uppercase()
        }
    }

    fun resolveLaunchIntent(ctx: Context, shortcut: QuickShortcut): Intent? {
        val pm = ctx.packageManager
        val candidates = listOf(shortcut.tvPackage, shortcut.mobilePackage).distinct().filter { it.isNotBlank() }
        for (pkg in candidates) {
            val leanback = pm.getLeanbackLaunchIntentForPackage(pkg)
            if (leanback != null) return leanback
            val standard = pm.getLaunchIntentForPackage(pkg)
            if (standard != null) return standard
        }
        return null
    }

    fun launch(ctx: Context, prefs: RemotePrefs, shortcut: QuickShortcut, showToast: Boolean = true) {
        val msg = when (prefs.engineMode) {
            RemotePrefs.ENGINE_WIFI -> {
                if (prefs.wifiHost.isBlank()) {
                    "Set TV IP in Wi-Fi TV tab to launch ${shortcut.label}"
                } else {
                    RemoteTransportManager.sendWifiLaunchApp(prefs, shortcut.tvPackage, shortcut.label)
                    "Launching ${shortcut.label} on TV..."
                }
            }
            RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                "BT HID sends keys only — switch to Wi-Fi TV to launch ${shortcut.label} on TV"
            }
            else -> {
                RemoteTransportManager.sendBroadcastLaunchApp(ctx, prefs.targetPackage, shortcut.tvPackage, shortcut.label)
                val launchIntent = resolveLaunchIntent(ctx, shortcut)
                if (launchIntent != null) {
                    try {
                        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        ctx.startActivity(launchIntent)
                        "Opening ${shortcut.label}..."
                    } catch (_: Exception) {
                        "Sent launch signal: ${shortcut.label}"
                    }
                } else {
                    "Sent ${shortcut.label} (${shortcut.tvPackage}) signal"
                }
            }
        }
        if (showToast) {
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }
    }

    fun showEditorDialog(
        activity: Activity,
        prefs: RemotePrefs,
        editingIndex: Int?,
        onSaved: () -> Unit
    ) {
        val current = prefs.quickShortcuts.toMutableList()
        val existing = if (editingIndex != null && editingIndex in current.indices) current[editingIndex] else null
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(10), dp(18), dp(6))
        }

        val labelInput = EditText(activity).apply {
            hint = "Display name (e.g., Netflix)"
            setText(existing?.label.orEmpty())
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val tvPkgInput = EditText(activity).apply {
            hint = "TV package (e.g., com.netflix.ninja)"
            setText(existing?.tvPackage.orEmpty())
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val mobPkgInput = EditText(activity).apply {
            hint = "Phone fallback package (optional)"
            setText(existing?.mobilePackage?.takeIf { it != existing.tvPackage }.orEmpty())
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }

        var selectedColor = existing?.color ?: COLOR_PALETTE[0].second
        var selectedBadge = existing?.shortBadge ?: ""

        val colorPreviewRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val swatchViews = mutableListOf<TextView>()
        fun refreshSwatches() {
            swatchViews.forEachIndexed { idx, tv ->
                val col = COLOR_PALETTE[idx].second
                val selected = col == selectedColor
                tv.background = GradientDrawable().apply {
                    setColor(col)
                    cornerRadius = dp(12).toFloat()
                    if (selected) setStroke(dp(3), Color.WHITE)
                    else setStroke(dp(1), Color.argb(90, 255, 255, 255))
                }
                tv.text = if (selected) "✓" else ""
            }
        }
        COLOR_PALETTE.forEach { (_, col) ->
            val swatch = TextView(activity).apply {
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                textSize = 11f
                setOnClickListener {
                    selectedColor = col
                    refreshSwatches()
                }
            }
            swatchViews.add(swatch)
            colorPreviewRow.addView(swatch, LinearLayout.LayoutParams(dp(28), dp(28)).apply { rightMargin = dp(6) })
        }
        refreshSwatches()

        val quickPickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4), 0, dp(8))
        }
        val presetBtn = TextView(activity).apply {
            text = "Streaming Presets"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(42, 62, 118))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                val names = PRESET_SHORTCUTS.map { "${it.label} (${it.tvPackage})" }.toTypedArray()
                AlertDialog.Builder(activity)
                    .setTitle("Pick Streaming App")
                    .setItems(names) { _, which ->
                        val p = PRESET_SHORTCUTS[which]
                        labelInput.setText(p.label)
                        tvPkgInput.setText(p.tvPackage)
                        mobPkgInput.setText(if (p.mobilePackage != p.tvPackage) p.mobilePackage else "")
                        selectedColor = p.color
                        selectedBadge = p.shortBadge
                        refreshSwatches()
                    }
                    .show()
            }
        }
        val installedBtn = TextView(activity).apply {
            text = "Pick Installed App"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(24, 96, 98))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                showInstalledAppPicker(activity) { appLabel, pkgName ->
                    labelInput.setText(appLabel)
                    tvPkgInput.setText(pkgName)
                    mobPkgInput.setText("")
                    selectedBadge = deriveBadge(appLabel)
                }
            }
        }
        quickPickRow.addView(presetBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        quickPickRow.addView(installedBtn, LinearLayout.LayoutParams(0, -2, 1f))

        root.addView(quickPickRow)
        root.addView(labelInput)
        root.addView(tvPkgInput)
        root.addView(mobPkgInput)
        root.addView(TextView(activity).apply {
            text = "Brand Color"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, 0)
        })
        root.addView(colorPreviewRow)

        val scroll = ScrollView(activity).apply { addView(root) }
        val builder = AlertDialog.Builder(activity)
            .setTitle(if (existing != null) "Edit Shortcut: ${existing.label}" else "Add App Shortcut")
            .setView(scroll)
            .setPositiveButton("Save") { _, _ ->
                val label = labelInput.text.toString().trim()
                val tvPkg = tvPkgInput.text.toString().trim()
                val mobPkg = mobPkgInput.text.toString().trim().ifEmpty { tvPkg }
                if (label.isEmpty() || tvPkg.isEmpty()) {
                    Toast.makeText(activity, "Enter both name and package", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val updated = QuickShortcut(
                    id = existing?.id ?: "sc_${System.currentTimeMillis()}",
                    label = label.take(14),
                    shortBadge = selectedBadge.ifBlank { deriveBadge(label) }.take(2),
                    tvPackage = tvPkg,
                    mobilePackage = mobPkg,
                    color = selectedColor
                )
                if (editingIndex != null && editingIndex in current.indices) {
                    current[editingIndex] = updated
                } else if (current.size < MAX_SHORTCUTS) {
                    current.add(updated)
                }
                prefs.quickShortcuts = current
                onSaved()
            }
            .setNegativeButton("Cancel", null)

        if (existing != null && current.size > 1) {
            builder.setNeutralButton("Remove") { _, _ ->
                if (editingIndex != null && editingIndex in current.indices) {
                    current.removeAt(editingIndex)
                    prefs.quickShortcuts = current
                    onSaved()
                }
            }
        }
        builder.show()
    }

    fun showManageShortcutsDialog(activity: Activity, prefs: RemotePrefs, onChanged: () -> Unit) {
        val current = prefs.quickShortcuts
        val items = mutableListOf<String>()
        current.forEach { items.add("${it.label}  —  ${it.tvPackage}") }
        if (current.size < MAX_SHORTCUTS) items.add("+ Add New Shortcut")
        items.add("↺ Reset to Default Apps")

        AlertDialog.Builder(activity)
            .setTitle("Quick Launch TV Apps")
            .setItems(items.toTypedArray()) { _, which ->
                when {
                    which < current.size -> showEditorDialog(activity, prefs, which, onChanged)
                    current.size < MAX_SHORTCUTS && which == current.size -> showEditorDialog(activity, prefs, null, onChanged)
                    else -> {
                        prefs.quickShortcuts = DEFAULT_SHORTCUTS
                        onChanged()
                        Toast.makeText(activity, "Shortcuts reset to Netflix, YouTube, Prime, Hotstar", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showInstalledAppPicker(activity: Activity, onPicked: (String, String) -> Unit) {
        val pm = activity.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = try {
            pm.queryIntentActivities(intent, 0)
                .map { ri ->
                    val pkg = ri.activityInfo.packageName
                    val label = ri.loadLabel(pm).toString().ifBlank { pkg }
                    label to pkg
                }
                .distinctBy { it.second }
                .sortedBy { it.first.lowercase() }
        } catch (_: Exception) {
            emptyList()
        }
        if (apps.isEmpty()) {
            Toast.makeText(activity, "No launchable apps found", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = apps.map { "${it.first}\n${it.second}" }
        val adapter = ArrayAdapter(activity, android.R.layout.simple_list_item_1, labels)
        AlertDialog.Builder(activity)
            .setTitle("Select App to Map")
            .setAdapter(adapter) { _, which ->
                val (label, pkg) = apps[which]
                onPicked(label, pkg)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    fun formatCompactBadge(text: String, maxLen: Int = 2): String {
        val cleaned = text.trim()
        return if (cleaned.length <= maxLen) cleaned else cleaned.take(maxLen)
    }

    fun displayPillText(shortcut: QuickShortcut): String {
        return if (shortcut.label.length <= 8) shortcut.label else shortcut.shortBadge
    }

    fun makeShortcutDrawable(color: Int, cornerPx: Float, strokePx: Int): GradientDrawable {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Color.argb(95, r, g, b),
                Color.argb(46, r, g, b)
            )
        ).apply {
            cornerRadius = cornerPx
            setStroke(strokePx, Color.argb(195, r, g, b))
        }
    }
}
