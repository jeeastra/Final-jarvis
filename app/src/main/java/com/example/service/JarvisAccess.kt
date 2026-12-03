package com.example.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.data.JarvisStore
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class JarvisAccess : AccessibilityService() {

    companion object {
        @Volatile
        var instance: JarvisAccess? = null
            private set

        @Volatile
        var currentPackage: String = ""
            private set

        @Volatile
        var currentAppLabel: String = "Jarvis"
            private set

        private val cachedNodes = ConcurrentHashMap<Int, AccessibilityNodeInfo>()
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        JarvisStore.appendActivity("Accessibility Service connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val pkg = event.packageName?.toString().orEmpty()
        if (pkg.isBlank() || pkg == "com.android.systemui") return
        if (pkg != currentPackage) {
            val prev = currentAppLabel
            currentPackage = pkg
            currentAppLabel = resolveAppLabel(pkg)
            JarvisService.instance?.dispatchEventToBrain(
                "app_open",
                JSONObject().apply {
                    put("package", pkg)
                    put("app", currentAppLabel)
                    put("previous", prev)
                }.toString()
            )
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) instance = null
        cachedNodes.clear()
    }

    private fun resolveAppLabel(pkg: String): String {
        if (pkg == packageName) return "Jarvis"
        // Detect home launcher
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val homePkg = runCatching {
            packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        }.getOrNull()
        if (pkg == homePkg) return "HOME SCREEN"
        return runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg)
    }

    fun isScreenLocked(): Boolean {
        val km = getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        return km.isKeyguardLocked
    }

    fun wakeScreen() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            @Suppress("DEPRECATION")
            val wl = pm.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "jarvis:wake"
            )
            wl.acquire(4000L)
        }
    }

    // Numbered UI tree: id | text/desc/hint | flags c/e/s | x,y (max ~120 visible nodes)
    fun readScreenJson(): String {
        val obj = JSONObject()
        obj.put("locked", isScreenLocked())
        obj.put("app", currentAppLabel)
        obj.put("package", currentPackage)

        val root = rootInActiveWindow
        if (root == null) {
            obj.put("tree", "")
            return obj.toString()
        }

        cachedNodes.clear()
        val sb = StringBuilder()
        var nextId = 1

        fun traverse(node: AccessibilityNodeInfo?) {
            if (node == null || nextId > 120) return
            if (!node.isVisibleToUser) return
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) node.hintText?.toString()?.trim().orEmpty() else ""
            val clickable = node.isClickable
            val editable = node.isEditable
            val scrollable = node.isScrollable

            val label = listOf(text, desc, hint).firstOrNull { it.isNotEmpty() }.orEmpty()
            if (label.isNotEmpty() || clickable || editable || scrollable) {
                val id = nextId++
                cachedNodes[id] = node
                val flags = buildString {
                    if (clickable) append('c')
                    if (editable) append('e')
                    if (scrollable) append('s')
                }
                sb.append("$id | ${label.take(48)} | $flags | ${rect.centerX()},${rect.centerY()}\n")
            }
            for (i in 0 until node.childCount) {
                traverse(node.getChild(i))
            }
        }
        traverse(root)
        obj.put("tree", sb.toString())
        return obj.toString()
    }

    fun performAgentAction(action: String, idStr: String, text: String, normX: Double, normY: Double): Boolean {
        wakeScreen()
        val dm = resources.displayMetrics
        val w = dm.widthPixels.toFloat()
        val h = dm.heightPixels.toFloat()
        val nodeId = idStr.toIntOrNull()
        val node = nodeId?.let { cachedNodes[it] }
        node?.refresh()

        return when (action.lowercase()) {
            "tap" -> {
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    true
                } else if (node != null) {
                    val r = Rect()
                    node.getBoundsInScreen(r)
                    dispatchTap(r.centerX().toFloat(), r.centerY().toFloat())
                } else {
                    dispatchTap((normX * w).toFloat(), (normY * h).toFloat())
                }
            }
            "tap_xy" -> dispatchTap((normX * w).toFloat(), (normY * h).toFloat())
            "long_press" -> {
                if (node != null && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) {
                    true
                } else {
                    dispatchLongPress((normX * w).toFloat(), (normY * h).toFloat())
                }
            }
            "type" -> {
                if (node != null) {
                    node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
                    }
                    if (!node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
                        // Clipboard-paste fallback
                        pasteIntoNode(node, text)
                    } else true
                } else false
            }
            "paste" -> {
                val focus = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                if (focus != null) pasteIntoNode(focus, text) else false
            }
            "enter" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val focus = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    focus?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) ?: false
                } else false
            }
            "scroll" -> {
                val up = text.equals("up", ignoreCase = true)
                val y1 = if (up) h * 0.30f else h * 0.72f
                val y2 = if (up) h * 0.75f else h * 0.25f
                dispatchSwipe(w * 0.5f, y1, w * 0.5f, y2, 340L)
            }
            "drag" -> dispatchSwipe(w * 0.5f, h * 0.65f, (normX * w).toFloat(), (normY * h).toFloat(), 550L)
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "system" -> when (text.lowercase()) {
                "notifications" -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
                "quick_settings" -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
                "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
                "lock" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) else false
                "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) performGlobalAction(GLOBAL_ACTION_TAKE_SCREENSHOT) else false
                else -> false
            }
            else -> false
        }
    }

    private fun pasteIntoNode(node: AccessibilityNodeInfo, text: String): Boolean {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("jarvis", text))
        return node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
    }

    fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 60)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    private fun dispatchLongPress(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 700)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    fun dispatchSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    // Android 15 background-launch UI fallback: wake -> HOME -> click launcher icon or swipe app drawer
    fun launchAppViaHomeUi(appLabel: String): Boolean {
        wakeScreen()
        performGlobalAction(GLOBAL_ACTION_HOME)
        Thread.sleep(600)
        if (clickNodeByLabel(appLabel)) return true
        // Swipe up app drawer and search
        val dm = resources.displayMetrics
        dispatchSwipe(dm.widthPixels * 0.5f, dm.heightPixels * 0.82f, dm.widthPixels * 0.5f, dm.heightPixels * 0.25f, 320L)
        Thread.sleep(650)
        for (i in 0..3) {
            if (clickNodeByLabel(appLabel)) return true
            dispatchSwipe(dm.widthPixels * 0.5f, dm.heightPixels * 0.72f, dm.widthPixels * 0.5f, dm.heightPixels * 0.28f, 300L)
            Thread.sleep(500)
        }
        return false
    }

    private fun clickNodeByLabel(label: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(label)
        for (n in matches) {
            if (n.isVisibleToUser) {
                if (n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                val r = Rect()
                n.getBoundsInScreen(r)
                if (dispatchTap(r.centerX().toFloat(), r.centerY().toFloat())) return true
            }
        }
        return false
    }
}
