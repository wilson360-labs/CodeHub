package com.codehub.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Optional, user-enabled UI bridge. Targets only the current window and never reads password values. */
class AssistantAutomationService : AccessibilityService() {
    override fun onServiceConnected() {
        serviceInfo = serviceInfo.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 100
        }
        instance = this
    }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    fun click(target: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = find(root) { n -> n.isClickable && (n.text?.toString().equals(target, true) || n.contentDescription?.toString().equals(target, true) || n.viewIdResourceName == target) }
        return matches.firstOrNull()?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
    }

    fun setFocusedText(value: String): Boolean {
        val node = rootInActiveWindow?.let { root -> find(root) { it.isFocused && it.isEditable }.firstOrNull() } ?: return false
        if (node.isPassword || value.length > 1000) return false
        return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) })
    }

    fun scroll(direction: String): Boolean {
        val action = if (direction == "up") AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        val node = rootInActiveWindow?.let { root -> find(root) { it.isScrollable }.firstOrNull() } ?: return false
        return node.performAction(action)
    }

    fun back(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun home(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    private fun find(root: AccessibilityNodeInfo, predicate: (AccessibilityNodeInfo) -> Boolean): List<AccessibilityNodeInfo> {
        val result = ArrayList<AccessibilityNodeInfo>()
        val queue = ArrayDeque<AccessibilityNodeInfo>(); queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited++ < 500) {
            val node = queue.removeFirst()
            if (runCatching { predicate(node) }.getOrDefault(false)) result += node
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return result
    }

    companion object {
        @Volatile private var instance: AssistantAutomationService? = null
        fun available() = instance != null
        suspend fun perform(call: AssistantToolCall): AssistantExecutionResult = withContext(Dispatchers.Main.immediate) {
            val service = instance ?: return@withContext AssistantExecutionResult(false, "La automatización de pantalla está apagada. Puedes activarla en Ajustes > Accesibilidad > Code Assistant.")
            val args = call.arguments
            val ok = when (call.name) {
                "ui_click" -> service.click(args.optString("target"))
                "ui_set_text" -> service.setFocusedText(args.optString("text"))
                "ui_scroll" -> service.scroll(args.optString("direction"))
                "ui_back" -> service.back()
                "ui_home" -> service.home()
                else -> false
            }
            AssistantExecutionResult(ok, if (ok) "Android informó que la acción de accesibilidad se realizó." else "Android no confirmó la acción en la ventana activa.")
        }
    }
}
