package com.example.inkflow.input

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.util.concurrent.Executors

/**
 * InkFlow Accessibility Passthrough Service:
 * 1. Provides an elevated `TYPE_ACCESSIBILITY_OVERLAY` WindowManager context so the ink canvas
 *    and floating toolbar stay visible over normal apps, split-screen, PiP, and fullscreen video.
 * 2. Implements the root-free Hybrid Finger Passthrough Engine:
 *    - 1-Finger taps, long presses, drags, scrolls, and flings forwarded to the underlying app
 *      via `dispatchGesture()` (`StrokeDescription` with `willContinue` incremental chunks).
 *    - 2-Finger multi-stroke pinch-to-zoom forwarding when native app zoom is active.
 * 3. Tracks the foreground application package name for automatic per-app ink persistence.
 * 4. Captures full-screen screenshots (API 30+) for one-tap "Save Screenshot with Ink (PNG)".
 */
class AccessibilityPassthroughService : AccessibilityService() {

    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var lastDispatchedX = 0f
    private var lastDispatchedY = 0f
    private val screenshotExecutor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instanceRef = WeakReference(this)
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        if (pkg.isBlank() || pkg == packageName || pkg == "com.android.systemui") return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            if (_foregroundPackage.value != pkg) {
                _foregroundPackage.value = pkg
            }
        }
    }

    override fun onInterrupt() {
        activeStroke = null
    }

    override fun onDestroy() {
        activeStroke = null
        _isConnected.value = false
        instanceRef = null
        screenshotExecutor.shutdownNow()
        super.onDestroy()
    }

    /**
     * Dispatches a clean single tap or long press at raw screen coordinates [x, y].
     */
    fun dispatchTapOrLongPress(x: Float, y: Float, durationMs: Long = 45L) {
        val path = Path().apply {
            moveTo(x, y)
            lineTo(x + 0.5f, y + 0.5f)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(20L, 1200L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    /**
     * Begins an incremental finger drag/scroll gesture using `willContinue = true` (API 26+)
     * so scrolling underlying apps feels immediate and responsive.
     */
    fun beginFingerDrag(startX: Float, startY: Float, toX: Float, toY: Float, durationMs: Long = 28L) {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(toX, toY)
        }
        lastDispatchedX = toX
        lastDispatchedY = toY
        val stroke = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(12L, 60L), true)
        } else {
            GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(12L, 60L))
        }
        activeStroke = stroke
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * Continues an active `willContinue` finger scroll/drag stroke seamlessly.
     */
    fun continueFingerDrag(toX: Float, toY: Float, durationMs: Long = 22L, willContinue: Boolean = true) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            if (!willContinue) {
                dispatchScrollFling(lastDispatchedX, lastDispatchedY, toX, toY, durationMs)
            }
            return
        }
        val prev = activeStroke ?: run {
            if (willContinue) beginFingerDrag(lastDispatchedX, lastDispatchedY, toX, toY, durationMs)
            return
        }
        val path = Path().apply {
            moveTo(lastDispatchedX, lastDispatchedY)
            lineTo(toX, toY)
        }
        lastDispatchedX = toX
        lastDispatchedY = toY
        val next = prev.continueStroke(path, 0L, durationMs.coerceIn(10L, 80L), willContinue)
        activeStroke = if (willContinue) next else null
        dispatchGesture(GestureDescription.Builder().addStroke(next).build(), null, null)
    }

    /**
     * Dispatches a single-shot scroll or fling segment (fallback or velocity tail).
     */
    fun dispatchScrollFling(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
    ) {
        activeStroke = null
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(25L, 420L))
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    /**
     * Dispatches a multi-stroke 2-finger pinch-to-zoom gesture to the underlying app.
     */
    fun dispatchTwoFingerPinch(
        x0Start: Float, y0Start: Float, x0End: Float, y0End: Float,
        x1Start: Float, y1Start: Float, x1End: Float, y1End: Float,
        durationMs: Long = 140L,
    ) {
        activeStroke = null
        val p0 = Path().apply {
            moveTo(x0Start, y0Start)
            lineTo(x0End, y0End)
        }
        val p1 = Path().apply {
            moveTo(x1Start, y1Start)
            lineTo(x1End, y1End)
        }
        val dur = durationMs.coerceIn(40L, 350L)
        val s0 = GestureDescription.StrokeDescription(p0, 0L, dur)
        val s1 = GestureDescription.StrokeDescription(p1, 0L, dur)
        val gesture = GestureDescription.Builder()
            .addStroke(s0)
            .addStroke(s1)
            .build()
        dispatchGesture(gesture, null, null)
    }

    fun cancelActiveGesture() {
        activeStroke = null
    }

    /**
     * Captures the live underlying screen bitmap on Android 11+ (API 30+) without requiring
     * MediaProjection consent dialogs.
     */
    fun captureScreenBitmap(onResult: (Bitmap?) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            onResult(null)
            return
        }
        runCatching {
            takeScreenshot(
                Display.DEFAULT_DISPLAY,
                screenshotExecutor,
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val hwBmp = Bitmap.wrapHardwareBuffer(
                            screenshot.hardwareBuffer,
                            screenshot.colorSpace,
                        )
                        val swBmp = hwBmp?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBmp?.recycle()
                        screenshot.hardwareBuffer.close()
                        onResult(swBmp)
                    }

                    override fun onFailure(errorCode: Int) {
                        onResult(null)
                    }
                },
            )
        }.onFailure {
            onResult(null)
        }
    }

    companion object {
        @Volatile
        private var instanceRef: WeakReference<AccessibilityPassthroughService>? = null

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        private val _foregroundPackage = MutableStateFlow("default_canvas")
        val foregroundPackage: StateFlow<String> = _foregroundPackage.asStateFlow()

        fun currentInstance(): AccessibilityPassthroughService? = instanceRef?.get()
    }
}
