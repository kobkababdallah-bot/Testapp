package com.example.inkflow.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.ToolType
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Sparse 2D Infinite Tiled Ink Layer with VRAM-Capped LRU Eviction & Dynamic Zoom-LOD.
 *
 * - Tile footprint: 512x512 dp in world coordinates, allocated lazily only where ink exists.
 * - Separate Highlighter underlay bitmap beneath Pen bitmap on every tile so semi-transparent
 *   highlights never wash out opaque pen ink.
 * - Incremental visible-tile re-hydration (max 6 tiles/frame) to prevent frame drops during
 *   rapid 3-finger infinite panning or pinch zooming.
 * - Dynamic Zoom-LOD up to 4.0x effective density (clamped to keep each tile <= 1024px).
 * - Clipped dirty-rect redraws powered by 32-segment stroke chunks (O(N/32)).
 */
class TiledInkRenderer(
    private val baseDensity: Float,
) {
    companion object {
        const val TILE_DP = 512f
        const val MAX_HYDRATIONS_PER_FRAME = 6
        const val MAX_TILE_PIXEL_DIM = 1024
        const val MAX_VRAM_BYTES = 48L * 1024L * 1024L // 48 MB strict tile VRAM budget
    }

    val tileWorldSize: Float = TILE_DP * max(1f, baseDensity)

    data class TileKey(val tx: Int, val ty: Int)

    private class TileEntry(
        val key: TileKey,
        var lodScale: Float,
        var pixelDim: Int,
        var hlBitmap: Bitmap? = null,
        var hlCanvas: Canvas? = null,
        var penBitmap: Bitmap? = null,
        var penCanvas: Canvas? = null,
        var dirty: Boolean = true,
        var lastUsedFrame: Long = 0L,
    ) {
        fun byteCount(): Long {
            val hl = hlBitmap?.allocationByteCount?.toLong() ?: 0L
            val pen = penBitmap?.allocationByteCount?.toLong() ?: 0L
            return hl + pen
        }

        fun recycle() {
            hlBitmap?.recycle()
            hlBitmap = null
            hlCanvas = null
            penBitmap?.recycle()
            penBitmap = null
            penCanvas = null
            dirty = true
        }
    }

    // LinkedHashMap in access-order gives O(1) LRU tracking
    private val tiles = LinkedHashMap<TileKey, TileEntry>(32, 0.75f, true)
    private var totalVramBytes: Long = 0L
    private var frameCounter: Long = 0L

    // Scratch draw objects (UI/render thread only, zero per-frame allocations)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val blitPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val pathScratch = Path()
    private val matrixScratch = Matrix()
    private val srcRect = Rect()
    private val dstRectF = RectF()

    /**
     * Quantizes desired LOD scale (up to 4.0x effective density) so minor pinch jitter doesn't
     * thrash tile re-rasterization.
     */
    fun computeTargetLod(canvasScale: Float, maxDpr: Float): Float {
        val raw = (canvasScale * (maxDpr.coerceIn(1.0f, 3.0f) / max(1f, baseDensity)))
            .coerceIn(0.5f, 4.0f)
        return when {
            raw >= 3.2f -> 4.0f
            raw >= 2.2f -> 3.0f
            raw >= 1.55f -> 2.0f
            raw >= 1.15f -> 1.5f
            else -> 1.0f
        }
    }

    private fun computePixelDim(lod: Float): Int {
        // Keep base tile crisp (512 px at 1.0x, up to 1024 px at high zoom LOD)
        return (TILE_DP * lod).roundToInt().coerceIn(256, MAX_TILE_PIXEL_DIM)
    }

    fun tileIndexForCoord(worldCoord: Float): Int = floor(worldCoord / tileWorldSize).toInt()

    /**
     * Returns true if all visible tiles were already hydrated, or false if more tiles remain
     * to be incrementally hydrated on the next frame (max 6/frame).
     */
    fun drawVisibleTiles(
        canvas: Canvas,
        strokes: List<InkStroke>,
        viewWidth: Float,
        viewHeight: Float,
        panX: Float,
        panY: Float,
        scale: Float,
        maxDpr: Float,
    ): Boolean {
        if (strokes.isEmpty() || viewWidth <= 0f || viewHeight <= 0f) {
            return true
        }
        frameCounter++
        val safeScale = max(0.2f, scale)
        val visMinX = -panX / safeScale
        val visMinY = -panY / safeScale
        val visMaxX = (viewWidth - panX) / safeScale
        val visMaxY = (viewHeight - panY) / safeScale

        val minTx = tileIndexForCoord(visMinX)
        val maxTx = tileIndexForCoord(visMaxX)
        val minTy = tileIndexForCoord(visMinY)
        val maxTy = tileIndexForCoord(visMaxY)

        val targetLod = computeTargetLod(safeScale, maxDpr)
        val targetDim = computePixelDim(targetLod)
        var hydratedThisFrame = 0
        var hasRemainingWork = false

        // Two-pass compositing across visible tiles:
        // Pass 1: Highlighter underlay; Pass 2: Pen ink on top.
        val visibleEntries = ArrayList<TileEntry>()
        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val tileLeft = tx * tileWorldSize
                val tileTop = ty * tileWorldSize
                val tileRight = tileLeft + tileWorldSize
                val tileBottom = tileTop + tileWorldSize

                // Check if any stroke actually overlaps this tile before allocating VRAM
                var hasInk = false
                for (i in strokes.indices) {
                    val st = strokes[i]
                    if (st.maxX >= tileLeft && st.minX <= tileRight && st.maxY >= tileTop && st.minY <= tileBottom) {
                        hasInk = true
                        break
                    }
                }
                val key = TileKey(tx, ty)
                if (!hasInk) {
                    tiles.remove(key)?.let { removed ->
                        totalVramBytes = max(0L, totalVramBytes - removed.byteCount())
                        removed.recycle()
                    }
                    continue
                }

                var entry = tiles[key]
                val needsRebuild = entry == null || entry.dirty || entry.pixelDim != targetDim
                if (needsRebuild) {
                    if (hydratedThisFrame < MAX_HYDRATIONS_PER_FRAME) {
                        if (entry == null) {
                            entry = TileEntry(key, targetLod, targetDim)
                            tiles[key] = entry
                        } else if (entry.pixelDim != targetDim) {
                            totalVramBytes = max(0L, totalVramBytes - entry.byteCount())
                            entry.recycle()
                            entry.lodScale = targetLod
                            entry.pixelDim = targetDim
                        }
                        hydrateTile(entry, strokes)
                        hydratedThisFrame++
                    } else {
                        hasRemainingWork = true
                    }
                }
                if (entry != null) {
                    entry.lastUsedFrame = frameCounter
                    visibleEntries.add(entry)
                }
            }
        }

        // Composite Highlighter underlay bitmaps first, then Pen bitmaps on top
        canvas.save()
        canvas.translate(panX, panY)
        canvas.scale(safeScale, safeScale)

        for (entry in visibleEntries) {
            val hl = entry.hlBitmap ?: continue
            val left = entry.key.tx * tileWorldSize
            val top = entry.key.ty * tileWorldSize
            srcRect.set(0, 0, hl.width, hl.height)
            dstRectF.set(left, top, left + tileWorldSize, top + tileWorldSize)
            canvas.drawBitmap(hl, srcRect, dstRectF, blitPaint)
        }
        for (entry in visibleEntries) {
            val pen = entry.penBitmap ?: continue
            val left = entry.key.tx * tileWorldSize
            val top = entry.key.ty * tileWorldSize
            srcRect.set(0, 0, pen.width, pen.height)
            dstRectF.set(left, top, left + tileWorldSize, top + tileWorldSize)
            canvas.drawBitmap(pen, srcRect, dstRectF, blitPaint)
        }

        canvas.restore()

        evictFarTilesIfOverBudget(minTx, maxTx, minTy, maxTy)
        return !hasRemainingWork
    }

    /**
     * Incrementally draws a single newly committed stroke directly into overlapping hydrated tiles
     * without re-rasterizing all other strokes.
     */
    fun commitStrokeToTiles(stroke: InkStroke) {
        if (stroke.pts.isEmpty()) return
        val minTx = tileIndexForCoord(stroke.minX)
        val maxTx = tileIndexForCoord(stroke.maxX)
        val minTy = tileIndexForCoord(stroke.minY)
        val maxTy = tileIndexForCoord(stroke.maxY)

        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val entry = tiles[TileKey(tx, ty)] ?: continue
                if (entry.dirty) continue
                val tileLeft = tx * tileWorldSize
                val tileTop = ty * tileWorldSize
                val tileRight = tileLeft + tileWorldSize
                val tileBottom = tileTop + tileWorldSize
                val scaleToTile = entry.pixelDim / tileWorldSize

                if (stroke.tool == ToolType.HIGHLIGHTER) {
                    ensureHighlighterBitmap(entry)
                    val c = entry.hlCanvas ?: continue
                    c.save()
                    c.scale(scaleToTile, scaleToTile)
                    CapsuleGeometry.renderStroke(
                        canvas = c,
                        stroke = stroke,
                        offsetX = tileLeft,
                        offsetY = tileTop,
                        fillPaint = fillPaint,
                        strokePaint = strokePaint,
                        pathScratch = pathScratch,
                        matrixScratch = matrixScratch,
                        clipWorldMinX = tileLeft,
                        clipWorldMinY = tileTop,
                        clipWorldMaxX = tileRight,
                        clipWorldMaxY = tileBottom,
                    )
                    c.restore()
                } else {
                    ensurePenBitmap(entry)
                    val c = entry.penCanvas ?: continue
                    c.save()
                    c.scale(scaleToTile, scaleToTile)
                    CapsuleGeometry.renderStroke(
                        canvas = c,
                        stroke = stroke,
                        offsetX = tileLeft,
                        offsetY = tileTop,
                        fillPaint = fillPaint,
                        strokePaint = strokePaint,
                        pathScratch = pathScratch,
                        matrixScratch = matrixScratch,
                        clipWorldMinX = tileLeft,
                        clipWorldMinY = tileTop,
                        clipWorldMaxX = tileRight,
                        clipWorldMaxY = tileBottom,
                    )
                    c.restore()
                }
            }
        }
    }

    /**
     * Clipped dirty-rect redraw after partial/stroke erasing: clears only the affected world
     * region inside overlapping hydrated tiles and replays strokes using 32-segment chunk culling.
     */
    fun redrawWorldRectClipped(
        strokes: List<InkStroke>,
        dirtyMinX: Float,
        dirtyMinY: Float,
        dirtyMaxX: Float,
        dirtyMaxY: Float,
    ) {
        val minTx = tileIndexForCoord(dirtyMinX)
        val maxTx = tileIndexForCoord(dirtyMaxX)
        val minTy = tileIndexForCoord(dirtyMinY)
        val maxTy = tileIndexForCoord(dirtyMaxY)

        for (ty in minTy..maxTy) {
            for (tx in minTx..maxTx) {
                val entry = tiles[TileKey(tx, ty)] ?: continue
                if (entry.dirty) continue
                val tileLeft = tx * tileWorldSize
                val tileTop = ty * tileWorldSize
                val tileRight = tileLeft + tileWorldSize
                val tileBottom = tileTop + tileWorldSize

                val cMinX = max(tileLeft, dirtyMinX)
                val cMinY = max(tileTop, dirtyMinY)
                val cMaxX = min(tileRight, dirtyMaxX)
                val cMaxY = min(tileBottom, dirtyMaxY)
                if (cMaxX <= cMinX || cMaxY <= cMinY) continue

                val scaleToTile = entry.pixelDim / tileWorldSize
                val pxLeft = floor((cMinX - tileLeft) * scaleToTile).toInt().coerceIn(0, entry.pixelDim)
                val pxTop = floor((cMinY - tileTop) * scaleToTile).toInt().coerceIn(0, entry.pixelDim)
                val pxRight = ceil((cMaxX - tileLeft) * scaleToTile).toInt().coerceIn(0, entry.pixelDim)
                val pxBottom = ceil((cMaxY - tileTop) * scaleToTile).toInt().coerceIn(0, entry.pixelDim)

                // Clear & replay highlighter layer in clipped rect
                entry.hlCanvas?.let { c ->
                    c.save()
                    c.clipRect(pxLeft, pxTop, pxRight, pxBottom)
                    c.drawColor(0, PorterDuff.Mode.CLEAR)
                    c.scale(scaleToTile, scaleToTile)
                    for (st in strokes) {
                        if (st.tool != ToolType.HIGHLIGHTER) continue
                        if (st.maxX < cMinX || st.minX > cMaxX || st.maxY < cMinY || st.minY > cMaxY) continue
                        CapsuleGeometry.renderStroke(
                            canvas = c,
                            stroke = st,
                            offsetX = tileLeft,
                            offsetY = tileTop,
                            fillPaint = fillPaint,
                            strokePaint = strokePaint,
                            pathScratch = pathScratch,
                            matrixScratch = matrixScratch,
                            clipWorldMinX = cMinX,
                            clipWorldMinY = cMinY,
                            clipWorldMaxX = cMaxX,
                            clipWorldMaxY = cMaxY,
                        )
                    }
                    c.restore()
                }

                // Clear & replay pen layer in clipped rect
                entry.penCanvas?.let { c ->
                    c.save()
                    c.clipRect(pxLeft, pxTop, pxRight, pxBottom)
                    c.drawColor(0, PorterDuff.Mode.CLEAR)
                    c.scale(scaleToTile, scaleToTile)
                    for (st in strokes) {
                        if (st.tool == ToolType.HIGHLIGHTER) continue
                        if (st.maxX < cMinX || st.minX > cMaxX || st.maxY < cMinY || st.minY > cMaxY) continue
                        CapsuleGeometry.renderStroke(
                            canvas = c,
                            stroke = st,
                            offsetX = tileLeft,
                            offsetY = tileTop,
                            fillPaint = fillPaint,
                            strokePaint = strokePaint,
                            pathScratch = pathScratch,
                            matrixScratch = matrixScratch,
                            clipWorldMinX = cMinX,
                            clipWorldMinY = cMinY,
                            clipWorldMaxX = cMaxX,
                            clipWorldMaxY = cMaxY,
                        )
                    }
                    c.restore()
                }
            }
        }
    }

    fun invalidateAllTiles() {
        for (entry in tiles.values) {
            entry.dirty = true
        }
    }

    fun releaseAllBuffers() {
        for (entry in tiles.values) {
            entry.recycle()
        }
        tiles.clear()
        totalVramBytes = 0L
    }

    fun allocatedTileCount(): Int = tiles.size
    fun allocatedVramBytes(): Long = totalVramBytes

    private fun hydrateTile(entry: TileEntry, strokes: List<InkStroke>) {
        val tileLeft = entry.key.tx * tileWorldSize
        val tileTop = entry.key.ty * tileWorldSize
        val tileRight = tileLeft + tileWorldSize
        val tileBottom = tileTop + tileWorldSize
        val scaleToTile = entry.pixelDim / tileWorldSize

        var hasHl = false
        var hasPen = false
        for (st in strokes) {
            if (st.maxX < tileLeft || st.minX > tileRight || st.maxY < tileTop || st.minY > tileBottom) continue
            if (st.tool == ToolType.HIGHLIGHTER) hasHl = true else hasPen = true
            if (hasHl && hasPen) break
        }

        if (hasHl) {
            ensureHighlighterBitmap(entry)
            entry.hlCanvas?.let { c ->
                c.drawColor(0, PorterDuff.Mode.CLEAR)
                c.save()
                c.scale(scaleToTile, scaleToTile)
                for (st in strokes) {
                    if (st.tool != ToolType.HIGHLIGHTER) continue
                    if (st.maxX < tileLeft || st.minX > tileRight || st.maxY < tileTop || st.minY > tileBottom) continue
                    CapsuleGeometry.renderStroke(
                        canvas = c,
                        stroke = st,
                        offsetX = tileLeft,
                        offsetY = tileTop,
                        fillPaint = fillPaint,
                        strokePaint = strokePaint,
                        pathScratch = pathScratch,
                        matrixScratch = matrixScratch,
                        clipWorldMinX = tileLeft,
                        clipWorldMinY = tileTop,
                        clipWorldMaxX = tileRight,
                        clipWorldMaxY = tileBottom,
                    )
                }
                c.restore()
            }
        } else {
            entry.hlBitmap?.let {
                totalVramBytes = max(0L, totalVramBytes - it.allocationByteCount)
                it.recycle()
            }
            entry.hlBitmap = null
            entry.hlCanvas = null
        }

        if (hasPen) {
            ensurePenBitmap(entry)
            entry.penCanvas?.let { c ->
                c.drawColor(0, PorterDuff.Mode.CLEAR)
                c.save()
                c.scale(scaleToTile, scaleToTile)
                for (st in strokes) {
                    if (st.tool == ToolType.HIGHLIGHTER) continue
                    if (st.maxX < tileLeft || st.minX > tileRight || st.maxY < tileTop || st.minY > tileBottom) continue
                    CapsuleGeometry.renderStroke(
                        canvas = c,
                        stroke = st,
                        offsetX = tileLeft,
                        offsetY = tileTop,
                        fillPaint = fillPaint,
                        strokePaint = strokePaint,
                        pathScratch = pathScratch,
                        matrixScratch = matrixScratch,
                        clipWorldMinX = tileLeft,
                        clipWorldMinY = tileTop,
                        clipWorldMaxX = tileRight,
                        clipWorldMaxY = tileBottom,
                    )
                }
                c.restore()
            }
        } else {
            entry.penBitmap?.let {
                totalVramBytes = max(0L, totalVramBytes - it.allocationByteCount)
                it.recycle()
            }
            entry.penBitmap = null
            entry.penCanvas = null
        }

        entry.dirty = false
    }

    private fun ensureHighlighterBitmap(entry: TileEntry) {
        if (entry.hlBitmap != null) return
        val bmp = Bitmap.createBitmap(entry.pixelDim, entry.pixelDim, Bitmap.Config.ARGB_8888)
        entry.hlBitmap = bmp
        entry.hlCanvas = Canvas(bmp)
        totalVramBytes += bmp.allocationByteCount.toLong()
    }

    private fun ensurePenBitmap(entry: TileEntry) {
        if (entry.penBitmap != null) return
        val bmp = Bitmap.createBitmap(entry.pixelDim, entry.pixelDim, Bitmap.Config.ARGB_8888)
        entry.penBitmap = bmp
        entry.penCanvas = Canvas(bmp)
        totalVramBytes += bmp.allocationByteCount.toLong()
    }

    private fun evictFarTilesIfOverBudget(minTx: Int, maxTx: Int, minTy: Int, maxTy: Int) {
        if (totalVramBytes <= MAX_VRAM_BYTES) return
        val it = tiles.entries.iterator()
        while (it.hasNext() && totalVramBytes > (MAX_VRAM_BYTES * 3L) / 4L) {
            val (key, entry) = it.next()
            val isVisibleOrAdjacent =
                key.tx in (minTx - 1)..(maxTx + 1) && key.ty in (minTy - 1)..(maxTy + 1)
            if (!isVisibleOrAdjacent) {
                totalVramBytes = max(0L, totalVramBytes - entry.byteCount())
                entry.recycle()
                it.remove()
            }
        }
    }
}
