package com.example.inkflow.overlay

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.example.inkflow.engine.FrontBufferInkView
import com.example.inkflow.input.AccessibilityPassthroughService
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PopoverKind
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarItemId
import com.example.inkflow.persistence.InkScreenshotExporter
import com.example.inkflow.ui.InkUiState
import com.example.inkflow.ui.components.CollapsePopoverContent
import com.example.inkflow.ui.components.ColorPopoverContent
import com.example.inkflow.ui.components.EraserPopoverContent
import com.example.inkflow.ui.components.HighlighterPopoverContent
import com.example.inkflow.ui.components.InkFlowFloatingOverlay
import com.example.inkflow.ui.components.PenPopoverContent
import com.example.inkflow.ui.components.SettingsPopoverContent
import com.example.ui.theme.InkFlowTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Manages the System-Wide InkFlow Overlay Windows:
 * - Uses `TYPE_ACCESSIBILITY_OVERLAY` when AccessibilityPassthroughService is active (stays visible
 *   over fullscreen video, PiP, split-screen, and protected chrome), falling back gracefully to
 *   `TYPE_APPLICATION_OVERLAY` via SYSTEM_ALERT_WINDOW.
 * - Window 1: Full-screen [FrontBufferInkView] canvas. Toggles `FLAG_NOT_TOUCHABLE` for both
 *   Native Passthrough Pause Mode and sub-200 ms forwarded Accessibility gesture pulses.
 * - Window 2: Compose-hosted Floating Pill Toolbar, Collapsed Edge Tab, Radial Quick Menu, and
 *   Popovers, calling `View.setSystemGestureExclusionRects()` and clamping strictly inside
 *   display cutout / system bar / IME safe area insets.
 */
class OverlayWindowManager(
    private val serviceContext: Context,
) : LifecycleOwner, ViewModelStoreOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val store = ViewModelStore()
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var windowManager: WindowManager? = null
    private var inkView: FrontBufferInkView? = null
    private var inkParams: WindowManager.LayoutParams? = null
    private var toolbarComposeView: ComposeView? = null
    private var toolbarParams: WindowManager.LayoutParams? = null

    private var currentContextKey: String = "app:default"
    private var passthroughPulseEndRunnable: Runnable? = null
    private var autoCollapseJob: Job? = null
    private var attached = false

    private val overlayUiState = MutableStateFlow(InkUiState())

    fun attach() {
        if (attached) return
        attached = true
        InkFlowSessionController.ensureInitialized(serviceContext)

        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED

        // Prefer AccessibilityService WindowManager for TYPE_ACCESSIBILITY_OVERLAY when active
        val accService = AccessibilityPassthroughService.currentInstance()
        val hostContext: Context = accService ?: serviceContext
        val wm = hostContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        windowManager = wm

        val overlayWindowType = when {
            accService != null -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else -> @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        }

        // ---- Window 1: Full-screen Low-Latency Hardware Ink Surface ----
        val canvasView = FrontBufferInkView(hostContext, isSystemOverlay = true).apply {
            updatePrefs(InkFlowSessionController.prefs.value)
            listener = object : FrontBufferInkView.Listener {
                override fun onStrokesChanged(
                    strokes: List<InkStroke>,
                    canUndo: Boolean,
                    canRedo: Boolean,
                    isCanvasExpanded: Boolean,
                ) {
                    overlayUiState.update {
                        it.copy(
                            strokeCount = strokes.size,
                            canUndo = canUndo,
                            canRedo = canRedo,
                            isCanvasExpanded = isCanvasExpanded,
                        )
                    }
                    InkFlowSessionController.scheduleSaveStrokes(currentContextKey, strokes)
                }

                override fun onVisualToolOverride(tool: ToolType?) {
                    overlayUiState.update { it.copy(visualToolOverride = tool) }
                }

                override fun onCanvasInteractionStarted() {
                    overlayUiState.update {
                        it.copy(
                            activePopover = null,
                            arrangeMode = false,
                            radialOpen = if (it.radialPinned) it.radialOpen else false,
                        )
                    }
                    syncToolbarWindowSize()
                }

                override fun onTransformChanged(scale: Float) {
                    overlayUiState.update { it.copy(canvasScale = scale) }
                }

                override fun onTogglePowerShortcut() {
                    InkFlowSessionController.togglePower()
                }

                override fun onRequestPassthroughPulse(durationMs: Long, action: () -> Unit) {
                    runPassthroughPulse(durationMs, action)
                }
            }
        }
        inkView = canvasView

        val baseInkFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        val cParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType,
            if (InkFlowSessionController.prefs.value.enabled) baseInkFlags
            else baseInkFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        inkParams = cParams
        wm.addView(canvasView, cParams)

        // ---- Window 2: Compose Floating Pill Toolbar, Radial Edge Menu & Popovers ----
        val composeView = ComposeView(hostContext).apply {
            setViewTreeLifecycleOwner(this@OverlayWindowManager)
            setViewTreeViewModelStoreOwner(this@OverlayWindowManager)
            setViewTreeSavedStateRegistryOwner(this@OverlayWindowManager)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            setContent {
                val state by overlayUiState.collectAsState()
                InkFlowTheme(darkTheme = true) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        InkFlowFloatingOverlay(
                            state = state,
                            onSelectTool = { tool ->
                                InkFlowSessionController.selectTool(tool)
                                resetAutoCollapseTimer()
                            },
                            onTogglePopover = { kind -> togglePopover(kind) },
                            onQuickColorTap = { idx -> handleQuickColorTap(idx) },
                            onUndo = { inkView?.undo() },
                            onRedo = { inkView?.redo() },
                            onClearAll = { inkView?.clearAll() },
                            onTogglePower = { InkFlowSessionController.togglePower() },
                            onCollapseAllNow = { collapseAllNow() },
                            onExpandFromEdge = { expandFromEdge() },
                            onToggleLowerCollapse = {
                                InkFlowSessionController.updatePrefs { it.copy(lowerCollapsed = !it.lowerCollapsed) }
                            },
                            onToggleRadial = {
                                overlayUiState.update { st ->
                                    if (st.radialOpen && st.radialPinned) {
                                        st.copy(radialOpen = false, radialPinned = false, activePopover = null)
                                    } else {
                                        st.copy(radialOpen = true, radialPinned = true)
                                    }
                                }
                                syncToolbarWindowSize()
                            },
                            onHoverRadial = { open ->
                                overlayUiState.update { st ->
                                    if (st.radialPinned) st else st.copy(radialOpen = open)
                                }
                                syncToolbarWindowSize()
                            },
                            onUpdateToolbarRatio = { xr, yr ->
                                InkFlowSessionController.updatePrefs { it.copy(toolbarXRatio = xr, toolbarYRatio = yr) }
                            },
                            onMoveArrangeItem = { item, dir ->
                                val p = overlayUiState.value.prefs
                                val combined = p.upperOrder + p.lowerOrder
                                val curIdx = combined.indexOf(item)
                                if (curIdx >= 0) {
                                    InkFlowSessionController.reorderToolbarItem(item, (curIdx + dir).coerceIn(0, combined.lastIndex))
                                }
                            },
                            onDragReorderItem = { item, targetIdx, inUpper ->
                                InkFlowSessionController.reorderToolbarItem(item, targetIdx, inUpper)
                            },
                            onReorderRadial = { from, to ->
                                InkFlowSessionController.reorderRadialItem(from, to)
                            },
                            onFinishArrange = {
                                overlayUiState.update { it.copy(arrangeMode = false) }
                                resetAutoCollapseTimer()
                            },
                            onToolbarActivity = { resetAutoCollapseTimer() },
                            onExclusionRectsChanged = { rects ->
                                applyGestureExclusionRects(this@apply, rects)
                            },
                            popoverContent = { kind ->
                                when (kind) {
                                    PopoverKind.PEN -> PenPopoverContent(
                                        prefs = state.prefs,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                    )
                                    PopoverKind.HIGHLIGHTER -> HighlighterPopoverContent(
                                        prefs = state.prefs,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                    )
                                    PopoverKind.ERASER -> EraserPopoverContent(
                                        prefs = state.prefs,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                        onClearAll = { inkView?.clearAll() },
                                    )
                                    PopoverKind.COLOR -> ColorPopoverContent(
                                        prefs = state.prefs,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                        onUpdateActiveColor = { hex, alpha ->
                                            InkFlowSessionController.updateActiveColorSlot(hex, alpha)
                                        },
                                    )
                                    PopoverKind.COLLAPSE -> CollapsePopoverContent(
                                        prefs = state.prefs,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                        onCollapseNow = { collapseAllNow() },
                                    )
                                    PopoverKind.SETTINGS -> SettingsPopoverContent(
                                        prefs = state.prefs,
                                        arrangeMode = state.arrangeMode,
                                        onUpdatePrefs = { InkFlowSessionController.updatePrefs(it) },
                                        onToggleArrangeMode = {
                                            overlayUiState.update { it.copy(arrangeMode = !it.arrangeMode, activePopover = null) }
                                            syncToolbarWindowSize()
                                        },
                                        onResetOrder = { InkFlowSessionController.resetToolbarOrder() },
                                        onResetCanvasView = { inkView?.resetCanvasView() },
                                        onResetAllSettings = { InkFlowSessionController.resetAllSettingsToDefaults() },
                                        onSaveScreenshot = { exportOverlayScreenshot() },
                                        onClearAll = { inkView?.clearAll() },
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
        toolbarComposeView = composeView

        val tbParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        toolbarParams = tbParams
        wm.addView(composeView, tbParams)

        lifecycleRegistry.currentState = Lifecycle.State.STARTED
        lifecycleRegistry.currentState = Lifecycle.State.RESUMED

        // Observe live prefs & foreground app changes
        scope.launch {
            InkFlowSessionController.prefs.collect { prefs ->
                overlayUiState.update { it.copy(prefs = prefs) }
                inkView?.updatePrefs(prefs)
                updateInkWindowTouchable(prefs.enabled)
                syncToolbarWindowSize()
            }
        }
        scope.launch {
            AccessibilityPassthroughService.foregroundPackage.collect { pkg ->
                val nextKey = "app:$pkg"
                if (nextKey != currentContextKey) {
                    val existing = inkView?.getCurrentStrokesSnapshot().orEmpty()
                    InkFlowSessionController.flushStrokesNow(currentContextKey, existing)
                    currentContextKey = nextKey
                    val loaded = InkFlowSessionController.loadStrokesForContext(nextKey)
                    inkView?.setLoadedStrokes(loaded)
                }
            }
        }

        // Load initial strokes for current foreground app
        scope.launch {
            currentContextKey = "app:${AccessibilityPassthroughService.foregroundPackage.value}"
            val loaded = InkFlowSessionController.loadStrokesForContext(currentContextKey)
            inkView?.setLoadedStrokes(loaded)
        }
        resetAutoCollapseTimer()
    }

    fun exportOverlayScreenshot() {
        val iv = inkView ?: return
        val inkBitmap = iv.renderVisibleInkToBitmap() ?: return
        val acc = AccessibilityPassthroughService.currentInstance()

        // Temporarily hide floating toolbar so screenshot captures clean ink + underlying screen
        toolbarComposeView?.visibility = View.INVISIBLE
        mainHandler.postDelayed({
            if (acc != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                acc.captureScreenBitmap { bgBmp ->
                    mainHandler.post { toolbarComposeView?.visibility = View.VISIBLE }
                    scope.launch {
                        val res = InkScreenshotExporter.saveCompositedPng(serviceContext, inkBitmap, bgBmp)
                        bgBmp?.recycle()
                        inkBitmap.recycle()
                        val msg = if (res.success) "Saved ${res.displayName} to Pictures/InkFlow" else (res.errorMessage ?: "Export failed")
                        InkFlowSessionController.setExportMessage(msg)
                        Toast.makeText(serviceContext, msg, Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                toolbarComposeView?.visibility = View.VISIBLE
                scope.launch {
                    val res = InkScreenshotExporter.saveCompositedPng(serviceContext, inkBitmap, null)
                    inkBitmap.recycle()
                    val msg = if (res.success) "Saved ${res.displayName} to Pictures/InkFlow" else (res.errorMessage ?: "Export failed")
                    InkFlowSessionController.setExportMessage(msg)
                    Toast.makeText(serviceContext, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }, 60L)
    }

    fun detach() {
        if (!attached) return
        attached = false
        autoCollapseJob?.cancel()
        passthroughPulseEndRunnable?.let { mainHandler.removeCallbacks(it) }
        val snapshot = inkView?.getCurrentStrokesSnapshot().orEmpty()
        InkFlowSessionController.flushStrokesNow(currentContextKey, snapshot)

        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        toolbarComposeView?.let { v -> runCatching { windowManager?.removeView(v) } }
        inkView?.let { v -> runCatching { windowManager?.removeView(v) } }
        toolbarComposeView = null
        inkView = null
        windowManager = null
        store.clear()
        scope.cancel()
    }

    private fun updateInkWindowTouchable(enabled: Boolean) {
        val wm = windowManager ?: return
        val iv = inkView ?: return
        val params = inkParams ?: return
        val base = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val desired = if (enabled) base else (base or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        if (params.flags != desired) {
            params.flags = desired
            runCatching { wm.updateViewLayout(iv, params) }
        }
    }

    /**
     * Temporarily sets FLAG_NOT_TOUCHABLE on the ink surface while an AccessibilityService
     * finger gesture is injected so the gesture hits the underlying app without looping back.
     */
    private fun runPassthroughPulse(durationMs: Long, dispatchAction: () -> Unit) {
        val wm = windowManager ?: return
        val iv = inkView ?: return
        val params = inkParams ?: return
        passthroughPulseEndRunnable?.let { mainHandler.removeCallbacks(it) }

        val origFlags = params.flags
        params.flags = origFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        runCatching { wm.updateViewLayout(iv, params) }

        dispatchAction()

        val restore = Runnable {
            if (!attached) return@Runnable
            updateInkWindowTouchable(InkFlowSessionController.prefs.value.enabled)
        }
        passthroughPulseEndRunnable = restore
        mainHandler.postDelayed(restore, durationMs.coerceIn(45L, 900L))
    }

    /**
     * Keeps Window 2 focusable only while text inputs inside Color/Collapse popovers are open,
     * and non-focusable otherwise so underlying apps keep keyboard/back-button focus cleanly.
     */
    private fun syncToolbarWindowSize() {
        val wm = windowManager ?: return
        val tv = toolbarComposeView ?: return
        val params = toolbarParams ?: return
        val st = overlayUiState.value
        val needsImeFocus = st.activePopover == PopoverKind.COLOR || st.activePopover == PopoverKind.COLLAPSE
        val desiredFlags = if (needsImeFocus) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        if (params.flags != desiredFlags) {
            params.flags = desiredFlags
            runCatching { wm.updateViewLayout(tv, params) }
        }
    }

    private fun applyGestureExclusionRects(view: View, rects: List<Rect>) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                // Android enforces max 200dp vertical exclusion per edge; clamp safely
                view.systemGestureExclusionRects = rects.take(4)
            }
        }
    }

    private fun togglePopover(kind: PopoverKind) {
        overlayUiState.update { st ->
            st.copy(activePopover = if (st.activePopover == kind) null else kind)
        }
        syncToolbarWindowSize()
        if (overlayUiState.value.activePopover != null) {
            autoCollapseJob?.cancel()
        } else {
            resetAutoCollapseTimer()
        }
    }

    private fun handleQuickColorTap(index: Int) {
        val p = overlayUiState.value.prefs
        val wasEraser = p.activeTool == ToolType.ERASER
        val writingTool = p.activeWritingTool()
        val currentIdx = p.activeColorIdx(writingTool)
        if (!wasEraser && currentIdx == index) {
            togglePopover(PopoverKind.COLOR)
        } else {
            InkFlowSessionController.updatePrefs { cur ->
                val base = if (wasEraser) cur.copy(activeTool = writingTool) else cur
                if (writingTool == ToolType.HIGHLIGHTER) base.copy(highlighterColorIndex = index)
                else base.copy(penColorIndex = index)
            }
        }
        resetAutoCollapseTimer()
    }

    private fun collapseAllNow() {
        autoCollapseJob?.cancel()
        overlayUiState.update { it.copy(activePopover = null, arrangeMode = false) }
        InkFlowSessionController.updatePrefs { it.copy(allCollapsed = true) }
        syncToolbarWindowSize()
    }

    private fun expandFromEdge() {
        overlayUiState.update { it.copy(activePopover = null, radialOpen = false, radialPinned = false) }
        InkFlowSessionController.updatePrefs { it.copy(allCollapsed = false) }
        syncToolbarWindowSize()
        resetAutoCollapseTimer()
    }

    private fun resetAutoCollapseTimer() {
        autoCollapseJob?.cancel()
        val st = overlayUiState.value
        val p = st.prefs
        if (!p.autoCollapseEnabled || p.allCollapsed || st.activePopover != null || st.arrangeMode) return
        autoCollapseJob = scope.launch {
            delay(p.autoCollapseMs.coerceIn(250, 60000).toLong())
            val latest = overlayUiState.value
            if (latest.prefs.autoCollapseEnabled && !latest.prefs.allCollapsed && latest.activePopover == null && !latest.arrangeMode) {
                collapseAllNow()
            }
        }
    }
}
