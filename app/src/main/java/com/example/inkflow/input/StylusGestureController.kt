package com.example.inkflow.input

import android.os.SystemClock
import android.view.MotionEvent
import com.example.inkflow.model.InkFlowPrefs
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Strict Input Router separating Stylus/Eraser/Mouse writing from Finger multi-touch &
 * underlying-app passthrough.
 *
 * Rules:
 * 1. Only TOOL_TYPE_STYLUS and TOOL_TYPE_ERASER draw/erase (plus TOOL_TYPE_MOUSE when
 *    prefs.stylusOnly == false). TOOL_TYPE_FINGER NEVER draws ink.
 * 2. While a stylus stroke is active, all palm/finger touches are rejected immediately.
 * 3. Stuck-Touch Self-Healing: On any fresh ACTION_DOWN where pointerCount == 1, clear
 *    stale multi-touch/forwarding locks.
 * 4. Dual-Mode Finger Passthrough (when no stylus is active):
 *    - 3 Fingers: Never forwarded; always pans infinite 2D canvas via MultiTouchCanvasController.
 *    - 2 Fingers: Pinch-to-zoom InkFlow canvas (if zoomed/panned or in-app/non-zoomable mode),
 *      or forwards multi-stroke pinch to underlying app via AccessibilityPassthroughService.
 *    - 1 Finger: In system overlay mode, forwards tap/long-press/scroll/fling to underlying app
 *      via AccessibilityPassthroughService (coordinating a brief touch-passthrough pulse so
 *      dispatched gestures never loop back into the overlay). In local in-app mode, returns
 *      false so the underlying view/scroll container handles it natively at 120 Hz.
 */
class StylusGestureController(
    private val density: Float,
    private val isSystemOverlay: Boolean,
    private val multiTouch: MultiTouchCanvasController,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        fun getPrefs(): InkFlowPrefs
        fun isStylusActive(): Boolean
        fun onStylusDown(event: MotionEvent, pointerIndex: Int, isHardwareEraser: Boolean)
        fun onStylusMove(event: MotionEvent, pointerIndex: Int)
        fun onStylusUpOrCancel(event: MotionEvent, cancelled: Boolean)
        fun onRequestPassthroughPulse(durationMs: Long, action: () -> Unit)
    }

    private var activeStylusPointerId = MotionEvent.INVALID_POINTER_ID

    // 1-finger passthrough tracking (raw screen coordinates)
    private var fingerTracking = false
    private var fingerDownTime = 0L
    private var fingerDownRawX = 0f
    private var fingerDownRawY = 0f
    private var fingerLastRawX = 0f
    private var fingerLastRawY = 0f
    private var fingerLastTime = 0L
    private var fingerMoved = false
    private var fingerVx = 0f
    private var fingerVy = 0f

    // 2-finger pinch forwarding tracking (when forwarding native zoom to underlying app)
    private var forwardingTwoFingerPinch = false
    private var pinchStartX0 = 0f
    private var pinchStartY0 = 0f
    private var pinchStartX1 = 0f
    private var pinchStartY1 = 0f
    private var pinchLastX0 = 0f
    private var pinchLastY0 = 0f
    private var pinchLastX1 = 0f
    private var pinchLastY1 = 0f

    private val touchSlopPx = 8f * density

    fun isDrawingToolType(toolType: Int, prefs: InkFlowPrefs, pointerCount: Int = 1): Boolean {
        return when (toolType) {
            MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER -> true
            MotionEvent.TOOL_TYPE_MOUSE -> !prefs.stylusOnly
            MotionEvent.TOOL_TYPE_FINGER -> !prefs.stylusOnly && pointerCount == 1
            else -> false
        }
    }

    fun onTouchEvent(event: MotionEvent): Boolean {
        val prefs = callbacks.getPrefs()
        if (!prefs.enabled) return false

        val action = event.actionMasked
        val actionIndex = event.actionIndex

        // 0. Stuck-Touch Self-Healing on any fresh single-pointer ACTION_DOWN
        if (action == MotionEvent.ACTION_DOWN && event.pointerCount == 1) {
            multiTouch.selfHealOnFreshDown()
            fingerTracking = false
            forwardingTwoFingerPinch = false
            activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
        }

        // 1. Check if active stylus stroke is already running -> reject all palm/finger touches immediately
        if (activeStylusPointerId != MotionEvent.INVALID_POINTER_ID) {
            val idx = event.findPointerIndex(activeStylusPointerId)
            if (idx < 0) {
                activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
                callbacks.onStylusUpOrCancel(event, cancelled = true)
                return true
            }
            when (action) {
                MotionEvent.ACTION_MOVE -> {
                    callbacks.onStylusMove(event, idx)
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
                    callbacks.onStylusUpOrCancel(event, cancelled = action == MotionEvent.ACTION_CANCEL)
                    return true
                }
                MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(actionIndex) == activeStylusPointerId) {
                        activeStylusPointerId = MotionEvent.INVALID_POINTER_ID
                        callbacks.onStylusUpOrCancel(event, cancelled = false)
                    }
                    return true
                }
                else -> return true // Palm rejection: absorb extra finger downs while writing
            }
        }

        // 2. Stylus / Eraser / (optional) Mouse entry on DOWN or POINTER_DOWN
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            val toolType = event.getToolType(actionIndex)
            if (isDrawingToolType(toolType, prefs, event.pointerCount)) {
                // Stylus always takes immediate priority over any in-progress finger state
                fingerTracking = false
                forwardingTwoFingerPinch = false
                multiTouch.selfHealOnFreshDown()
                activeStylusPointerId = event.getPointerId(actionIndex)
                val hwEraser = toolType == MotionEvent.TOOL_TYPE_ERASER ||
                    (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
                callbacks.onStylusDown(event, actionIndex, hwEraser)
                return true
            }
        }

        // 3. Finger-only multi-touch & Hybrid Passthrough (TOOL_TYPE_FINGER never draws ink)
        val fingerCount = countFingerPointers(event)
        if (fingerCount == 0 && action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) {
            return false
        }

        when (action) {
            MotionEvent.ACTION_DOWN -> {
                if (event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
                    if (!isSystemOverlay) {
                        // In-app mode: let underlying view/WebView handle single-finger scrolling natively
                        return false
                    }
                    startOneFingerTracking(event)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                fingerTracking = false
                if (fingerCount >= 3 && prefs.threeFingerCanvasScroll) {
                    forwardingTwoFingerPinch = false
                    multiTouch.startThreeFingerPan(event)
                    return true
                }
                if (fingerCount == 2 && prefs.twoFingerZoom) {
                    // Use InkFlow canvas zoom if in-app, already canvas-zoomed/panned, or Accessibility unavailable
                    val useCanvasZoom = !isSystemOverlay ||
                        multiTouch.isCanvasZoomedOrPanned ||
                        AccessibilityPassthroughService.currentInstance() == null
                    if (useCanvasZoom) {
                        multiTouch.startTwoFingerZoom(event)
                    } else {
                        forwardingTwoFingerPinch = true
                        pinchStartX0 = event.getRawXSafe(0)
                        pinchStartY0 = event.getRawYSafe(0)
                        pinchStartX1 = event.getRawXSafe(1)
                        pinchStartY1 = event.getRawYSafe(1)
                        pinchLastX0 = pinchStartX0
                        pinchLastY0 = pinchStartY0
                        pinchLastX1 = pinchStartX1
                        pinchLastY1 = pinchStartY1
                    }
                    return true
                }
                return isSystemOverlay
            }

            MotionEvent.ACTION_MOVE -> {
                if (multiTouch.activeMode != MultiTouchCanvasController.GestureMode.NONE) {
                    return multiTouch.onMove(event, prefs.canvasScrollSpeed)
                }
                if (forwardingTwoFingerPinch && event.pointerCount >= 2) {
                    pinchLastX0 = event.getRawXSafe(0)
                    pinchLastY0 = event.getRawYSafe(0)
                    pinchLastX1 = event.getRawXSafe(1)
                    pinchLastY1 = event.getRawYSafe(1)
                    return true
                }
                if (fingerTracking) {
                    updateOneFingerTracking(event)
                    return true
                }
                return false
            }

            MotionEvent.ACTION_POINTER_UP -> {
                val remaining = (event.pointerCount - 1).coerceAtLeast(0)
                if (multiTouch.activeMode != MultiTouchCanvasController.GestureMode.NONE) {
                    multiTouch.onPointerUpOrCancel(remaining)
                    return true
                }
                if (forwardingTwoFingerPinch && remaining < 2) {
                    forwardingTwoFingerPinch = false
                    dispatchForwardedTwoFingerPinch()
                    return true
                }
                return isSystemOverlay
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val cancelled = action == MotionEvent.ACTION_CANCEL
                if (multiTouch.activeMode != MultiTouchCanvasController.GestureMode.NONE) {
                    multiTouch.onPointerUpOrCancel(0)
                    return true
                }
                if (forwardingTwoFingerPinch) {
                    forwardingTwoFingerPinch = false
                    if (!cancelled) dispatchForwardedTwoFingerPinch()
                    return true
                }
                if (fingerTracking) {
                    fingerTracking = false
                    if (!cancelled) {
                        finishOneFingerForwarding(event)
                    } else {
                        AccessibilityPassthroughService.currentInstance()?.cancelActiveGesture()
                    }
                    return true
                }
                return false
            }
        }
        return false
    }

    private fun countFingerPointers(event: MotionEvent): Int {
        var count = 0
        for (i in 0 until event.pointerCount) {
            if (event.getToolType(i) == MotionEvent.TOOL_TYPE_FINGER) count++
        }
        return count
    }

    private fun startOneFingerTracking(event: MotionEvent) {
        fingerTracking = true
        fingerMoved = false
        fingerDownTime = SystemClock.uptimeMillis()
        fingerLastTime = fingerDownTime
        fingerDownRawX = event.rawX
        fingerDownRawY = event.rawY
        fingerLastRawX = fingerDownRawX
        fingerLastRawY = fingerDownRawY
        fingerVx = 0f
        fingerVy = 0f
    }

    private fun updateOneFingerTracking(event: MotionEvent) {
        val now = SystemClock.uptimeMillis()
        val rx = event.rawX
        val ry = event.rawY
        val dt = maxOf(1L, now - fingerLastTime).toFloat()
        val dx = rx - fingerLastRawX
        val dy = ry - fingerLastRawY
        fingerVx = fingerVx * 0.45f + (dx / dt) * 0.55f
        fingerVy = fingerVy * 0.45f + (dy / dt) * 0.55f
        fingerLastRawX = rx
        fingerLastRawY = ry
        fingerLastTime = now
        if (!fingerMoved && hypot(rx - fingerDownRawX, ry - fingerDownRawY) > touchSlopPx) {
            fingerMoved = true
        }
    }

    private fun finishOneFingerForwarding(event: MotionEvent) {
        val service = AccessibilityPassthroughService.currentInstance() ?: return
        val endX = event.rawX
        val endY = event.rawY
        val elapsed = (SystemClock.uptimeMillis() - fingerDownTime).coerceIn(25L, 900L)

        if (!fingerMoved) {
            // Clean tap or long-press forwarding
            val dur = if (elapsed >= 420L) elapsed.coerceAtMost(750L) else 45L
            callbacks.onRequestPassthroughPulse(dur + 45L) {
                service.dispatchTapOrLongPress(endX, endY, dur)
            }
            return
        }

        // Compute scroll / fling projection so underlying lists & PDFs scroll naturally
        val speed = hypot(fingerVx, fingerVy)
        val isFling = speed > 0.55f
        val swipeDur = if (isFling) 95L else elapsed.coerceIn(75L, 260L)
        val flingBoostX = if (isFling) (fingerVx * 110f).coerceIn(-360f * density, 360f * density) else 0f
        val flingBoostY = if (isFling) (fingerVy * 110f).coerceIn(-480f * density, 480f * density) else 0f
        val targetX = (endX + flingBoostX).coerceAtLeast(1f)
        val targetY = (endY + flingBoostY).coerceAtLeast(1f)

        callbacks.onRequestPassthroughPulse(swipeDur + 55L) {
            service.dispatchScrollFling(
                startX = fingerDownRawX,
                startY = fingerDownRawY,
                endX = targetX,
                endY = targetY,
                durationMs = swipeDur,
            )
        }
    }

    private fun dispatchForwardedTwoFingerPinch() {
        val service = AccessibilityPassthroughService.currentInstance() ?: return
        val delta0 = hypot(pinchLastX0 - pinchStartX0, pinchLastY0 - pinchStartY0)
        val delta1 = hypot(pinchLastX1 - pinchStartX1, pinchLastY1 - pinchStartY1)
        if (delta0 < touchSlopPx && delta1 < touchSlopPx) return
        val dur = 140L
        callbacks.onRequestPassthroughPulse(dur + 60L) {
            service.dispatchTwoFingerPinch(
                pinchStartX0, pinchStartY0, pinchLastX0, pinchLastY0,
                pinchStartX1, pinchStartY1, pinchLastX1, pinchLastY1,
                durationMs = dur,
            )
        }
    }

    private fun MotionEvent.getRawXSafe(pointerIndex: Int): Float {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            getRawX(pointerIndex)
        } else {
            val offsetX = rawX - x
            getX(pointerIndex) + offsetX
        }
    }

    private fun MotionEvent.getRawYSafe(pointerIndex: Int): Float {
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            getRawY(pointerIndex)
        } else {
            val offsetY = rawY - y
            getY(pointerIndex) + offsetY
        }
    }

    fun isCanvasTransformActive(): Boolean =
        multiTouch.activeMode != MultiTouchCanvasController.GestureMode.NONE ||
            abs(multiTouch.scale - 1f) > 0.01f
}
