package shree.tvremote

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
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
        QuickShortcut("aha", "Aha", "AH", "ahaflix.tv", "ahaflix.tv", 0xFFFF6B00.toInt()),
        QuickShortcut("sunnxt", "Sun NXT", "SN", "com.suntv.sunnxt", "com.suntv.sunnxt", 0xFFF97316.toInt()),
        QuickShortcut("jiotv", "JioTV", "JT", "com.jio.jioplay.tv", "com.jio.jioplay.tv", 0xFF0EA5E9.toInt()),
        QuickShortcut("airtel", "Xstream", "AX", "tv.accedo.airtel.wynk", "tv.accedo.airtel.wynk", 0xFFEF4444.toInt()),
        QuickShortcut("appletv", "Apple TV", "TV", "com.apple.atve.androidtv.appletv", "com.apple.atve.androidtv.appletv", 0xFF475569.toInt()),
        QuickShortcut("spotify", "Spotify", "SP", "com.spotify.tv.android", "com.spotify.music", 0xFF1DB954.toInt()),
        QuickShortcut("smarttube", "SmartTube", "ST", "com.teamsmart.videomanager.tv", "com.teamsmart.videomanager.tv", 0xFFDC2626.toInt()),
        QuickShortcut("mxplayer", "MX Player", "MX", "com.mxtech.videoplayer.television", "com.mxtech.videoplayer.ad", 0xFF2563EB.toInt()),
        QuickShortcut("vlc", "VLC", "VL", "org.videolan.vlc", "org.videolan.vlc", 0xFFF59E0B.toInt()),
        QuickShortcut("plex", "Plex", "PX", "com.plexapp.android", "com.plexapp.android", 0xFFE5A00D.toInt()),
        QuickShortcut("kodi", "Kodi", "KD", "org.xbmc.kodi", "org.xbmc.kodi", 0xFF17B2E7.toInt()),
        QuickShortcut("crunchyroll", "Crunchyroll", "CR", "com.crunchyroll.crunchyroid", "com.crunchyroll.crunchyroid", 0xFFF47521.toInt()),
        QuickShortcut("discovery", "Discovery+", "DP", "com.discoveryplus.tv.android", "com.discoveryplus.mobile.android", 0xFF06B6D4.toInt()),
        QuickShortcut("fancode", "FanCode", "FC", "com.dream11sports.fancode", "com.dream11sports.fancode", 0xFFEA580C.toInt()),
        QuickShortcut("tvbro", "TV Bro", "TB", "com.phlox.tvwebbrowser", "com.phlox.tvwebbrowser", 0xFF0D9488.toInt()),
        QuickShortcut("playstore", "Play Store", "PS", "com.android.vending", "com.android.vending", 0xFF10B981.toInt())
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
        if (raw == null) return DEFAULT_SHORTCUTS
        if (raw.isBlank()) return emptyList()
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
            result.take(MAX_SHORTCUTS)
        } catch (_: Exception) {
            emptyList()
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
        val msg = when {
            AndroidTvRemoteV2.isConnected() -> {
                RemoteTransportManager.sendWifiLaunchApp(prefs, shortcut.tvPackage, shortcut.label)
                "Opening ${shortcut.label} on TV..."
            }
            prefs.engineMode == RemotePrefs.ENGINE_WIFI -> {
                if (prefs.wifiHost.isBlank()) {
                    "Set TV IP in Wi-Fi TV tab to launch ${shortcut.label}"
                } else {
                    RemoteTransportManager.sendWifiLaunchApp(prefs, shortcut.tvPackage, shortcut.label)
                    "Opening ${shortcut.label} on TV..."
                }
            }
            prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                if (RemoteTransportManager.isWifiConnected()) {
                    RemoteTransportManager.sendWifiLaunchApp(prefs, shortcut.tvPackage, shortcut.label)
                    "Opening ${shortcut.label} on TV..."
                } else {
                    "BT HID sends keys only — connect Wi-Fi TV to launch ${shortcut.label} on TV"
                }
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
        val wifiConnected = RemoteTransportManager.isWifiConnected()
        val isNativeAtv = AndroidTvRemoteV2.isConnected() || (wifiConnected && RemoteTransportManager.isNativeAtvPort(prefs.wifiPort))
        val modeNote = TextView(activity).apply {
            text = when {
                isNativeAtv -> "Android TV Native connected: Pick from TV Presets below or enter an app name. Opens directly on TV!"
                wifiConnected -> "Wi-Fi TV connected: tap 'Pick TV App' to load apps directly from ${RemoteTransportManager.connectedTvName.ifBlank { "your TV" }}."
                prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID ->
                    "Note: Bluetooth HID sends keys only. Pick from TV Presets or switch to Wi-Fi TV mode to launch apps."
                else -> "Pick a TV Preset for smart TVs, or pick a Phone App for local testing."
            }
            textSize = 10.5f
            setTextColor(if (wifiConnected) Color.rgb(110, 231, 183) else Color.rgb(255, 204, 128))
            setPadding(0, 0, 0, dp(8))
        }

        val quickPickRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(2), 0, dp(8))
        }
        val presetBtn = TextView(activity).apply {
            text = "TV Presets"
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
                showSearchablePresetPicker(activity, if (isNativeAtv) "Android TV Apps (Native)" else "TV Streaming Presets") { p ->
                    labelInput.setText(p.label)
                    tvPkgInput.setText(p.tvPackage)
                    mobPkgInput.setText(if (p.mobilePackage != p.tvPackage) p.mobilePackage else "")
                    selectedColor = p.color
                    selectedBadge = p.shortBadge
                    refreshSwatches()
                }
            }
        }
        val installedBtn = TextView(activity).apply {
            text = when {
                isNativeAtv -> "Pick TV App"
                wifiConnected -> "Bridge TV Apps"
                else -> "Phone App"
            }
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(if (wifiConnected) Color.rgb(16, 130, 108) else Color.rgb(48, 72, 92))
                cornerRadius = dp(10).toFloat()
            }
            setOnClickListener {
                if (wifiConnected) {
                    showRemoteTvAppPicker(activity, prefs) { appLabel, pkgName ->
                        labelInput.setText(appLabel)
                        tvPkgInput.setText(pkgName)
                        mobPkgInput.setText("")
                        selectedBadge = deriveBadge(appLabel)
                        PRESET_SHORTCUTS.firstOrNull { it.tvPackage.equals(pkgName, ignoreCase = true) || it.label.equals(appLabel, ignoreCase = true) }?.let { matched ->
                            selectedColor = matched.color
                            refreshSwatches()
                        }
                    }
                } else {
                    showInstalledAppPicker(activity) { appLabel, pkgName ->
                        labelInput.setText(appLabel)
                        tvPkgInput.setText(pkgName)
                        mobPkgInput.setText("")
                        selectedBadge = deriveBadge(appLabel)
                    }
                }
            }
        }
        quickPickRow.addView(presetBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(8) })
        quickPickRow.addView(installedBtn, LinearLayout.LayoutParams(0, -2, 1f))

        root.addView(modeNote)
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

        if (existing != null) {
            builder.setNeutralButton("Delete") { _, _ ->
                if (editingIndex != null && editingIndex in current.indices) {
                    current.removeAt(editingIndex)
                    prefs.quickShortcuts = current
                    onSaved()
                    Toast.makeText(activity, "Removed ${existing.label}", Toast.LENGTH_SHORT).show()
                }
            }
        }
        builder.show()
    }

    fun showManageShortcutsDialog(activity: Activity, prefs: RemotePrefs, onChanged: () -> Unit) {
        val current = prefs.quickShortcuts
        val items = mutableListOf<String>()
        current.forEach { items.add("✎  ${it.label}  —  ${it.tvPackage}") }
        if (current.size < MAX_SHORTCUTS) items.add("+  Add App Shortcut")
        if (current.isNotEmpty()) items.add("✕  Clear All Shortcuts")
        items.add("↺  Load Starter Apps (Optional)")

        AlertDialog.Builder(activity)
            .setTitle("Quick Apps (Tap to Edit / Delete)")
            .setItems(items.toTypedArray()) { _, which ->
                var cursor = current.size
                when {
                    which < current.size -> showEditorDialog(activity, prefs, which, onChanged)
                    current.size < MAX_SHORTCUTS && which == cursor -> showEditorDialog(activity, prefs, null, onChanged)
                    current.isNotEmpty() && which == (if (current.size < MAX_SHORTCUTS) cursor + 1 else cursor) -> {
                        prefs.quickShortcuts = emptyList()
                        onChanged()
                        Toast.makeText(activity, "All Quick Apps cleared", Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        prefs.quickShortcuts = DEFAULT_SHORTCUTS
                        onChanged()
                        Toast.makeText(activity, "Loaded starter apps (edit or delete anytime)", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showSearchablePresetPicker(activity: Activity, title: String = "TV Streaming Presets", onPicked: (QuickShortcut) -> Unit) {
        val entries = PRESET_SHORTCUTS.map { "${it.label}\n${it.tvPackage}" to it } + listOf(
            "+ Custom TV App / URL\nEnter any package name or deep link" to QuickShortcut(
                id = "custom_${System.currentTimeMillis()}",
                label = "",
                shortBadge = "",
                tvPackage = "",
                mobilePackage = "",
                color = COLOR_PALETTE[1].second
            )
        )
        showSearchableListDialog(activity, title, entries) { onPicked(it) }
    }

    private fun showRemoteTvAppPicker(activity: Activity, prefs: RemotePrefs, onPicked: (String, String) -> Unit) {
        val isNativeAtv = AndroidTvRemoteV2.isConnected() || RemoteTransportManager.isNativeAtvPort(prefs.wifiPort)
        if (isNativeAtv) {
            // Android TV Native (port 6466) doesn't expose OS package manager list over network.
            // Immediately show the 24+ curated Android TV apps with search!
            showSearchablePresetPicker(activity, "Android TV Apps (Native)") { p ->
                onPicked(p.label, p.tvPackage)
            }
            return
        }

        val tvLabel = RemoteTransportManager.connectedTvName.ifBlank { "TV" }
        val cached = RemoteTransportManager.tvInstalledApps
        if (cached.isNotEmpty()) {
            val entries = cached.map { "${it.first}\n${it.second}" to it }
            showSearchableListDialog(activity, "TV Apps ($tvLabel)", entries) { (label, pkg) ->
                onPicked(label, pkg)
            }
            return
        }

        val waitDialog = AlertDialog.Builder(activity)
            .setTitle("Loading TV Apps...")
            .setMessage("Requesting installed apps from $tvLabel over Wi-Fi.\n\nIf this stays empty, update TvRemoteBridge.kt on your TV app.")
            .setNegativeButton("Use Presets") { _, _ ->
                showSearchablePresetPicker(activity, "TV Streaming Presets") { p -> onPicked(p.label, p.tvPackage) }
            }
            .setNeutralButton("Cancel", null)
            .create()

        var listener: ((List<Pair<String, String>>) -> Unit)? = null
        val handler = Handler(Looper.getMainLooper())
        val timeoutRunnable = Runnable {
            if (waitDialog.isShowing) {
                waitDialog.dismiss()
                Toast.makeText(activity, "TV Bridge timeout — showing TV app presets", Toast.LENGTH_SHORT).show()
                showSearchablePresetPicker(activity, "TV Streaming Presets") { p -> onPicked(p.label, p.tvPackage) }
            }
        }
        listener = { apps ->
            handler.removeCallbacks(timeoutRunnable)
            listener?.let { RemoteTransportManager.removeTvAppsListener(it) }
            if (waitDialog.isShowing) waitDialog.dismiss()
            if (apps.isEmpty()) {
                showSearchablePresetPicker(activity, "TV Streaming Presets") { p -> onPicked(p.label, p.tvPackage) }
            } else {
                val entries = apps.map { "${it.first}\n${it.second}" to it }
                showSearchableListDialog(activity, "TV Apps ($tvLabel)", entries) { (label, pkg) ->
                    onPicked(label, pkg)
                }
            }
        }
        waitDialog.setOnDismissListener {
            handler.removeCallbacks(timeoutRunnable)
            listener?.let { RemoteTransportManager.removeTvAppsListener(it) }
        }
        handler.postDelayed(timeoutRunnable, 2500L)
        RemoteTransportManager.addTvAppsListener(listener)
        waitDialog.show()
        RemoteTransportManager.requestWifiAppList(prefs)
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
        val entries = apps.map { "${it.first}\n${it.second}" to it }
        showSearchableListDialog(activity, "Phone Apps (Local / Fallback)", entries) { (label, pkg) ->
            onPicked(label, pkg)
        }
    }

    private fun <T> showSearchableListDialog(
        activity: Activity,
        title: String,
        allEntries: List<Pair<String, T>>,
        onPicked: (T) -> Unit
    ) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        var filtered = allEntries

        val container = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(4))
        }
        val searchInput = EditText(activity).apply {
            hint = "Search app name or package..."
            setSingleLine(true)
        }
        val listView = ListView(activity)
        val adapter = ArrayAdapter(
            activity,
            android.R.layout.simple_list_item_1,
            filtered.map { it.first }.toMutableList()
        )
        listView.adapter = adapter

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val q = s?.toString()?.trim()?.lowercase().orEmpty()
                filtered = if (q.isEmpty()) allEntries else allEntries.filter { it.first.lowercase().contains(q) }
                adapter.clear()
                adapter.addAll(filtered.map { it.first })
                adapter.notifyDataSetChanged()
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        container.addView(searchInput, LinearLayout.LayoutParams(-1, -2))
        container.addView(listView, LinearLayout.LayoutParams(-1, dp(340)))

        val dialog = AlertDialog.Builder(activity)
            .setTitle(title)
            .setView(container)
            .setNegativeButton("Cancel", null)
            .create()

        listView.setOnItemClickListener { _, _, position, _ ->
            if (position in filtered.indices) {
                onPicked(filtered[position].second)
            }
            dialog.dismiss()
        }
        dialog.show()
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
