package com.example.inkflow.engine

import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import com.example.inkflow.model.CHUNK_SIZE
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.ToolType
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Fast-path stroke geometry & rendering:
 * - Trig-free algebraic capsule tangent construction (1 sqrt, zero atan2/acos/sin/cos)
 * - Chisel nib ribbon geometry for Calligraphy
 * - Quadratic Bezier subdivision (3–4 dp)
 * - 32-segment chunk culling for O(N/32) clipped tile redraws
 * - 48-segment batched flushes for long opaque variable-width strokes
 * - Native Canvas.drawPath() fast path for Monoline & Highlighter
 */
object CapsuleGeometry {

    const val OPAQUE_BATCH_SEGMENTS = 48

    data class CapsuleQuad(
        val x0: Float, val y0: Float,
        val x1: Float, val y1: Float,
        val x2: Float, val y2: Float,
        val x3: Float, val y3: Float,
    )

    /**
     * Pure trig-free algebraic tangent quad for two circles (x0, y0, r0) and (x1, y1, r1).
     * Uses only 1 sqrt for distance + 1 sqrt for sinA; zero atan2/acos/sin/cos.
     * Returns null when one circle completely encloses the other or points coincide.
     */
    fun computeCapsuleTangentQuad(
        x0: Float, y0: Float, r0: Float,
        x1: Float, y1: Float, r1: Float,
    ): CapsuleQuad? {
        val rr0 = if (r0 > 0.10f) r0 else 0.10f
        val rr1 = if (r1 > 0.10f) r1 else 0.10f
        val dx = x1 - x0
        val dy = y1 - y0
        val d2 = dx * dx + dy * dy
        if (d2 < 0.0004f) return null
        val d = sqrt(d2)
        val dr = rr0 - rr1
        if (abs(dr) >= d - 0.001f) return null
        val invD = 1f / d
        val ux = dx * invD
        val uy = dy * invD
        val cosA = (dr * invD).coerceIn(-1f, 1f)
        val sinA = sqrt(max(0f, 1f - cosA * cosA))
        val cosM = ux * cosA + uy * sinA
        val sinM = uy * cosA - ux * sinA
        val cosP = ux * cosA - uy * sinA
        val sinP = uy * cosA + ux * sinA
        return CapsuleQuad(
            x0 + rr0 * cosM, y0 + rr0 * sinM,
            x1 + rr1 * cosM, y1 + rr1 * sinM,
            x1 + rr1 * cosP, y1 + rr1 * sinP,
            x0 + rr0 * cosP, y0 + rr0 * sinP,
        )
    }

    fun appendQuadCW(
        path: Path,
        x0: Float, y0: Float,
        x1: Float, y1: Float,
        x2: Float, y2: Float,
        x3: Float, y3: Float,
    ) {
        val area2 = (x0 * y1 - x1 * y0) + (x1 * y2 - x2 * y1) + (x2 * y3 - x3 * y2) + (x3 * y0 - x0 * y3)
        if (area2 >= 0f) {
            path.moveTo(x0, y0)
            path.lineTo(x1, y1)
            path.lineTo(x2, y2)
            path.lineTo(x3, y3)
        } else {
            path.moveTo(x0, y0)
            path.lineTo(x3, y3)
            path.lineTo(x2, y2)
            path.lineTo(x1, y1)
        }
        path.close()
    }

    fun appendChiselNibCW(path: Path, x: Float, y: Float, halfLen: Float, cosA: Float, sinA: Float) {
        val hl = if (halfLen > 0.12f) halfLen else 0.12f
        val ht = max(0.14f, hl * 0.16f)
        val lx = hl * cosA
        val ly = hl * sinA
        val tx = -ht * sinA
        val ty = ht * cosA
        appendQuadCW(
            path,
            x - lx - tx, y - ly - ty,
            x + lx - tx, y + ly - ty,
            x + lx + tx, y + ly + ty,
            x - lx + tx, y - ly + ty,
        )
    }

    fun appendChiselSegmentCW(
        path: Path,
        x0: Float, y0: Float, r0: Float,
        x1: Float, y1: Float, r1: Float,
        cosA: Float, sinA: Float,
    ) {
        val hl0 = if (r0 > 0.12f) r0 else 0.12f
        val hl1 = if (r1 > 0.12f) r1 else 0.12f
        appendQuadCW(
            path,
            x0 - hl0 * cosA, y0 - hl0 * sinA,
            x0 + hl0 * cosA, y0 + hl0 * sinA,
            x1 + hl1 * cosA, y1 + hl1 * sinA,
            x1 - hl1 * cosA, y1 - hl1 * sinA,
        )
        appendChiselNibCW(path, x1, y1, hl1, cosA, sinA)
        val dx = x1 - x0
        val dy = y1 - y0
        if (dx * dx + dy * dy > 0.04f) {
            val ht0 = max(0.14f, hl0 * 0.16f)
            val ht1 = max(0.14f, hl1 * 0.16f)
            val nx = -sinA
            val ny = cosA
            appendQuadCW(
                path,
                x0 - ht0 * nx, y0 - ht0 * ny,
                x0 + ht0 * nx, y0 + ht0 * ny,
                x1 + ht1 * nx, y1 + ht1 * ny,
                x1 - ht1 * nx, y1 - ht1 * ny,
            )
        }
    }

    fun appendCircleCW(path: Path, x: Float, y: Float, r: Float) {
        val rr = if (r > 0.10f) r else 0.10f
        path.addCircle(x, y, rr, Path.Direction.CW)
    }

    fun appendCapsuleCW(
        path: Path,
        x0: Float, y0: Float, r0: Float,
        x1: Float, y1: Float, r1: Float,
    ) {
        val rr1 = if (r1 > 0.10f) r1 else 0.10f
        appendCircleCW(path, x1, y1, rr1)
        val q = computeCapsuleTangentQuad(x0, y0, r0, x1, y1, r1) ?: return
        appendQuadCW(path, q.x0, q.y0, q.x1, q.y1, q.x2, q.y2, q.x3, q.y3)
    }

    fun appendStrokeSlice(
        path: Path,
        stroke: InkStroke,
        fromIdx: Int,
        toIdx: Int,
        offsetX: Float,
        offsetY: Float,
    ) {
        val pts = stroke.pts
        if (pts.isEmpty()) return
        val start = max(0, fromIdx)
        val end = min(pts.size - 1, toIdx)
        val isChisel = stroke.isChisel
        val isBrush = stroke.tool == ToolType.PEN && stroke.style == PenStyle.BRUSH
        val subdivDist = if (isChisel) 3.5f else if (isBrush) 3f else 4f

        if (isChisel) {
            val nibRad = stroke.nibAngleRad ?: (-38.0 * PI / 180.0).toFloat()
            val cosA = cos(nibRad)
            val sinA = sin(nibRad)
            if (start == 0) {
                val p0 = pts[0]
                appendChiselNibCW(path, p0.x - offsetX, p0.y - offsetY, p0.r, cosA, sinA)
            }
            for (i in max(1, start)..end) {
                val prev = pts[i - 1]
                val curr = pts[i]
                val x0 = prev.x - offsetX
                val y0 = prev.y - offsetY
                val x1 = curr.x - offsetX
                val y1 = curr.y - offsetY
                val dx = x1 - x0
                val dy = y1 - y0
                val dist = hypot(dx, dy)
                if (i >= 2 && dist > 3.5f) {
                    val pPrev = pts[i - 2]
                    val px = pPrev.x - offsetX
                    val py = pPrev.y - offsetY
                    val cx = x0 + (x0 - px) * 0.22f + dx * 0.38f
                    val cy = y0 + (y0 - py) * 0.22f + dy * 0.38f
                    val steps = min(5, ceil(dist / 4f).toInt())
                    var lx = x0
                    var ly = y0
                    var lr = prev.r
                    for (s in 1..steps) {
                        val t = s.toFloat() / steps
                        val omt = 1f - t
                        val nx = omt * omt * x0 + 2f * omt * t * cx + t * t * x1
                        val ny = omt * omt * y0 + 2f * omt * t * cy + t * t * y1
                        val nr = prev.r + (curr.r - prev.r) * t
                        appendChiselSegmentCW(path, lx, ly, lr, nx, ny, nr, cosA, sinA)
                        lx = nx
                        ly = ny
                        lr = nr
                    }
                } else {
                    appendChiselSegmentCW(path, x0, y0, prev.r, x1, y1, curr.r, cosA, sinA)
                }
            }
            return
        }

        if (start == 0) {
            val p0 = pts[0]
            appendCircleCW(path, p0.x - offsetX, p0.y - offsetY, p0.r)
        }
        for (i in max(1, start)..end) {
            val prev = pts[i - 1]
            val curr = pts[i]
            val x0 = prev.x - offsetX
            val y0 = prev.y - offsetY
            val x1 = curr.x - offsetX
            val y1 = curr.y - offsetY
            val dx = x1 - x0
            val dy = y1 - y0
            val dist = hypot(dx, dy)
            if (i >= 2 && dist > subdivDist) {
                val pPrev = pts[i - 2]
                val px = pPrev.x - offsetX
                val py = pPrev.y - offsetY
                val cx = x0 + (x0 - px) * 0.22f + dx * 0.38f
                val cy = y0 + (y0 - py) * 0.22f + dy * 0.38f
                val steps = min(if (isBrush) 5 else 4, ceil(dist / if (isBrush) 4f else 5f).toInt())
                var lx = x0
                var ly = y0
                var lr = prev.r
                for (s in 1..steps) {
                    val t = s.toFloat() / steps
                    val omt = 1f - t
                    val nx = omt * omt * x0 + 2f * omt * t * cx + t * t * x1
                    val ny = omt * omt * y0 + 2f * omt * t * cy + t * t * y1
                    val nr = prev.r + (curr.r - prev.r) * t
                    appendCapsuleCW(path, lx, ly, lr, nx, ny, nr)
                    lx = nx
                    ly = ny
                    lr = nr
                }
            } else {
                appendCapsuleCW(path, x0, y0, prev.r, x1, y1, curr.r)
            }
        }
    }

    /**
     * Returns index ranges [startIdx, endIdx] intersecting a world clip rectangle using
     * the 32-segment chunk bounding boxes (O(N/32)).
     */
    fun collectVisibleChunkRanges(
        stroke: InkStroke,
        clipMinX: Float,
        clipMinY: Float,
        clipMaxX: Float,
        clipMaxY: Float,
    ): List<IntRange> {
        val pts = stroke.pts
        if (pts.isEmpty()) return emptyList()
        if (!StrokeBounds.intersectsRect(stroke, clipMinX, clipMinY, clipMaxX, clipMaxY)) {
            return emptyList()
        }
        val chunks = stroke.chunks
        if (chunks == null || pts.size <= CHUNK_SIZE) {
            return listOf(0 until pts.size)
        }
        val numChunks = ((pts.size - 2) shr 5) + 1
        val ranges = ArrayList<IntRange>(4)
        var runStart = -1
        var runEnd = -1
        for (c in 0 until numChunks) {
            val cOff = c * 4
            if (cOff + 3 >= chunks.size) break
            val hit = chunks[cOff + 2] >= clipMinX &&
                chunks[cOff] <= clipMaxX &&
                chunks[cOff + 3] >= clipMinY &&
                chunks[cOff + 1] <= clipMaxY
            if (hit) {
                val segStart = c * CHUNK_SIZE
                val segEnd = min(pts.size - 1, segStart + CHUNK_SIZE)
                if (runStart < 0) {
                    runStart = segStart
                    runEnd = segEnd
                } else if (segStart <= runEnd + 1) {
                    runEnd = segEnd
                } else {
                    ranges.add(runStart..runEnd)
                    runStart = segStart
                    runEnd = segEnd
                }
            }
        }
        if (runStart >= 0) {
            ranges.add(runStart..runEnd)
        }
        return ranges
    }

    /**
     * Renders a full or clipped stroke onto [canvas].
     * - Monoline & Highlighter use the single native Canvas.drawPath() stroke fast path.
     * - Long opaque variable-width strokes flush in 48-segment batches to cap Path memory.
     * - Translucent / Pencil strokes render in a single WINDING Path pass to prevent overlap seams.
     */
    fun renderStroke(
        canvas: Canvas,
        stroke: InkStroke,
        offsetX: Float,
        offsetY: Float,
        fillPaint: Paint,
        strokePaint: Paint,
        pathScratch: Path,
        matrixScratch: Matrix,
        clipWorldMinX: Float = Float.NEGATIVE_INFINITY,
        clipWorldMinY: Float = Float.NEGATIVE_INFINITY,
        clipWorldMaxX: Float = Float.POSITIVE_INFINITY,
        clipWorldMaxY: Float = Float.POSITIVE_INFINITY,
        alphaOverride: Float? = null,
    ) {
        val pts = stroke.pts
        if (pts.isEmpty()) return
        val isPencil = stroke.isPencil
        val effectiveAlpha = alphaOverride ?: (stroke.opacity * if (isPencil) 0.90f else 1.0f)
        val alphaInt = (effectiveAlpha.coerceIn(0f, 1f) * 255f).roundToInt()

        if (stroke.isUniformStyle) {
            val lw = max(0.25f, (pts[0].r.takeIf { it > 0f } ?: (stroke.size * 0.5f)) * 2f)
            strokePaint.color = stroke.baseColorRgb
            strokePaint.alpha = alphaInt
            strokePaint.strokeWidth = lw
            strokePaint.shader = null
            pathScratch.reset()
            if (pts.size == 1) {
                val p = pts[0]
                val x = p.x - offsetX
                val y = p.y - offsetY
                pathScratch.moveTo(x, y)
                pathScratch.lineTo(x + 0.01f, y)
            } else {
                pathScratch.moveTo(pts[0].x - offsetX, pts[0].y - offsetY)
                val last = pts.size - 1
                for (i in 1..last) {
                    val p = pts[i]
                    if (i < last) {
                        val nx = pts[i + 1]
                        val mx = (p.x + nx.x) * 0.5f - offsetX
                        val my = (p.y + nx.y) * 0.5f - offsetY
                        pathScratch.quadTo(p.x - offsetX, p.y - offsetY, mx, my)
                    } else {
                        pathScratch.lineTo(p.x - offsetX, p.y - offsetY)
                    }
                }
            }
            canvas.drawPath(pathScratch, strokePaint)
            return
        }

        if (isPencil) {
            fillPaint.color = AndroidColor.WHITE
            fillPaint.shader = ProceduralPencilGrain.getShader(
                hex = stroke.colorHex,
                grainPct = stroke.grain ?: 65,
                worldOffsetX = offsetX,
                worldOffsetY = offsetY,
                matrixOut = matrixScratch,
            )
        } else {
            fillPaint.shader = null
            fillPaint.color = stroke.baseColorRgb
        }
        fillPaint.alpha = alphaInt

        val hasClip = clipWorldMinX.isFinite() && clipWorldMaxX.isFinite()
        val ranges = if (hasClip) {
            collectVisibleChunkRanges(stroke, clipWorldMinX, clipWorldMinY, clipWorldMaxX, clipWorldMaxY)
        } else {
            listOf(0 until pts.size)
        }
        if (ranges.isEmpty()) return

        val isFullyOpaque = !isPencil && alphaInt >= 254
        if (isFullyOpaque) {
            // Batched 48-segment flushes keep native Path vertex arrays small on 120 Hz strokes
            for (range in ranges) {
                var idx = range.first
                val last = range.last
                while (idx <= last) {
                    val batchEnd = min(last, idx + OPAQUE_BATCH_SEGMENTS)
                    pathScratch.reset()
                    pathScratch.fillType = Path.FillType.WINDING
                    appendStrokeSlice(pathScratch, stroke, idx, batchEnd, offsetX, offsetY)
                    canvas.drawPath(pathScratch, fillPaint)
                    if (batchEnd == last) break
                    idx = batchEnd
                }
            }
        } else {
            // Translucent or textured pencil: single non-zero winding pass avoids double-alpha seams
            pathScratch.reset()
            pathScratch.fillType = Path.FillType.WINDING
            for (range in ranges) {
                appendStrokeSlice(pathScratch, stroke, range.first, range.last, offsetX, offsetY)
            }
            canvas.drawPath(pathScratch, fillPaint)
        }
    }

    // ---- 2D Segment Collision Math ----

    fun distPointToSegSq(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val abx = bx - ax
        val aby = by - ay
        val lenSq = abx * abx + aby * aby
        if (lenSq < 1e-6f) {
            val dx = px - ax
            val dy = py - ay
            return dx * dx + dy * dy
        }
        val t = (((px - ax) * abx + (py - ay) * aby) / lenSq).coerceIn(0f, 1f)
        val cx = ax + t * abx
        val cy = ay + t * aby
        val dx = px - cx
        val dy = py - cy
        return dx * dx + dy * dy
    }

    fun orient2d(ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float): Float =
        (bx - ax) * (cy - ay) - (by - ay) * (cx - ax)

    fun segmentsIntersect(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Boolean {
        val o1 = orient2d(ax, ay, bx, by, cx, cy)
        val o2 = orient2d(ax, ay, bx, by, dx, dy)
        val o3 = orient2d(cx, cy, dx, dy, ax, ay)
        val o4 = orient2d(cx, cy, dx, dy, bx, by)
        return (o1 * o2 < 0f) && (o3 * o4 < 0f)
    }

    fun distSegToSegSq(
        ax: Float, ay: Float, bx: Float, by: Float,
        cx: Float, cy: Float, dx: Float, dy: Float,
    ): Float {
        if (segmentsIntersect(ax, ay, bx, by, cx, cy, dx, dy)) return 0f
        return min(
            min(
                distPointToSegSq(ax, ay, cx, cy, dx, dy),
                distPointToSegSq(bx, by, cx, cy, dx, dy),
            ),
            min(
                distPointToSegSq(cx, cy, ax, ay, bx, by),
                distPointToSegSq(dx, dy, ax, ay, bx, by),
            ),
        )
    }
}
