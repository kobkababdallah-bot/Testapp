package com.example.inkflow.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.inkflow.input.AccessibilityPassthroughService
import com.example.inkflow.model.COLOR_SLOT_COUNT
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PaperBackground
import com.example.inkflow.model.PopoverKind
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarItemId
import com.example.inkflow.model.WorkspaceMode
import com.example.inkflow.overlay.InkFlowSessionController
import com.example.inkflow.persistence.InkScreenshotExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class InkUiState(
    val prefs: InkFlowPrefs = InkFlowPrefs(),
    val workspaceMode: WorkspaceMode = WorkspaceMode.CANVAS,
    val showOverlayHubSheet: Boolean = false,
    val overlayRunning: Boolean = false,
    val accessibilityConnected: Boolean = false,
    val foregroundPackage: String = "default_canvas",
    val exportStatusMessage: String? = null,
    val currentUrl: String = "https://en.wikipedia.org/wiki/Fountain_pen",
    val urlBarText: String = "https://en.wikipedia.org/wiki/Fountain_pen",
    val pageLoading: Boolean = false,
    val pageProgress: Int = 0,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val fullScreen: Boolean = false,
    val activePopover: PopoverKind? = null,
    val visualToolOverride: ToolType? = null,
    val arrangeMode: Boolean = false,
    val radialOpen: Boolean = false,
    val radialPinned: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val strokeCount: Int = 0,
    val isCanvasExpanded: Boolean = false,
    val canvasScale: Float = 1.0f,
    val importedImage: Bitmap? = null,
    val loadedStrokesVersion: Int = 0,
    val loadedStrokes: List<InkStroke> = emptyList(),
)

class InkFlowViewModel(application: Application) : AndroidViewModel(application) {

    private val _uiState = MutableStateFlow(InkUiState())
    val uiState: StateFlow<InkUiState> = _uiState.asStateFlow()

    private var currentPageKey: String = "canvas:ruled"
    private var latestStrokes: List<InkStroke> = emptyList()
    private var autoCollapseJob: Job? = null

    init {
        InkFlowSessionController.ensureInitialized(application)

        viewModelScope.launch {
            InkFlowSessionController.prefs.collect { prefs ->
                _uiState.update { it.copy(prefs = prefs) }
            }
        }
        viewModelScope.launch {
            InkFlowSessionController.overlayRunning.collect { running ->
                _uiState.update { it.copy(overlayRunning = running) }
            }
        }
        viewModelScope.launch {
            AccessibilityPassthroughService.isConnected.collect { connected ->
                _uiState.update { it.copy(accessibilityConnected = connected) }
            }
        }
        viewModelScope.launch {
            AccessibilityPassthroughService.foregroundPackage.collect { pkg ->
                _uiState.update { it.copy(foregroundPackage = pkg) }
            }
        }
        viewModelScope.launch {
            InkFlowSessionController.lastExportMessage.collect { msg ->
                if (msg != null) {
                    _uiState.update { it.copy(exportStatusMessage = msg) }
                }
            }
        }

        viewModelScope.launch {
            delay(80L)
            val loadedPrefs = InkFlowSessionController.prefs.value
            currentPageKey = computePageKey(WorkspaceMode.CANVAS, loadedPrefs.paperBackground, _uiState.value.currentUrl)
            loadStrokesForCurrentPage()
            resetAutoCollapseTimer()
        }
    }

    private fun computePageKey(mode: WorkspaceMode, paper: PaperBackground, url: String): String {
        return if (mode == WorkspaceMode.CANVAS) {
            "canvas:${paper.id}"
        } else {
            val clean = url.substringBefore('#').trim()
            "web:$clean"
        }
    }

    private fun loadStrokesForCurrentPage() {
        val key = currentPageKey
        viewModelScope.launch {
            val loaded = InkFlowSessionController.loadStrokesForContext(key)
            latestStrokes = loaded
            _uiState.update {
                it.copy(
                    loadedStrokes = loaded,
                    loadedStrokesVersion = it.loadedStrokesVersion + 1,
                    strokeCount = loaded.size,
                    canUndo = false,
                    canRedo = false,
                    isCanvasExpanded = false,
                    canvasScale = 1.0f,
                )
            }
        }
    }

    fun updatePrefs(transform: (InkFlowPrefs) -> InkFlowPrefs) {
        InkFlowSessionController.updatePrefs(transform)
        resetAutoCollapseTimer()
    }

    fun setOverlayHubVisible(visible: Boolean) {
        _uiState.update { it.copy(showOverlayHubSheet = visible, activePopover = null) }
    }

    fun clearExportMessage() {
        _uiState.update { it.copy(exportStatusMessage = null) }
        InkFlowSessionController.setExportMessage(null)
    }

    fun exportCanvasPng(bitmap: Bitmap?) {
        if (bitmap == null) return
        viewModelScope.launch {
            val res = InkScreenshotExporter.saveCompositedPng(getApplication(), bitmap, null)
            bitmap.recycle()
            val msg = if (res.success) "Saved ${res.displayName} to Pictures/InkFlow" else (res.errorMessage ?: "Export failed")
            _uiState.update { it.copy(exportStatusMessage = msg) }
        }
    }

    fun onStrokesChanged(strokes: List<InkStroke>, canUndo: Boolean, canRedo: Boolean, isCanvasExpanded: Boolean) {
        latestStrokes = strokes
        _uiState.update {
            it.copy(
                strokeCount = strokes.size,
                canUndo = canUndo,
                canRedo = canRedo,
                isCanvasExpanded = isCanvasExpanded,
            )
        }
        InkFlowSessionController.scheduleSaveStrokes(currentPageKey, strokes)
    }

    fun onTransformChanged(scale: Float) {
        _uiState.update { it.copy(canvasScale = scale) }
    }

    fun flushSaves() {
        InkFlowSessionController.flushStrokesNow(currentPageKey, latestStrokes)
    }

    // ---- Workspace & Browser ----

    fun setWorkspaceMode(mode: WorkspaceMode) {
        if (_uiState.value.workspaceMode == mode) return
        flushSaves()
        _uiState.update { it.copy(workspaceMode = mode, activePopover = null) }
        currentPageKey = computePageKey(mode, _uiState.value.prefs.paperBackground, _uiState.value.currentUrl)
        loadStrokesForCurrentPage()
    }

    fun setPaperBackground(bg: PaperBackground) {
        flushSaves()
        updatePrefs { it.copy(paperBackground = bg) }
        if (_uiState.value.workspaceMode == WorkspaceMode.CANVAS) {
            currentPageKey = computePageKey(WorkspaceMode.CANVAS, bg, _uiState.value.currentUrl)
            loadStrokesForCurrentPage()
        }
    }

    fun setUrlBarText(text: String) {
        _uiState.update { it.copy(urlBarText = text) }
    }

    fun navigateToInputUrl(raw: String): String {
        val trimmed = raw.trim()
        val resolved = when {
            trimmed.isEmpty() -> _uiState.value.currentUrl
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            trimmed.contains('.') && !trimmed.contains(' ') -> "https://$trimmed"
            else -> "https://duckduckgo.com/?q=${Uri.encode(trimmed)}"
        }
        _uiState.update { it.copy(currentUrl = resolved, urlBarText = resolved) }
        return resolved
    }

    fun onWebPageCommitted(url: String, canGoBack: Boolean, canGoForward: Boolean) {
        val normalizedKey = computePageKey(WorkspaceMode.WEB, _uiState.value.prefs.paperBackground, url)
        _uiState.update {
            it.copy(
                currentUrl = url,
                urlBarText = url,
                canGoBack = canGoBack,
                canGoForward = canGoForward,
            )
        }
        if (_uiState.value.workspaceMode == WorkspaceMode.WEB && normalizedKey != currentPageKey) {
            flushSaves()
            currentPageKey = normalizedKey
            loadStrokesForCurrentPage()
        }
    }

    fun onWebProgress(progress: Int, loading: Boolean) {
        _uiState.update { it.copy(pageProgress = progress, pageLoading = loading) }
    }

    fun toggleFullScreen() {
        _uiState.update { it.copy(fullScreen = !it.fullScreen) }
    }

    fun importPhotoFromUri(uri: Uri) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                runCatching {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                }.getOrNull()
            }
            if (bmp != null) {
                _uiState.update { it.copy(importedImage = bmp, workspaceMode = WorkspaceMode.CANVAS) }
            }
        }
    }

    fun clearImportedPhoto() {
        _uiState.update { it.copy(importedImage = null) }
    }

    // ---- Tools, Colors, Popovers & Auto-Collapse ----

    fun selectTool(tool: ToolType) {
        InkFlowSessionController.selectTool(tool)
        resetAutoCollapseTimer()
    }

    fun onQuickColorTap(index: Int) {
        val idx = index.coerceIn(0, COLOR_SLOT_COUNT - 1)
        val p = _uiState.value.prefs
        val wasEraser = p.activeTool == ToolType.ERASER
        val writingTool = p.activeWritingTool()
        val currentIdx = p.activeColorIdx(writingTool)
        if (!wasEraser && currentIdx == idx) {
            togglePopover(PopoverKind.COLOR)
        } else {
            updatePrefs { cur ->
                val base = if (wasEraser) cur.copy(activeTool = writingTool) else cur
                if (writingTool == ToolType.HIGHLIGHTER) {
                    base.copy(highlighterColorIndex = idx)
                } else {
                    base.copy(penColorIndex = idx)
                }
            }
        }
    }

    fun updateActiveColorSlot(hex: String, alpha: Float) {
        InkFlowSessionController.updateActiveColorSlot(hex, alpha)
    }

    fun togglePopover(kind: PopoverKind) {
        _uiState.update { st ->
            val next = if (st.activePopover == kind) null else kind
            st.copy(activePopover = next)
        }
        if (_uiState.value.activePopover != null) {
            cancelAutoCollapseTimer()
        } else {
            resetAutoCollapseTimer()
        }
    }

    fun closePopover() {
        if (_uiState.value.activePopover != null) {
            _uiState.update { it.copy(activePopover = null) }
            resetAutoCollapseTimer()
        }
    }

    fun setVisualToolOverride(tool: ToolType?) {
        _uiState.update { it.copy(visualToolOverride = tool) }
    }

    fun onCanvasInteractionStarted() {
        _uiState.update { st ->
            st.copy(
                activePopover = null,
                arrangeMode = false,
                radialOpen = if (st.radialPinned) st.radialOpen else false,
            )
        }
    }

    fun togglePower() {
        InkFlowSessionController.togglePower()
        if (!_uiState.value.prefs.enabled) {
            _uiState.update { it.copy(activePopover = null, radialOpen = false, radialPinned = false) }
        }
    }

    fun collapseAllNow() {
        cancelAutoCollapseTimer()
        _uiState.update { it.copy(activePopover = null, arrangeMode = false) }
        updatePrefs { it.copy(allCollapsed = true) }
    }

    fun expandFromEdgeTab() {
        _uiState.update { it.copy(activePopover = null, radialOpen = false, radialPinned = false) }
        updatePrefs { it.copy(allCollapsed = false) }
        resetAutoCollapseTimer()
    }

    fun toggleRadialMenu(pinned: Boolean) {
        _uiState.update { st ->
            if (st.radialOpen && st.radialPinned && pinned) {
                st.copy(radialOpen = false, radialPinned = false, activePopover = null)
            } else {
                st.copy(radialOpen = true, radialPinned = pinned)
            }
        }
    }

    fun hoverRadialMenu(open: Boolean) {
        _uiState.update { st ->
            if (st.radialPinned) st else st.copy(radialOpen = open)
        }
    }

    fun setArrangeMode(active: Boolean) {
        _uiState.update { st ->
            st.copy(
                arrangeMode = active,
                activePopover = if (active) null else st.activePopover,
            )
        }
        if (active) {
            cancelAutoCollapseTimer()
            if (_uiState.value.prefs.allCollapsed) updatePrefs { it.copy(allCollapsed = false) }
        } else {
            resetAutoCollapseTimer()
        }
    }

    fun moveToolbarItem(item: ToolbarItemId, direction: Int) {
        val p = _uiState.value.prefs
        val combined = p.upperOrder + p.lowerOrder
        val idx = combined.indexOf(item)
        if (idx >= 0) {
            val target = (idx + direction).coerceIn(0, combined.lastIndex)
            InkFlowSessionController.reorderToolbarItem(item, target)
        }
    }

    fun dragReorderToolbarItem(item: ToolbarItemId, targetIdx: Int, inUpper: Boolean?) {
        InkFlowSessionController.reorderToolbarItem(item, targetIdx, inUpper)
    }

    fun reorderRadialItem(from: Int, to: Int) {
        InkFlowSessionController.reorderRadialItem(from, to)
    }

    fun resetToolbarOrder() {
        InkFlowSessionController.resetToolbarOrder()
    }

    fun resetAllSettingsToDefaults() {
        InkFlowSessionController.resetAllSettingsToDefaults()
    }

    fun onToolbarActivity() {
        resetAutoCollapseTimer()
    }

    private fun cancelAutoCollapseTimer() {
        autoCollapseJob?.cancel()
        autoCollapseJob = null
    }

    fun resetAutoCollapseTimer() {
        cancelAutoCollapseTimer()
        val st = _uiState.value
        val p = st.prefs
        if (!p.autoCollapseEnabled || p.allCollapsed || st.activePopover != null || st.arrangeMode) return
        autoCollapseJob = viewModelScope.launch {
            delay(p.autoCollapseMs.coerceIn(250, 60000).toLong())
            val latest = _uiState.value
            if (latest.prefs.autoCollapseEnabled && !latest.prefs.allCollapsed && latest.activePopover == null && !latest.arrangeMode) {
                collapseAllNow()
            }
        }
    }
}
