package com.example.inkflow.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.graphics.lowlatency.CanvasFrontBufferedRenderer
import androidx.input.motionprediction.MotionEventPredictor
import com.example.inkflow.input.HoldToEraseController
import com.example.inkflow.input.MultiTouchCanvasController
import com.example.inkflow.input.ScribbleToEraseTracker
import com.example.inkflow.input.StylusGestureController
import com.example.inkflow.model.EraserMode
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PaperBackground
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Hardware-Accelerated 120 Hz Low-Latency Ink Surface:
 *
 * Layer Architecture:
 * 1. Background + Sparse 512x512 dp Tiled Committed Ink Layer ([TiledInkRenderer])
 * 2. Front-Buffered Live Stroke Layer:
 *    - Uses Jetpack `CanvasFrontBufferedRenderer` (API 29+) over a transparent `SurfaceView`
 *      for sub-10 ms single-buffered front-layer live strokes on 120 Hz S Pen displays,
 *      with automatic fallback to a hardware-accelerated live `View` layer when unavailable.
 *    - Automatically shrinks/releases live scratch buffers to 1x1 when idle or hidden.
 * 3. Dedicated Tiny Floating Prediction Tip Layer (~96x96 dp) powered by Jetpack
 *    `MotionEventPredictor` (`stylusPrediction`), eliminating full-canvas clip-and-replay overhead.
 * 4. Stylus Hover Eraser Ring (`hoverRingHideMs`) & Hardware Keyboard Shortcuts (Ctrl+Z/Y, Alt+S).
 */
class FrontBufferInkView(
    context: Context,
    private val isSystemOverlay: Boolean = false,
) : FrameLayout(context) {

    interface Listener {
        fun onStrokesChanged(strokes: List<InkStroke>, canUndo: Boolean, canRedo: Boolean, isCanvasExpanded: Boolean)
        fun onVisualToolOverride(tool: ToolType?)
        fun onCanvasInteractionStarted()
        fun onTransformChanged(scale: Float)
        fun onTogglePowerShortcut() {}
        fun onRequestPassthroughPulse(durationMs: Long, action: () -> Unit) {
            action()
        }
    }

    var listener: Listener? = null

    private var prefs: InkFlowPrefs = InkFlowPrefs()
    private var paperBackground: PaperBackground = PaperBackground.RULED
    private var backgroundImage: Bitmap? = null
    private var drawPaperBackground: Boolean = !isSystemOverlay

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)
    private val handler = Handler(Looper.getMainLooper())

    // Core InkEngine components
    private val tiledRenderer = TiledInkRenderer(density)
    private val strokes = ArrayList<InkStroke>()
    private val undoStack = ArrayList<List<InkStroke>>()
    private val redoStack = ArrayList<List<InkStroke>>()

    // Active live stroke state
    private var activeStroke: InkStroke? = null
    private var isDrawing = false
    private var isErasing = false
    private var tempEraserActive = false
    private var lastRawX = 0f
    private var lastRawY = 0f
    private var lastWorldX = 0f
    private var lastWorldY = 0f
    private var lastSampleTime = 0L
    private var strokeStartTime = 0L
    private var strokeDistAccum = 0f
    private var smoothPressure = 0.5f
    private var smoothVelocity = 0f
    private var smoothX = 0f
    private var smoothY = 0f
    private var lastEraserX = 0f
    private var lastEraserY = 0f
    private var eraseDirty = false
    private var scribbleTracker: ScribbleToEraseTracker.TrackerState? = null
    private var pendingEraseSegs = FloatArray(64)
    private var pendingEraseSegCount = 0

    // Hover eraser ring state
    private var hoverVisible = false
    private var hoverScreenX = 0f
    private var hoverScreenY = 0f
    private val hideHoverRunnable = Runnable {
        hoverVisible = false
        liveFallbackView.invalidate()
    }

    // Idle buffer release (shrinks live offscreen buffer to 1x1 when idle)
    private var liveIdleReleaseBuffer: Bitmap? = null
    private val releaseIdleBufferRunnable = Runnable {
        liveIdleReleaseBuffer?.recycle()
        liveIdleReleaseBuffer = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    // Jetpack MotionEventPredictor + tiny 96x96 dp prediction tip layer
    private val motionPredictor: MotionEventPredictor? = runCatching {
        MotionEventPredictor.newInstance(this)
    }.getOrNull()
    private val predictionTipView = PredictionTipLayerView(context, density)

    // Front-buffered low-latency SurfaceView (API 31+ physical hardware only; avoids emulator JNI/SurfaceControl errors)
    private var frontSurfaceView: SurfaceView? = null
    private var frontBufferedRenderer: Any? = null // CanvasFrontBufferedRenderer<LiveSegment> on supported physical devices
    private var frontBufferInitAttempted = false

    private data class LiveSegment(
        val x0: Float, val y0: Float, val r0: Float,
        val x1: Float, val y1: Float, val r1: Float,
        val stroke: InkStroke,
        val panX: Float, val panY: Float, val scale: Float,
    )

    // Committed tiled layer view + hardware live fallback & hover view
    private val tiledLayerView = TiledInkLayerView(context)
    private val liveFallbackView = LiveOverlayLayerView(context)

    // Reusable Paints & Path scratch
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val hoverFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = AndroidColor.argb(38, 255, 255, 255)
    }
    private val hoverStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * density
        color = AndroidColor.argb(230, 248, 113, 113)
        pathEffect = DashPathEffect(floatArrayOf(5f * density, 4f * density), 0f)
    }
    private val paperLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 1f * density }
    private val paperDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pathScratch = Path()
    private val matrixScratch = Matrix()

    // InputRouter controllers
    private val multiTouchController = MultiTouchCanvasController(this) { _, _, scale, _ ->
        tiledLayerView.invalidate()
        liveFallbackView.invalidate()
        listener?.onTransformChanged(scale)
    }

    private val holdToEraseController = HoldToEraseController(density) {
        if (isDrawing && activeStroke != null && !isErasing) {
            triggerSilentHoldToErase()
        }
    }

    private val stylusGestureController = StylusGestureController(
        density = density,
        isSystemOverlay = isSystemOverlay,
        multiTouch = multiTouchController,
        callbacks = object : StylusGestureController.Callbacks {
            override fun getPrefs(): InkFlowPrefs = prefs
            override fun isStylusActive(): Boolean = isDrawing || isErasing
            override fun onStylusDown(event: MotionEvent, pointerIndex: Int, isHardwareEraser: Boolean) {
                handleStylusDown(event, pointerIndex, isHardwareEraser)
            }
            override fun onStylusMove(event: MotionEvent, pointerIndex: Int) {
                handleStylusMove(event, pointerIndex)
            }
            override fun onStylusUpOrCancel(event: MotionEvent, cancelled: Boolean) {
                handleStylusUpOrCancel(cancelled)
            }
            override fun onRequestPassthroughPulse(durationMs: Long, action: () -> Unit) {
                listener?.onRequestPassthroughPulse(durationMs, action)
            }
        },
    )

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        setWillNotDraw(true)

        addView(tiledLayerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(liveFallbackView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(predictionTipView, LayoutParams(predictionTipView.layerPx, predictionTipView.layerPx))
        predictionTipView.visibility = View.GONE
    }

    /**
     * Only activates Jetpack CanvasFrontBufferedRenderer on real physical Android 12+ devices
     * (e.g., Samsung Galaxy Tab / S Pen tablets) in overlay mode. Skips Android emulators /
     * virtual displays where libgraphics-core logs ASurfaceControlTest JNI errors and lacks
     * hardware USAGE_FRONT_BUFFER SurfaceControl support.
     */
    private fun supportsHardwareFrontBuffer(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        if (!isSystemOverlay) return false
        val fp = Build.FINGERPRINT.lowercase()
        val model = Build.MODEL.lowercase()
        val hw = Build.HARDWARE.lowercase()
        val product = Build.PRODUCT.lowercase()
        val isEmulator = fp.contains("generic") ||
            fp.contains("emulator") ||
            model.contains("emulator") ||
            model.contains("sdk_gphone") ||
            hw.contains("goldfish") ||
            hw.contains("ranchu") ||
            hw.contains("cutf") ||
            product.contains("sdk") ||
            product.contains("emulator") ||
            product.contains("cuttlefish")
        return !isEmulator
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun ensureFrontBufferedSurfaceIfSupported() {
        if (frontBufferInitAttempted) return
        frontBufferInitAttempted = true
        if (!supportsHardwareFrontBuffer()) return
        runCatching {
            val sv = SurfaceView(context).apply {
                holder.setFormat(PixelFormat.TRANSLUCENT)
            }
            val callback = object : CanvasFrontBufferedRenderer.Callback<LiveSegment> {
                private val fbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
                private val fbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                private val fbPath = Path()
                private val fbMatrix = Matrix()

                override fun onDrawFrontBufferedLayer(
                    canvas: Canvas,
                    bufferWidth: Int,
                    bufferHeight: Int,
                    param: LiveSegment,
                ) {
                    canvas.save()
                    canvas.translate(param.panX, param.panY)
                    canvas.scale(param.scale, param.scale)
                    val st = param.stroke
                    val alphaInt = ((st.opacity * if (st.isPencil) 0.90f else 1f).coerceIn(0f, 1f) * 255f).roundToInt()
                    if (st.isUniformStyle) {
                        fbStroke.color = st.baseColorRgb
                        fbStroke.alpha = alphaInt
                        fbStroke.strokeWidth = max(0.25f, param.r1 * 2f)
                        canvas.drawLine(param.x0, param.y0, param.x1, param.y1, fbStroke)
                    } else {
                        if (st.isPencil) {
                            fbFill.color = AndroidColor.WHITE
                            fbFill.shader = ProceduralPencilGrain.getShader(st.colorHex, st.grain ?: 65, 0f, 0f, fbMatrix)
                        } else {
                            fbFill.shader = null
                            fbFill.color = st.baseColorRgb
                        }
                        fbFill.alpha = alphaInt
                        fbPath.reset()
                        fbPath.fillType = Path.FillType.WINDING
                        if (st.isChisel) {
                            val nibRad = st.nibAngleRad ?: (-38.0 * PI / 180.0).toFloat()
                            CapsuleGeometry.appendChiselSegmentCW(
                                fbPath, param.x0, param.y0, param.r0, param.x1, param.y1, param.r1,
                                kotlin.math.cos(nibRad), kotlin.math.sin(nibRad),
                            )
                        } else {
                            CapsuleGeometry.appendCapsuleCW(
                                fbPath, param.x0, param.y0, param.r0, param.x1, param.y1, param.r1
                            )
                        }
                        canvas.drawPath(fbPath, fbFill)
                    }
                    canvas.restore()
                }

                override fun onDrawMultiBufferedLayer(
                    canvas: Canvas,
                    bufferWidth: Int,
                    bufferHeight: Int,
                    params: Collection<LiveSegment>,
                ) {
                    // Committed ink lives in TiledInkRenderer; clear multi-buffer to transparent
                    canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                }
            }
            val renderer = CanvasFrontBufferedRenderer(sv, callback)
            frontSurfaceView = sv
            frontBufferedRenderer = renderer
            // Insert right above tiledLayerView and below liveFallbackView / predictionTipView
            addView(sv, 1, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
    }

    fun updatePrefs(newPrefs: InkFlowPrefs) {
        val oldDpr = prefs.maxDpr
        prefs = newPrefs
        if (oldDpr != newPrefs.maxDpr) {
            tiledRenderer.invalidateAllTiles()
            tiledLayerView.invalidate()
        }
        if (!newPrefs.enabled) {
            hoverVisible = false
            predictionTipView.clearPrediction()
            liveFallbackView.invalidate()
        }
    }

    fun setPaperBackground(bg: PaperBackground, drawBackground: Boolean = !isSystemOverlay) {
        paperBackground = bg
        drawPaperBackground = drawBackground
        tiledLayerView.invalidate()
    }

    fun setBackgroundImage(bitmap: Bitmap?) {
        backgroundImage = bitmap
        tiledLayerView.invalidate()
    }

    fun setLoadedStrokes(loaded: List<InkStroke>) {
        strokes.clear()
        for (st in loaded) {
            strokes.add(StrokeBounds.computeStrokeBounds(StrokeBounds.copyStroke(st)))
        }
        undoStack.clear()
        redoStack.clear()
        multiTouchController.resetView(animate = false)
        tiledRenderer.invalidateAllTiles()
        tiledLayerView.invalidate()
        liveFallbackView.invalidate()
        notifyStrokesChanged()
    }

    fun getCurrentStrokesSnapshot(): List<InkStroke> = strokes.map { StrokeBounds.copyStroke(it) }

    fun getCurrentTransform(): Triple<Float, Float, Float> =
        Triple(multiTouchController.panX, multiTouchController.panY, multiTouchController.scale)

    fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(strokes.map { StrokeBounds.copyStroke(it) })
        val prev = undoStack.removeAt(undoStack.lastIndex)
        strokes.clear()
        strokes.addAll(prev)
        tiledRenderer.invalidateAllTiles()
        tiledLayerView.invalidate()
        notifyStrokesChanged()
    }

    fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(strokes.map { StrokeBounds.copyStroke(it) })
        val next = redoStack.removeAt(redoStack.lastIndex)
        strokes.clear()
        strokes.addAll(next)
        tiledRenderer.invalidateAllTiles()
        tiledLayerView.invalidate()
        notifyStrokesChanged()
    }

    fun clearAll() {
        val hadInk = strokes.isNotEmpty()
        val hadTransform = multiTouchController.isCanvasZoomedOrPanned || multiTouchController.isCanvasExpanded
        if (!hadInk && !hadTransform) return
        if (hadInk) {
            pushUndoSnapshot()
            strokes.clear()
        }
        multiTouchController.resetView(animate = false)
        tiledRenderer.releaseAllBuffers()
        tiledLayerView.invalidate()
        liveFallbackView.invalidate()
        notifyStrokesChanged()
    }

    fun resetCanvasView() {
        multiTouchController.resetView(animate = true)
    }

    /**
     * Composites all visible ink onto a standalone ARGB_8888 Bitmap matching the view bounds
     * for one-tap "Save Screenshot with Ink (PNG)".
     */
    fun renderVisibleInkToBitmap(targetWidth: Int = width, targetHeight: Int = height): Bitmap? {
        if (targetWidth <= 0 || targetHeight <= 0) return null
        val out = Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (drawPaperBackground) {
            drawPaper(c, targetWidth.toFloat(), targetHeight.toFloat())
        }
        c.save()
        c.translate(multiTouchController.panX, multiTouchController.panY)
        c.scale(multiTouchController.scale, multiTouchController.scale)
        for (st in strokes) {
            if (st.tool == ToolType.HIGHLIGHTER) {
                CapsuleGeometry.renderStroke(c, st, 0f, 0f, fillPaint, strokePaint, pathScratch, matrixScratch)
            }
        }
        for (st in strokes) {
            if (st.tool != ToolType.HIGHLIGHTER) {
                CapsuleGeometry.renderStroke(c, st, 0f, 0f, fillPaint, strokePaint, pathScratch, matrixScratch)
            }
        }
        c.restore()
        return out
    }

    fun releaseIdleMemory() {
        tiledRenderer.releaseAllBuffers()
        liveIdleReleaseBuffer?.recycle()
        liveIdleReleaseBuffer = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
    }

    override fun onDetachedFromWindow() {
        holdToEraseController.reset()
        multiTouchController.stopAnimations()
        handler.removeCallbacks(hideHoverRunnable)
        handler.removeCallbacks(releaseIdleBufferRunnable)
        tiledRenderer.releaseAllBuffers()
        liveIdleReleaseBuffer?.recycle()
        liveIdleReleaseBuffer = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                @Suppress("UNCHECKED_CAST")
                (frontBufferedRenderer as? CanvasFrontBufferedRenderer<LiveSegment>)?.release(true)
            }
        }
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility != View.VISIBLE) {
            releaseIdleMemory()
        }
    }

    // ---- Hardware Keyboard Shortcuts (Ctrl+Z, Ctrl+Y, Alt+S) ----

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null) {
            if (event.isCtrlPressed && !event.isAltPressed) {
                if (keyCode == KeyEvent.KEYCODE_Z) {
                    if (event.isShiftPressed) redo() else undo()
                    return true
                }
                if (keyCode == KeyEvent.KEYCODE_Y) {
                    redo()
                    return true
                }
            }
            if (event.isAltPressed && keyCode == KeyEvent.KEYCODE_S) {
                listener?.onTogglePowerShortcut()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---- Hover Events (Stylus Hover Eraser Ring) ----

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (!prefs.enabled) return super.onHoverEvent(event)
        val toolType = event.getToolType(0)
        val isStylusOrEraser = toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
        val showEraserRing = isStylusOrEraser && (
            prefs.activeTool == ToolType.ERASER ||
                toolType == MotionEvent.TOOL_TYPE_ERASER ||
                (event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0
            )
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                if (showEraserRing) {
                    hoverScreenX = event.x
                    hoverScreenY = event.y
                    hoverVisible = true
                    handler.removeCallbacks(hideHoverRunnable)
                    liveFallbackView.invalidate()
                } else if (hoverVisible) {
                    hoverVisible = false
                    liveFallbackView.invalidate()
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (hoverVisible) {
                    handler.removeCallbacks(hideHoverRunnable)
                    handler.postDelayed(hideHoverRunnable, prefs.hoverRingHideMs.coerceIn(60, 500).toLong())
                }
            }
        }
        return super.onHoverEvent(event)
    }

    // ---- Touch Dispatch (Delegated to StylusGestureController) ----

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (prefs.stylusPrediction && (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS)) {
            runCatching { motionPredictor?.record(event) }
        }
        return stylusGestureController.onTouchEvent(event)
    }

    private fun screenToWorldX(sx: Float): Float = (sx - multiTouchController.panX) / max(0.2f, multiTouchController.scale)
    private fun screenToWorldY(sy: Float): Float = (sy - multiTouchController.panY) / max(0.2f, multiTouchController.scale)

    private fun handleStylusDown(event: MotionEvent, pointerIndex: Int, isHardwareEraser: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            event.getToolType(pointerIndex) == MotionEvent.TOOL_TYPE_STYLUS
        ) {
            ensureFrontBufferedSurfaceIfSupported()
        }
        // Request unbuffered 120 Hz input dispatch for lowest latency
        runCatching { requestUnbufferedDispatch(event) }
        handler.removeCallbacks(releaseIdleBufferRunnable)
        handler.removeCallbacks(hideHoverRunnable)
        listener?.onCanvasInteractionStarted()

        val sx = event.getX(pointerIndex)
        val sy = event.getY(pointerIndex)
        val wx = screenToWorldX(sx)
        val wy = screenToWorldY(sy)
        val now = SystemClock.uptimeMillis()

        lastRawX = sx
        lastRawY = sy
        lastWorldX = wx
        lastWorldY = wy
        lastSampleTime = now

        val useEraser = isHardwareEraser || prefs.activeTool == ToolType.ERASER
        if (useEraser) {
            isErasing = true
            tempEraserActive = isHardwareEraser && prefs.activeTool != ToolType.ERASER
            if (tempEraserActive) listener?.onVisualToolOverride(ToolType.ERASER)
            hoverVisible = true
            hoverScreenX = sx
            hoverScreenY = sy
            lastEraserX = wx
            lastEraserY = wy
            eraseDirty = false
            pendingEraseSegCount = 0
            pushEraseSegment(wx, wy, wx, wy)
            flushPendingErase(prefs.eraserMode)
            liveFallbackView.invalidate()
            return
        }

        // Start a new Pen or Highlighter stroke
        isDrawing = true
        isErasing = false
        tempEraserActive = false
        hoverVisible = false
        strokeStartTime = now
        strokeDistAccum = 0f
        smoothVelocity = 0f
        smoothX = wx
        smoothY = wy

        val activeTool = if (prefs.activeTool == ToolType.HIGHLIGHTER) ToolType.HIGHLIGHTER else ToolType.PEN
        val colorSlot = prefs.activeColorSlot(activeTool)
        val effZoom = multiTouchController.scale
        val zoomMult = if (prefs.zoomAdaptiveSize) 1f / max(0.25f, effZoom) else 1f
        val sizeScale = density * zoomMult
        val baseSize = if (activeTool == ToolType.HIGHLIGHTER) {
            prefs.highlighterSize.toFloat() * sizeScale
        } else {
            prefs.penSize * sizeScale
        }
        val opacity = if (activeTool == ToolType.HIGHLIGHTER) {
            (prefs.highlighterOpacity / 100f) * colorSlot.alpha
        } else {
            colorSlot.alpha
        }

        val stroke = StrokeBounds.createStroke(
            tool = activeTool,
            style = if (activeTool == ToolType.HIGHLIGHTER) PenStyle.MONOLINE else prefs.penStyle,
            size = baseSize,
            sizeScale = sizeScale,
            colorHex = colorSlot.hex,
            opacity = opacity.coerceIn(0.05f, 1f),
            nibAngleRad = if (activeTool == ToolType.PEN && prefs.penStyle == PenStyle.CALLIGRAPHY) {
                (prefs.calligraphyAngle * PI / 180.0).toFloat()
            } else null,
            grain = if (activeTool == ToolType.PEN && prefs.penStyle == PenStyle.PENCIL) {
                prefs.pencilGrain
            } else null,
        )

        val rawP = event.getPressure(pointerIndex).coerceIn(0f, 1.5f)
        val normP = PenPhysics.normalizeRawPressure(rawP, prefs)
        smoothPressure = normP
        val (tx, ty) = extractTiltDeg(event, pointerIndex)
        val r0 = PenPhysics.computeStrokeRadius(stroke, prefs, normP, 0f, 0f, 0f, tx, ty, 0f)
        stroke.pts.add(StrokePoint(wx, wy, r0))
        StrokeBounds.expandStrokeForPoint(stroke, 0)
        activeStroke = stroke

        // Arm Silent Hold-to-Erase (if enabled)
        if (prefs.holdToEraseEnabled) {
            holdToEraseController.arm(wx, wy, prefs.holdToEraseMs, prefs.holdTremorPx, effZoom)
        }

        // Arm Real-Time Scribble-to-Erase (if enabled & Pen tool & existing ink present)
        scribbleTracker = ScribbleToEraseTracker.start(
            px = wx,
            py = wy,
            t0 = now,
            tool = activeTool,
            style = stroke.style,
            prefs = prefs,
            existingStrokeCount = strokes.size,
        )

        liveFallbackView.invalidate()
    }

    private fun handleStylusMove(event: MotionEvent, pointerIndex: Int) {
        val histSize = event.historySize

        if (isErasing) {
            for (h in 0 until histSize) {
                val hx = screenToWorldX(event.getHistoricalX(pointerIndex, h))
                val hy = screenToWorldY(event.getHistoricalY(pointerIndex, h))
                pushEraseSegment(lastEraserX, lastEraserY, hx, hy)
                lastEraserX = hx
                lastEraserY = hy
            }
            val sx = event.getX(pointerIndex)
            val sy = event.getY(pointerIndex)
            val wx = screenToWorldX(sx)
            val wy = screenToWorldY(sy)
            pushEraseSegment(lastEraserX, lastEraserY, wx, wy)
            lastEraserX = wx
            lastEraserY = wy
            hoverScreenX = sx
            hoverScreenY = sy
            hoverVisible = true
            flushPendingErase(prefs.eraserMode)
            liveFallbackView.invalidate()
            return
        }

        val stroke = activeStroke ?: return
        if (!isDrawing) return

        // Ingest all coalesced high-frequency samples (120–240 Hz S Pen)
        for (h in 0 until histSize) {
            val hsx = event.getHistoricalX(pointerIndex, h)
            val hsy = event.getHistoricalY(pointerIndex, h)
            val hp = event.getHistoricalPressure(pointerIndex, h)
            val ht = event.getHistoricalEventTime(h)
            val (tx, ty) = extractHistoricalTiltDeg(event, pointerIndex, h)
            if (ingestStrokeSample(stroke, hsx, hsy, hp, tx, ty, ht)) {
                return // Real-time Scribble-to-Erase fired mid-stroke!
            }
        }

        val sx = event.getX(pointerIndex)
        val sy = event.getY(pointerIndex)
        val p = event.getPressure(pointerIndex)
        val (tx, ty) = extractTiltDeg(event, pointerIndex)
        if (ingestStrokeSample(stroke, sx, sy, p, tx, ty, event.eventTime)) {
            return
        }

        // Render 1 transient lookahead tip segment via Jetpack MotionEventPredictor on tiny ~96x96 dp layer
        updatePredictionTip(stroke)
        liveFallbackView.invalidate()
    }

    /**
     * Processes one sample into [stroke]. Returns true if real-time Scribble-to-Erase triggered.
     */
    private fun ingestStrokeSample(
        stroke: InkStroke,
        sx: Float,
        sy: Float,
        rawPressure: Float,
        tiltXDeg: Float,
        tiltYDeg: Float,
        sampleTime: Long,
    ): Boolean {
        val rawWx = screenToWorldX(sx)
        val rawWy = screenToWorldY(sy)

        holdToEraseController.onMove(rawWx, rawWy)

        // Smoothing EMA (0–100 -> factor 1.0 down to 0.22)
        val smoothFrac = (prefs.smoothing.coerceIn(0, 100) / 100f)
        val alpha = (1f - smoothFrac * 0.78f).coerceIn(0.22f, 1f)
        smoothX += (rawWx - smoothX) * alpha
        smoothY += (rawWy - smoothY) * alpha

        val prevPt = stroke.pts.last()
        val dx = smoothX - prevPt.x
        val dy = smoothY - prevPt.y
        val dist = hypot(dx, dy)
        val minStep = 0.65f * density / max(0.25f, multiTouchController.scale)
        if (dist < minStep) return false

        val dt = max(1L, sampleTime - lastSampleTime).toFloat()
        val instVel = (dist / density) / dt
        smoothVelocity = smoothVelocity * 0.65f + instVel * 0.35f
        val normP = PenPhysics.normalizeRawPressure(rawPressure.coerceIn(0f, 1.5f), prefs)
        smoothPressure = smoothPressure * 0.55f + normP * 0.45f
        strokeDistAccum += dist
        lastSampleTime = sampleTime
        lastRawX = sx
        lastRawY = sy
        lastWorldX = smoothX
        lastWorldY = smoothY

        val radius = PenPhysics.computeStrokeRadius(
            stroke = stroke,
            prefs = prefs,
            normPressure = smoothPressure,
            velocity = smoothVelocity,
            dx = dx,
            dy = dy,
            tiltXDeg = tiltXDeg,
            tiltYDeg = tiltYDeg,
            distFromStart = strokeDistAccum,
        )
        stroke.pts.add(StrokePoint(smoothX, smoothY, radius))
        StrokeBounds.expandStrokeForPoint(stroke, stroke.pts.lastIndex)

        // Push single segment to Jetpack CanvasFrontBufferedRenderer on API 29+
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                @Suppress("UNCHECKED_CAST")
                (frontBufferedRenderer as? CanvasFrontBufferedRenderer<LiveSegment>)?.renderFrontBufferedLayer(
                    LiveSegment(
                        x0 = prevPt.x, y0 = prevPt.y, r0 = prevPt.r,
                        x1 = smoothX, y1 = smoothY, r1 = radius,
                        stroke = stroke,
                        panX = multiTouchController.panX,
                        panY = multiTouchController.panY,
                        scale = multiTouchController.scale,
                    )
                )
            }
        }

        // Feed Real-Time Scribble-to-Erase tracker
        val tr = scribbleTracker
        if (tr != null) {
            val hit = ScribbleToEraseTracker.feed(
                tr = tr,
                x = smoothX,
                y = smoothY,
                now = sampleTime,
                strokeStartTime = strokeStartTime,
                strokeDistAccum = strokeDistAccum,
                currentPtsCount = stroke.pts.size,
                tiltXDeg = tiltXDeg,
                tiltYDeg = tiltYDeg,
                effZoom = multiTouchController.scale,
                strokeSize = stroke.size,
                prefs = prefs,
                strokes = strokes,
                density = density,
            )
            if (hit != null) {
                executeScribbleErase(hit)
                return true
            }
        }
        return false
    }

    private fun handleStylusUpOrCancel(cancelled: Boolean) {
        holdToEraseController.reset()
        predictionTipView.clearPrediction()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                @Suppress("UNCHECKED_CAST")
                (frontBufferedRenderer as? CanvasFrontBufferedRenderer<LiveSegment>)?.commit()
            }
        }

        if (isErasing) {
            isErasing = false
            if (tempEraserActive) {
                tempEraserActive = false
                listener?.onVisualToolOverride(null)
            }
            if (eraseDirty) {
                eraseDirty = false
                notifyStrokesChanged()
            }
            handler.removeCallbacks(hideHoverRunnable)
            handler.postDelayed(hideHoverRunnable, prefs.hoverRingHideMs.coerceIn(60, 500).toLong())
            scheduleIdleBufferRelease()
            liveFallbackView.invalidate()
            return
        }

        val stroke = activeStroke
        activeStroke = null
        isDrawing = false

        if (stroke == null || cancelled || stroke.pts.isEmpty()) {
            scribbleTracker = null
            liveFallbackView.invalidate()
            scheduleIdleBufferRelease()
            return
        }

        // Final Scribble-to-Erase check on pen-up
        val penUpHit = ScribbleToEraseTracker.tryOnPenUp(
            stroke = stroke,
            tr = scribbleTracker,
            strokeStartTime = strokeStartTime,
            strokeDistAccum = strokeDistAccum,
            effZoom = multiTouchController.scale,
            prefs = prefs,
            strokes = strokes,
            density = density,
        )
        scribbleTracker = null
        if (penUpHit != null) {
            executeScribbleErase(penUpHit)
            scheduleIdleBufferRelease()
            return
        }

        // Apply exit taper & commit directly into sparse tiled renderer
        PenPhysics.applyExitTaper(stroke)
        StrokeBounds.computeStrokeBounds(stroke)
        pushUndoSnapshot()
        strokes.add(stroke)
        tiledRenderer.commitStrokeToTiles(stroke)
        tiledLayerView.invalidate()
        liveFallbackView.invalidate()
        notifyStrokesChanged()
        scheduleIdleBufferRelease()
    }

    private fun triggerSilentHoldToErase() {
        // Cancel current tiny ink dot and switch silently into temporary eraser mode
        activeStroke = null
        isDrawing = false
        scribbleTracker = null
        predictionTipView.clearPrediction()
        isErasing = true
        tempEraserActive = true
        eraseDirty = false
        pendingEraseSegCount = 0
        lastEraserX = lastWorldX
        lastEraserY = lastWorldY
        listener?.onVisualToolOverride(ToolType.ERASER)
        vibrateMs(14L) // Exact 14 ms subtle haptic pulse
        pushEraseSegment(lastWorldX, lastWorldY, lastWorldX, lastWorldY)
        flushPendingErase(prefs.eraserMode)
        liveFallbackView.invalidate()
    }

    private fun executeScribbleErase(hit: ScribbleToEraseTracker.ScribbleHit) {
        activeStroke = null
        isDrawing = false
        scribbleTracker = null
        holdToEraseController.reset()
        predictionTipView.clearPrediction()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                @Suppress("UNCHECKED_CAST")
                (frontBufferedRenderer as? CanvasFrontBufferedRenderer<LiveSegment>)?.commit()
            }
        }
        vibrateMs(16L) // Exact 16 ms confirmation haptic pulse

        pushUndoSnapshot()
        if (prefs.scribbleEraseMode == EraserMode.STROKE) {
            var dMinX = Float.POSITIVE_INFINITY
            var dMinY = Float.POSITIVE_INFINITY
            var dMaxX = Float.NEGATIVE_INFINITY
            var dMaxY = Float.NEGATIVE_INFINITY
            val remaining = ArrayList<InkStroke>(strokes.size)
            for (i in strokes.indices) {
                val st = strokes[i]
                if (i in hit.hitIndices) {
                    if (st.minX < dMinX) dMinX = st.minX
                    if (st.minY < dMinY) dMinY = st.minY
                    if (st.maxX > dMaxX) dMaxX = st.maxX
                    if (st.maxY > dMaxY) dMaxY = st.maxY
                } else {
                    remaining.add(st)
                }
            }
            strokes.clear()
            strokes.addAll(remaining)
            if (dMinX.isFinite()) {
                tiledRenderer.redrawWorldRectClipped(strokes, dMinX - 8f, dMinY - 8f, dMaxX + 8f, dMaxY + 8f)
            }
        } else {
            val segs = FloatArray(hit.legs.size * 4)
            hit.legs.forEachIndexed { idx, l ->
                val o = idx * 4
                segs[o] = l.x0
                segs[o + 1] = l.y0
                segs[o + 2] = l.x1
                segs[o + 3] = l.y1
            }
            val erWorld = (max(14f, prefs.eraserSize * 0.85f) * density) / max(0.25f, multiTouchController.scale)
            val res = ScribbleToEraseTracker.performEraseBatch(strokes, segs, hit.legs.size, EraserMode.PARTIAL, erWorld)
            if (res.modified) {
                strokes.clear()
                strokes.addAll(res.strokes)
                tiledRenderer.redrawWorldRectClipped(strokes, res.dirtyMinX, res.dirtyMinY, res.dirtyMaxX, res.dirtyMaxY)
            }
        }
        tiledLayerView.invalidate()
        liveFallbackView.invalidate()
        notifyStrokesChanged()
    }

    private fun pushEraseSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
        val needed = (pendingEraseSegCount + 1) * 4
        if (needed > pendingEraseSegs.size) {
            pendingEraseSegs = pendingEraseSegs.copyOf(pendingEraseSegs.size * 2)
        }
        val o = pendingEraseSegCount * 4
        pendingEraseSegs[o] = x0
        pendingEraseSegs[o + 1] = y0
        pendingEraseSegs[o + 2] = x1
        pendingEraseSegs[o + 3] = y1
        pendingEraseSegCount++
    }

    private fun flushPendingErase(mode: EraserMode) {
        if (pendingEraseSegCount <= 0) return
        val erWorld = (prefs.eraserSize * 0.5f * density) / max(0.25f, multiTouchController.scale)
        val res = ScribbleToEraseTracker.performEraseBatch(
            strokes = strokes,
            segs = pendingEraseSegs,
            segCount = pendingEraseSegCount,
            mode = mode,
            eraserRadiusWorld = erWorld,
        )
        pendingEraseSegCount = 0
        if (res.modified) {
            if (!eraseDirty) {
                pushUndoSnapshot()
                eraseDirty = true
            }
            strokes.clear()
            strokes.addAll(res.strokes)
            tiledRenderer.redrawWorldRectClipped(strokes, res.dirtyMinX, res.dirtyMinY, res.dirtyMaxX, res.dirtyMaxY)
            tiledLayerView.invalidate()
        }
    }

    private fun updatePredictionTip(stroke: InkStroke) {
        if (!prefs.stylusPrediction || smoothVelocity < 0.18f || stroke.pts.isEmpty()) {
            predictionTipView.clearPrediction()
            return
        }
        val predEvent = runCatching { motionPredictor?.predict() }.getOrNull() ?: run {
            predictionTipView.clearPrediction()
            return
        }
        val lastPt = stroke.pts.last()
        val startSx = lastPt.x * multiTouchController.scale + multiTouchController.panX
        val startSy = lastPt.y * multiTouchController.scale + multiTouchController.panY
        val endSx = predEvent.x
        val endSy = predEvent.y
        val tipDist = hypot(endSx - startSx, endSy - startSy)
        val maxPredPx = 42f * density
        if (tipDist < 1.5f * density || tipDist > maxPredPx) {
            predictionTipView.clearPrediction()
            return
        }
        val argb = StrokeBounds.argbColor(stroke.colorHex, stroke.opacity * 0.88f)
        val screenWidthPx = max(1.2f, lastPt.r * 2f * multiTouchController.scale)
        predictionTipView.showSegment(startSx, startSy, endSx, endSy, screenWidthPx, argb)
    }

    private fun pushUndoSnapshot() {
        undoStack.add(strokes.map { StrokeBounds.copyStroke(it) })
        val maxHist = prefs.maxHistory.coerceIn(10, 200)
        while (undoStack.size > maxHist) {
            undoStack.removeAt(0)
        }
        redoStack.clear()
    }

    private fun notifyStrokesChanged() {
        listener?.onStrokesChanged(
            strokes = getCurrentStrokesSnapshot(),
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            isCanvasExpanded = multiTouchController.isCanvasExpanded || multiTouchController.isCanvasZoomedOrPanned,
        )
    }

    private fun scheduleIdleBufferRelease() {
        handler.removeCallbacks(releaseIdleBufferRunnable)
        handler.postDelayed(releaseIdleBufferRunnable, 4000L)
    }

    private fun extractTiltDeg(event: MotionEvent, pointerIndex: Int): Pair<Float, Float> {
        val tiltRad = event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex)
        val orientRad = event.getAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex)
        return PenPhysics.tiltRadiansToDegreesXY(tiltRad, orientRad)
    }

    private fun extractHistoricalTiltDeg(event: MotionEvent, pointerIndex: Int, historyPos: Int): Pair<Float, Float> {
        val tiltRad = event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, pointerIndex, historyPos)
        val orientRad = event.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, pointerIndex, historyPos)
        return PenPhysics.tiltRadiansToDegreesXY(tiltRad, orientRad)
    }

    private fun vibrateMs(ms: Long) {
        if (!prefs.hapticsEnabled) return
        runCatching {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vib?.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                vib?.vibrate(ms)
            }
        }
    }

    private fun drawPaper(canvas: Canvas, w: Float, h: Float) {
        backgroundImage?.let { bmp ->
            canvas.drawColor(AndroidColor.rgb(18, 18, 22))
            val scale = min(w / bmp.width.coerceAtLeast(1), h / bmp.height.coerceAtLeast(1))
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = (w - dw) * 0.5f
            val top = (h - dh) * 0.5f
            val dst = android.graphics.RectF(left, top, left + dw, top + dh)
            canvas.drawBitmap(bmp, null, dst, null)
            return
        }
        val bgColor = when (paperBackground) {
            PaperBackground.CLEAN_WHITE -> AndroidColor.rgb(252, 252, 253)
            PaperBackground.WARM_PAPER -> AndroidColor.rgb(251, 247, 239)
            PaperBackground.RULED -> AndroidColor.rgb(252, 251, 248)
            PaperBackground.GRID -> AndroidColor.rgb(250, 251, 253)
            PaperBackground.DOT_GRID -> AndroidColor.rgb(250, 250, 252)
            PaperBackground.DARK_STUDIO -> AndroidColor.rgb(16, 17, 22)
        }
        canvas.drawColor(bgColor)
        val step = 28f * density * multiTouchController.scale
        if (step < 8f) return
        val ox = ((multiTouchController.panX % step) + step) % step
        val oy = ((multiTouchController.panY % step) + step) % step
        when (paperBackground) {
            PaperBackground.RULED -> {
                paperLinePaint.color = AndroidColor.argb(46, 59, 130, 246)
                var y = oy
                while (y < h) {
                    canvas.drawLine(0f, y, w, y, paperLinePaint)
                    y += step
                }
            }
            PaperBackground.GRID -> {
                paperLinePaint.color = AndroidColor.argb(36, 100, 116, 139)
                var x = ox
                while (x < w) {
                    canvas.drawLine(x, 0f, x, h, paperLinePaint)
                    x += step
                }
                var y = oy
                while (y < h) {
                    canvas.drawLine(0f, y, w, y, paperLinePaint)
                    y += step
                }
            }
            PaperBackground.DOT_GRID -> {
                paperDotPaint.color = AndroidColor.argb(85, 100, 116, 139)
                val r = 1.25f * density
                var y = oy
                while (y < h) {
                    var x = ox
                    while (x < w) {
                        canvas.drawCircle(x, y, r, paperDotPaint)
                        x += step
                    }
                    y += step
                }
            }
            else -> Unit
        }
    }

    // ---- Inner Layer 1: Background + Sparse Tiled Ink View ----
    private inner class TiledInkLayerView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            if (drawPaperBackground) {
                drawPaper(canvas, width.toFloat(), height.toFloat())
            }
            val complete = tiledRenderer.drawVisibleTiles(
                canvas = canvas,
                strokes = strokes,
                viewWidth = width.toFloat(),
                viewHeight = height.toFloat(),
                panX = multiTouchController.panX,
                panY = multiTouchController.panY,
                scale = multiTouchController.scale,
                maxDpr = prefs.maxDpr,
            )
            if (!complete) {
                // Schedule next incremental tile hydration batch (max 6/frame)
                postInvalidateOnAnimation()
            }
        }
    }

    // ---- Inner Layer 2: Live Stroke Fallback + Hover Eraser Ring ----
    private inner class LiveOverlayLayerView(context: Context) : View(context) {
        override fun onDraw(canvas: Canvas) {
            val st = activeStroke
            if (st != null && st.pts.isNotEmpty() && frontBufferedRenderer == null) {
                canvas.save()
                canvas.translate(multiTouchController.panX, multiTouchController.panY)
                canvas.scale(multiTouchController.scale, multiTouchController.scale)
                CapsuleGeometry.renderStroke(
                    canvas = canvas,
                    stroke = st,
                    offsetX = 0f,
                    offsetY = 0f,
                    fillPaint = fillPaint,
                    strokePaint = strokePaint,
                    pathScratch = pathScratch,
                    matrixScratch = matrixScratch,
                )
                canvas.restore()
            }
            if (hoverVisible && prefs.enabled) {
                val r = (prefs.eraserSize * 0.5f * density).coerceAtLeast(3f * density)
                canvas.drawCircle(hoverScreenX, hoverScreenY, r, hoverFillPaint)
                canvas.drawCircle(hoverScreenX, hoverScreenY, r, hoverStrokePaint)
            }
        }
    }

    // ---- Inner Layer 3: Dedicated ~96x96 dp Floating Prediction Tip Layer ----
    private class PredictionTipLayerView(context: Context, density: Float) : View(context) {
        val layerPx: Int = (96f * density).roundToInt()
        private var hasSegment = false
        private var lx0 = 0f
        private var ly0 = 0f
        private var lx1 = 0f
        private var ly1 = 0f
        private val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }

        fun showSegment(x0: Float, y0: Float, x1: Float, y1: Float, strokeWidthPx: Float, colorArgb: Int) {
            val half = layerPx * 0.5f
            val cx = (x0 + x1) * 0.5f
            val cy = (y0 + y1) * 0.5f
            translationX = cx - half
            translationY = cy - half
            lx0 = x0 - translationX
            ly0 = y0 - translationY
            lx1 = x1 - translationX
            ly1 = y1 - translationY
            tipPaint.strokeWidth = strokeWidthPx
            tipPaint.color = colorArgb
            hasSegment = true
            if (visibility != View.VISIBLE) visibility = View.VISIBLE
            invalidate()
        }

        fun clearPrediction() {
            if (!hasSegment && visibility != View.VISIBLE) return
            hasSegment = false
            visibility = View.GONE
        }

        override fun onDraw(canvas: Canvas) {
            if (!hasSegment) return
            canvas.drawLine(lx0, ly0, lx1, ly1, tipPaint)
        }
    }
}
