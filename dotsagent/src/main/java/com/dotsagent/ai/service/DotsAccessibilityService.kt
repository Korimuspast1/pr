package com.dotsagent.ai.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import com.dotsagent.ai.DotsApplication
import com.dotsagent.ai.model.ScreenElement
import com.dotsagent.ai.model.ScreenSnapshot
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min

class DotsAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: DotsAccessibilityService? = null
            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }

    private var lastVolumeDownMs: Long = 0L
    private var lastNodeMap: Map<Int, AccessibilityNodeInfo> = emptyMap()
    private var lastElementsMap: Map<Int, ScreenElement> = emptyMap()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isRunning.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen state is pulled on-demand during active tasks to save battery on One UI & OxygenOS
    }

    override fun onInterrupt() {
        // Required override
    }

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event != null &&
            event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN &&
            event.action == KeyEvent.ACTION_DOWN
        ) {
            val app = applicationContext as? DotsApplication
            val controller = app?.agentController
            val settings = app?.settingsRepository?.settings?.value
            if (controller != null &&
                settings?.volumeDownEmergencyStop == true &&
                controller.uiState.value.runState.isBusy
            ) {
                val now = System.currentTimeMillis()
                if (now - lastVolumeDownMs in 60..950) {
                    lastVolumeDownMs = 0L
                    controller.stopTask("Остановлено двойным нажатием Громкость -")
                    return true
                }
                lastVolumeDownMs = now
            }
        }
        return super.onKeyEvent(event)
    }

    override fun onDestroy() {
        instance = null
        _isRunning.value = false
        super.onDestroy()
    }

    fun getScreenDimensions(): Pair<Int, Int> {
        val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.currentWindowMetrics.bounds
            Pair(bounds.width().coerceAtLeast(1), bounds.height().coerceAtLeast(1))
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels.coerceAtLeast(1), dm.heightPixels.coerceAtLeast(1))
        }
    }

    suspend fun captureScreenSnapshot(includeScreenshot: Boolean): ScreenSnapshot {
        val (screenW, screenH) = getScreenDimensions()
        val collectedElements = mutableListOf<ScreenElement>()
        val nodeLookup = mutableMapOf<Int, AccessibilityNodeInfo>()
        var foregroundPkg = ""

        val roots = mutableListOf<AccessibilityNodeInfo>()
        runCatching {
            val winList = windows
            if (!winList.isNullOrEmpty()) {
                for (w in winList) {
                    val root = w.root ?: continue
                    val pkg = root.packageName?.toString().orEmpty()
                    if (pkg == packageName) continue
                    if (foregroundPkg.isBlank() && pkg.isNotBlank() && pkg != "com.android.systemui") {
                        foregroundPkg = pkg
                    }
                    roots.add(root)
                }
            }
        }

        if (roots.isEmpty()) {
            rootInActiveWindow?.let { root ->
                val pkg = root.packageName?.toString().orEmpty()
                if (pkg != packageName) {
                    foregroundPkg = pkg
                    roots.add(root)
                }
            }
        }

        if (foregroundPkg.isBlank()) {
            foregroundPkg = roots.firstOrNull()?.packageName?.toString().orEmpty()
        }

        var nextIndex = 1
        val seenRects = HashSet<String>()

        fun traverse(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 42 || nextIndex > 90) return
            if (!node.isVisibleToUser) return

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val validSize = rect.width() > 6 && rect.height() > 6 &&
                rect.right > 0 && rect.bottom > 0 &&
                rect.left < screenW && rect.top < screenH

            if (validSize) {
                val rawText = node.text?.toString()?.trim().orEmpty()
                val rawDesc = node.contentDescription?.toString()?.trim().orEmpty()
                val clickable = node.isClickable || node.isLongClickable
                val editable = node.isEditable
                val scrollable = node.isScrollable
                val checkable = node.isCheckable

                val meaningful = clickable || editable || scrollable || checkable ||
                    rawText.isNotBlank() || rawDesc.isNotBlank()

                if (meaningful) {
                    // Merge child text if clickable container has empty text
                    val effectiveText = if (rawText.isBlank() && clickable && !editable) {
                        collectChildSnippet(node, 0).take(80)
                    } else {
                        rawText
                    }

                    val dedupKey = "${rect.left},${rect.top},${rect.right},${rect.bottom}|$effectiveText|$clickable|$editable"
                    if ( (clickable || editable || scrollable || effectiveText.isNotBlank() || rawDesc.isNotBlank()) &&
                        seenRects.add(dedupKey)
                    ) {
                        val idx = nextIndex++
                        val elem = ScreenElement(
                            index = idx,
                            className = node.className?.toString().orEmpty(),
                            text = effectiveText,
                            contentDesc = rawDesc,
                            viewId = node.viewIdResourceName.orEmpty(),
                            clickable = clickable,
                            editable = editable,
                            scrollable = scrollable,
                            checkable = checkable,
                            checked = node.isChecked,
                            focused = node.isFocused,
                            left = rect.left.coerceIn(0, screenW),
                            top = rect.top.coerceIn(0, screenH),
                            right = rect.right.coerceIn(0, screenW),
                            bottom = rect.bottom.coerceIn(0, screenH),
                        )
                        collectedElements.add(elem)
                        nodeLookup[idx] = node
                    }
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                if (nextIndex > 90) break
                traverse(node.getChild(i), depth + 1)
            }
        }

        roots.forEach { traverse(it, 0) }
        lastNodeMap = nodeLookup
        lastElementsMap = collectedElements.associateBy { it.index }

        val screenshotB64 = if (includeScreenshot && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            captureAnnotatedScreenshotBase64(collectedElements, screenW, screenH)
        } else {
            null
        }

        return ScreenSnapshot(
            packageName = foregroundPkg,
            screenWidth = screenW,
            screenHeight = screenH,
            elements = collectedElements,
            screenshotBase64Jpeg = screenshotB64,
        )
    }

    private fun collectChildSnippet(node: AccessibilityNodeInfo, depth: Int): String {
        if (depth > 3) return ""
        val parts = mutableListOf<String>()
        node.text?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        node.contentDescription?.toString()?.trim()?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        if (parts.isNotEmpty()) return parts.joinToString(" ")
        for (i in 0 until min(node.childCount, 6)) {
            val child = node.getChild(i) ?: continue
            val sub = collectChildSnippet(child, depth + 1)
            if (sub.isNotBlank()) parts.add(sub)
        }
        return parts.joinToString(" ").trim()
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun captureAnnotatedScreenshotBase64(
        elements: List<ScreenElement>,
        screenW: Int,
        screenH: Int,
    ): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val rawBitmap: Bitmap = withTimeoutOrNull(3500L) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                val buffer = screenshot.hardwareBuffer
                                val hwBmp = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                val softBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, true)
                                hwBmp?.recycle()
                                buffer.close()
                                if (cont.isActive) cont.resume(softBmp)
                            }

                            override fun onFailure(errorCode: Int) {
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (_: Throwable) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        } ?: return null

        return try {
            val maxDim = 1080f
            val scale = min(1f, maxDim / max(rawBitmap.width, rawBitmap.height).toFloat())
            val targetW = (rawBitmap.width * scale).toInt().coerceAtLeast(1)
            val targetH = (rawBitmap.height * scale).toInt().coerceAtLeast(1)

            val scaled = if (scale < 0.99f) {
                Bitmap.createScaledBitmap(rawBitmap, targetW, targetH, true).also {
                    if (it !== rawBitmap) rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            drawSetOfMarkBadges(scaled, elements, screenW, screenH)

            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, out)
            scaled.recycle()
            Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            runCatching { rawBitmap.recycle() }
            null
        }
    }

    private fun drawSetOfMarkBadges(
        bitmap: Bitmap,
        elements: List<ScreenElement>,
        origW: Int,
        origH: Int,
    ) {
        if (origW <= 0 || origH <= 0) return
        val sx = bitmap.width.toFloat() / origW.toFloat()
        val sy = bitmap.height.toFloat() / origH.toFloat()
        val canvas = Canvas(bitmap)

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2f
            color = Color.argb(175, 77, 163, 255)
        }
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = Color.argb(220, 18, 25, 48)
        }
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 19f
            isFakeBoldText = true
        }

            elements.filter { it.clickable || it.editable }.take(55).forEach { el ->
            val l = el.left * sx
            val t = el.top * sy
            val r = el.right * sx
            val b = el.bottom * sy
            canvas.drawRoundRect(RectF(l, t, r, b), 6f, 6f, borderPaint)

            val label = el.index.toString()
            val tw = textPaint.measureText(label)
            val badgeW = tw + 10f
            val badgeH = 24f
            val bx = l.coerceIn(0f, (bitmap.width - badgeW).coerceAtLeast(0f))
            val by = (t - badgeH * 0.4f).coerceIn(0f, (bitmap.height - badgeH).coerceAtLeast(0f))
            val badgeRect = RectF(bx, by, bx + badgeW, by + badgeH)
            canvas.drawRoundRect(badgeRect, 6f, 6f, bgPaint)
            canvas.drawRoundRect(badgeRect, 6f, 6f, borderPaint)
            canvas.drawText(label, bx + 5f, by + badgeH - 6f, textPaint)
        }

        // Game / Canvas mode (0..4 Accessibility nodes, e.g. Unity/3D games like Drone Flames):
        // Draw subtle 0..1000 coordinate ruler markers along top & left borders so Vision models
        // hit exact button/world coordinates via tap_xy / swipe!
        if (elements.size < 5) {
            val gridLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1f
                color = Color.argb(65, 138, 180, 248)
            }
            val rulerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(235, 255, 224, 130)
                textSize = 17f
                isFakeBoldText = true
            }
            val rulerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.argb(175, 10, 12, 18)
            }
            for (norm in 100..900 step 100) {
                val gx = (norm / 1000f) * bitmap.width
                val gy = (norm / 1000f) * bitmap.height
                canvas.drawLine(gx, 0f, gx, bitmap.height.toFloat(), gridLinePaint)
                canvas.drawLine(0f, gy, bitmap.width.toFloat(), gy, gridLinePaint)

                val lbl = norm.toString()
                val tw = rulerTextPaint.measureText(lbl)
                canvas.drawRoundRect(RectF(gx - tw / 2 - 3f, 2f, gx + tw / 2 + 3f, 22f), 4f, 4f, rulerBgPaint)
                canvas.drawText(lbl, gx - tw / 2, 18f, rulerTextPaint)

                canvas.drawRoundRect(RectF(2f, gy - 11f, tw + 8f, gy + 9f), 4f, 4f, rulerBgPaint)
                canvas.drawText(lbl, 5f, gy + 5f, rulerTextPaint)
            }
        }
    }

    fun resolveNormalizedPoint(normX: Int, normY: Int): Pair<Float, Float> {
        val (w, h) = getScreenDimensions()
        val px = (normX.coerceIn(0, 1000) / 1000f) * w
        val py = (normY.coerceIn(0, 1000) / 1000f) * h
        return Pair(px, py)
    }

    fun resolveElementCenter(elementId: Int): Pair<Float, Float>? {
        val el = lastElementsMap[elementId] ?: return null
        return Pair(el.centerX.toFloat(), el.centerY.toFloat())
    }

    suspend fun tapElement(elementId: Int): Boolean {
        val el = lastElementsMap[elementId]
        val node = lastNodeMap[elementId]

        if (el != null) {
            val tapped = dispatchTapGesture(el.centerX.toFloat(), el.centerY.toFloat(), 65L)
            if (tapped) return true
        }

        if (node != null) {
            var cur: AccessibilityNodeInfo? = node
            var hops = 0
            while (cur != null && hops < 5) {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                cur = cur.parent
                hops++
            }
        }
        return false
    }

    suspend fun tapNormalized(normX: Int, normY: Int): Boolean {
        val (px, py) = resolveNormalizedPoint(normX, normY)
        return dispatchTapGesture(px, py, 65L)
    }

    suspend fun longPressElementOrNormalized(elementId: Int, normX: Int, normY: Int): Boolean {
        val el = if (elementId > 0) lastElementsMap[elementId] else null
        if (el != null) {
            return dispatchTapGesture(el.centerX.toFloat(), el.centerY.toFloat(), 680L)
        }
        if (normX >= 0 && normY >= 0) {
            val (px, py) = resolveNormalizedPoint(normX, normY)
            return dispatchTapGesture(px, py, 680L)
        }
        return false
    }

    suspend fun typeTextIntoField(
        elementId: Int,
        text: String,
        clearFirst: Boolean,
        pressEnter: Boolean,
    ): Boolean {
        if (elementId > 0) {
            val el = lastElementsMap[elementId]
            val node = lastNodeMap[elementId]
            if (node != null) {
                node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
            if (el != null) {
                dispatchTapGesture(el.centerX.toFloat(), el.centerY.toFloat(), 60L)
            }
            delay(340L)
        }

        val explicitNode = if (elementId > 0) lastNodeMap[elementId] else null
        val focusedNode = findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val targetNode: AccessibilityNodeInfo? = when {
            explicitNode != null && explicitNode.isEditable -> explicitNode
            focusedNode != null && focusedNode.isEditable -> focusedNode
            explicitNode != null -> explicitNode
            focusedNode != null -> focusedNode
            else -> findPreferredEditableNode(rootInActiveWindow)
        }

        var typedOk = false
        if (targetNode != null) {
            val existing = if (!clearFirst) targetNode.text?.toString().orEmpty() else ""
            val combined = existing + text
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    combined
                )
            }
            typedOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

            if (!typedOk) {
                // Fallback via Clipboard paste for custom WebView / Flutter / Compose fields
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("dots_input", text))
                targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
                typedOk = targetNode.performAction(AccessibilityNodeInfo.ACTION_PASTE)
            }

            if (pressEnter && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                delay(180L)
                targetNode.performAction(
                    AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id
                )
            }
        }
        return typedOk
    }

    private fun findPreferredEditableNode(root: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (root == null) return null
        val candidates = mutableListOf<Pair<Int, AccessibilityNodeInfo>>()
        fun collect(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 25) return
            if (node.isEditable && node.isVisibleToUser) {
                val r = Rect()
                node.getBoundsInScreen(r)
                candidates.add(r.centerY() to node)
            }
            for (i in 0 until node.childCount) {
                collect(node.getChild(i), depth + 1)
            }
        }
        collect(root, 0)
        // Prefer the bottom-most editable field (chat composer bar rather than top search field)
        return candidates.maxByOrNull { it.first }?.second
    }

    suspend fun scrollDirection(direction: String): Boolean {
        val (w, h) = getScreenDimensions()
        val cx = w * 0.5f
        return when (direction.lowercase()) {
            "up" -> dispatchSwipeGesture(cx, h * 0.28f, cx, h * 0.76f, 360L)
            "left" -> dispatchSwipeGesture(w * 0.82f, h * 0.5f, w * 0.18f, h * 0.5f, 320L)
            "right" -> dispatchSwipeGesture(w * 0.18f, h * 0.5f, w * 0.82f, h * 0.5f, 320L)
            else -> dispatchSwipeGesture(cx, h * 0.76f, cx, h * 0.26f, 360L) // "down" = scroll content down
        }
    }

    suspend fun swipeNormalized(x1: Int, y1: Int, x2: Int, y2: Int): Boolean {
        val (sx, sy) = resolveNormalizedPoint(x1, y1)
        val (ex, ey) = resolveNormalizedPoint(x2, y2)
        return dispatchSwipeGesture(sx, sy, ex, ey, 360L)
    }

    private suspend fun dispatchTapGesture(x: Float, y: Float, durationMs: Long): Boolean {
        val (w, h) = getScreenDimensions()
        val safeX = x.coerceIn(2f, (w - 2).toFloat())
        val safeY = y.coerceIn(2f, (h - 2).toFloat())

        val path = Path().apply { moveTo(safeX, safeY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        return withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && cont.isActive) cont.resume(false)
            }
        } ?: false
    }

    private suspend fun dispatchSwipeGesture(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long,
    ): Boolean {
        val (w, h) = getScreenDimensions()
        val path = Path().apply {
            moveTo(x1.coerceIn(2f, (w - 2).toFloat()), y1.coerceIn(2f, (h - 2).toFloat()))
            lineTo(x2.coerceIn(2f, (w - 2).toFloat()), y2.coerceIn(2f, (h - 2).toFloat()))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs))
            .build()

        return withTimeoutOrNull(2800L) {
            suspendCancellableCoroutine { cont ->
                val dispatched = dispatchGesture(
                    gesture,
                    object : GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(true)
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            if (cont.isActive) cont.resume(false)
                        }
                    },
                    null
                )
                if (!dispatched && cont.isActive) cont.resume(false)
            }
        } ?: false
    }
}
