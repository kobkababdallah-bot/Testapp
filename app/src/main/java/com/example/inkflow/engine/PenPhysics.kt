package com.example.inkflow.engine

import com.example.inkflow.model.ColorSlot
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * 6-Pen Ink Physics Engine:
 * Fountain, Ballpoint, Monoline, Calligraphy, Brush, and Pencil (with S Pen tilt shading > 20°),
 * plus Highlighter flat translucency and live preview stroke synthesis.
 */
object PenPhysics {
    private const val DEFAULT_NIB_ANGLE = (-35.0 * PI / 180.0).toFloat()

    /**
     * Converts Android MotionEvent AXIS_TILT (radians from perpendicular, 0..PI/2) and
     * AXIS_ORIENTATION (radians) into equivalent tiltX/tiltY degrees matching S Pen geometry.
     */
    fun tiltRadiansToDegreesXY(tiltRad: Float, orientationRad: Float): Pair<Float, Float> {
        val tiltDeg = (tiltRad * 180.0 / PI).toFloat().coerceIn(0f, 90f)
        if (tiltDeg <= 0.01f) return 0f to 0f
        val tx = (kotlin.math.sin(orientationRad.toDouble()) * tiltDeg).toFloat()
        val ty = (-kotlin.math.cos(orientationRad.toDouble()) * tiltDeg).toFloat()
        return tx to ty
    }

    fun normalizeRawPressure(rawPressure: Float, prefs: InkFlowPrefs): Float {
        val pMin = (prefs.pressureFloor / 100f).coerceIn(0f, 0.25f)
        val g = (prefs.pressureGrowth / 100f).coerceIn(0f, 1f)
        val pMax = max(pMin + 0.14f, 0.82f - 0.48f * g)
        return ((rawPressure - pMin) / (pMax - pMin)).coerceIn(0f, 1f)
    }

    fun shapePressureCurve(normP: Float, growthNorm: Float, style: PenStyle): Float {
        val baseExp = when (style) {
            PenStyle.BALLPOINT -> 2.95f
            PenStyle.BRUSH -> 2.35f
            PenStyle.PENCIL -> 2.55f
            else -> 2.75f
        }
        val exp = baseExp * 0.30f.pow(growthNorm.coerceIn(0f, 1f))
        val linFloor = if (style == PenStyle.BRUSH) 0.10f else 0.06f
        val p = normP.coerceIn(0f, 1f)
        return linFloor * p + (1f - linFloor) * p.pow(exp)
    }

    fun computeStrokeRadius(
        stroke: InkStroke,
        prefs: InkFlowPrefs,
        normPressure: Float,
        velocity: Float,
        dx: Float,
        dy: Float,
        tiltXDeg: Float,
        tiltYDeg: Float,
        distFromStart: Float,
    ): Float {
        val zScale = if (stroke.sizeScale > 0f) stroke.sizeScale else 1.0f
        val baseSize = stroke.size
        if (stroke.tool == ToolType.HIGHLIGHTER) {
            return max(0.35f * zScale, baseSize * 0.5f)
        }
        val style = stroke.style
        if (style == PenStyle.MONOLINE) {
            return max(0.15f * zScale, baseSize * 0.5f)
        }
        val sens = if (prefs.pressureEnabled) prefs.pressureSensitivity.coerceIn(0, 100) / 100f else 0f
        val growthNorm = (prefs.pressureGrowth / 100f).coerceIn(0f, 1f)
        val pClamped = normPressure.coerceIn(0f, 1f)
        val rawCeiling = prefs.maxPressureSize.coerceIn(3.0f, 32.0f) * zScale

        if (style == PenStyle.CALLIGRAPHY) {
            val nibBase = max(2.0f * zScale, baseSize * 1.45f)
            if (sens <= 0.001f) {
                return max(0.20f * zScale, nibBase * 0.5f)
            }
            val curved = shapePressureCurve(pClamped, growthNorm, PenStyle.FOUNTAIN)
            val spanScale = (sens / 0.8f).coerceIn(0f, 1f)
            val maxNib = max(nibBase * 1.65f, min(rawCeiling * 1.10f, nibBase + 7.5f * zScale))
            val nibLen = nibBase + (maxNib - nibBase) * spanScale * curved * 0.72f
            return max(0.25f * zScale, nibLen * 0.5f)
        }

        val dNorm = distFromStart / zScale
        if (style == PenStyle.PENCIL) {
            var diameter = baseSize
            if (sens > 0.001f) {
                val spanScale = (sens / 0.8f).coerceIn(0f, 1f)
                val curved = shapePressureCurve(pClamped, growthNorm, PenStyle.PENCIL)
                val pencilMax = max(baseSize * 2.1f, min(rawCeiling * 0.65f, baseSize + 5.5f * zScale))
                diameter = baseSize + (pencilMax - baseSize) * spanScale * curved
            }
            if (prefs.pencilTiltShading) {
                val tiltMag = hypot(tiltXDeg, tiltYDeg)
                if (tiltMag > 20f) {
                    val tiltFrac = ((tiltMag - 20f) / 38f).coerceIn(0f, 1f)
                    val tiltMult = 1f + tiltFrac * tiltFrac * 2.2f
                    diameter *= tiltMult
                }
            }
            val entryMult = if (dNorm < 3f) 0.88f + 0.12f * (dNorm / 3f) else 1.0f
            return max(0.16f * zScale, min(rawCeiling * 1.2f, diameter) * 0.5f * entryMult)
        }

        if (sens <= 0.001f) {
            val entryMult = if (dNorm < 3.5f) 0.90f + 0.10f * (dNorm / 3.5f) else 1.0f
            return max(0.14f * zScale, baseSize * 0.5f * entryMult)
        }

        val spanScale = (sens / 0.8f).coerceIn(0f, 1f)
        var maxSize = if (baseSize < rawCeiling) rawCeiling else baseSize * 1.35f
        if (sens > 0.8f) {
            maxSize *= 1f + 0.15f * ((sens - 0.8f) / 0.2f)
        }

        if (style == PenStyle.BALLPOINT) {
            val curved = shapePressureCurve(pClamped, growthNorm, PenStyle.BALLPOINT)
            val bpMax = baseSize + (maxSize - baseSize) * 0.52f
            val velMult = 1f - ((velocity - 0.65f) / 3.4f).coerceIn(0f, 1f) * 0.04f
            val diameter = (baseSize + (bpMax - baseSize) * spanScale * curved) * velMult
            val entryMult = if (dNorm < 3.0f) 0.90f + 0.10f * (dNorm / 3.0f) else 1.0f
            return max(0.15f * zScale, diameter * 0.5f * entryMult)
        }

        if (style == PenStyle.BRUSH) {
            val curved = shapePressureCurve(pClamped, growthNorm, PenStyle.BRUSH)
            val brushMax = maxSize * 1.12f
            val velMult = 1f - ((velocity - 0.55f) / 2.8f).coerceIn(0f, 1f) * 0.12f
            val diameter = (baseSize + (brushMax - baseSize) * spanScale * curved) * velMult
            val entryMult = if (dNorm < 12f) {
                0.28f + 0.72f * sin((dNorm / 12f) * (PI * 0.5).toFloat())
            } else 1.0f
            return max(0.12f * zScale, diameter * 0.5f * entryMult)
        }

        // Fountain pen (default): directional metal nib + velocity thinning
        var curved = shapePressureCurve(pClamped, growthNorm, PenStyle.FOUNTAIN)
        val midWeight = sin(curved * PI.toFloat())
        var nibAngle = DEFAULT_NIB_ANGLE
        if (abs(tiltXDeg) > 2f || abs(tiltYDeg) > 2f) {
            val tiltRad = atan2(tiltYDeg, tiltXDeg)
            val delta = sin(tiltRad - DEFAULT_NIB_ANGLE)
            nibAngle = DEFAULT_NIB_ANGLE + delta * 0.28f
        }
        var nibDelta = 0f
        val minDirSq = 0.25f * zScale * zScale
        if (dx * dx + dy * dy > minDirSq) {
            val dir = atan2(dy, dx)
            val perp = abs(sin(dir - nibAngle))
            nibDelta = (perp - 0.5f) * 0.22f * midWeight
        }
        val velDelta = -((velocity - 0.5f) / 3.0f).coerceIn(0f, 1f) * 0.07f * midWeight
        curved = (curved + nibDelta + velDelta).coerceIn(0f, 1f)
        val diameter = baseSize + (maxSize - baseSize) * spanScale * curved
        val entryMult = if (dNorm < 4.5f) 0.78f + 0.22f * (dNorm / 4.5f) else 1.0f
        return max(0.14f * zScale, diameter * 0.5f * entryMult)
    }

    fun applyExitTaper(stroke: InkStroke) {
        if (stroke.tool == ToolType.HIGHLIGHTER) return
        if (stroke.style == PenStyle.MONOLINE || stroke.style == PenStyle.CALLIGRAPHY) return
        val pts = stroke.pts
        if (pts.size < 4) return
        val zScale = if (stroke.sizeScale > 0f) stroke.sizeScale else 1.0f
        val taperLen: Float
        val minScale: Float
        when (stroke.style) {
            PenStyle.BALLPOINT -> {
                taperLen = 4.5f * zScale
                minScale = 0.78f
            }
            PenStyle.BRUSH -> {
                taperLen = 18f * zScale
                minScale = 0.22f
            }
            PenStyle.PENCIL -> {
                taperLen = 7f * zScale
                minScale = 0.62f
            }
            else -> {
                taperLen = 9f * zScale
                minScale = 0.55f
            }
        }
        var accum = 0f
        var startIdx = pts.size - 1
        for (i in pts.size - 1 downTo 1) {
            accum += hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
            startIdx = i
            if (accum >= taperLen) break
        }
        if (accum < 2.5f * zScale) return
        var walked = 0f
        val minR = 0.10f * zScale
        for (i in pts.size - 1 downTo startIdx) {
            if (i < pts.size - 1) {
                walked += hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y)
            }
            val ratio = (walked / taperLen).coerceIn(0f, 1f)
            pts[i].r = max(minR, pts[i].r * (minScale + (1f - minScale) * ratio))
        }
    }

    fun buildPenPreviewStroke(
        widthPx: Float,
        heightPx: Float,
        prefs: InkFlowPrefs,
        colorSlot: ColorSlot,
        density: Float,
    ): InkStroke {
        val style = prefs.penStyle
        val meta = StrokeBounds.createStroke(
            tool = ToolType.PEN,
            style = style,
            size = prefs.penSize * density,
            sizeScale = density,
            colorHex = colorSlot.hex,
            opacity = colorSlot.alpha.coerceIn(0f, 1f),
            nibAngleRad = if (style == PenStyle.CALLIGRAPHY) (prefs.calligraphyAngle * PI / 180.0).toFloat() else null,
            grain = if (style == PenStyle.PENCIL) prefs.pencilGrain else null,
        )
        val steps = 48
        val marginX = 16f * density
        val midY = heightPx * 0.52f
        val ampY = heightPx * 0.25f
        var distAcc = 0f
        var prevX = marginX
        var prevY = midY
        for (i in 0..steps) {
            val t = i.toFloat() / steps
            val x = marginX + t * (widthPx - marginX * 2f)
            val y = midY + sin(t * PI.toFloat() * 2.15f) * ampY
            val dx = if (i == 0) 1f else x - prevX
            val dy = if (i == 0) 0f else y - prevY
            val d = if (i == 0) 0f else hypot(dx, dy)
            distAcc += d
            val rawP = 0.04f + sin(t * PI.toFloat()) * 0.52f
            val normP = normalizeRawPressure(rawP, prefs)
            val simTilt = if (style == PenStyle.PENCIL && prefs.pencilTiltShading && t > 0.55f) (t - 0.55f) * 95f else 0f
            val rad = computeStrokeRadius(meta, prefs, normP, 0.35f, dx, dy, simTilt, 0f, distAcc)
            meta.pts.add(StrokePoint(x, y, min(rad, 11.5f * density)))
            prevX = x
            prevY = y
        }
        applyExitTaper(meta)
        StrokeBounds.computeStrokeBounds(meta)
        return meta
    }
}
