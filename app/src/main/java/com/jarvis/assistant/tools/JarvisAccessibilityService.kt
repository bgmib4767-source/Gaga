package com.jarvis.assistant.tools

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

class JarvisAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Active root window is queried on demand by inspect_screen and UI tools.
    }

    override fun onInterrupt() {
        // Keep service intact until user disables it in system settings.
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
        _isConnected.value = false
    }

    fun inspectCurrentScreen(): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("error", "No active window available")

        val pkg = root.packageName?.toString().orEmpty()
        if (PhoneControlSafety.isBlockedPackage(pkg)) {
            return JSONObject().apply {
                put("blocked", true)
                put("package", pkg)
                put("reason", "Banking and payment apps are blocked for security.")
            }
        }

        val elements = JSONArray()
        collectNodes(root, elements, 0)

        return JSONObject().apply {
            put("blocked", false)
            put("package", pkg)
            put("element_count", elements.length())
            put("elements", elements)
        }
    }

    private fun collectNodes(node: AccessibilityNodeInfo, out: JSONArray, depth: Int) {
        if (out.length() >= MAX_INSPECT_NODES || depth > 24) return

        val text = if (node.isPassword) "[REDACTED]" else node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val viewId = node.viewIdResourceName?.substringAfterLast('/')?.trim().orEmpty()
        val hint = node.hintText?.toString()?.trim().orEmpty()

        val meaningful = text.isNotEmpty() || desc.isNotEmpty() || node.isClickable ||
            node.isEditable || node.isScrollable

        if (meaningful) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) {
                out.put(JSONObject().apply {
                    if (text.isNotEmpty()) put("text", text.take(120))
                    if (desc.isNotEmpty()) put("content_description", desc.take(120))
                    if (hint.isNotEmpty()) put("hint", hint.take(80))
                    if (viewId.isNotEmpty()) put("view_id", viewId)
                    put("clickable", node.isClickable)
                    put("editable", node.isEditable)
                    put("scrollable", node.isScrollable)
                    put("password", node.isPassword)
                    put("x", bounds.centerX())
                    put("y", bounds.centerY())
                })
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out, depth + 1)
        }
    }

    fun tapElement(
        text: String?,
        contentDescription: String?,
        viewId: String?,
        x: Int?,
        y: Int?,
        confirmed: Boolean
    ): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("error", "No active window")

        val pkg = root.packageName?.toString().orEmpty()
        if (PhoneControlSafety.isBlockedPackage(pkg)) {
            return JSONObject().put("blocked", true).put("error", "Banking and payment apps are blocked.")
        }

        val targetNode = findMatchingNode(root, text, contentDescription, viewId)
        if (targetNode != null) {
            val combinedLabel = listOfNotNull(
                targetNode.text?.toString(),
                targetNode.contentDescription?.toString()
            ).joinToString(" ")
            if (!confirmed && PhoneControlSafety.isRiskyActionLabel(combinedLabel)) {
                return JSONObject().apply {
                    put("status", "confirmation_required")
                    put("action", combinedLabel.take(80))
                    put("message", "Ask the user for explicit confirmation before tapping '$combinedLabel'.")
                }
            }
            var clickable: AccessibilityNodeInfo? = targetNode
            while (clickable != null && !clickable.isClickable) {
                clickable = clickable.parent
            }
            if (clickable != null && clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return JSONObject().put("status", "tapped").put("target", combinedLabel.ifBlank { viewId ?: "element" })
            }
            val rect = Rect()
            targetNode.getBoundsInScreen(rect)
            val dispatched = performTapGesture(rect.centerX().toFloat(), rect.centerY().toFloat())
            return JSONObject().put("status", if (dispatched) "tapped" else "failed")
        }

        if (x != null && y != null) {
            val dispatched = performTapGesture(x.toFloat(), y.toFloat())
            return JSONObject().put("status", if (dispatched) "tapped" else "failed")
        }

        return JSONObject().put("error", "Target element not found on screen")
    }

    fun typeTextIntoNode(text: String, targetHint: String?): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("error", "No active window")

        val pkg = root.packageName?.toString().orEmpty()
        if (PhoneControlSafety.isBlockedPackage(pkg)) {
            return JSONObject().put("blocked", true).put("error", "Banking and payment apps are blocked.")
        }
        if (PhoneControlSafety.looksLikeCardOrPinSecret(text)) {
            return JSONObject().put("blocked", true).put("error", "Entering payment card numbers is blocked.")
        }

        val target = if (!targetHint.isNullOrBlank()) {
            findEditableNode(root, targetHint)
        } else {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: findFirstEditable(root)
        } ?: return JSONObject().put("error", "No editable input field found")

        val fieldLabels = listOfNotNull(
            target.hintText?.toString(),
            target.contentDescription?.toString(),
            target.viewIdResourceName,
            target.text?.toString()
        ).joinToString(" ")

        if (target.isPassword || PhoneControlSafety.isSensitiveFieldLabel(fieldLabels)) {
            return JSONObject().apply {
                put("blocked", true)
                put("error", "Password, PIN, OTP, and card input fields are blocked for security.")
            }
        }

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return JSONObject().put("status", if (ok) "typed" else "failed")
    }

    fun scrollScreen(direction: String): JSONObject {
        val root = rootInActiveWindow
            ?: return JSONObject().put("error", "No active window")

        val pkg = root.packageName?.toString().orEmpty()
        if (PhoneControlSafety.isBlockedPackage(pkg)) {
            return JSONObject().put("blocked", true).put("error", "Banking and payment apps are blocked.")
        }

        val scrollable = findFirstScrollable(root)
        val dir = direction.lowercase()
        if (scrollable != null && (dir == "up" || dir == "down")) {
            val action = if (dir == "down") {
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            } else {
                AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            }
            if (scrollable.performAction(action)) {
                return JSONObject().put("status", "scrolled").put("direction", dir)
            }
        }

        val dm = resources.displayMetrics
        val cx = dm.widthPixels / 2f
        val cy = dm.heightPixels / 2f
        val path = Path().apply {
            when (dir) {
                "down" -> {
                    moveTo(cx, dm.heightPixels * 0.72f)
                    lineTo(cx, dm.heightPixels * 0.28f)
                }
                "up" -> {
                    moveTo(cx, dm.heightPixels * 0.28f)
                    lineTo(cx, dm.heightPixels * 0.72f)
                }
                "left" -> {
                    moveTo(dm.widthPixels * 0.8f, cy)
                    lineTo(dm.widthPixels * 0.2f, cy)
                }
                else -> {
                    moveTo(dm.widthPixels * 0.2f, cy)
                    lineTo(dm.widthPixels * 0.8f, cy)
                }
            }
        }
        val ok = dispatchGesture(
            GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 280L))
                .build(),
            null,
            null
        )
        return JSONObject().put("status", if (ok) "scrolled" else "failed").put("direction", dir)
    }

    fun performKey(key: String): JSONObject {
        val action = when (key.uppercase()) {
            "BACK" -> GLOBAL_ACTION_BACK
            "HOME" -> GLOBAL_ACTION_HOME
            "RECENTS" -> GLOBAL_ACTION_RECENTS
            "NOTIFICATIONS" -> GLOBAL_ACTION_NOTIFICATIONS
            "QUICK_SETTINGS" -> GLOBAL_ACTION_QUICK_SETTINGS
            "ENTER" -> {
                val focused = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                val ok = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    focused?.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id) == true
                } else {
                    focused?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
                }
                return JSONObject().put("status", if (ok) "pressed" else "unsupported")
            }
            else -> return JSONObject().put("error", "Unknown key: $key")
        }
        val ok = performGlobalAction(action)
        return JSONObject().put("status", if (ok) "pressed" else "failed").put("key", key)
    }

    private fun performTapGesture(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 60L))
            .build()
        return dispatchGesture(gesture, null, null)
    }

    private fun findMatchingNode(
        root: AccessibilityNodeInfo,
        text: String?,
        desc: String?,
        viewId: String?
    ): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val nodeText = node.text?.toString()?.trim().orEmpty()
            val nodeDesc = node.contentDescription?.toString()?.trim().orEmpty()
            val nodeId = node.viewIdResourceName.orEmpty()

            val textMatch = !text.isNullOrBlank() && nodeText.contains(text.trim(), ignoreCase = true)
            val descMatch = !desc.isNullOrBlank() && nodeDesc.contains(desc.trim(), ignoreCase = true)
            val idMatch = !viewId.isNullOrBlank() && nodeId.contains(viewId.trim(), ignoreCase = true)

            if (textMatch || descMatch || idMatch) return node

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findEditableNode(root: AccessibilityNodeInfo, hint: String): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) {
                val combined = listOfNotNull(
                    node.hintText?.toString(),
                    node.text?.toString(),
                    node.contentDescription?.toString(),
                    node.viewIdResourceName
                ).joinToString(" ")
                if (combined.contains(hint, ignoreCase = true)) return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    companion object {
        private const val MAX_INSPECT_NODES = 65

        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun isEnabledInSettings(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}
