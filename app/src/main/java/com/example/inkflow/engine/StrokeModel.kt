package com.example.inkflow.engine

import android.graphics.Color as AndroidColor
import com.example.inkflow.model.CHUNK_SIZE
import com.example.inkflow.model.ColorMath
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import kotlin.math.max
import kotlin.math.min

/**
 * Spatial bounds & 32-segment chunk acceleration for [com.example.inkflow.model.InkStroke].
 * Chunks store [minX, minY, maxX, maxY] per 32-segment block (4 floats/chunk) so
 * clipped tile redraws and hit-testing run in O(N/32).
 */
object StrokeBounds {

    fun computeStrokeBounds(stroke: com.example.inkflow.model.InkStroke): com.example.inkflow.model.InkStroke {
        val pts = stroke.pts
        if (pts.isEmpty()) {
            stroke.minX = 0f
            stroke.minY = 0f
            stroke.maxX = 0f
            stroke.maxY = 0f
            stroke.maxR = 1f
            stroke.chunks = null
            return stroke
        }
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxR = 1f
        val n = pts.size
        val buildChunks = n > CHUNK_SIZE
        val chunks = if (buildChunks) FloatArray((((n - 2) shr 5) + 1) * 4) else null
        if (chunks != null) {
            var k = 0
            while (k < chunks.size) {
                chunks[k] = Float.POSITIVE_INFINITY
                chunks[k + 1] = Float.POSITIVE_INFINITY
                chunks[k + 2] = Float.NEGATIVE_INFINITY
                chunks[k + 3] = Float.NEGATIVE_INFINITY
                k += 4
            }
        }
        for (i in 0 until n) {
            val p = pts[i]
            val pr = p.r
            if (pr > maxR) maxR = pr
            val r = pr + 1.5f
            if (p.x - r < minX) minX = p.x - r
            if (p.y - r < minY) minY = p.y - r
            if (p.x + r > maxX) maxX = p.x + r
            if (p.y + r > maxY) maxY = p.y + r
            if (chunks != null && i > 0) {
                val prev = pts[i - 1]
                val pad = max(prev.r, pr) + 8f
                val cOff = ((i - 1) shr 5) * 4
                val lx = min(prev.x, p.x) - pad
                val ly = min(prev.y, p.y) - pad
                val hx = max(prev.x, p.x) + pad
                val hy = max(prev.y, p.y) + pad
                if (lx < chunks[cOff]) chunks[cOff] = lx
                if (ly < chunks[cOff + 1]) chunks[cOff + 1] = ly
                if (hx > chunks[cOff + 2]) chunks[cOff + 2] = hx
                if (hy > chunks[cOff + 3]) chunks[cOff + 3] = hy
            }
        }
        stroke.minX = minX
        stroke.minY = minY
        stroke.maxX = maxX
        stroke.maxY = maxY
        stroke.maxR = maxR
        stroke.chunks = chunks
        return stroke
    }

    /**
     * Incrementally expands stroke bounds and 32-segment chunk bbox when a new point is appended
     * during live writing, avoiding O(N) recomputation per MotionEvent sample.
     */
    fun expandStrokeForPoint(stroke: com.example.inkflow.model.InkStroke, pointIndex: Int) {
        val pts = stroke.pts
        if (pointIndex < 0 || pointIndex >= pts.size) return
        val p = pts[pointIndex]
        val pr = p.r
        val r = pr + 1.5f
        if (pointIndex == 0) {
            stroke.minX = p.x - r
            stroke.minY = p.y - r
            stroke.maxX = p.x + r
            stroke.maxY = p.y + r
            stroke.maxR = max(1f, pr)
            return
        }
        if (pr > stroke.maxR) stroke.maxR = pr
        if (p.x - r < stroke.minX) stroke.minX = p.x - r
        if (p.y - r < stroke.minY) stroke.minY = p.y - r
        if (p.x + r > stroke.maxX) stroke.maxX = p.x + r
        if (p.y + r > stroke.maxY) stroke.maxY = p.y + r

        if (pts.size > CHUNK_SIZE) {
            val chunkIdx = (pointIndex - 1) shr 5
            val neededLen = (chunkIdx + 1) * 4
            var chunks = stroke.chunks
            if (chunks == null) {
                // Lazily backfill chunks once stroke crosses CHUNK_SIZE
                computeStrokeBounds(stroke)
                return
            }
            if (chunks.size < neededLen) {
                val expanded = FloatArray(max(neededLen, chunks.size * 2))
                chunks.copyInto(expanded)
                var k = chunks.size
                while (k < expanded.size) {
                    expanded[k] = Float.POSITIVE_INFINITY
                    expanded[k + 1] = Float.POSITIVE_INFINITY
                    expanded[k + 2] = Float.NEGATIVE_INFINITY
                    expanded[k + 3] = Float.NEGATIVE_INFINITY
                    k += 4
                }
                stroke.chunks = expanded
                chunks = expanded
            }
            val prev = pts[pointIndex - 1]
            val pad = max(prev.r, pr) + 8f
            val cOff = chunkIdx * 4
            val lx = min(prev.x, p.x) - pad
            val ly = min(prev.y, p.y) - pad
            val hx = max(prev.x, p.x) + pad
            val hy = max(prev.y, p.y) + pad
            if (lx < chunks[cOff]) chunks[cOff] = lx
            if (ly < chunks[cOff + 1]) chunks[cOff + 1] = ly
            if (hx > chunks[cOff + 2]) chunks[cOff + 2] = hx
            if (hy > chunks[cOff + 3]) chunks[cOff + 3] = hy
        }
    }

    fun intersectsRect(
        stroke: com.example.inkflow.model.InkStroke,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
    ): Boolean {
        return stroke.maxX >= left && stroke.minX <= right && stroke.maxY >= top && stroke.minY <= bottom
    }

    fun createStroke(
        tool: ToolType,
        style: PenStyle,
        size: Float,
        sizeScale: Float,
        colorHex: String,
        opacity: Float,
        nibAngleRad: Float? = null,
        grain: Int? = null,
    ): com.example.inkflow.model.InkStroke {
        return com.example.inkflow.model.InkStroke(
            tool = tool,
            style = style,
            size = size,
            sizeScale = sizeScale,
            colorHex = colorHex,
            opacity = opacity,
            nibAngleRad = nibAngleRad,
            grain = grain,
            pts = ArrayList(64),
        )
    }

    fun copyStroke(source: com.example.inkflow.model.InkStroke): com.example.inkflow.model.InkStroke {
        val ptsCopy = ArrayList<StrokePoint>(source.pts.size)
        for (p in source.pts) {
            ptsCopy.add(StrokePoint(p.x, p.y, p.r))
        }
        return com.example.inkflow.model.InkStroke(
            tool = source.tool,
            style = source.style,
            size = source.size,
            sizeScale = source.sizeScale,
            colorHex = source.colorHex,
            opacity = source.opacity,
            nibAngleRad = source.nibAngleRad,
            grain = source.grain,
            pts = ptsCopy,
            minX = source.minX,
            minY = source.minY,
            maxX = source.maxX,
            maxY = source.maxY,
            maxR = source.maxR,
            chunks = source.chunks?.copyOf(),
        )
    }

    fun argbColor(hex: String, alpha: Float): Int {
        val (r, g, b) = ColorMath.hexToRgb(hex)
        return AndroidColor.argb((alpha.coerceIn(0f, 1f) * 255f).toInt(), r, g, b)
    }
}
