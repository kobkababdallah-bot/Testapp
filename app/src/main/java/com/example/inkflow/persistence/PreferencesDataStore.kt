package com.example.inkflow.persistence

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.inkflow.model.COLOR_SLOT_COUNT
import com.example.inkflow.model.ColorSlot
import com.example.inkflow.model.EraserMode
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.PaperBackground
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.RadialItemId
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarItemId
import com.example.inkflow.model.ToolbarOrientation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.inkFlowDataStore: DataStore<Preferences> by preferencesDataStore(name = "inkflow_prefs_v4")

/**
 * Jetpack Preferences DataStore for persisting and observing [InkFlowPrefs] seamlessly
 * across both MainActivity and the system-wide InkFlowOverlayService.
 */
class PreferencesDataStore(context: Context) {
    private val dataStore = context.applicationContext.inkFlowDataStore

    private object Keys {
        val ENABLED = booleanPreferencesKey("enabled")
        val STYLUS_ONLY = booleanPreferencesKey("stylus_only")
        val AUTO_SAVE = booleanPreferencesKey("auto_save")
        val HAPTICS = booleanPreferencesKey("haptics_enabled")
        val ACTIVE_TOOL = stringPreferencesKey("active_tool")
        val LAST_WRITING_TOOL = stringPreferencesKey("last_writing_tool")
        val PEN_STYLE = stringPreferencesKey("pen_style")
        val PEN_SIZE = floatPreferencesKey("pen_size")
        val MAX_PRESSURE_SIZE = floatPreferencesKey("max_pressure_size")
        val ZOOM_ADAPTIVE_SIZE = booleanPreferencesKey("zoom_adaptive_size")
        val PRESSURE_ENABLED = booleanPreferencesKey("pressure_enabled")
        val PRESSURE_SENSITIVITY = intPreferencesKey("pressure_sensitivity")
        val PRESSURE_GROWTH = intPreferencesKey("pressure_growth")
        val PRESSURE_FLOOR = intPreferencesKey("pressure_floor")
        val CALLIGRAPHY_ANGLE = intPreferencesKey("calligraphy_angle")
        val PENCIL_TILT_SHADING = booleanPreferencesKey("pencil_tilt_shading")
        val PENCIL_GRAIN = intPreferencesKey("pencil_grain")
        val SMOOTHING = intPreferencesKey("smoothing")
        val HIGHLIGHTER_SIZE = intPreferencesKey("highlighter_size")
        val HIGHLIGHTER_OPACITY = intPreferencesKey("highlighter_opacity")
        val ERASER_MODE = stringPreferencesKey("eraser_mode")
        val ERASER_SIZE = intPreferencesKey("eraser_size")
        val HOLD_TO_ERASE = booleanPreferencesKey("hold_to_erase")
        val HOLD_TO_ERASE_MS = intPreferencesKey("hold_to_erase_ms")
        val HOLD_TREMOR_PX = floatPreferencesKey("hold_tremor_px")
        val HOVER_RING_HIDE_MS = intPreferencesKey("hover_ring_hide_ms")
        val SCRIBBLE_ENABLED = booleanPreferencesKey("scribble_enabled")
        val SCRIBBLE_MIN_REV = intPreferencesKey("scribble_min_rev")
        val SCRIBBLE_MODE = stringPreferencesKey("scribble_mode")
        val THREE_FINGER_SCROLL = booleanPreferencesKey("three_finger_scroll")
        val TWO_FINGER_ZOOM = booleanPreferencesKey("two_finger_zoom")
        val CANVAS_SCROLL_SPEED = intPreferencesKey("canvas_scroll_speed")
        val PEN_COLORS = stringPreferencesKey("pen_colors")
        val PEN_COLOR_IDX = intPreferencesKey("pen_color_idx")
        val HL_COLORS = stringPreferencesKey("hl_colors")
        val HL_COLOR_IDX = intPreferencesKey("hl_color_idx")
        val COLOR_TAB = stringPreferencesKey("color_tab")
        val COLOR_FORMAT = stringPreferencesKey("color_format")
        val TOOLBAR_ORIENTATION = stringPreferencesKey("toolbar_orientation")
        val TOOLBAR_X_RATIO = floatPreferencesKey("toolbar_x_ratio")
        val TOOLBAR_Y_RATIO = floatPreferencesKey("toolbar_y_ratio")
        val LOWER_COLLAPSED = booleanPreferencesKey("lower_collapsed")
        val ALL_COLLAPSED = booleanPreferencesKey("all_collapsed")
        val AUTO_COLLAPSE_ENABLED = booleanPreferencesKey("auto_collapse_enabled")
        val AUTO_COLLAPSE_MS = intPreferencesKey("auto_collapse_ms")
        val RADIAL_HOVER_HIDE_MS = intPreferencesKey("radial_hover_hide_ms")
        val RADIAL_RADIUS_PX = intPreferencesKey("radial_radius_px")
        val EDGE_TAB_TRANSPARENCY = intPreferencesKey("edge_tab_transparency")
        val DRAG_HOLD_MS = intPreferencesKey("drag_hold_ms")
        val TOOLBAR_OPACITY = intPreferencesKey("toolbar_opacity")
        val STYLUS_PREDICTION = booleanPreferencesKey("stylus_prediction")
        val MAX_DPR = floatPreferencesKey("max_dpr")
        val MAX_HISTORY = intPreferencesKey("max_history")
        val AUTO_SAVE_DEBOUNCE_MS = intPreferencesKey("auto_save_debounce_ms")
        val UPPER_ORDER = stringPreferencesKey("upper_order")
        val LOWER_ORDER = stringPreferencesKey("lower_order")
        val RADIAL_ORDER = stringPreferencesKey("radial_order")
        val PAPER_BG = stringPreferencesKey("paper_bg")
    }

    val prefsFlow: Flow<InkFlowPrefs> = dataStore.data.map { mapFromPreferences(it) }

    suspend fun loadOnce(): InkFlowPrefs = prefsFlow.first()

    suspend fun save(p: InkFlowPrefs) {
        dataStore.edit { e ->
            e[Keys.ENABLED] = p.enabled
            e[Keys.STYLUS_ONLY] = p.stylusOnly
            e[Keys.AUTO_SAVE] = p.autoSave
            e[Keys.HAPTICS] = p.hapticsEnabled
            e[Keys.ACTIVE_TOOL] = p.activeTool.id
            e[Keys.LAST_WRITING_TOOL] = p.lastWritingTool.id
            e[Keys.PEN_STYLE] = p.penStyle.id
            e[Keys.PEN_SIZE] = p.penSize.coerceIn(0.4f, 20f)
            e[Keys.MAX_PRESSURE_SIZE] = p.maxPressureSize.coerceIn(3f, 32f)
            e[Keys.ZOOM_ADAPTIVE_SIZE] = p.zoomAdaptiveSize
            e[Keys.PRESSURE_ENABLED] = p.pressureEnabled
            e[Keys.PRESSURE_SENSITIVITY] = p.pressureSensitivity.coerceIn(0, 100)
            e[Keys.PRESSURE_GROWTH] = p.pressureGrowth.coerceIn(0, 100)
            e[Keys.PRESSURE_FLOOR] = p.pressureFloor.coerceIn(0, 25)
            e[Keys.CALLIGRAPHY_ANGLE] = p.calligraphyAngle.coerceIn(-75, 75)
            e[Keys.PENCIL_TILT_SHADING] = p.pencilTiltShading
            e[Keys.PENCIL_GRAIN] = p.pencilGrain.coerceIn(20, 100)
            e[Keys.SMOOTHING] = p.smoothing.coerceIn(0, 100)
            e[Keys.HIGHLIGHTER_SIZE] = p.highlighterSize.coerceIn(8, 64)
            e[Keys.HIGHLIGHTER_OPACITY] = p.highlighterOpacity.coerceIn(15, 70)
            e[Keys.ERASER_MODE] = p.eraserMode.id
            e[Keys.ERASER_SIZE] = p.eraserSize.coerceIn(6, 80)
            e[Keys.HOLD_TO_ERASE] = p.holdToEraseEnabled
            e[Keys.HOLD_TO_ERASE_MS] = p.holdToEraseMs.coerceIn(250, 1500)
            e[Keys.HOLD_TREMOR_PX] = p.holdTremorPx.coerceIn(3f, 20f)
            e[Keys.HOVER_RING_HIDE_MS] = p.hoverRingHideMs.coerceIn(60, 500)
            e[Keys.SCRIBBLE_ENABLED] = p.scribbleToEraseEnabled
            e[Keys.SCRIBBLE_MIN_REV] = p.scribbleMinReversals.coerceIn(2, 4)
            e[Keys.SCRIBBLE_MODE] = p.scribbleEraseMode.id
            e[Keys.THREE_FINGER_SCROLL] = p.threeFingerCanvasScroll
            e[Keys.TWO_FINGER_ZOOM] = p.twoFingerZoom
            e[Keys.CANVAS_SCROLL_SPEED] = p.canvasScrollSpeed.coerceIn(50, 200)
            e[Keys.PEN_COLORS] = encodeColorSlots(p.penColors)
            e[Keys.PEN_COLOR_IDX] = p.penColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)
            e[Keys.HL_COLORS] = encodeColorSlots(p.highlighterColors)
            e[Keys.HL_COLOR_IDX] = p.highlighterColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)
            e[Keys.COLOR_TAB] = p.colorTab
            e[Keys.COLOR_FORMAT] = p.colorFormat
            e[Keys.TOOLBAR_ORIENTATION] = p.toolbarOrientation.id
            e[Keys.TOOLBAR_X_RATIO] = p.toolbarXRatio.coerceIn(0f, 1f)
            e[Keys.TOOLBAR_Y_RATIO] = p.toolbarYRatio.coerceIn(0f, 1f)
            e[Keys.LOWER_COLLAPSED] = p.lowerCollapsed
            e[Keys.ALL_COLLAPSED] = p.allCollapsed
            e[Keys.AUTO_COLLAPSE_ENABLED] = p.autoCollapseEnabled
            e[Keys.AUTO_COLLAPSE_MS] = p.autoCollapseMs.coerceIn(250, 60000)
            e[Keys.RADIAL_HOVER_HIDE_MS] = p.radialHoverHideMs.coerceIn(80, 1500)
            e[Keys.RADIAL_RADIUS_PX] = p.radialRadiusPx.coerceIn(64, 120)
            e[Keys.EDGE_TAB_TRANSPARENCY] = p.edgeTabTransparency.coerceIn(0, 100)
            e[Keys.DRAG_HOLD_MS] = p.dragHoldMs.coerceIn(150, 700)
            e[Keys.TOOLBAR_OPACITY] = p.toolbarOpacity.coerceIn(40, 100)
            e[Keys.STYLUS_PREDICTION] = p.stylusPrediction
            e[Keys.MAX_DPR] = p.maxDpr.coerceIn(1f, 3f)
            e[Keys.MAX_HISTORY] = p.maxHistory.coerceIn(10, 200)
            e[Keys.AUTO_SAVE_DEBOUNCE_MS] = p.autoSaveDebounceMs.coerceIn(300, 5000)
            e[Keys.UPPER_ORDER] = p.upperOrder.joinToString(",") { it.id }
            e[Keys.LOWER_ORDER] = p.lowerOrder.joinToString(",") { it.id }
            e[Keys.RADIAL_ORDER] = p.radialOrder.joinToString(",") { it.id }
            e[Keys.PAPER_BG] = p.paperBackground.id
        }
    }

    private fun mapFromPreferences(e: Preferences): InkFlowPrefs {
        val d = InkFlowPrefs()
        val rawUpper = e[Keys.UPPER_ORDER]?.split(",")?.mapNotNull { ToolbarItemId.fromId(it) }
        val rawLower = e[Keys.LOWER_ORDER]?.split(",")?.mapNotNull { ToolbarItemId.fromId(it) }
        val (validUpper, validLower) = normalizeToolbarOrder(rawUpper, rawLower)
        val rawRadial = e[Keys.RADIAL_ORDER]?.split(",")?.mapNotNull { RadialItemId.fromId(it) }
        val validRadial = if (rawRadial != null && rawRadial.size == RadialItemId.entries.size && rawRadial.toSet().size == RadialItemId.entries.size) {
            rawRadial
        } else {
            RadialItemId.DEFAULT_ORDER
        }

        return InkFlowPrefs(
            enabled = e[Keys.ENABLED] ?: d.enabled,
            stylusOnly = e[Keys.STYLUS_ONLY] ?: d.stylusOnly,
            autoSave = e[Keys.AUTO_SAVE] ?: d.autoSave,
            hapticsEnabled = e[Keys.HAPTICS] ?: d.hapticsEnabled,
            activeTool = ToolType.fromId(e[Keys.ACTIVE_TOOL]),
            lastWritingTool = ToolType.fromId(e[Keys.LAST_WRITING_TOOL]).let { if (it == ToolType.HIGHLIGHTER) it else ToolType.PEN },
            penStyle = PenStyle.fromId(e[Keys.PEN_STYLE]),
            penSize = (e[Keys.PEN_SIZE] ?: d.penSize).coerceIn(0.4f, 20f),
            maxPressureSize = (e[Keys.MAX_PRESSURE_SIZE] ?: d.maxPressureSize).coerceIn(3f, 32f),
            zoomAdaptiveSize = e[Keys.ZOOM_ADAPTIVE_SIZE] ?: d.zoomAdaptiveSize,
            pressureEnabled = e[Keys.PRESSURE_ENABLED] ?: d.pressureEnabled,
            pressureSensitivity = (e[Keys.PRESSURE_SENSITIVITY] ?: d.pressureSensitivity).coerceIn(0, 100),
            pressureGrowth = (e[Keys.PRESSURE_GROWTH] ?: d.pressureGrowth).coerceIn(0, 100),
            pressureFloor = (e[Keys.PRESSURE_FLOOR] ?: d.pressureFloor).coerceIn(0, 25),
            calligraphyAngle = (e[Keys.CALLIGRAPHY_ANGLE] ?: d.calligraphyAngle).coerceIn(-75, 75),
            pencilTiltShading = e[Keys.PENCIL_TILT_SHADING] ?: d.pencilTiltShading,
            pencilGrain = (e[Keys.PENCIL_GRAIN] ?: d.pencilGrain).coerceIn(20, 100),
            smoothing = (e[Keys.SMOOTHING] ?: d.smoothing).coerceIn(0, 100),
            highlighterSize = (e[Keys.HIGHLIGHTER_SIZE] ?: d.highlighterSize).coerceIn(8, 64),
            highlighterOpacity = (e[Keys.HIGHLIGHTER_OPACITY] ?: d.highlighterOpacity).coerceIn(15, 70),
            eraserMode = EraserMode.fromId(e[Keys.ERASER_MODE]),
            eraserSize = (e[Keys.ERASER_SIZE] ?: d.eraserSize).coerceIn(6, 80),
            holdToEraseEnabled = e[Keys.HOLD_TO_ERASE] ?: d.holdToEraseEnabled,
            holdToEraseMs = (e[Keys.HOLD_TO_ERASE_MS] ?: d.holdToEraseMs).coerceIn(250, 1500),
            holdTremorPx = (e[Keys.HOLD_TREMOR_PX] ?: d.holdTremorPx).coerceIn(3f, 20f),
            hoverRingHideMs = (e[Keys.HOVER_RING_HIDE_MS] ?: d.hoverRingHideMs).coerceIn(60, 500),
            scribbleToEraseEnabled = e[Keys.SCRIBBLE_ENABLED] ?: d.scribbleToEraseEnabled,
            scribbleMinReversals = (e[Keys.SCRIBBLE_MIN_REV] ?: d.scribbleMinReversals).coerceIn(2, 4),
            scribbleEraseMode = EraserMode.fromId(e[Keys.SCRIBBLE_MODE]),
            threeFingerCanvasScroll = e[Keys.THREE_FINGER_SCROLL] ?: d.threeFingerCanvasScroll,
            twoFingerZoom = e[Keys.TWO_FINGER_ZOOM] ?: d.twoFingerZoom,
            canvasScrollSpeed = (e[Keys.CANVAS_SCROLL_SPEED] ?: d.canvasScrollSpeed).coerceIn(50, 200),
            penColors = decodeColorSlots(e[Keys.PEN_COLORS], InkFlowPrefs.DEFAULT_PEN_COLORS),
            penColorIndex = (e[Keys.PEN_COLOR_IDX] ?: d.penColorIndex).coerceIn(0, COLOR_SLOT_COUNT - 1),
            highlighterColors = decodeColorSlots(e[Keys.HL_COLORS], InkFlowPrefs.DEFAULT_HIGHLIGHTER_COLORS),
            highlighterColorIndex = (e[Keys.HL_COLOR_IDX] ?: d.highlighterColorIndex).coerceIn(0, COLOR_SLOT_COUNT - 1),
            colorTab = e[Keys.COLOR_TAB] ?: d.colorTab,
            colorFormat = e[Keys.COLOR_FORMAT] ?: d.colorFormat,
            toolbarOrientation = ToolbarOrientation.fromId(e[Keys.TOOLBAR_ORIENTATION]),
            toolbarXRatio = (e[Keys.TOOLBAR_X_RATIO] ?: d.toolbarXRatio).coerceIn(0f, 1f),
            toolbarYRatio = (e[Keys.TOOLBAR_Y_RATIO] ?: d.toolbarYRatio).coerceIn(0f, 1f),
            lowerCollapsed = e[Keys.LOWER_COLLAPSED] ?: d.lowerCollapsed,
            allCollapsed = e[Keys.ALL_COLLAPSED] ?: d.allCollapsed,
            autoCollapseEnabled = e[Keys.AUTO_COLLAPSE_ENABLED] ?: d.autoCollapseEnabled,
            autoCollapseMs = (e[Keys.AUTO_COLLAPSE_MS] ?: d.autoCollapseMs).coerceIn(250, 60000),
            radialHoverHideMs = (e[Keys.RADIAL_HOVER_HIDE_MS] ?: d.radialHoverHideMs).coerceIn(80, 1500),
            radialRadiusPx = (e[Keys.RADIAL_RADIUS_PX] ?: d.radialRadiusPx).coerceIn(64, 120),
            edgeTabTransparency = (e[Keys.EDGE_TAB_TRANSPARENCY] ?: d.edgeTabTransparency).coerceIn(0, 100),
            dragHoldMs = (e[Keys.DRAG_HOLD_MS] ?: d.dragHoldMs).coerceIn(150, 700),
            toolbarOpacity = (e[Keys.TOOLBAR_OPACITY] ?: d.toolbarOpacity).coerceIn(40, 100),
            stylusPrediction = e[Keys.STYLUS_PREDICTION] ?: d.stylusPrediction,
            maxDpr = (e[Keys.MAX_DPR] ?: d.maxDpr).coerceIn(1f, 3f),
            maxHistory = (e[Keys.MAX_HISTORY] ?: d.maxHistory).coerceIn(10, 200),
            autoSaveDebounceMs = (e[Keys.AUTO_SAVE_DEBOUNCE_MS] ?: d.autoSaveDebounceMs).coerceIn(300, 5000),
            upperOrder = validUpper,
            lowerOrder = validLower,
            radialOrder = validRadial,
            paperBackground = PaperBackground.entries.firstOrNull { it.id == e[Keys.PAPER_BG] } ?: d.paperBackground,
        )
    }

    private fun encodeColorSlots(slots: List<ColorSlot>): String =
        slots.take(COLOR_SLOT_COUNT).joinToString(";") { "${it.hex}|${it.alpha}" }

    private fun decodeColorSlots(raw: String?, defaults: List<ColorSlot>): List<ColorSlot> {
        if (raw.isNullOrBlank()) return defaults
        val parts = raw.split(";")
        if (parts.size != COLOR_SLOT_COUNT) return defaults
        return parts.mapIndexed { idx, token ->
            val segs = token.split("|")
            val hex = segs.getOrNull(0)?.takeIf { it.startsWith("#") } ?: defaults[idx].hex
            val alpha = segs.getOrNull(1)?.toFloatOrNull()?.coerceIn(0f, 1f) ?: defaults[idx].alpha
            ColorSlot(hex, alpha)
        }
    }

    private fun normalizeToolbarOrder(
        upper: List<ToolbarItemId>?,
        lower: List<ToolbarItemId>?,
    ): Pair<List<ToolbarItemId>, List<ToolbarItemId>> {
        if (upper == null || lower == null) {
            return ToolbarItemId.DEFAULT_UPPER to ToolbarItemId.DEFAULT_LOWER
        }
        val combined = upper + lower
        val allIds = ToolbarItemId.entries.toSet()
        if (combined.size != allIds.size || combined.toSet() != allIds) {
            return ToolbarItemId.DEFAULT_UPPER to ToolbarItemId.DEFAULT_LOWER
        }
        return upper to lower
    }
}
