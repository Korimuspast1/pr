package com.dot.agent.agent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import com.dot.agent.ai.Screenshot
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/**
 * The piece that makes "onDevice automation" possible: it reads the UI tree of
 * whatever app is in the foreground and performs taps, swipes and typing.
 *
 * The user has to enable it once in Settings → Accessibility (Android never
 * lets an app switch this on itself). [isConnected] tells the UI whether that
 * happened.
 */
class DotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        private var live: DotAccessibilityService? = null

        val isConnected: Boolean get() = live != null

        /** The live service, or null when the user has not enabled it yet. */
        fun current(): DotAccessibilityService? = live
    }

    private val main = Handler(Looper.getMainLooper())
    private val gestureExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        live = this
        serviceInfo = (serviceInfo ?: AccessibilityServiceInfo()).apply {
            eventTypes = AccessibilityServiceInfo.EVENT_TYPE_WINDOW_STATE_CHANGED or
                AccessibilityServiceInfo.EVENT_TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            notificationTimeout = 120
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (live === this) live = null
        gestureExecutor.shutdownNow()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (live === this) live = null
        gestureExecutor.shutdownNow()
        super.onDestroy()
    }

    // ============================ reading ============================

    /** Screen size in pixels, used to translate swipe directions into coordinates. */
    fun screenWidth(): Int = resources.displayMetrics.widthPixels.coerceAtLeast(1)

    fun screenHeight(): Int = resources.displayMetrics.heightPixels.coerceAtLeast(1)

    fun foregroundPackage(): String = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull().orEmpty()

    /**
     * A compact, model-friendly description of the visible UI.
     * Only nodes that a human could actually interact with (or that carry text)
     * are included, and the whole digest is capped so it fits in a prompt.
     */
    fun screenDigest(maxNodes: Int = 90, maxChars: Int = 5000): String {
        val root = rootInActiveWindow ?: return "(нет доступа к окну — включи сервис в спец. возможностях)"
        val lines = mutableListOf<String>()
        var count = 0
        var chars = 0
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty() && count < maxNodes && chars < maxChars) {
            val node = queue.removeFirst() ?: continue
            if (isInteresting(node)) {
                val line = describe(node)
                if (line.isNotBlank()) {
                    if (chars + line.length > maxChars) break
                    lines += line
                    chars += line.length
                    count++
                }
            }
            for (i in 0 until node.childCount) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        val pkg = root.packageName?.toString().orEmpty()
        val header = "Приложение в фокусе: $pkg | экран ${screenWidth()}x${screenHeight()} | элементов: $count"
        return if (lines.isEmpty()) "$header\n(пусто)" else buildString {
            append(header).append('\n')
            lines.forEach { append(it).append('\n') }
        }
    }

    private fun isInteresting(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString().orEmpty()
        val description = node.contentDescription?.toString().orEmpty()
        val hasLabel = text.isNotBlank() || description.isNotBlank()
        val className = node.className?.toString().orEmpty()
        val interactive = node.isClickable || node.isScrollable || node.isLongClickable ||
            node.isEditable || node.isCheckable || node.isChecked || node.isSelected ||
            className.contains("Button") || className.contains("EditText") ||
            className.contains("Switch") || className.contains("CheckBox") ||
            className.contains("Tab") || className.contains("Slider")
        return hasLabel || interactive
    }

    private fun describe(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString()?.trim().orEmpty()
        val description = node.contentDescription?.toString()?.trim().orEmpty()
        val label = (text.ifBlank { description }).replace('\n', ' ').take(80)
        val className = node.className?.toString().substringAfterLast('.').orEmpty()
        val flags = buildList {
            if (node.isClickable) add("нажать")
            if (node.isLongClickable) add("удерживать")
            if (node.isScrollable) add("листать")
            if (node.isEditable) add("ввод")
            if (node.isCheckable) add(if (node.isChecked) "вкл" else "выкл")
            if (!node.isEnabled) add("неактивно")
        }
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        return buildString {
            append('-')
            if (label.isNotBlank()) append('"').append(label).append('"') else append("(без подписи)")
            if (className.isNotBlank()) append(" [").append(className).append(']')
            if (flags.isNotEmpty()) append(" {").append(flags.joinToString(", ")).append('}')
            append(" bounds=").append(bounds.toShortString())
            // Centre point, so the model can tap without arithmetic.
            append(" центр=(").append(bounds.centerX()).append(',').append(bounds.centerY()).append(')')
        }
    }

    /** Find the first visible node whose text/contentDescription matches. */
    fun findNodeByText(query: String, exact: Boolean = false): AccessibilityNodeInfo? {
        val root = rootInActiveWindow ?: return null
        val needle = query.trim()
        if (needle.isEmpty()) return null
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var best: AccessibilityNodeInfo? = null
        var visited = 0
        while (queue.isNotEmpty() && visited < 900) {
            val node = queue.removeFirst() ?: continue
            visited++
            val text = node.text?.toString()?.trim().orEmpty()
            val description = node.contentDescription?.toString()?.trim().orEmpty()
            val hit = (exact && (text.equals(needle, ignoreCase = true) || description.equals(needle, ignoreCase = true))) ||
                (!exact && (text.contains(needle, ignoreCase = true) || description.contains(needle, ignoreCase = true)))
            if (hit) {
                // Prefer a clickable ancestor with the same label: that is what actually reacts.
                val clickable = firstClickableAncestor(node) ?: node
                if (best == null) best = clickable
            }
            for (i in 0 until node.childCount) {
                runCatching { node.getChild(i) }.getOrNull()?.let { queue.add(it) }
            }
        }
        return best
    }

    private fun firstClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current: AccessibilityNodeInfo? = node
        var depth = 0
        while (current != null && depth < 6) {
            if (current.isClickable) return current
            current = current.parent
            depth++
        }
        return null
    }

    fun rectOf(node: AccessibilityNodeInfo): Rect = Rect().also { node.getBoundsInScreen(it) }

    // ============================ actions ============================

    suspend fun tap(x: Int, y: Int): Boolean = performGesture(
        GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(pointTo(x, y), 0, 90))
            .build(),
    )

    suspend fun longPress(x: Int, y: Int): Boolean = performGesture(
        GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(pointTo(x, y), 0, 700))
            .build(),
    )

    /** Swipe across a fraction of the screen in one of four directions. */
    suspend fun swipe(direction: String, percent: Int = 60): Boolean {
        val width = screenWidth()
        val height = screenHeight()
        val spanX = (width * percent / 100).coerceIn(1, width)
        val spanY = (height * percent / 100).coerceIn(1, height)
        val cx = width / 2
        val cy = height / 2
        val path = Path()
        val duration = 320L
        when (direction.lowercase()) {
            "up" -> { path.moveTo(cx.toFloat(), (cy + spanY / 2).toFloat()); path.lineTo(cx.toFloat(), (cy - spanY / 2).toFloat()) }
            "down" -> { path.moveTo(cx.toFloat(), (cy - spanY / 2).toFloat()); path.lineTo(cx.toFloat(), (cy + spanY / 2).toFloat()) }
            "left" -> { path.moveTo((cx + spanX / 2).toFloat(), cy.toFloat()); path.lineTo((cx - spanX / 2).toFloat(), cy.toFloat()) }
            else -> { path.moveTo((cx - spanX / 2).toFloat(), cy.toFloat()); path.lineTo((cx + spanX / 2).toFloat(), cy.toFloat()) }
        }
        return performGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, duration)).build(),
        )
    }

    private fun pointTo(x: Int, y: Int): Path = Path().apply {
        moveTo(x.coerceIn(0, screenWidth() - 1).toFloat(), y.coerceIn(0, screenHeight() - 1).toFloat())
    }

    private suspend fun performGesture(gesture: GestureDescription): Boolean =
        withTimeoutOrNull(GESTURE_TIMEOUT_MS) {
            suspendCancellableCoroutine { continuation ->
                val dispatched = runCatching {
                    dispatchGesture(
                        gesture,
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                if (continuation.isActive) continuation.resume(true)
                            }

                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                if (continuation.isActive) continuation.resume(false)
                            }
                        },
                        main,
                    )
                }
                if (dispatched.isFailure && continuation.isActive) continuation.resume(false)
            }
        } ?: false

    /** Type into the focused field; falls back to clipboard+paste. */
    fun typeText(text: String): Boolean {
        if (text.isEmpty()) return true
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null) {
            val arguments = android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)) return true
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Dot", text))
            val target = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (target != null && target.performAction(AccessibilityNodeInfo.ACTION_PASTE)) return true
        }
        return false
    }

    fun pressKey(key: String): Boolean {
        val action = when (key.lowercase()) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents", "overview" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings", "quicksettings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> return false
        }
        return performGlobalAction(action)
    }

    /**
     * Screenshot of the current display, as base64 PNG.
     * Requires the `canTakeScreenshot` capability declared in the service config.
     */
    suspend fun captureScreenshot(): Screenshot? = withTimeoutOrNull(SCREENSHOT_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            val callback = object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    if (!continuation.isActive) return
                    val bitmap = runCatching { result.toBitmap() }.getOrNull()
                    if (bitmap == null) {
                        continuation.resume(null)
                        return
                    }
                    val data = java.io.ByteArrayOutputStream().also { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }.toByteArray()
                    val encoded = java.util.Base64.getEncoder().encodeToString(data)
                    continuation.resume(Screenshot(encoded, bitmap.width, bitmap.height))
                }

                override fun onFailure(errorCode: Int) {
                    if (continuation.isActive) continuation.resume(null)
                }
            }
            runCatching {
                takeScreenshot(Display.DEFAULT_DISPLAY, gestureExecutor, callback)
            }
        }
    }

    /**
     * ScreenshotResult → Bitmap.
     *
     * `hardwareBuffer` is the only field that is guaranteed to be in the public
     * SDK, and `HardwareBuffer.toBitmap` needs API 31+, so on Android 11 this
     * simply returns null (screenshots are optional and off by default).
     */
    @android.annotation.SuppressLint("WrongThread")
    private fun AccessibilityService.ScreenshotResult.toBitmap(): Bitmap? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        val buffer = hardwareBuffer ?: return null
        return runCatching { buffer.toBitmap(width, height, PixelFormat.RGBA_8888) }.getOrNull()
    }

    private companion object {
        const val GESTURE_TIMEOUT_MS = 6_000L
        const val SCREENSHOT_TIMEOUT_MS = 8_000L
    }
}