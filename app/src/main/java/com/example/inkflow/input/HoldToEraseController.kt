package com.example.inkflow.input

import android.os.Handler
import android.os.Looper
import kotlin.math.hypot
import kotlin.math.max

/**
 * Silent Hold-to-Erase Controller:
 * Holding the stylus still within [tremorRadiusDp] (zoom-scaled) for [holdDelayMs] (250–1500 ms)
 * triggers a subtle 14 ms haptic pulse and activates temporary eraser mode with zero popups,
 * rings, or countdown clutter. Lifting the pen automatically returns to the writing tool.
 */
class HoldToEraseController(
    private val density: Float,
    private val onTriggered: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var armed = false
    private var triggered = false
    private var anchorX = 0f
    private var anchorY = 0f
    private var tremorRadiusPx = 8.5f * density

    private val triggerRunnable = Runnable {
        if (!armed || triggered) return@Runnable
        armed = false
        triggered = true
        onTriggered()
    }

    val isTriggered: Boolean get() = triggered

    fun arm(
        worldX: Float,
        worldY: Float,
        holdDelayMs: Int,
        tremorDp: Float,
        canvasScale: Float,
    ) {
        cancel()
        anchorX = worldX
        anchorY = worldY
        tremorRadiusPx = (tremorDp.coerceIn(3f, 20f) * density) / max(0.25f, canvasScale)
        armed = true
        triggered = false
        handler.postDelayed(triggerRunnable, holdDelayMs.coerceIn(250, 1500).toLong())
    }

    fun onMove(worldX: Float, worldY: Float) {
        if (!armed) return
        if (hypot(worldX - anchorX, worldY - anchorY) > tremorRadiusPx) {
            cancel()
        }
    }

    fun cancel() {
        armed = false
        handler.removeCallbacks(triggerRunnable)
    }

    fun reset() {
        cancel()
        triggered = false
    }
}
