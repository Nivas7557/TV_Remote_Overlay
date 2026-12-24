package shree.remote.sim

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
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
import android.graphics.Path
import android.graphics.Rect
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

class RemoteAccessibilityService : AccessibilityService() {

    companion object {
        private const val CHANNEL_ID = "tv_remote_sim_channel"
        private const val NOTIF_ID = 7071
        private const val ACTION_TOGGLE_FROM_NOTIF = "shree.remote.sim.ACTION_TOGGLE_FROM_NOTIF"
    }

    private lateinit var prefs: RemotePrefs
    private lateinit var overlay: GlossyRemoteOverlay
    private lateinit var focusRing: FocusHighlightOverlay
    private val mainHandler = Handler(Looper.getMainLooper())

    private var currentForegroundPkg: String = ""
    private var lastFocusedNode: AccessibilityNodeInfo? = null
    private val lastFocusedRect = Rect()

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

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = RemotePrefs(this)
        focusRing = FocusHighlightOverlay(this)
        overlay = GlossyRemoteOverlay(
            ctx = this,
            prefs = prefs,
            onAction = ::performRemoteAction,
            onTextInput = ::performTextInput,
            onToggleMode = {
                prefs.overlayMode = if (prefs.overlayMode == RemotePrefs.MODE_DPAD) {
                    RemotePrefs.MODE_GESTURE
                } else {
                    RemotePrefs.MODE_DPAD
                }
            },
            onToggleQwerty = {
                prefs.overlayExpandedQwerty = !prefs.overlayExpandedQwerty
            },
            onToggleCollapse = {
                prefs.overlayCollapsed = !prefs.overlayCollapsed
            },
            onHideOverlay = { prefs.isSimulatorEnabled = false },
            getEngineBadgeLabel = ::currentEngineBadge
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
                lastFocusedNode = null
                lastFocusedRect.setEmpty()
                focusRing.clear()
                evaluateOverlayVisibility(forceRebuild = false)
            } else {
                overlay.refreshEngineBadge()
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        focusRing.clear()
        if (overlay.isShowing()) {
            overlay.show()
        }
    }

    override fun onInterrupt() {
        overlay.hide()
        focusRing.clear()
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            unregisterReceiver(stateReceiver)
        } catch (_: Exception) {
        }
        overlay.hide()
        focusRing.clear()
    }

    private fun currentEngineBadge(): Pair<String, Int> = when (prefs.engineMode) {
        RemotePrefs.ENGINE_BROADCAST -> "BCAST" to Color.rgb(88, 245, 165)
        RemotePrefs.ENGINE_WIFI -> "WIFI" to Color.rgb(92, 225, 255)
        RemotePrefs.ENGINE_BLUETOOTH -> "BT" to Color.rgb(168, 175, 255)
        else -> {
            if (RemoteInputMethodService.isInjectorBound()) {
                "KEY" to Color.rgb(88, 245, 165)
            } else {
                "A11Y" to Color.rgb(92, 225, 255)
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
            focusRing.clear()
            return
        }
        val activePkg = currentForegroundPkg.ifEmpty { resolveForegroundAppPackage() }
        val isExternalTvMode = prefs.engineMode == RemotePrefs.ENGINE_WIFI ||
            prefs.engineMode == RemotePrefs.ENGINE_BLUETOOTH
        val matchesTarget = isExternalTvMode || prefs.isGlobalTarget() || activePkg == prefs.targetPackage
        val shouldShow = prefs.isSimulatorEnabled && matchesTarget
        if (shouldShow) {
            if (forceRebuild || !overlay.isShowing()) {
                overlay.show()
            } else {
                overlay.refreshEngineBadge()
            }
        } else {
            overlay.hide()
            focusRing.clear()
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
            RemotePrefs.ENGINE_BROADCAST -> "Broadcast"
            RemotePrefs.ENGINE_WIFI -> "Wi-Fi TV"
            RemotePrefs.ENGINE_BLUETOOTH -> "Bluetooth TV"
            else -> "A11Y/IME"
        }
        val targetLabel = if (prefs.isGlobalTarget()) "All Apps" else prefs.targetPackage
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val notif = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(if (enabled) "TV Remote ($modeLabel): ACTIVE" else "TV Remote: PAUSED")
            .setContentText("Target: $targetLabel • Tap action to toggle")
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
    }

    private fun performTextInput(text: String) {
        val keyCode = RemoteTransportManager.charToKeyCode(text)
        when (prefs.engineMode) {
            RemotePrefs.ENGINE_BROADCAST -> {
                RemoteTransportManager.sendBroadcastCommand(
                    ctx = this,
                    targetPkg = prefs.targetPackage,
                    keyCode = keyCode,
                    actionName = "TEXT",
                    longPress = false,
                    textChar = text
                )
            }
            RemotePrefs.ENGINE_WIFI -> {
                RemoteTransportManager.sendWifiCommand(prefs, keyCode, false, text)
            }
            RemotePrefs.ENGINE_BLUETOOTH -> {
                RemoteTransportManager.sendBluetoothCommand(this, prefs, keyCode, false, text)
            }
            else -> {
                if (keyCode != 0) {
                    RemoteInputMethodService.injectKeyEvent(keyCode)
                }
            }
        }
    }

    private fun performRemoteAction(action: GlossyRemoteOverlay.RemoteAction) {
        val keyCode = actionToKeyCode(action)
        val longPress = action == GlossyRemoteOverlay.RemoteAction.LONG_OK

        when (prefs.engineMode) {
            RemotePrefs.ENGINE_BROADCAST -> {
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
                return
            }
            RemotePrefs.ENGINE_WIFI -> {
                RemoteTransportManager.sendWifiCommand(prefs, keyCode, longPress)
                return
            }
            RemotePrefs.ENGINE_BLUETOOTH -> {
                RemoteTransportManager.sendBluetoothCommand(this, prefs, keyCode, longPress)
                return
            }
        }

        // ENGINE_A11Y (Fallback / third-party apps without TvRemoteBridge)
        when (action) {
            GlossyRemoteOverlay.RemoteAction.BACK -> {
                focusRing.clear()
                performGlobalAction(GLOBAL_ACTION_BACK)
                return
            }
            GlossyRemoteOverlay.RemoteAction.HOME -> {
                focusRing.clear()
                performGlobalAction(GLOBAL_ACTION_HOME)
                return
            }
            GlossyRemoteOverlay.RemoteAction.PLAY_PAUSE -> {
                if (!RemoteInputMethodService.injectKeyEvent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
                    dispatchMediaPlayPause()
                }
                return
            }
            else -> {}
        }

        if (keyCode != 0 && RemoteInputMethodService.injectKeyEvent(keyCode, longPress = longPress)) {
            focusRing.clear()
            overlay.refreshEngineBadge()
            return
        }

        overlay.refreshEngineBadge()
        val root = findTargetRootNode() ?: return
        val focused = findCurrentFocusedNode(root)

        when (action) {
            GlossyRemoteOverlay.RemoteAction.OK -> clickOrTapNode(focused)
            GlossyRemoteOverlay.RemoteAction.LONG_OK,
            GlossyRemoteOverlay.RemoteAction.MENU -> longClickOrTapNode(focused)
            GlossyRemoteOverlay.RemoteAction.LEFT -> moveSpatialFocus(root, focused, View.FOCUS_LEFT, allowScrollRetry = true)
            GlossyRemoteOverlay.RemoteAction.RIGHT -> moveSpatialFocus(root, focused, View.FOCUS_RIGHT, allowScrollRetry = true)
            GlossyRemoteOverlay.RemoteAction.UP -> moveSpatialFocus(root, focused, View.FOCUS_UP, allowScrollRetry = true)
            GlossyRemoteOverlay.RemoteAction.DOWN -> moveSpatialFocus(root, focused, View.FOCUS_DOWN, allowScrollRetry = true)
            else -> {}
        }
    }

    private fun dispatchMediaPlayPause() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val now = SystemClock.uptimeMillis()
        am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
        am.dispatchMediaKeyEvent(KeyEvent(now, now + 20, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 0))
    }

    private fun findTargetRootNode(): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null && active.packageName?.toString() != packageName) {
            return active
        }
        val winList = try {
            windows
        } catch (_: Exception) {
            null
        } ?: return null

        return winList.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                it.isFocused &&
                it.root?.packageName?.toString() != packageName
        }?.root ?: winList.firstOrNull {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION &&
                it.root?.packageName?.toString() != packageName
        }?.root
    }

    private fun findCurrentFocusedNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let {
            if (it.isVisibleToUser) return it
        }
        lastFocusedNode?.let { prev ->
            if (prev.refresh() && prev.isVisibleToUser) {
                return prev
            }
        }
        return root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)?.takeIf { it.isVisibleToUser }
    }

    private fun clickOrTapNode(node: AccessibilityNodeInfo?) {
        if (node == null) return
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 3) {
            if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return
            }
            cur = cur.parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val targetRect = if (!rect.isEmpty) rect else lastFocusedRect
        if (!targetRect.isEmpty) {
            performGestureTap(targetRect.centerX().toFloat(), targetRect.centerY().toFloat(), longPress = false)
        }
    }

    private fun longClickOrTapNode(node: AccessibilityNodeInfo?) {
        if (node == null) return
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 3) {
            if (cur.isLongClickable && cur.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                return
            }
            cur = cur.parent
            depth++
        }
        val rect = Rect()
        node.getBoundsInScreen(rect)
        val targetRect = if (!rect.isEmpty) rect else lastFocusedRect
        if (!targetRect.isEmpty) {
            performGestureTap(targetRect.centerX().toFloat(), targetRect.centerY().toFloat(), longPress = true)
        }
    }

    private fun performGestureTap(x: Float, y: Float, longPress: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        val path = Path().apply { moveTo(x, y) }
        val duration = if (longPress) 550L else 45L
        val stroke = GestureDescription.StrokeDescription(path, 0L, duration)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun moveSpatialFocus(
        root: AccessibilityNodeInfo,
        current: AccessibilityNodeInfo?,
        direction: Int,
        allowScrollRetry: Boolean
    ) {
        val candidates = collectInteractiveNodes(root)
        if (candidates.isEmpty()) return

        if (current == null) {
            val initial = findInitialNode(candidates)
            if (initial != null) focusNode(initial)
            return
        }

        val curRect = Rect()
        current.getBoundsInScreen(curRect)
        if (curRect.isEmpty && !lastFocusedRect.isEmpty) {
            curRect.set(lastFocusedRect)
        }
        val curCx = curRect.centerX()
        val curCy = curRect.centerY()

        var bestNode: AccessibilityNodeInfo? = null
        var bestScore = Float.MAX_VALUE
        val candRect = Rect()

        for (node in candidates) {
            if (node == current) continue
            node.getBoundsInScreen(candRect)
            if (candRect.isEmpty) continue
            if (candRect == curRect) continue

            val cx = candRect.centerX()
            val cy = candRect.centerY()
            val dx = cx - curCx
            val dy = cy - curCy

            val validDirection = when (direction) {
                View.FOCUS_LEFT -> dx < -6
                View.FOCUS_RIGHT -> dx > 6
                View.FOCUS_UP -> dy < -6
                View.FOCUS_DOWN -> dy > 6
                else -> false
            }
            if (!validDirection) continue

            val primaryDist: Float
            val crossDist: Float
            val aligned: Boolean
            if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) {
                primaryDist = abs(dx).toFloat()
                crossDist = abs(dy).toFloat()
                val overlap = min(curRect.bottom, candRect.bottom) - max(curRect.top, candRect.top)
                aligned = overlap > 0
            } else {
                primaryDist = abs(dy).toFloat()
                crossDist = abs(dx).toFloat()
                val overlap = min(curRect.right, candRect.right) - max(curRect.left, candRect.left)
                aligned = overlap > 0
            }

            val crossWeight = if (aligned) 1.2f else 3.2f
            val alignPenalty = if (aligned) 0f else 180f
            val score = primaryDist + (crossDist * crossWeight) + alignPenalty
            if (score < bestScore) {
                bestScore = score
                bestNode = node
            }
        }

        if (bestNode != null) {
            focusNode(bestNode)
        } else if (allowScrollRetry) {
            val scrolled = tryScrollContainer(root, current, direction)
            if (scrolled) {
                mainHandler.postDelayed({
                    val freshRoot = findTargetRootNode() ?: return@postDelayed
                    val freshCur = findCurrentFocusedNode(freshRoot)
                    moveSpatialFocus(freshRoot, freshCur, direction, allowScrollRetry = false)
                }, 200L)
            }
        }
    }

    private fun tryScrollContainer(
        root: AccessibilityNodeInfo,
        current: AccessibilityNodeInfo,
        direction: Int
    ): Boolean {
        val scrollAction = when (direction) {
            View.FOCUS_DOWN, View.FOCUS_RIGHT -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            View.FOCUS_UP, View.FOCUS_LEFT -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            else -> return false
        }
        var ancestor: AccessibilityNodeInfo? = current.parent
        while (ancestor != null) {
            if (ancestor.isScrollable && ancestor.performAction(scrollAction)) {
                return true
            }
            ancestor = ancestor.parent
        }
        val scrollable = findFirstScrollable(root)
        return scrollable != null && scrollable.performAction(scrollAction)
    }

    private fun findFirstScrollable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null || !node.isVisibleToUser) return null
        if (node.isScrollable && node.isEnabled) return node
        for (i in 0 until node.childCount) {
            findFirstScrollable(node.getChild(i))?.let { return it }
        }
        return null
    }

    private fun findInitialNode(candidates: List<AccessibilityNodeInfo>): AccessibilityNodeInfo? {
        if (!lastFocusedRect.isEmpty) {
            val r = Rect()
            val nearest = candidates.minByOrNull { node ->
                node.getBoundsInScreen(r)
                abs(r.centerX() - lastFocusedRect.centerX()) + abs(r.centerY() - lastFocusedRect.centerY())
            }
            if (nearest != null) return nearest
        }
        val r = Rect()
        return candidates.minByOrNull { node ->
            node.getBoundsInScreen(r)
            (r.top * 2) + r.left
        }
    }

    private fun focusNode(node: AccessibilityNodeInfo) {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        node.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        lastFocusedNode = node
        if (!bounds.isEmpty) {
            lastFocusedRect.set(bounds)
            if (prefs.showFocusRing) {
                focusRing.showBounds(bounds)
            } else {
                focusRing.clear()
            }
        }
    }

    private fun collectInteractiveNodes(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        val raw = ArrayList<Pair<AccessibilityNodeInfo, Rect>>()
        traverseInteractive(root, raw)
        if (raw.isEmpty()) return emptyList()

        val result = ArrayList<AccessibilityNodeInfo>(raw.size)
        val seenBounds = HashSet<String>()
        for ((node, rect) in raw) {
            val key = "${rect.left}:${rect.top}:${rect.right}:${rect.bottom}"
            if (seenBounds.add(key)) {
                result.add(node)
            }
        }
        return result
    }

    private fun traverseInteractive(
        node: AccessibilityNodeInfo?,
        out: MutableList<Pair<AccessibilityNodeInfo, Rect>>
    ) {
        if (node == null || !node.isVisibleToUser) return
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.isEmpty && rect.width() > 4 && rect.height() > 4) {
            if ((node.isFocusable || node.isClickable) && node.isEnabled) {
                out.add(node to rect)
            }
        }
        for (i in 0 until node.childCount) {
            traverseInteractive(node.getChild(i), out)
        }
    }
}
