package com.example.inkflow.overlay

import android.content.Context
import com.example.inkflow.model.COLOR_SLOT_COUNT
import com.example.inkflow.model.ColorSlot
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.RadialItemId
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarItemId
import com.example.inkflow.persistence.PreferencesDataStore
import com.example.inkflow.persistence.StrokeBinaryStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Process-wide singleton coordinator bridging PreferencesDataStore, StrokeBinaryStore,
 * InkFlowOverlayService, AccessibilityPassthroughService, InkFlowTileService, and MainActivity.
 */
object InkFlowSessionController {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @Volatile
    private var initialized = false
    private lateinit var prefsStore: PreferencesDataStore
    private lateinit var binaryStore: StrokeBinaryStore

    private val _prefs = MutableStateFlow(InkFlowPrefs())
    val prefs: StateFlow<InkFlowPrefs> = _prefs.asStateFlow()

    private val _overlayRunning = MutableStateFlow(false)
    val overlayRunning: StateFlow<Boolean> = _overlayRunning.asStateFlow()

    private val _lastExportMessage = MutableStateFlow<String?>(null)
    val lastExportMessage: StateFlow<String?> = _lastExportMessage.asStateFlow()

    private var savePrefsJob: Job? = null
    private var saveStrokesJob: Job? = null

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val appCtx = context.applicationContext
            prefsStore = PreferencesDataStore(appCtx)
            binaryStore = StrokeBinaryStore(appCtx)
            initialized = true
            scope.launch {
                prefsStore.prefsFlow.collect { loaded ->
                    _prefs.value = loaded
                }
            }
        }
    }

    fun setOverlayRunning(running: Boolean) {
        _overlayRunning.value = running
    }

    fun setExportMessage(msg: String?) {
        _lastExportMessage.value = msg
    }

    fun updatePrefs(transform: (InkFlowPrefs) -> InkFlowPrefs) {
        val next = transform(_prefs.value)
        _prefs.value = next
        if (!initialized) return
        savePrefsJob?.cancel()
        savePrefsJob = scope.launch {
            delay(120L)
            prefsStore.save(next)
        }
    }

    fun togglePower() {
        updatePrefs { it.copy(enabled = !it.enabled) }
    }

    fun selectTool(tool: ToolType) {
        updatePrefs { p ->
            p.copy(
                activeTool = tool,
                lastWritingTool = if (tool == ToolType.PEN || tool == ToolType.HIGHLIGHTER) tool else p.lastWritingTool,
            )
        }
    }

    fun updateActiveColorSlot(hex: String, alpha: Float) {
        updatePrefs { cur ->
            val writingTool = cur.activeWritingTool()
            val idx = cur.activeColorIdx(writingTool).coerceIn(0, COLOR_SLOT_COUNT - 1)
            if (writingTool == ToolType.HIGHLIGHTER) {
                val list = cur.highlighterColors.toMutableList()
                list[idx] = ColorSlot(hex, alpha.coerceIn(0f, 1f))
                cur.copy(highlighterColors = list)
            } else {
                val list = cur.penColors.toMutableList()
                list[idx] = ColorSlot(hex, alpha.coerceIn(0f, 1f))
                cur.copy(penColors = list)
            }
        }
    }

    fun reorderToolbarItem(fromItem: ToolbarItemId, targetIndexCombined: Int, splitIntoUpper: Boolean? = null) {
        updatePrefs { p ->
            val up = p.upperOrder.toMutableList()
            val lo = p.lowerOrder.toMutableList()
            val wasInUpper = up.remove(fromItem)
            if (!wasInUpper) lo.remove(fromItem)
            val combined = (up + lo).toMutableList()
            val clamped = targetIndexCombined.coerceIn(0, combined.size)
            combined.add(clamped, fromItem)
            val targetSplit = when (splitIntoUpper) {
                true -> (up.size + 1).coerceIn(1, combined.size - 1)
                false -> up.size.coerceIn(1, combined.size - 1)
                null -> p.upperOrder.size.coerceIn(1, combined.size - 1)
            }
            p.copy(
                upperOrder = combined.subList(0, targetSplit).toList(),
                lowerOrder = combined.subList(targetSplit, combined.size).toList(),
            )
        }
    }

    fun reorderRadialItem(fromIndex: Int, toIndex: Int) {
        updatePrefs { p ->
            val list = p.radialOrder.toMutableList()
            if (fromIndex in list.indices && toIndex in list.indices && fromIndex != toIndex) {
                val item = list.removeAt(fromIndex)
                list.add(toIndex, item)
            }
            p.copy(radialOrder = list)
        }
    }

    fun resetToolbarOrder() {
        updatePrefs {
            it.copy(
                upperOrder = ToolbarItemId.DEFAULT_UPPER,
                lowerOrder = ToolbarItemId.DEFAULT_LOWER,
                radialOrder = RadialItemId.DEFAULT_ORDER,
            )
        }
    }

    fun resetAllSettingsToDefaults() {
        val keepEnabled = _prefs.value.enabled
        updatePrefs { InkFlowPrefs(enabled = keepEnabled) }
    }

    suspend fun loadStrokesForContext(contextKey: String): List<InkStroke> {
        if (!initialized || !_prefs.value.autoSave) return emptyList()
        return binaryStore.loadContextStrokes(contextKey)
    }

    fun scheduleSaveStrokes(contextKey: String, strokes: List<InkStroke>) {
        if (!initialized || !_prefs.value.autoSave) return
        val debounceMs = _prefs.value.autoSaveDebounceMs.coerceIn(300, 5000).toLong()
        saveStrokesJob?.cancel()
        saveStrokesJob = scope.launch {
            delay(debounceMs)
            binaryStore.saveContextStrokes(contextKey, strokes)
        }
    }

    fun flushStrokesNow(contextKey: String, strokes: List<InkStroke>) {
        if (!initialized) return
        saveStrokesJob?.cancel()
        val p = _prefs.value
        scope.launch {
            prefsStore.save(p)
            if (p.autoSave) {
                binaryStore.saveContextStrokes(contextKey, strokes)
            }
        }
    }
}
