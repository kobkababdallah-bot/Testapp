package com.example.inkflow.input

import com.example.inkflow.engine.CapsuleGeometry
import com.example.inkflow.engine.StrokeBounds
import com.example.inkflow.model.CHUNK_SIZE
import com.example.inkflow.model.EraserMode
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Real-Time Scribble-to-Erase Detector (with English & Arabic cursive shield + effZoom^0.42
 * adaptation) and 32-segment chunk-accelerated Stroke/Partial Eraser.
 */
object ScribbleToEraseTracker {

    data class EraseResult(
        val modified: Boolean,
        val strokes: MutableList<InkStroke>,
        val dirtyMinX: Float = 0f,
        val dirtyMinY: Float = 0f,
        val dirtyMaxX: Float = 0f,
        val dirtyMaxY: Float = 0f,
    )

    fun performEraseBatch(
        strokes: List<InkStroke>,
        segs: FloatArray,
        segCount: Int,
        mode: EraserMode,
        eraserRadiusWorld: Float,
    ): EraseResult {
        if (strokes.isEmpty() || segCount <= 0) {
            return EraseResult(false, strokes.toMutableList())
        }
        val er = eraserRadiusWorld
        var batchMinX = Float.POSITIVE_INFINITY
        var batchMinY = Float.POSITIVE_INFINITY
        var batchMaxX = Float.NEGATIVE_INFINITY
        var batchMaxY = Float.NEGATIVE_INFINITY
        for (s in 0 until segCount) {
            val o = s * 4
            val x0 = segs[o]
            val y0 = segs[o + 1]
            val x1 = segs[o + 2]
            val y1 = segs[o + 3]
            val lx = min(x0, x1)
            val hx = max(x0, x1)
            val ly = min(y0, y1)
            val hy = max(y0, y1)
            if (lx < batchMinX) batchMinX = lx
            if (hx > batchMaxX) batchMaxX = hx
            if (ly < batchMinY) batchMinY = ly
            if (hy > batchMaxY) batchMaxY = hy
        }
        batchMinX -= er
        batchMaxX += er
        batchMinY -= er
        batchMaxY += er

        var dirtyMinX = Float.POSITIVE_INFINITY
        var dirtyMinY = Float.POSITIVE_INFINITY
        var dirtyMaxX = Float.NEGATIVE_INFINITY
        var dirtyMaxY = Float.NEGATIVE_INFINITY

        fun expandDirty(l: Float, t: Float, r: Float, b: Float) {
            if (l < dirtyMinX) dirtyMinX = l
            if (t < dirtyMinY) dirtyMinY = t
            if (r > dirtyMaxX) dirtyMaxX = r
            if (b > dirtyMaxY) dirtyMaxY = b
        }

        var modified = false
        if (mode == EraserMode.STROKE) {
            val remaining = ArrayList<InkStroke>(strokes.size)
            for (st in strokes) {
                if (st.maxX < batchMinX || st.minX > batchMaxX || st.maxY < batchMinY || st.minY > batchMaxY) {
                    remaining.add(st)
                    continue
                }
                var hit = false
                val pts = st.pts
                if (pts.size == 1) {
                    val p = pts[0]
                    val threshSq = (er + p.r) * (er + p.r)
                    for (s in 0 until segCount) {
                        val o = s * 4
                        if (CapsuleGeometry.distPointToSegSq(p.x, p.y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= threshSq) {
                            hit = true
                            break
                        }
                    }
                } else {
                    // Use 32-segment chunk culling for O(N/32) hit testing on long strokes
                    val ranges = CapsuleGeometry.collectVisibleChunkRanges(
                        st, batchMinX, batchMinY, batchMaxX, batchMaxY
                    )
                    outer@ for (range in ranges) {
                        val startJ = max(1, range.first)
                        val endJ = min(pts.size - 1, range.last)
                        for (j in startJ..endJ) {
                            val a = pts[j - 1]
                            val b = pts[j]
                            val pad = er + max(a.r, b.r)
                            val pMinX = min(a.x, b.x) - pad
                            val pMaxX = max(a.x, b.x) + pad
                            if (pMaxX < batchMinX || pMinX > batchMaxX) continue
                            val pMinY = min(a.y, b.y) - pad
                            val pMaxY = max(a.y, b.y) + pad
                            if (pMaxY < batchMinY || pMinY > batchMaxY) continue
                            val threshSq = pad * pad
                            for (s in 0 until segCount) {
                                val o = s * 4
                                val x0 = segs[o]
                                val y0 = segs[o + 1]
                                val x1 = segs[o + 2]
                                val y1 = segs[o + 3]
                                if (max(x0, x1) < pMinX || min(x0, x1) > pMaxX) continue
                                if (max(y0, y1) < pMinY || min(y0, y1) > pMaxY) continue
                                if (CapsuleGeometry.distSegToSegSq(x0, y0, x1, y1, a.x, a.y, b.x, b.y) <= threshSq) {
                                    hit = true
                                    break@outer
                                }
                            }
                        }
                    }
                }
                if (hit) {
                    modified = true
                    expandDirty(st.minX - 4f, st.minY - 4f, st.maxX + 4f, st.maxY + 4f)
                } else {
                    remaining.add(st)
                }
            }
            return EraseResult(
                modified = modified,
                strokes = remaining,
                dirtyMinX = if (modified) dirtyMinX else 0f,
                dirtyMinY = if (modified) dirtyMinY else 0f,
                dirtyMaxX = if (modified) dirtyMaxX else 0f,
                dirtyMaxY = if (modified) dirtyMaxY else 0f,
            )
        }

        // Partial eraser mode: densify near eraser & split cleanly
        val nextStrokes = ArrayList<InkStroke>(strokes.size + 4)
        val subStep = max(2.5f, er * 0.35f)
        val subStepSq = subStep * subStep
        for (st in strokes) {
            if (st.maxX < batchMinX || st.minX > batchMaxX || st.maxY < batchMinY || st.minY > batchMaxY) {
                nextStrokes.add(st)
                continue
            }
            val pts = st.pts
            var strokeTouched = false
            val ranges = CapsuleGeometry.collectVisibleChunkRanges(st, batchMinX, batchMinY, batchMaxX, batchMaxY)
            if (pts.size == 1) {
                val t = er + pts[0].r * 0.5f
                val tSq = t * t
                for (s in 0 until segCount) {
                    val o = s * 4
                    if (CapsuleGeometry.distPointToSegSq(pts[0].x, pts[0].y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= tSq) {
                        strokeTouched = true
                        break
                    }
                }
            } else {
                checkLoop@ for (range in ranges) {
                    val startJ = max(1, range.first)
                    val endJ = min(pts.size - 1, range.last)
                    for (j in startJ..endJ) {
                        val a = pts[j - 1]
                        val b = pts[j]
                        val t = er + max(a.r, b.r) * 0.5f
                        if (max(a.x, b.x) + t < batchMinX || min(a.x, b.x) - t > batchMaxX) continue
                        if (max(a.y, b.y) + t < batchMinY || min(a.y, b.y) - t > batchMaxY) continue
                        val tSq = t * t
                        for (s in 0 until segCount) {
                            val o = s * 4
                            if (CapsuleGeometry.distSegToSegSq(segs[o], segs[o + 1], segs[o + 2], segs[o + 3], a.x, a.y, b.x, b.y) <= tSq) {
                                strokeTouched = true
                                break@checkLoop
                            }
                        }
                    }
                }
            }
            if (!strokeTouched) {
                nextStrokes.add(st)
                continue
            }

            val densePts = ArrayList<StrokePoint>(pts.size * 2)
            densePts.add(pts[0])
            for (j in 1 until pts.size) {
                val a = pts[j - 1]
                val b = pts[j]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val segDistSq = dx * dx + dy * dy
                if (segDistSq > subStepSq) {
                    val tPad = er + max(a.r, b.r) + 4f
                    if (max(a.x, b.x) + tPad >= batchMinX && min(a.x, b.x) - tPad <= batchMaxX &&
                        max(a.y, b.y) + tPad >= batchMinY && min(a.y, b.y) - tPad <= batchMaxY
                    ) {
                        var near = false
                        val tPadSq = tPad * tPad
                        for (s in 0 until segCount) {
                            val o = s * 4
                            if (CapsuleGeometry.distSegToSegSq(segs[o], segs[o + 1], segs[o + 2], segs[o + 3], a.x, a.y, b.x, b.y) <= tPadSq) {
                                near = true
                                break
                            }
                        }
                        if (near) {
                            val steps = ceil(sqrt(segDistSq) / subStep).toInt()
                            for (k in 1 until steps) {
                                val f = k.toFloat() / steps
                                densePts.add(StrokePoint(a.x + dx * f, a.y + dy * f, a.r + (b.r - a.r) * f))
                            }
                        }
                    }
                }
                densePts.add(b)
            }

            val pieces = ArrayList<MutableList<StrokePoint>>()
            var curPiece = ArrayList<StrokePoint>()
            var erasedAny = false
            for (p in densePts) {
                val thresh = er + p.r * 0.45f
                var isErased = false
                if (p.x + thresh >= batchMinX && p.x - thresh <= batchMaxX &&
                    p.y + thresh >= batchMinY && p.y - thresh <= batchMaxY
                ) {
                    val threshSq = thresh * thresh
                    for (s in 0 until segCount) {
                        val o = s * 4
                        if (CapsuleGeometry.distPointToSegSq(p.x, p.y, segs[o], segs[o + 1], segs[o + 2], segs[o + 3]) <= threshSq) {
                            isErased = true
                            break
                        }
                    }
                }
                if (isErased) {
                    erasedAny = true
                    if (curPiece.size >= 2) pieces.add(curPiece)
                    curPiece = ArrayList()
                } else {
                    curPiece.add(p)
                }
            }
            if (curPiece.size >= 2 || (pts.size == 1 && curPiece.size == 1)) {
                pieces.add(curPiece)
            }

            if (!erasedAny) {
                nextStrokes.add(st)
                continue
            }
            modified = true
            expandDirty(
                max(st.minX - 4f, batchMinX - st.maxR - 6f),
                max(st.minY - 4f, batchMinY - st.maxR - 6f),
                min(st.maxX + 4f, batchMaxX + st.maxR + 6f),
                min(st.maxY + 4f, batchMaxY + st.maxR + 6f),
            )
            for (piece in pieces) {
                nextStrokes.add(
                    StrokeBounds.computeStrokeBounds(
                        InkStroke(
                            tool = st.tool,
                            style = st.style,
                            size = st.size,
                            sizeScale = st.sizeScale,
                            colorHex = st.colorHex,
                            opacity = st.opacity,
                            nibAngleRad = st.nibAngleRad,
                            grain = st.grain,
                            pts = piece,
                        )
                    )
                )
            }
        }
        return EraseResult(
            modified = modified,
            strokes = nextStrokes,
            dirtyMinX = if (modified) dirtyMinX else 0f,
            dirtyMinY = if (modified) dirtyMinY else 0f,
            dirtyMaxX = if (modified) dirtyMaxX else 0f,
            dirtyMaxY = if (modified) dirtyMaxY else 0f,
        )
    }

    // ---- Real-Time O(1) Scribble-to-Erase Detector ----

    data class ScribbleLeg(
        val x0: Float,
        val y0: Float,
        val x1: Float,
        val y1: Float,
        val ux: Float,
        val uy: Float,
        val len: Float,
        val t0: Long,
        val t1: Long,
    )

    class TrackerState(
        var ax: Float,
        var ay: Float,
        var at: Long,
        val isPencil: Boolean,
    ) {
        var ux: Float = 0f
        var uy: Float = 0f
        var hasDir: Boolean = false
        var px: Float = ax
        var py: Float = ay
        var pt: Long = at
        var peakProj: Float = 0f
        val legs: MutableList<ScribbleLeg> = mutableListOf()
        var disabled: Boolean = false
        var lastLiveCheckPts: Int = 0
    }

    data class ScribbleHit(
        val hitIndices: Set<Int>,
        val legs: List<ScribbleLeg>,
    )

    fun start(
        px: Float,
        py: Float,
        t0: Long,
        tool: ToolType,
        style: PenStyle,
        prefs: InkFlowPrefs,
        existingStrokeCount: Int,
    ): TrackerState? {
        if (!prefs.scribbleToEraseEnabled || tool != ToolType.PEN || existingStrokeCount == 0) return null
        return TrackerState(px, py, t0, style == PenStyle.PENCIL)
    }

    fun getScribbleZoomAdapt(effZoom: Float): Float =
        max(0.25f, effZoom).pow(0.42f).coerceIn(0.72f, 1.85f)

    fun evalScribbleLegs(
        allLegs: List<ScribbleLeg>,
        totalLen: Float,
        strokeT0: Long,
        effZoom: Float,
        strokeSize: Float,
        minRev: Int,
        strokes: List<InkStroke>,
        density: Float,
    ): Set<Int>? {
        val needLegs = minRev + 1
        if (allLegs.size < needLegs) return null
        val invS = density / max(0.2f, effZoom)
        val zScale = getScribbleZoomAdapt(effZoom)
        val uUnit = invS * zScale

        // 1. Consecutive sharp reversals (>= 138° -> dot <= -0.74)
        var runStart = allLegs.size - 1
        while (runStart > 0) {
            val a = allLegs[runStart - 1]
            val b = allLegs[runStart]
            if (a.ux * b.ux + a.uy * b.uy <= -0.74f) runStart-- else break
        }
        val runCount = allLegs.size - runStart
        if (runCount < needLegs) return null
        var runLen = 0f
        for (i in runStart until allLegs.size) runLen += allLegs[i].len
        if (runLen < totalLen * 0.72f) return null

        // 2. Average reversal sharpness >= 148° (dot <= -0.85)
        val win = allLegs.subList(allLegs.size - needLegs, allLegs.size)
        val lenW = win.size
        var dotSum = 0f
        for (i in 1 until lenW) {
            dotSum += win[i - 1].ux * win[i].ux + win[i - 1].uy * win[i].uy
        }
        if (dotSum / (lenW - 1) > -0.85f) return null

        // 3. Geometric & speed gates
        var cLen = 0f
        var cMinX = Float.POSITIVE_INFINITY
        var cMinY = Float.POSITIVE_INFINITY
        var cMaxX = Float.NEGATIVE_INFINITY
        var cMaxY = Float.NEGATIVE_INFINITY
        for (l in win) {
            cLen += l.len
            cMinX = min(cMinX, min(l.x0, l.x1))
            cMaxX = max(cMaxX, max(l.x0, l.x1))
            cMinY = min(cMinY, min(l.y0, l.y1))
            cMaxY = max(cMaxY, max(l.y0, l.y1))
        }
        val avgLeg = cLen / lenW
        if (avgLeg < 18f * uUnit) return null

        val cDur = max(1L, win[lenW - 1].t1 - win[0].t0)
        val totalDur = max(1L, win[lenW - 1].t1 - strokeT0)
        if (totalDur > 2100L || cDur > 1500L) return null
        val minSpeedDip = 0.28f * max(0.25f, effZoom).pow(0.22f).coerceIn(0.78f, 1.35f)
        if (((cLen / density) * effZoom) / cDur < minSpeedDip) return null

        val cDiag = max(1e-3f, hypot(cMaxX - cMinX, cMaxY - cMinY))
        if (cDiag < 20f * uUnit) return null
        val minDens = when {
            minRev <= 2 -> 2.30f
            minRev == 3 -> 2.70f
            else -> 3.10f
        }
        if (cLen / cDiag < minDens) return null

        // 4. English (L->R) & Arabic (R->L) cursive progression shield
        var xPos = 0
        var xNeg = 0
        for (l in win) {
            val ldx = l.x1 - l.x0
            if (ldx > 1.0f * uUnit) xPos++
            else if (ldx < -1.0f * uUnit) xNeg++
        }
        val netX = abs(win[lenW - 1].x1 - win[0].x0)
        if ((xPos >= lenW - 1 && xNeg == 0 && netX >= 12f * uUnit) ||
            (xNeg >= lenW - 1 && xPos == 0 && netX >= 12f * uUnit)
        ) return null

        // 5. Alternating leg overlap & perpendicular compactness
        val ux0 = win[0].ux
        val uy0 = win[0].uy
        val px0 = -uy0
        val py0 = ux0
        val xPad = 2.0f * uUnit
        val maxPerpGap = max(12.0f * uUnit, avgLeg * 0.44f)
        var xOvHits = 0
        for (i in 0 until lenW - 2) {
            val a = win[i]
            val b = win[i + 2]
            if (max(a.x0, a.x1) + xPad >= min(b.x0, b.x1) && max(b.x0, b.x1) + xPad >= min(a.x0, a.x1)) {
                xOvHits++
            }
            val pa0 = a.x0 * ux0 + a.y0 * uy0
            val pa1 = a.x1 * ux0 + a.y1 * uy0
            val pb0 = b.x0 * ux0 + b.y0 * uy0
            val pb1 = b.x1 * ux0 + b.y1 * uy0
            val loA = min(pa0, pa1)
            val hiA = max(pa0, pa1)
            val loB = min(pb0, pb1)
            val hiB = max(pb0, pb1)
            val ov = min(hiA, hiB) - max(loA, loB)
            val minSpan = max(1e-3f, min(hiA - loA, hiB - loB))
            if (ov < minSpan * 0.45f) return null
            val maP = ((a.x0 + a.x1) * 0.5f) * px0 + ((a.y0 + a.y1) * 0.5f) * py0
            val mbP = ((b.x0 + b.x1) * 0.5f) * px0 + ((b.y0 + b.y1) * 0.5f) * py0
            if (abs(mbP - maP) > maxPerpGap) return null
        }
        if (xOvHits == 0) return null

        // 6. Midpoint drift & balanced horizontal back-and-forth check
        val m0x = (win[0].x0 + win[0].x1) * 0.5f
        val m0y = (win[0].y0 + win[0].y1) * 0.5f
        val m1x = (win[lenW - 1].x0 + win[lenW - 1].x1) * 0.5f
        val m1y = (win[lenW - 1].y0 + win[lenW - 1].y1) * 0.5f
        val driftRatio = hypot(m1x - m0x, m1y - m0y) / avgLeg
        if (driftRatio > 0.85f) return null
        if (driftRatio > 0.35f) {
            var pSum = 0f
            var pCnt = 0
            var nSum = 0f
            var nCnt = 0
            for (l in win) {
                val ldx = l.x1 - l.x0
                if (ldx > 1.0f * uUnit) {
                    pSum += ldx
                    pCnt++
                } else if (ldx < -1.0f * uUnit) {
                    nSum -= ldx
                    nCnt++
                }
            }
            if (pCnt == 0 || nCnt == 0) return null
            val pAvg = pSum / pCnt
            val nAvg = nSum / nCnt
            if (min(pAvg, nAvg) < max(pAvg, nAvg) * 0.42f) return null
        }

        // 7. Must genuinely cross existing ink beneath
        val hitPad = min(5.5f * invS, max(2.5f * invS, strokeSize * 0.75f))
        val corePad = 2.0f * invS
        val sMinX = cMinX - hitPad
        val sMaxX = cMaxX + hitPad
        val sMinY = cMinY - hitPad
        val sMaxY = cMaxY + hitPad
        val candidates = ArrayList<Int>()
        for (i in strokes.indices) {
            val t = strokes[i]
            if (t.maxX < sMinX || t.minX > sMaxX || t.maxY < sMinY || t.minY > sMaxY) continue
            candidates.add(i)
        }
        if (candidates.isEmpty()) return null

        val hitSet = HashSet<Int>()
        var legsHitting = 0
        var legsCrossing = 0
        var legsCore = 0
        for (l in win) {
            val lMinX = min(l.x0, l.x1) - hitPad
            val lMaxX = max(l.x0, l.x1) + hitPad
            val lMinY = min(l.y0, l.y1) - hitPad
            val lMaxY = max(l.y0, l.y1) + hitPad
            val tx0 = l.x0 + (l.x1 - l.x0) * 0.14f
            val ty0 = l.y0 + (l.y1 - l.y0) * 0.14f
            val tx1 = l.x1 - (l.x1 - l.x0) * 0.14f
            val ty1 = l.y1 - (l.y1 - l.y0) * 0.14f
            var legHit = false
            var legCross = false
            var legCore = false
            for (idx in candidates) {
                val target = strokes[idx]
                if (target.maxX < lMinX || target.minX > lMaxX || target.maxY < lMinY || target.minY > lMaxY) continue
                val tPts = target.pts
                var hit = false
                var crossed = false
                var core = false
                if (tPts.size == 1) {
                    val p = tPts[0]
                    val th = hitPad + p.r
                    if (CapsuleGeometry.distPointToSegSq(p.x, p.y, tx0, ty0, tx1, ty1) <= th * th) {
                        hit = true
                        crossed = true
                        core = true
                    }
                } else {
                    val tRanges = CapsuleGeometry.collectVisibleChunkRanges(target, lMinX, lMinY, lMaxX, lMaxY)
                    tLoop@ for (range in tRanges) {
                        val sJ = max(1, range.first)
                        val eJ = min(tPts.size - 1, range.last)
                        for (j in sJ..eJ) {
                            val a = tPts[j - 1]
                            val b = tPts[j]
                            val rMax = max(a.r, b.r)
                            val pad = hitPad + rMax
                            if (max(a.x, b.x) + pad < lMinX || min(a.x, b.x) - pad > lMaxX) continue
                            if (max(a.y, b.y) + pad < lMinY || min(a.y, b.y) - pad > lMaxY) continue
                            if (CapsuleGeometry.segmentsIntersect(l.x0, l.y0, l.x1, l.y1, a.x, a.y, b.x, b.y)) {
                                hit = true
                                crossed = true
                                core = true
                                break@tLoop
                            }
                            val d2 = CapsuleGeometry.distSegToSegSq(tx0, ty0, tx1, ty1, a.x, a.y, b.x, b.y)
                            val cPad = corePad + rMax
                            if (d2 <= cPad * cPad) {
                                hit = true
                                core = true
                            } else if (d2 <= pad * pad) {
                                hit = true
                            }
                        }
                    }
                }
                if (hit) {
                    hitSet.add(idx)
                    legHit = true
                    if (crossed) legCross = true
                    if (core) legCore = true
                }
            }
            if (legHit) legsHitting++
            if (legCross) legsCrossing++
            if (legCore) legsCore++
        }
        val minHitLegs = if (minRev <= 2) 2 else 3
        if (hitSet.isEmpty() || legsHitting < minHitLegs || legsHitting.toFloat() / lenW < 0.70f) return null
        if (legsCrossing < 2 && legsCore < minHitLegs) return null
        return hitSet
    }

    fun feed(
        tr: TrackerState,
        x: Float,
        y: Float,
        now: Long,
        strokeStartTime: Long,
        strokeDistAccum: Float,
        currentPtsCount: Int,
        tiltXDeg: Float,
        tiltYDeg: Float,
        effZoom: Float,
        strokeSize: Float,
        prefs: InkFlowPrefs,
        strokes: List<InkStroke>,
        density: Float,
    ): ScribbleHit? {
        if (tr.disabled) return null
        if (tr.isPencil && prefs.pencilTiltShading && hypot(tiltXDeg, tiltYDeg) >= 24f) {
            tr.disabled = true
            return null
        }
        if (now - strokeStartTime > 2100L || tr.legs.size > 10) {
            tr.disabled = true
            return null
        }
        val uUnit = (getScribbleZoomAdapt(effZoom) * density) / max(0.2f, effZoom)
        val minLeg = 11.0f * uUnit
        val minRev = prefs.scribbleMinReversals.coerceIn(2, 4)
        val dx = x - tr.ax
        val dy = y - tr.ay
        val dist = hypot(dx, dy)
        if (!tr.hasDir) {
            if (dist >= minLeg) {
                tr.ux = dx / dist
                tr.uy = dy / dist
                tr.hasDir = true
                tr.px = x
                tr.py = y
                tr.pt = now
                tr.peakProj = dist
            }
            return null
        }
        val proj = dx * tr.ux + dy * tr.uy
        if (proj > tr.peakProj) {
            tr.peakProj = proj
            tr.px = x
            tr.py = y
            tr.pt = now
            val dp = hypot(tr.px - tr.ax, tr.py - tr.ay)
            if (dp >= minLeg) {
                tr.ux = (tr.px - tr.ax) / dp
                tr.uy = (tr.py - tr.ay) / dp
            }
            if (tr.legs.size >= minRev && dp >= 20f * uUnit && currentPtsCount - tr.lastLiveCheckPts >= 3) {
                tr.lastLiveCheckPts = currentPtsCount
                val cand = ArrayList(tr.legs)
                cand.add(ScribbleLeg(tr.ax, tr.ay, tr.px, tr.py, tr.ux, tr.uy, dp, tr.at, tr.pt))
                val hitSet = evalScribbleLegs(cand, strokeDistAccum, strokeStartTime, effZoom, strokeSize, minRev, strokes, density)
                if (hitSet != null) {
                    return ScribbleHit(hitSet, cand)
                }
            }
        } else {
            val bdx = x - tr.px
            val bdy = y - tr.py
            val bdist = hypot(bdx, bdy)
            val balong = -(bdx * tr.ux + bdy * tr.uy)
            if (bdist >= minLeg && balong >= minLeg * 0.60f) {
                val ll = hypot(tr.px - tr.ax, tr.py - tr.ay)
                if (ll >= minLeg) {
                    tr.legs.add(ScribbleLeg(tr.ax, tr.ay, tr.px, tr.py, tr.ux, tr.uy, ll, tr.at, tr.pt))
                    if (tr.legs.size >= minRev + 1) {
                        val hitSet = evalScribbleLegs(tr.legs, strokeDistAccum, strokeStartTime, effZoom, strokeSize, minRev, strokes, density)
                        if (hitSet != null) {
                            return ScribbleHit(hitSet, tr.legs.toList())
                        }
                    }
                }
                tr.ax = tr.px
                tr.ay = tr.py
                tr.at = tr.pt
                tr.ux = bdx / bdist
                tr.uy = bdy / bdist
                tr.px = x
                tr.py = y
                tr.pt = now
                tr.peakProj = bdist
            }
        }
        return null
    }

    fun tryOnPenUp(
        stroke: InkStroke,
        tr: TrackerState?,
        strokeStartTime: Long,
        strokeDistAccum: Float,
        effZoom: Float,
        prefs: InkFlowPrefs,
        strokes: List<InkStroke>,
        density: Float,
    ): ScribbleHit? {
        if (tr == null || tr.disabled || stroke.tool != ToolType.PEN || strokes.isEmpty()) return null
        val minLeg = (11.0f * getScribbleZoomAdapt(effZoom) * density) / max(0.2f, effZoom)
        val minRev = prefs.scribbleMinReversals.coerceIn(2, 4)
        if (tr.hasDir) {
            val ll = hypot(tr.px - tr.ax, tr.py - tr.ay)
            if (ll >= minLeg) {
                tr.legs.add(ScribbleLeg(tr.ax, tr.ay, tr.px, tr.py, tr.ux, tr.uy, ll, tr.at, tr.pt))
            }
        }
        if (tr.legs.size < minRev + 1) return null
        val hitSet = evalScribbleLegs(tr.legs, strokeDistAccum, strokeStartTime, effZoom, stroke.size, minRev, strokes, density)
            ?: return null
        return ScribbleHit(hitSet, tr.legs.toList())
    }
}
