package com.example.inkflow.input

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import com.example.inkflow.model.MAX_CANVAS_SCALE
import com.example.inkflow.model.MIN_CANVAS_SCALE
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow

/**
 * Multi-Touch Infinite 2D Canvas Controller:
 * - 3 Fingers: Omnidirectional 2D infinite pan with momentum glide (0.92^(dt/16.67))
 *   and speed multiplier (50%–200%). Never forwarded to underlying apps.
 * - 2 Fingers: Smooth pinch-to-zoom (0.35x–5.0x) with magnetic smooth snap back to 1.0x
 *   (used when in fullscreen/non-zoomable apps or when canvas is already zoomed/panned).
 * - Stuck-Touch Self-Healing: Any fresh ACTION_DOWN where pointer count resets to 1 clears
 *   stale multi-touch lock states (e.g., if One UI intercepted a 3-finger screenshot gesture).
 */
class MultiTouchCanvasController(
    private val hostView: View,
    private val onTransformUpdated: (panX: Float, panY: Float, scale: Float, expanded: Boolean) -> Unit,
) {
    var panX: Float = 0f
        private set
    var panY: Float = 0f
        private set
    var scale: Float = 1.0f
        private set
    var isCanvasExpanded: Boolean = false
        private set

    var activeMode: GestureMode = GestureMode.NONE
        private set

    enum class GestureMode { NONE, TWO_FINGER_ZOOM, THREE_FINGER_PAN }

    private var prevCx = 0f
    private var prevCy = 0f
    private var prevDist = 0f
    private var vx = 0f
    private var vy = 0f
    private var lastMoveTime = 0L

    // Momentum & magnetic snap animation state
    private var momentumRunning = false
    private var momentumLastTime = 0L
    private var snapRunning = false
    private var snapStartTime = 0L
    private var snapFromScale = 1f
    private var snapFromPanX = 0f
    private var snapFromPanY = 0f
    private var snapToPanX = 0f
    private var snapToPanY = 0f

    private val momentumFrame = object : Runnable {
        override fun run() {
            if (!momentumRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = (now - momentumLastTime).coerceIn(1L, 50L).toFloat()
            momentumLastTime = now
            panX += vx * dt
            panY += vy * dt
            val decay = 0.92f.pow(dt / 16.67f)
            vx *= decay
            vy *= decay
            if (hypot(vx, vy) < 0.025f) {
                momentumRunning = false
            } else {
                hostView.postOnAnimation(this)
            }
            notifyTransform()
        }
    }

    private val snapFrame = object : Runnable {
        override fun run() {
            if (!snapRunning) return
            val now = SystemClock.uptimeMillis()
            val t = ((now - snapStartTime) / 180f).coerceIn(0f, 1f)
            val ease = 1f - (1f - t) * (1f - t) * (1f - t)
            scale = snapFromScale + (1.0f - snapFromScale) * ease
            panX = snapFromPanX + (snapToPanX - snapFromPanX) * ease
            panY = snapFromPanY + (snapToPanY - snapFromPanY) * ease
            if (t >= 1f) {
                scale = 1.0f
                panX = snapToPanX
                panY = snapToPanY
                snapRunning = false
            } else {
                hostView.postOnAnimation(this)
            }
            notifyTransform()
        }
    }

    val isCanvasZoomedOrPanned: Boolean
        get() = abs(scale - 1.0f) > 0.02f || abs(panX) > 2f || abs(panY) > 2f

    /**
     * Stuck-Touch Self-Healing: called on every fresh ACTION_DOWN with pointerCount == 1
     * so interrupted One UI edge/screenshot gestures can never leave multi-touch stuck.
     */
    fun selfHealOnFreshDown() {
        activeMode = GestureMode.NONE
        stopAnimations()
    }

    fun startThreeFingerPan(event: MotionEvent) {
        stopAnimations()
        activeMode = GestureMode.THREE_FINGER_PAN
        isCanvasExpanded = true
        val (cx, cy) = computeCentroid(event)
        prevCx = cx
        prevCy = cy
        vx = 0f
        vy = 0f
        lastMoveTime = SystemClock.uptimeMillis()
    }

    fun startTwoFingerZoom(event: MotionEvent) {
        if (event.pointerCount < 2) return
        stopAnimations()
        activeMode = GestureMode.TWO_FINGER_ZOOM
        isCanvasExpanded = true
        prevCx = (event.getX(0) + event.getX(1)) * 0.5f
        prevCy = (event.getY(0) + event.getY(1)) * 0.5f
        prevDist = maxOf(10f, hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)))
        lastMoveTime = SystemClock.uptimeMillis()
    }

    fun onMove(event: MotionEvent, canvasScrollSpeedPct: Int): Boolean {
        if (activeMode == GestureMode.NONE) return false
        val now = SystemClock.uptimeMillis()
        val dt = maxOf(1L, now - lastMoveTime).toFloat()
        lastMoveTime = now

        when (activeMode) {
            GestureMode.THREE_FINGER_PAN -> {
                if (event.pointerCount < 3) return true
                val (cx, cy) = computeCentroid(event)
                val speedMult = (canvasScrollSpeedPct.coerceIn(50, 200) / 100f)
                val dx = (cx - prevCx) * speedMult
                val dy = (cy - prevCy) * speedMult
                panX += dx
                panY += dy
                vx = vx * 0.45f + (dx / dt) * 0.55f
                vy = vy * 0.45f + (dy / dt) * 0.55f
                prevCx = cx
                prevCy = cy
                notifyTransform()
                return true
            }
            GestureMode.TWO_FINGER_ZOOM -> {
                if (event.pointerCount < 2) return true
                val cx = (event.getX(0) + event.getX(1)) * 0.5f
                val cy = (event.getY(0) + event.getY(1)) * 0.5f
                val dist = maxOf(10f, hypot(event.getX(1) - event.getX(0), event.getY(1) - event.getY(0)))
                val ratio = dist / maxOf(10f, prevDist)
                val newScale = (scale * ratio).coerceIn(MIN_CANVAS_SCALE, MAX_CANVAS_SCALE)
                val actualRatio = newScale / scale
                panX = cx - (cx - panX) * actualRatio + (cx - prevCx)
                panY = cy - (cy - panY) * actualRatio + (cy - prevCy)
                scale = newScale
                prevCx = cx
                prevCy = cy
                prevDist = dist
                notifyTransform()
                return true
            }
            else -> return false
        }
    }

    fun onPointerUpOrCancel(remainingPointers: Int) {
        if (activeMode == GestureMode.THREE_FINGER_PAN && remainingPointers < 3) {
            activeMode = GestureMode.NONE
            if (hypot(vx, vy) > 0.08f) {
                momentumRunning = true
                momentumLastTime = SystemClock.uptimeMillis()
                hostView.postOnAnimation(momentumFrame)
            }
        } else if (activeMode == GestureMode.TWO_FINGER_ZOOM && remainingPointers < 2) {
            activeMode = GestureMode.NONE
            // Magnetic smooth snap back to 1.0x when within ±12% of 1.0x
            if (abs(scale - 1.0f) < 0.12f) {
                snapFromScale = scale
                snapFromPanX = panX
                snapFromPanY = panY
                val snapBackOrigin = abs(panX) < 36f && abs(panY) < 36f
                snapToPanX = if (snapBackOrigin) 0f else panX
                snapToPanY = if (snapBackOrigin) 0f else panY
                snapStartTime = SystemClock.uptimeMillis()
                snapRunning = true
                hostView.postOnAnimation(snapFrame)
            }
        }
    }

    fun resetView(animate: Boolean = false) {
        stopAnimations()
        activeMode = GestureMode.NONE
        if (animate && isCanvasZoomedOrPanned) {
            snapFromScale = scale
            snapFromPanX = panX
            snapFromPanY = panY
            snapToPanX = 0f
            snapToPanY = 0f
            snapStartTime = SystemClock.uptimeMillis()
            snapRunning = true
            isCanvasExpanded = false
            hostView.postOnAnimation(snapFrame)
        } else {
            panX = 0f
            panY = 0f
            scale = 1.0f
            isCanvasExpanded = false
            notifyTransform()
        }
    }

    fun stopAnimations() {
        momentumRunning = false
        snapRunning = false
        hostView.removeCallbacks(momentumFrame)
        hostView.removeCallbacks(snapFrame)
    }

    private fun computeCentroid(event: MotionEvent): Pair<Float, Float> {
        val cnt = event.pointerCount.coerceAtLeast(1)
        var sx = 0f
        var sy = 0f
        for (i in 0 until cnt) {
            sx += event.getX(i)
            sy += event.getY(i)
        }
        return (sx / cnt) to (sy / cnt)
    }

    private fun notifyTransform() {
        onTransformUpdated(panX, panY, scale, isCanvasExpanded)
    }
}
