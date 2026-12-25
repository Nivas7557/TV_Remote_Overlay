package shree.tvremote

import android.content.Context
import android.content.Intent

class RemotePrefs(private val ctx: Context) {

    companion object {
        private const val PREF_NAME = "tv_remote_sim_prefs"
        const val MODE_DPAD = "dpad"
        const val MODE_GESTURE = "gesture"
        const val MODE_CURSOR = "cursor"

        // Clean 3-mode architecture
        const val ENGINE_BROADCAST = "broadcast"      // Mode 1: Mobile Test (Local Broadcast)
        const val ENGINE_UNIVERSAL_HID = "hid"        // Mode 2: Universal TV (Bluetooth HID, API 28+)
        const val ENGINE_WIFI = "wifi"                // Mode 3: Wi-Fi TV (Manual IP:Port:PIN)

        const val TARGET_ALL = "*"
        const val DEFAULT_WIFI_PORT = 7079

        const val ACTION_STATE_CHANGED = "shree.tvremote.ACTION_STATE_CHANGED"
        const val ACTION_OPACITY_CHANGED = "shree.tvremote.ACTION_OPACITY_CHANGED"
    }

    private val prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    var isSimulatorEnabled: Boolean
        get() = prefs.getBoolean("sim_enabled", true)
        set(value) {
            prefs.edit().putBoolean("sim_enabled", value).apply()
            notifyStateChanged()
        }

    var engineMode: String
        get() {
            val saved = prefs.getString("engine_mode", ENGINE_BROADCAST) ?: ENGINE_BROADCAST
            return when (saved) {
                ENGINE_BROADCAST, ENGINE_UNIVERSAL_HID, ENGINE_WIFI -> saved
                "bluetooth" -> ENGINE_UNIVERSAL_HID
                else -> ENGINE_BROADCAST
            }
        }
        set(value) {
            prefs.edit().putString("engine_mode", value).apply()
            notifyStateChanged()
        }

    var overlayMode: String
        get() = prefs.getString("overlay_mode", MODE_DPAD) ?: MODE_DPAD
        set(value) {
            prefs.edit().putString("overlay_mode", value).apply()
            notifyStateChanged()
        }

    var overlayExpandedQwerty: Boolean
        get() = prefs.getBoolean("overlay_qwerty", false)
        set(value) {
            prefs.edit().putBoolean("overlay_qwerty", value).apply()
            notifyStateChanged()
        }

    var targetPackage: String
        get() = prefs.getString("target_pkg", TARGET_ALL) ?: TARGET_ALL
        set(value) {
            prefs.edit().putString("target_pkg", value).apply()
            notifyStateChanged()
        }

    var wifiHost: String
        get() = prefs.getString("wifi_host", "") ?: ""
        set(value) {
            prefs.edit().putString("wifi_host", value.trim()).apply()
        }

    var wifiPort: Int
        get() = prefs.getInt("wifi_port", DEFAULT_WIFI_PORT).coerceIn(1024, 65535)
        set(value) {
            prefs.edit().putInt("wifi_port", value.coerceIn(1024, 65535)).apply()
        }

    var wifiPairCode: String
        get() = prefs.getString("wifi_pair_code", "") ?: ""
        set(value) {
            prefs.edit().putString("wifi_pair_code", value.trim()).apply()
        }

    var hidDeviceName: String
        get() = prefs.getString("bt_name", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_name", value).apply()
        }

    var hidDeviceAddress: String
        get() = prefs.getString("bt_addr", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_addr", value).apply()
        }

    var autoReconnectHid: Boolean
        get() = prefs.getBoolean("bt_auto_reconnect", true)
        set(value) {
            prefs.edit().putBoolean("bt_auto_reconnect", value).apply()
        }

    var cursorSensitivity: Float
        get() = prefs.getFloat("cursor_sensitivity", 1.6f).coerceIn(0.6f, 3.5f)
        set(value) {
            prefs.edit().putFloat("cursor_sensitivity", value.coerceIn(0.6f, 3.5f)).apply()
        }

    data class SavedWifiTv(val name: String, val host: String, val port: Int, val pairCode: String)

    fun getSavedWifiTvs(): List<SavedWifiTv> {
        val raw = prefs.getString("saved_wifi_tvs_json", null) ?: return emptyList()
        return try {
            val arr = org.json.JSONArray(raw)
            val list = mutableListOf<SavedWifiTv>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val host = o.optString("host").trim()
                val port = o.optInt("port", DEFAULT_WIFI_PORT)
                if (host.isEmpty()) continue
                list.add(
                    SavedWifiTv(
                        name = o.optString("name").ifBlank { host },
                        host = host,
                        port = port.coerceIn(1, 65535),
                        pairCode = o.optString("pin").trim()
                    )
                )
            }
            list
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun rememberWifiTv(name: String, host: String, port: Int, pairCode: String) {
        val h = host.trim()
        if (h.isEmpty()) return
        val existing = getSavedWifiTvs().toMutableList()
        existing.removeAll { it.host == h && it.port == port }
        existing.add(0, SavedWifiTv(name.ifBlank { h }, h, port.coerceIn(1, 65535), pairCode.trim()))
        val trimmed = existing.take(5)
        val arr = org.json.JSONArray()
        trimmed.forEach { tv ->
            arr.put(org.json.JSONObject().apply {
                put("name", tv.name)
                put("host", tv.host)
                put("port", tv.port)
                put("pin", tv.pairCode)
            })
        }
        prefs.edit().putString("saved_wifi_tvs_json", arr.toString()).apply()
    }

    fun removeSavedWifiTv(host: String, port: Int) {
        val kept = getSavedWifiTvs().filterNot { it.host == host && it.port == port }
        val arr = org.json.JSONArray()
        kept.forEach { tv ->
            arr.put(org.json.JSONObject().apply {
                put("name", tv.name)
                put("host", tv.host)
                put("port", tv.port)
                put("pin", tv.pairCode)
            })
        }
        prefs.edit().putString("saved_wifi_tvs_json", arr.toString()).apply()
    }

    var overlayOpacity: Int
        get() = prefs.getInt("overlay_opacity", 92).coerceIn(35, 100)
        set(value) {
            prefs.edit().putInt("overlay_opacity", value.coerceIn(35, 100)).apply()
            ctx.sendBroadcast(Intent(ACTION_OPACITY_CHANGED).setPackage(ctx.packageName))
        }

    var overlayScale: Float
        get() = prefs.getFloat("overlay_scale", 1.0f).coerceIn(0.65f, 1.50f)
        set(value) {
            prefs.edit().putFloat("overlay_scale", value.coerceIn(0.65f, 1.50f)).apply()
            notifyStateChanged()
        }

    fun setOverlayScaleSilent(value: Float) {
        prefs.edit().putFloat("overlay_scale", value.coerceIn(0.65f, 1.50f)).apply()
    }

    var autoQwertyOnTextFocus: Boolean
        get() = prefs.getBoolean("auto_qwerty_focus", true)
        set(value) {
            prefs.edit().putBoolean("auto_qwerty_focus", value).apply()
        }

    var isColorfulTheme: Boolean
        get() = prefs.getBoolean("colorful_theme", true)
        set(value) {
            prefs.edit().putBoolean("colorful_theme", value).apply()
            notifyStateChanged()
        }

    var hapticFeedback: Boolean
        get() = prefs.getBoolean("haptic_feedback", true)
        set(value) {
            prefs.edit().putBoolean("haptic_feedback", value).apply()
        }

    var overlayCollapsed: Boolean
        get() = prefs.getBoolean("overlay_collapsed", false)
        set(value) {
            prefs.edit().putBoolean("overlay_collapsed", value).apply()
            notifyStateChanged()
        }

    var overlayX: Int
        get() = prefs.getInt("overlay_x", 48)
        set(value) = prefs.edit().putInt("overlay_x", value).apply()

    var overlayY: Int
        get() = prefs.getInt("overlay_y", 180)
        set(value) = prefs.edit().putInt("overlay_y", value).apply()

    var quickShortcuts: List<QuickShortcut>
        get() = QuickShortcuts.fromJson(prefs.getString("quick_shortcuts_json", null))
        set(value) {
            prefs.edit().putString("quick_shortcuts_json", QuickShortcuts.toJson(value)).apply()
            notifyStateChanged()
        }

    var layoutConfig: RemoteLayoutData
        get() = RemoteLayoutConfig.fromJson(prefs.getString("remote_layout_json", null))
        set(value) {
            prefs.edit().putString("remote_layout_json", RemoteLayoutConfig.toJson(value)).apply()
            notifyStateChanged()
        }

    fun isGlobalTarget(): Boolean = targetPackage == TARGET_ALL || targetPackage.isBlank()

    private fun notifyStateChanged() {
        ctx.sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(ctx.packageName))
    }
}
