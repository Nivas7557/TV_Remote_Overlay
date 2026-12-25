package shree.tvremote

import android.accessibilityservice.AccessibilityService
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.provider.Settings
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityWindowInfo

class RemoteAccessibilityService : AccessibilityService() {

    companion object {
        private const val CHANNEL_ID = "tv_remote_sim_channel"
        private const val NOTIF_ID = 7071
        private const val ACTION_TOGGLE_FROM_NOTIF = "shree.tvremote.ACTION_TOGGLE_FROM_NOTIF"
    }

    private lateinit var prefs: RemotePrefs
    private lateinit var overlay: GlossyRemoteOverlay
    private var currentForegroundPkg: String = ""

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_TOGGLE_FROM_NOTIF -> {
                    prefs.isSimulatorEnabled = !prefs.isSimulatorEnabled
                }
                RemotePrefs.ACTION_OPACITY_CHANGED -> {
                    overlay.updateOpacity(prefs.overlayOpacity)
                    return
                }
            }
            updateNotification()
            evaluateOverlayVisibility(forceRebuild = true)
        }
    }

    private val transportStatusListener: () -> Unit = {
        overlay.refreshBadges()
    }

    private val textFocusListener: (Boolean) -> Unit = { focused ->
        if (prefs.autoQwertyOnTextFocus && prefs.engineMode == RemotePrefs.ENGINE_WIFI) {
            if (prefs.overlayExpandedQwerty != focused) {
                prefs.overlayExpandedQwerty = focused
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = RemotePrefs(this)
        overlay = GlossyRemoteOverlay(
            ctx = this,
            prefs = prefs,
            onAction = ::performRemoteAction,
            onTextInput = ::performTextInput,
            onToggleMode = {
                prefs.overlayMode = when (prefs.overlayMode) {
                    RemotePrefs.MODE_DPAD -> RemotePrefs.MODE_GESTURE
                    RemotePrefs.MODE_GESTURE -> RemotePrefs.MODE_CURSOR
                    else -> RemotePrefs.MODE_DPAD
                }
            },
            onToggleQwerty = {
                prefs.overlayExpandedQwerty = !prefs.overlayExpandedQwerty
            },
            onCloseQwerty = {
                if (prefs.overlayExpandedQwerty) {
                    prefs.overlayExpandedQwerty = false
                }
            },
            onToggleCollapse = {
                prefs.overlayCollapsed = !prefs.overlayCollapsed
            },
            onHideOverlay = { prefs.isSimulatorEnabled = false },
            onLaunchShortcut = { shortcut ->
                QuickShortcuts.launch(this, prefs, shortcut, showToast = true)
            },
            onManageShortcut = { editIndex ->
                val intent = Intent(this, MainActivity::class.java).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    putExtra(MainActivity.EXTRA_OPEN_SHORTCUTS, true)
                    if (editIndex != null) putExtra(MainActivity.EXTRA_EDIT_SHORTCUT_INDEX, editIndex)
                }
                startActivity(intent)
            },
            getEngineBadgeLabel = ::currentEngineBadge,
            getConnectionSummary = { RemoteTransportManager.getConnectionSummary(this, prefs) }
        )

        val filter = IntentFilter().apply {
            addAction(RemotePrefs.ACTION_STATE_CHANGED)
            addAction(RemotePrefs.ACTION_OPACITY_CHANGED)
            addAction(ACTION_TOGGLE_FROM_NOTIF)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(stateReceiver, filter)
        }
        RemoteTransportManager.addStatusListener(transportStatusListener)
        RemoteTransportManager.addTextFocusListener(textFocusListener)

        currentForegroundPkg = resolveForegroundAppPackage()
        updateNotification()
        evaluateOverlayVisibility(forceRebuild = true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName || pkg == "com.android.systemui") return

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val resolved = resolveForegroundAppPackage().ifEmpty { pkg }
            if (resolved != currentForegroundPkg) {
                currentForegroundPkg = resolved
                evaluateOverlayVisibility(forceRebuild = false)
            } else {
                overlay.refreshBadges()
            }
        } else if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED &&
            prefs.autoQwertyOnTextFocus &&
            prefs.engineMode == RemotePrefs.ENGINE_BROADCAST
        ) {
            val matchesTarget = prefs.isGlobalTarget() || pkg == prefs.targetPackage
            if (matchesTarget && overlay.isShowing()) {
                val isTextField = event.source?.isEditable == true ||
                    event.className?.toString()?.contains("EditText", ignoreCase = true) == true
                if (prefs.overlayExpandedQwerty != isTextField) {
                    prefs.overlayExpandedQwerty = isTextField
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (overlay.isShowing()) {
            overlay.show()
        }
    }

    override fun onInterrupt() {
        overlay.hide()
    }

    override fun onDestroy() {
        super.onDestroy()
        RemoteTransportManager.removeStatusListener(transportStatusListener)
        RemoteTransportManager.removeTextFocusListener(textFocusListener)
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        overlay.hide()
    }

    private fun currentEngineBadge(): Pair<String, Int> {
        val summary = RemoteTransportManager.getConnectionSummary(this, prefs)
        return when (summary.mode) {
            RemoteTransportManager.ConnectionMode.BT_AUDIO_CONFLICT -> "AUDIO" to Color.rgb(245, 158, 11)
            RemoteTransportManager.ConnectionMode.WIFI_NATIVE_V2 -> "ATV v2" to Color.rgb(0, 229, 255)
            RemoteTransportManager.ConnectionMode.WIFI_BRIDGE_V2 -> "WIFI" to Color.rgb(0, 229, 255)
            RemoteTransportManager.ConnectionMode.BT_HID_INPUT -> "BT HID" to Color.rgb(167, 139, 250)
            RemoteTransportManager.ConnectionMode.MOBILE_TEST -> "TEST" to Color.rgb(52, 211, 153)
            RemoteTransportManager.ConnectionMode.DISCONNECTED -> when (prefs.engineMode) {
                RemotePrefs.ENGINE_UNIVERSAL_HID -> "TV" to Color.rgb(175, 165, 255)
                RemotePrefs.ENGINE_WIFI -> "WIFI" to Color.rgb(92, 225, 255)
                else -> "TEST" to Color.rgb(88, 245, 165)
            }
        }
    }

    private fun resolveForegroundAppPackage(): String {
        val winList = try {
            windows
        } catch (_: Exception) {
            null
        }
        if (!winList.isNullOrEmpty()) {
            val focusedAppWin = winList.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.isFocused &&
                    it.root?.packageName?.toString() != packageName
            } ?: winList.firstOrNull {
                it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                    it.root?.packageName?.toString() != packageName
            }
            val pkg = focusedAppWin?.root?.packageName?.toString()
            if (!pkg.isNullOrEmpty()) return pkg
        }
        val activePkg = rootInActiveWindow?.packageName?.toString() ?: ""
        return if (activePkg == packageName || activePkg == "com.android.systemui") "" else activePkg
    }

    private fun evaluateOverlayVisibility(forceRebuild: Boolean) {
        if (!Settings.canDrawOverlays(this)) {
            overlay.hide()
            return
        }
        val activePkg = currentForegroundPkg.ifEmpty { resolveForegroundAppPackage() }
        val isExternalTvMode = prefs.engineMode == RemotePrefs.ENGINE_WIFI ||
            prefs.engineMode == RemotePrefs.ENGINE_UNIVERSAL_HID
        val matchesTarget = isExternalTvMode || prefs.isGlobalTarget() || activePkg == prefs.targetPackage
        val shouldShow = prefs.isSimulatorEnabled && matchesTarget
        if (shouldShow) {
            if (forceRebuild || !overlay.isShowing()) {
                overlay.show()
            } else {
                overlay.refreshBadges()
            }
        } else {
            overlay.hide()
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "TV Remote Simulator", NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }

        val toggleIntent = Intent(ACTION_TOGGLE_FROM_NOTIF).setPackage(packageName)
        val togglePi = PendingIntent.getBroadcast(
            this, 1, toggleIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openAppPi = PendingIntent.getActivity(
            this, 2, Intent(this, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val enabled = prefs.isSimulatorEnabled
        val modeLabel = when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> "Universal TV"
            RemotePrefs.ENGINE_WIFI -> "Wi-Fi TV"
            else -> "Mobile Test"
        }
        val info = RemoteTransportManager.getConnectionSummary(this, prefs)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notif = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (enabled) "TV Remote ($modeLabel): ACTIVE" else "TV Remote: PAUSED")
            .setContentText("${info.shortPill} • Tap action to toggle")
            .setContentIntent(openAppPi)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, if (enabled) "Turn OFF" else "Turn ON", togglePi).build())
            .build()

        nm.notify(NOTIF_ID, notif)
    }

    private fun actionToKeyCode(action: GlossyRemoteOverlay.RemoteAction): Int = when (action) {
        GlossyRemoteOverlay.RemoteAction.UP -> KeyEvent.KEYCODE_DPAD_UP
        GlossyRemoteOverlay.RemoteAction.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
        GlossyRemoteOverlay.RemoteAction.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
        GlossyRemoteOverlay.RemoteAction.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
        GlossyRemoteOverlay.RemoteAction.OK,
        GlossyRemoteOverlay.RemoteAction.LONG_OK -> KeyEvent.KEYCODE_DPAD_CENTER
        GlossyRemoteOverlay.RemoteAction.BACK -> KeyEvent.KEYCODE_BACK
        GlossyRemoteOverlay.RemoteAction.HOME -> KeyEvent.KEYCODE_HOME
        GlossyRemoteOverlay.RemoteAction.MENU -> KeyEvent.KEYCODE_MENU
        GlossyRemoteOverlay.RemoteAction.PLAY_PAUSE -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
        GlossyRemoteOverlay.RemoteAction.VOL_UP -> KeyEvent.KEYCODE_VOLUME_UP
        GlossyRemoteOverlay.RemoteAction.VOL_DOWN -> KeyEvent.KEYCODE_VOLUME_DOWN
        GlossyRemoteOverlay.RemoteAction.MUTE -> KeyEvent.KEYCODE_VOLUME_MUTE
        GlossyRemoteOverlay.RemoteAction.CH_UP -> KeyEvent.KEYCODE_CHANNEL_UP
        GlossyRemoteOverlay.RemoteAction.CH_DOWN -> KeyEvent.KEYCODE_CHANNEL_DOWN
        GlossyRemoteOverlay.RemoteAction.POWER -> KeyEvent.KEYCODE_POWER
        GlossyRemoteOverlay.RemoteAction.INPUT -> KeyEvent.KEYCODE_TV_INPUT
        GlossyRemoteOverlay.RemoteAction.SETTINGS -> KeyEvent.KEYCODE_SETTINGS
    }

    private fun performTextInput(text: String) {
        val keyCode = RemoteTransportManager.charToKeyCode(text)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                RemoteTransportManager.sendUniversalHidText(text)
            }
            RemotePrefs.ENGINE_WIFI -> {
                RemoteTransportManager.sendWifiCommand(prefs, keyCode, false, text)
            }
            else -> {
                RemoteTransportManager.sendBroadcastCommand(
                    ctx = this,
                    targetPkg = prefs.targetPackage,
                    keyCode = keyCode,
                    actionName = "TEXT",
                    longPress = false,
                    textChar = text
                )
            }
        }
    }

    private fun performRemoteAction(action: GlossyRemoteOverlay.RemoteAction) {
        val keyCode = actionToKeyCode(action)
        val longPress = action == GlossyRemoteOverlay.RemoteAction.LONG_OK

        when (prefs.engineMode) {
            RemotePrefs.ENGINE_UNIVERSAL_HID -> {
                RemoteTransportManager.sendUniversalHidKey(keyCode, longPress)
            }
            RemotePrefs.ENGINE_WIFI -> {
                RemoteTransportManager.sendWifiCommand(prefs, keyCode, longPress)
            }
            else -> {
                if (action == GlossyRemoteOverlay.RemoteAction.HOME) {
                    performGlobalAction(GLOBAL_ACTION_HOME)
                    return
                }
                RemoteTransportManager.sendBroadcastCommand(
                    ctx = this,
                    targetPkg = prefs.targetPackage,
                    keyCode = keyCode,
                    actionName = action.name,
                    longPress = longPress
                )
            }
        }
    }
}
