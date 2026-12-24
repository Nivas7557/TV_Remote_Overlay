package shree.remote.sim

import android.content.Context
import android.content.Intent

class RemotePrefs(private val ctx: Context) {

    companion object {
        private const val PREF_NAME = "tv_remote_sim_prefs"
        const val MODE_DPAD = "dpad"
        const val MODE_GESTURE = "gesture"

        const val ENGINE_BROADCAST = "broadcast"
        const val ENGINE_WIFI = "wifi"
        const val ENGINE_BLUETOOTH = "bluetooth"
        const val ENGINE_A11Y = "a11y"

        const val TARGET_ALL = "*"
        const val DEFAULT_WIFI_PORT = 7079

        const val ACTION_STATE_CHANGED = "shree.remote.sim.ACTION_STATE_CHANGED"
        const val ACTION_OPACITY_CHANGED = "shree.remote.sim.ACTION_OPACITY_CHANGED"
    }

    private val prefs = ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    var isSimulatorEnabled: Boolean
        get() = prefs.getBoolean("sim_enabled", true)
        set(value) {
            prefs.edit().putBoolean("sim_enabled", value).apply()
            notifyStateChanged()
        }

    var engineMode: String
        get() = prefs.getString("engine_mode", ENGINE_BROADCAST) ?: ENGINE_BROADCAST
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

    var btPairCodeOrUuid: String
        get() = prefs.getString("bt_pair_code", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_pair_code", value.trim()).apply()
        }

    var btDeviceName: String
        get() = prefs.getString("bt_name", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_name", value).apply()
        }

    var btDeviceAddress: String
        get() = prefs.getString("bt_addr", "") ?: ""
        set(value) {
            prefs.edit().putString("bt_addr", value).apply()
        }

    var overlayOpacity: Int
        get() = prefs.getInt("overlay_opacity", 92).coerceIn(35, 100)
        set(value) {
            prefs.edit().putInt("overlay_opacity", value.coerceIn(35, 100)).apply()
            ctx.sendBroadcast(Intent(ACTION_OPACITY_CHANGED).setPackage(ctx.packageName))
        }

    var showFocusRing: Boolean
        get() = prefs.getBoolean("show_focus_ring", true)
        set(value) {
            prefs.edit().putBoolean("show_focus_ring", value).apply()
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

    fun isGlobalTarget(): Boolean = targetPackage == TARGET_ALL || targetPackage.isBlank()

    private fun notifyStateChanged() {
        ctx.sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(ctx.packageName))
    }
}
