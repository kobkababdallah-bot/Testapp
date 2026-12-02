package com.example.inkflow

import com.example.inkflow.engine.CapsuleGeometry
import com.example.inkflow.engine.PenPhysics
import com.example.inkflow.engine.StrokeBounds
import com.example.inkflow.input.ScribbleToEraseTracker
import com.example.inkflow.model.CHUNK_SIZE
import com.example.inkflow.model.EraserMode
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import com.example.inkflow.persistence.StrokeBinaryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

class InkFlowEngineTest {

    // -------------------------------------------------------------------------
    // 1. Pressure Curves & 6-Pen Physics Tests
    // -------------------------------------------------------------------------

    @Test
    fun pressureNormalizationRespectsFloorAndGrowth() {
        val prefs = InkFlowPrefs(pressureFloor = 10, pressureGrowth = 50)
        // Below 10% floor -> 0.0
        assertEquals(0f, PenPhysics.normalizeRawPressure(0.05f, prefs), 1e-4f)
        assertEquals(0f, PenPhysics.normalizeRawPressure(0.10f, prefs), 1e-4f)
        // High pressure reaches saturation 1.0
        assertEquals(1f, PenPhysics.normalizeRawPressure(0.95f, prefs), 1e-4f)
        // Mid pressure scales monotonically
        val low = PenPhysics.normalizeRawPressure(0.25f, prefs)
        val high = PenPhysics.normalizeRawPressure(0.45f, prefs)
        assertTrue("Expected higher raw pressure to yield higher normalized pressure", high > low)
    }

    @Test
    fun shapePressureCurveIsMonotonicAndDistinctPerPenStyle() {
        for (style in listOf(PenStyle.FOUNTAIN, PenStyle.BALLPOINT, PenStyle.BRUSH, PenStyle.PENCIL)) {
            val c0 = PenPhysics.shapePressureCurve(0f, 0.5f, style)
            val cMid = PenPhysics.shapePressureCurve(0.5f, 0.5f, style)
            val c1 = PenPhysics.shapePressureCurve(1f, 0.5f, style)
            assertEquals(0f, c0, 1e-4f)
            assertEquals(1f, c1, 1e-4f)
            assertTrue("Mid curve out of bounds for $style: $cMid", cMid > 0.05f && cMid < 0.95f)
        }
        // Brush should respond earlier (larger curve at mid pressure) than Ballpoint
        val brushMid = PenPhysics.shapePressureCurve(0.45f, 0.5f, PenStyle.BRUSH)
        val ballpointMid = PenPhysics.shapePressureCurve(0.45f, 0.5f, PenStyle.BALLPOINT)
        assertTrue("Brush ($brushMid) should swell more easily than Ballpoint ($ballpointMid)", brushMid > ballpointMid)
    }

    @Test
    fun allSixPenStylesComputeExpectedRadiiAndTiltShading() {
        val prefs = InkFlowPrefs(
            penSize = 2.0f,
            maxPressureSize = 14.0f,
            pressureEnabled = true,
            pressureSensitivity = 80,
            pressureGrowth = 50,
            pencilTiltShading = true,
        )

        // Monoline is strictly uniform regardless of pressure
        val monoStroke = StrokeBounds.createStroke(ToolType.PEN, PenStyle.MONOLINE, 4.0f, 1.0f, "#1A1A1F", 1f)
        val monoLight = PenPhysics.computeStrokeRadius(monoStroke, prefs, 0.05f, 0.2f, 5f, 0f, 0f, 0f, 20f)
        val monoHeavy = PenPhysics.computeStrokeRadius(monoStroke, prefs, 0.95f, 0.2f, 5f, 0f, 0f, 0f, 20f)
        assertEquals(monoLight, monoHeavy, 1e-4f)

        // Fountain & Brush expand substantially with pressure
        val fountain = StrokeBounds.createStroke(ToolType.PEN, PenStyle.FOUNTAIN, 2.0f, 1.0f, "#1A1A1F", 1f)
        val fLight = PenPhysics.computeStrokeRadius(fountain, prefs, 0.1f, 0.3f, 4f, 4f, 0f, 0f, 30f)
        val fHeavy = PenPhysics.computeStrokeRadius(fountain, prefs, 0.9f, 0.3f, 4f, 4f, 0f, 0f, 30f)
        assertTrue("Fountain heavy ($fHeavy) should exceed light ($fLight)", fHeavy > fLight * 2.0f)

        // Brush has strong entry taper near dNorm = 0 compared to dNorm = 20
        val brush = StrokeBounds.createStroke(ToolType.PEN, PenStyle.BRUSH, 2.0f, 1.0f, "#1A1A1F", 1f)
        val bStart = PenPhysics.computeStrokeRadius(brush, prefs, 0.6f, 0.2f, 4f, 0f, 0f, 0f, 0.5f)
        val bBody = PenPhysics.computeStrokeRadius(brush, prefs, 0.6f, 0.2f, 4f, 0f, 0f, 0f, 20f)
        assertTrue("Brush entry taper ($bStart) should be thinner than stroke body ($bBody)", bStart < bBody * 0.6f)

        // Pencil widens significantly when S Pen tilt > 20 degrees
        val pencil = StrokeBounds.createStroke(ToolType.PEN, PenStyle.PENCIL, 2.0f, 1.0f, "#1A1A1F", 1f, grain = 65)
        val pUpright = PenPhysics.computeStrokeRadius(pencil, prefs, 0.4f, 0.2f, 3f, 0f, 5f, 0f, 20f)
        val pTilted = PenPhysics.computeStrokeRadius(pencil, prefs, 0.4f, 0.2f, 3f, 0f, 52f, 0f, 20f)
        assertTrue("Tilted pencil ($pTilted) must widen over upright ($pUpright)", pTilted > pUpright * 1.8f)

        // Calligraphy nib radius responds to pressure
        val callig = StrokeBounds.createStroke(ToolType.PEN, PenStyle.CALLIGRAPHY, 2.5f, 1.0f, "#1A1A1F", 1f, nibAngleRad = (-38.0 * PI / 180.0).toFloat())
        val cLight = PenPhysics.computeStrokeRadius(callig, prefs, 0.05f, 0.2f, 3f, 3f, 0f, 0f, 20f)
        val cHeavy = PenPhysics.computeStrokeRadius(callig, prefs, 0.95f, 0.2f, 3f, 3f, 0f, 0f, 20f)
        assertTrue("Calligraphy heavy ($cHeavy) should exceed light ($cLight)", cHeavy > cLight)

        // Exit taper reduces tail radius on Brush but leaves Monoline intact
        for (i in 0..12) {
            brush.pts.add(StrokePoint(i * 4f, 10f, 5.0f))
            monoStroke.pts.add(StrokePoint(i * 4f, 10f, 2.0f))
        }
        PenPhysics.applyExitTaper(brush)
        PenPhysics.applyExitTaper(monoStroke)
        assertTrue("Brush tail should taper sharply", brush.pts.last().r < 2.0f)
        assertEquals(2.0f, monoStroke.pts.last().r, 1e-4f)
    }

    // -------------------------------------------------------------------------
    // 2. Trig-Free Algebraic Capsule Geometry & Bounds Tests
    // -------------------------------------------------------------------------

    @Test
    fun trigFreeCapsuleTangentQuadMatchesExactCircleTangency() {
        val x0 = 10f
        val y0 = 20f
        val r0 = 6f
        val x1 = 42f
        val y1 = 44f
        val r1 = 2f

        val quad = CapsuleGeometry.computeCapsuleTangentQuad(x0, y0, r0, x1, y1, r1)
        assertNotNull("Non-overlapping circles must produce tangent quad", quad)
        quad!!

        // Points (x0,y0) and (x3,y3) must lie exactly on circle 0 of radius r0
        assertEquals(r0, hypot(quad.x0 - x0, quad.y0 - y0), 1e-3f)
        assertEquals(r0, hypot(quad.x3 - x0, quad.y3 - y0), 1e-3f)
        // Points (x1,y1) and (x2,y2) must lie exactly on circle 1 of radius r1
        assertEquals(r1, hypot(quad.x1 - x1, quad.y1 - y1), 1e-3f)
        assertEquals(r1, hypot(quad.x2 - x1, quad.y2 - y1), 1e-3f)

        // Tangency check: vector (P0 -> P1) is perpendicular to radius vector (C0 -> P0)
        val dotTop = (quad.x1 - quad.x0) * (quad.x0 - x0) + (quad.y1 - quad.y0) * (quad.y0 - y0)
        val dotBot = (quad.x2 - quad.x3) * (quad.x3 - x0) + (quad.y2 - quad.y3) * (quad.y3 - y0)
        assertEquals(0f, dotTop, 1e-2f)
        assertEquals(0f, dotBot, 1e-2f)

        // Coincident or enclosed circles safely return null
        assertNull(CapsuleGeometry.computeCapsuleTangentQuad(10f, 10f, 5f, 10f, 10f, 5f))
        assertNull(CapsuleGeometry.computeCapsuleTangentQuad(10f, 10f, 12f, 12f, 10f, 4f))
    }

    // -------------------------------------------------------------------------
    // 3. 32-Segment Chunk Clipping & Spatial Culling Tests
    // -------------------------------------------------------------------------

    @Test
    fun strokeChunksProvideExact32SegmentSpatialCulling() {
        val stroke = StrokeBounds.createStroke(ToolType.PEN, PenStyle.FOUNTAIN, 3f, 1f, "#1D4ED8", 1f)
        // 120 points along X from 0..1190 (spacing 10 px each) -> 4 chunks of 32 segments
        for (i in 0 until 120) {
            stroke.pts.add(StrokePoint(i * 10f, 100f + sin(i * 0.2f) * 8f, 3f))
        }
        StrokeBounds.computeStrokeBounds(stroke)

        val chunks = stroke.chunks
        assertNotNull("Stroke with >$CHUNK_SIZE points must allocate chunk bboxes", chunks)
        val expectedChunks = ((120 - 2) shr 5) + 1
        assertEquals(expectedChunks * 4, chunks!!.size)

        // Query a clip rect only around x = 680..740 (chunk 2: indices 64..96)
        val hitRanges = CapsuleGeometry.collectVisibleChunkRanges(stroke, 680f, 80f, 740f, 120f)
        assertEquals(1, hitRanges.size)
        assertEquals(64, hitRanges[0].first)
        assertEquals(96, hitRanges[0].last)

        // Query completely outside stroke -> empty
        val missRanges = CapsuleGeometry.collectVisibleChunkRanges(stroke, 1400f, 80f, 1600f, 120f)
        assertTrue("Expected zero ranges outside stroke bounds", missRanges.isEmpty())

        // Partial eraser slicing through x = 500 should split the 120-point stroke into 2 clean pieces
        val eraseSegs = floatArrayOf(500f, 60f, 500f, 140f)
        val res = ScribbleToEraseTracker.performEraseBatch(
            strokes = listOf(stroke),
            segs = eraseSegs,
            segCount = 1,
            mode = EraserMode.PARTIAL,
            eraserRadiusWorld = 18f,
        )
        assertTrue(res.modified)
        assertEquals("Partial erase in middle should split stroke into 2 segments", 2, res.strokes.size)
        assertTrue(res.strokes[0].maxX < 500f)
        assertTrue(res.strokes[1].minX > 500f)
    }

    // -------------------------------------------------------------------------
    // 4. Scribble-to-Erase vs English & Arabic Cursive Shield (0.5x, 1.0x, 3.0x Zoom)
    // -------------------------------------------------------------------------

    private fun buildHorizontalTargetStroke(cx: Float, cy: Float, halfWidth: Float): InkStroke {
        val st = StrokeBounds.createStroke(ToolType.PEN, PenStyle.FOUNTAIN, 4f, 1f, "#1A1A1F", 1f)
        val steps = 20
        for (i in 0..steps) {
            val f = i.toFloat() / steps
            val x = (cx - halfWidth) + f * (halfWidth * 2f)
            st.pts.add(StrokePoint(x, cy, 2.5f))
        }
        return StrokeBounds.computeStrokeBounds(st)
    }

    /**
     * Simulates a rapid back-and-forth scribble directly over (cx, cy) scaled appropriately for [effZoom].
     */
    private fun simulateRealScribble(
        cx: Float,
        cy: Float,
        effZoom: Float,
        reversals: Int,
        density: Float = 2f,
    ): ScribbleToEraseTracker.ScribbleHit? {
        val uUnit = (ScribbleToEraseTracker.getScribbleZoomAdapt(effZoom) * density) / max(0.2f, effZoom)
        val legLen = 36f * uUnit
        val target = buildHorizontalTargetStroke(cx, cy, legLen * 0.9f)
        val existing = listOf(target)
        val prefs = InkFlowPrefs(scribbleToEraseEnabled = true, scribbleMinReversals = reversals)

        val t0 = 10_000L
        val startX = cx - legLen * 0.5f
        val startY = cy - 6f * uUnit
        val tr = ScribbleToEraseTracker.start(startX, startY, t0, ToolType.PEN, PenStyle.FOUNTAIN, prefs, existing.size)
        assertNotNull(tr)

        val legsCount = reversals + 2
        val stroke = StrokeBounds.createStroke(ToolType.PEN, PenStyle.FOUNTAIN, 4f, density / effZoom, "#1A1A1F", 1f)
        var curTime = t0
        var distAccum = 0f
        var prevX = startX
        var prevY = startY
        stroke.pts.add(StrokePoint(startX, startY, 2f))

        for (leg in 0 until legsCount) {
            val goRight = (leg % 2 == 0)
            val endX = if (goRight) cx + legLen * 0.5f else cx - legLen * 0.5f
            val endY = cy + (if (goRight) 5f else -5f) * uUnit + (leg * 0.6f * uUnit)
            val subSteps = 8
            for (s in 1..subSteps) {
                val frac = s.toFloat() / subSteps
                val nx = prevX + (endX - prevX) * (1f / (subSteps - s + 1))
                val ny = prevY + (endY - prevY) * (1f / (subSteps - s + 1))
                distAccum += hypot(nx - prevX, ny - prevY)
                curTime += 8L // fast natural scratch (~64 ms per leg)
                stroke.pts.add(StrokePoint(nx, ny, 2f))
                val hit = ScribbleToEraseTracker.feed(
                    tr = tr!!,
                    x = nx,
                    y = ny,
                    now = curTime,
                    strokeStartTime = t0,
                    strokeDistAccum = distAccum,
                    currentPtsCount = stroke.pts.size,
                    tiltXDeg = 0f,
                    tiltYDeg = 0f,
                    effZoom = effZoom,
                    strokeSize = stroke.size,
                    prefs = prefs,
                    strokes = existing,
                    density = density,
                )
                if (hit != null) return hit
                prevX = nx
                prevY = ny
                // Ensure frac is used cleanly
                assertTrue(frac > 0f)
            }
        }
        return ScribbleToEraseTracker.tryOnPenUp(stroke, tr, t0, distAccum, effZoom, prefs, existing, density)
    }

    /**
     * Simulates progressive cursive writing ("llll" / "mmmm" L->R for English when dirX=+1f,
     * or "سشسش" R->L teeth for Arabic when dirX=-1f) written directly over an existing baseline.
     */
    private fun simulateCursiveWriting(
        startX: Float,
        baselineY: Float,
        dirX: Float, // +1f = English L->R, -1f = Arabic R->L
        effZoom: Float,
        density: Float = 2f,
    ): ScribbleToEraseTracker.ScribbleHit? {
        val uUnit = (ScribbleToEraseTracker.getScribbleZoomAdapt(effZoom) * density) / max(0.2f, effZoom)
        val stepX = 16f * uUnit * dirX
        val loopH = 26f * uUnit
        // Place a baseline stroke right underneath the writing so collision alone isn't why it rejects
        val target = buildHorizontalTargetStroke(startX + stepX * 3.5f, baselineY, abs(stepX) * 5f)
        val existing = listOf(target)
        val prefs = InkFlowPrefs(scribbleToEraseEnabled = true, scribbleMinReversals = 2) // Strictest false-positive test (Quick=2)

        val t0 = 20_000L
        val tr = ScribbleToEraseTracker.start(startX, baselineY, t0, ToolType.PEN, PenStyle.FOUNTAIN, prefs, existing.size)
        val stroke = StrokeBounds.createStroke(ToolType.PEN, PenStyle.FOUNTAIN, 4f, density / effZoom, "#1A1A1F", 1f)

        var curTime = t0
        var distAccum = 0f
        var prevX = startX
        var prevY = baselineY
        stroke.pts.add(StrokePoint(prevX, prevY, 2f))

        // 7 progressive up-down teeth/loops advancing monotonically in dirX
        for (tooth in 0 until 7) {
            val goingUp = (tooth % 2 == 0)
            val endX = prevX + stepX
            val endY = if (goingUp) baselineY - loopH else baselineY + loopH * 0.2f
            val subSteps = 6
            for (s in 1..subSteps) {
                val nx = prevX + (endX - prevX) / (subSteps - s + 1)
                val ny = prevY + (endY - prevY) / (subSteps - s + 1)
                distAccum += hypot(nx - prevX, ny - prevY)
                curTime += 11L
                stroke.pts.add(StrokePoint(nx, ny, 2f))
                val hit = ScribbleToEraseTracker.feed(
                    tr = tr!!,
                    x = nx,
                    y = ny,
                    now = curTime,
                    strokeStartTime = t0,
                    strokeDistAccum = distAccum,
                    currentPtsCount = stroke.pts.size,
                    tiltXDeg = 0f,
                    tiltYDeg = 0f,
                    effZoom = effZoom,
                    strokeSize = stroke.size,
                    prefs = prefs,
                    strokes = existing,
                    density = density,
                )
                if (hit != null) return hit
                prevX = nx
                prevY = ny
            }
        }
        return ScribbleToEraseTracker.tryOnPenUp(stroke, tr, t0, distAccum, effZoom, prefs, existing, density)
    }

    @Test
    fun realScribbleTriggersEraseAcrossAllZoomLevelsAndSensitivities() {
        val zooms = listOf(0.5f, 1.0f, 3.0f)
        val sensitivities = listOf(2, 3, 4) // Quick, Balanced, Strict
        for (zoom in zooms) {
            for (minRev in sensitivities) {
                val hit = simulateRealScribble(cx = 400f, cy = 300f, effZoom = zoom, reversals = minRev)
                assertNotNull("Real scribble must trigger erase at zoom=${zoom}x with minRev=$minRev", hit)
                assertTrue("Expected target stroke index 0 in hit set", hit!!.hitIndices.contains(0))
            }
        }
    }

    @Test
    fun englishAndArabicCursiveWritingNeverFalseTriggersAcrossZoomLevels() {
        val zooms = listOf(0.5f, 1.0f, 3.0f)
        for (zoom in zooms) {
            // English cursive ("llll" / "mmmm" advancing L -> R)
            val enHit = simulateCursiveWriting(startX = 200f, baselineY = 300f, dirX = 1f, effZoom = zoom)
            assertNull("English cursive L->R must NOT trigger scribble erase at zoom=${zoom}x", enHit)

            // Arabic cursive ("سشسش" advancing R -> L)
            val arHit = simulateCursiveWriting(startX = 600f, baselineY = 300f, dirX = -1f, effZoom = zoom)
            assertNull("Arabic cursive R->L must NOT trigger scribble erase at zoom=${zoom}x", arHit)
        }
    }

    @Test
    fun tiltedPencilShadingDisablesScribbleToEraseSafely() {
        val target = buildHorizontalTargetStroke(300f, 300f, 80f)
        val prefs = InkFlowPrefs(scribbleToEraseEnabled = true, pencilTiltShading = true, scribbleMinReversals = 2)
        val tr = ScribbleToEraseTracker.start(260f, 300f, 1000L, ToolType.PEN, PenStyle.PENCIL, prefs, 1)!!
        val hit = ScribbleToEraseTracker.feed(
            tr = tr,
            x = 340f,
            y = 300f,
            now = 1040L,
            strokeStartTime = 1000L,
            strokeDistAccum = 80f,
            currentPtsCount = 5,
            tiltXDeg = 32f, // >= 24 deg tilted pencil shading
            tiltYDeg = 0f,
            effZoom = 1.0f,
            strokeSize = 4f,
            prefs = prefs,
            strokes = listOf(target),
            density = 2f,
        )
        assertNull(hit)
        assertTrue("Tilted pencil shading must disable scribble tracker", tr.disabled)
    }

    // -------------------------------------------------------------------------
    // 5. Compact Binary Store Quantization Round-Trip Test
    // -------------------------------------------------------------------------

    @Test
    fun binaryStrokeStoreRoundTripPreservesQuantizedPrecision() {
        val callig = StrokeBounds.createStroke(
            tool = ToolType.PEN,
            style = PenStyle.CALLIGRAPHY,
            size = 4.25f,
            sizeScale = 2.0f,
            colorHex = "#DC2626",
            opacity = 0.85f,
            nibAngleRad = -0.6632f,
        ).apply {
            pts.add(StrokePoint(123.45f, 678.90f, 3.21f))
            pts.add(StrokePoint(145.60f, 701.15f, 4.87f))
        }
        val pencil = StrokeBounds.createStroke(
            tool = ToolType.PEN,
            style = PenStyle.PENCIL,
            size = 2.5f,
            sizeScale = 1.5f,
            colorHex = "#1A1A1F",
            opacity = 1.0f,
            grain = 70,
        ).apply {
            pts.add(StrokePoint(-42.25f, 15.05f, 1.44f))
        }
        val hl = StrokeBounds.createStroke(
            tool = ToolType.HIGHLIGHTER,
            style = PenStyle.MONOLINE,
            size = 22.0f,
            sizeScale = 2.0f,
            colorHex = "#FACC15",
            opacity = 0.36f,
        ).apply {
            pts.add(StrokePoint(10f, 20f, 11.0f))
            pts.add(StrokePoint(210f, 20f, 11.0f))
        }

        val bytes = StrokeBinaryStore.encodeToBytes(listOf(callig, pencil, hl))
        val decoded = StrokeBinaryStore.decodeFromBytes(bytes)

        assertEquals(3, decoded.size)
        assertEquals(PenStyle.CALLIGRAPHY, decoded[0].style)
        assertEquals("#DC2626", decoded[0].colorHex)
        assertEquals(-0.6632f, decoded[0].nibAngleRad!!, 1e-4f)
        assertEquals(123.45f, decoded[0].pts[0].x, 0.05f)
        assertEquals(678.90f, decoded[0].pts[0].y, 0.05f)
        assertEquals(3.21f, decoded[0].pts[0].r, 0.01f)

        assertEquals(PenStyle.PENCIL, decoded[1].style)
        assertEquals(70, decoded[1].grain)
        assertEquals(-42.25f, decoded[1].pts[0].x, 0.05f)

        assertEquals(ToolType.HIGHLIGHTER, decoded[2].tool)
        assertEquals(0.36f, decoded[2].opacity, 0.01f)
    }
}
