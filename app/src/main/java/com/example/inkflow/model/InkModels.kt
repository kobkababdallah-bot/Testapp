package com.example.inkflow.model

import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val COLOR_SLOT_COUNT = 4
const val CHUNK_SIZE = 32
const val MIN_CANVAS_SCALE = 0.35f
const val MAX_CANVAS_SCALE = 5.0f

enum class ToolType(val id: String) {
    PEN("pen"),
    HIGHLIGHTER("highlighter"),
    ERASER("eraser");

    companion object {
        fun fromId(id: String?): ToolType = entries.firstOrNull { it.id == id } ?: PEN
    }
}

enum class PenStyle(
    val id: String,
    val label: String,
    val code: Int,
    val desc: String,
) {
    FOUNTAIN("fountain", "Fountain", 0, "Expressive metal nib with calligraphic pressure"),
    BALLPOINT("ballpoint", "Ballpoint", 1, "Crisp everyday pen with steady controlled flow"),
    MONOLINE("monoline", "Monoline", 2, "Uniform technical width for diagrams & math"),
    CALLIGRAPHY("calligraphy", "Calligraphy", 3, "Angled flat chisel nib: bold downs, crisp ups"),
    BRUSH("brush", "Brush", 4, "Elastic soft tip with pointed whip tapers"),
    PENCIL("pencil", "Pencil", 5, "Textured graphite grain with S Pen tilt shading");

    companion object {
        fun fromId(id: String?): PenStyle = entries.firstOrNull { it.id == id } ?: FOUNTAIN
        fun fromCode(code: Int): PenStyle = entries.firstOrNull { it.code == code } ?: FOUNTAIN
    }
}

enum class EraserMode(val id: String) {
    STROKE("stroke"),
    PARTIAL("partial");

    companion object {
        fun fromId(id: String?): EraserMode = if (id == "partial") PARTIAL else STROKE
    }
}

enum class ToolbarOrientation(val id: String) {
    VERTICAL("vertical"),
    HORIZONTAL("horizontal");

    companion object {
        fun fromId(id: String?): ToolbarOrientation = if (id == "horizontal") HORIZONTAL else VERTICAL
    }
}

enum class WorkspaceMode {
    WEB,
    CANVAS,
}

enum class PaperBackground(val id: String, val label: String) {
    CLEAN_WHITE("clean_white", "Blank"),
    WARM_PAPER("warm_paper", "Warm"),
    RULED("ruled", "Ruled"),
    GRID("grid", "Grid"),
    DOT_GRID("dot_grid", "Dots"),
    DARK_STUDIO("dark_studio", "Dark"),
}

enum class PopoverKind {
    PEN,
    HIGHLIGHTER,
    ERASER,
    COLOR,
    SETTINGS,
    COLLAPSE,
}

enum class ToolbarItemId(val id: String) {
    PEN("pen"),
    HIGHLIGHTER("highlighter"),
    ERASER("eraser"),
    SIZE("size"),
    COLORS("colors"),
    UNDO("undo"),
    REDO("redo"),
    CLEAR_ALL("clearAll"),
    SETTINGS("settings"),
    COLLAPSE_ALL("collapseAll"),
    POWER("power");

    companion object {
        val DEFAULT_UPPER = listOf(PEN, HIGHLIGHTER, ERASER, SIZE, COLORS)
        val DEFAULT_LOWER = listOf(UNDO, REDO, CLEAR_ALL, SETTINGS, COLLAPSE_ALL, POWER)
        fun fromId(id: String): ToolbarItemId? = entries.firstOrNull { it.id == id }
    }
}

enum class RadialItemId(val id: String) {
    COLOR_0("color0"),
    COLOR_1("color1"),
    COLOR_2("color2"),
    COLOR_3("color3"),
    CLEAR_ALL("clearAll");

    companion object {
        val DEFAULT_ORDER = listOf(COLOR_0, COLOR_1, COLOR_2, COLOR_3, CLEAR_ALL)
        fun fromId(id: String): RadialItemId? = entries.firstOrNull { it.id == id }
    }
}

data class ColorSlot(
    val hex: String,
    val alpha: Float = 1.0f,
) {
    fun toComposeColor(): Color {
        val (r, g, b) = ColorMath.hexToRgb(hex)
        return Color(r / 255f, g / 255f, b / 255f, alpha.coerceIn(0f, 1f))
    }

    fun toArgb(opacityMultiplier: Float = 1f): Int {
        val (r, g, b) = ColorMath.hexToRgb(hex)
        val a = (alpha.coerceIn(0f, 1f) * opacityMultiplier.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return AndroidColor.argb(a, r, g, b)
    }
}

data class StrokePoint(
    val x: Float,
    val y: Float,
    var r: Float,
)

class InkStroke(
    val tool: ToolType,
    val style: PenStyle,
    val size: Float,
    val sizeScale: Float = 1.0f,
    val colorHex: String,
    val opacity: Float = 1.0f,
    val nibAngleRad: Float? = null,
    val grain: Int? = null,
    val pts: MutableList<StrokePoint> = mutableListOf(),
    var minX: Float = 0f,
    var minY: Float = 0f,
    var maxX: Float = 0f,
    var maxY: Float = 0f,
    var maxR: Float = 1f,
    var chunks: FloatArray? = null,
) {
    val baseColorRgb: Int by lazy {
        val (r, g, b) = ColorMath.hexToRgb(colorHex)
        AndroidColor.rgb(r, g, b)
    }

    val isUniformStyle: Boolean
        get() = tool == ToolType.HIGHLIGHTER || (tool == ToolType.PEN && style == PenStyle.MONOLINE)

    val isChisel: Boolean
        get() = tool == ToolType.PEN && style == PenStyle.CALLIGRAPHY

    val isPencil: Boolean
        get() = tool == ToolType.PEN && style == PenStyle.PENCIL
}

data class InkFlowPrefs(
    val enabled: Boolean = true,
    val stylusOnly: Boolean = true,
    val autoSave: Boolean = true,
    val hapticsEnabled: Boolean = true,
    val activeTool: ToolType = ToolType.PEN,
    val lastWritingTool: ToolType = ToolType.PEN,
    val penStyle: PenStyle = PenStyle.FOUNTAIN,
    val penSize: Float = 1.8f,
    val maxPressureSize: Float = 14.0f,
    val zoomAdaptiveSize: Boolean = true,
    val pressureEnabled: Boolean = true,
    val pressureSensitivity: Int = 80,
    val pressureGrowth: Int = 50,
    val pressureFloor: Int = 3,
    val calligraphyAngle: Int = -38,
    val pencilTiltShading: Boolean = true,
    val pencilGrain: Int = 65,
    val smoothing: Int = 14,
    val highlighterSize: Int = 22,
    val highlighterOpacity: Int = 36,
    val eraserMode: EraserMode = EraserMode.STROKE,
    val eraserSize: Int = 20,
    val holdToEraseEnabled: Boolean = true,
    val holdToEraseMs: Int = 700,
    val holdTremorPx: Float = 8.5f,
    val hoverRingHideMs: Int = 120,
    val scribbleToEraseEnabled: Boolean = true,
    val scribbleMinReversals: Int = 3,
    val scribbleEraseMode: EraserMode = EraserMode.STROKE,
    val threeFingerCanvasScroll: Boolean = true,
    val twoFingerZoom: Boolean = true,
    val canvasScrollSpeed: Int = 100,
    val penColors: List<ColorSlot> = DEFAULT_PEN_COLORS,
    val penColorIndex: Int = 0,
    val highlighterColors: List<ColorSlot> = DEFAULT_HIGHLIGHTER_COLORS,
    val highlighterColorIndex: Int = 0,
    val colorTab: String = "grid",
    val colorFormat: String = "hex",
    val toolbarOrientation: ToolbarOrientation = ToolbarOrientation.VERTICAL,
    val toolbarXRatio: Float = 1.0f,
    val toolbarYRatio: Float = 0.24f,
    val lowerCollapsed: Boolean = false,
    val allCollapsed: Boolean = false,
    val autoCollapseEnabled: Boolean = true,
    val autoCollapseMs: Int = 5000,
    val radialHoverHideMs: Int = 420,
    val radialRadiusPx: Int = 82,
    val edgeTabTransparency: Int = 15,
    val dragHoldMs: Int = 280,
    val toolbarOpacity: Int = 90,
    val stylusPrediction: Boolean = true,
    val maxDpr: Float = 2.0f,
    val maxHistory: Int = 60,
    val autoSaveDebounceMs: Int = 1200,
    val upperOrder: List<ToolbarItemId> = ToolbarItemId.DEFAULT_UPPER,
    val lowerOrder: List<ToolbarItemId> = ToolbarItemId.DEFAULT_LOWER,
    val radialOrder: List<RadialItemId> = RadialItemId.DEFAULT_ORDER,
    val paperBackground: PaperBackground = PaperBackground.RULED,
) {
    fun activeWritingTool(override: ToolType? = null): ToolType {
        val t = override ?: if (activeTool == ToolType.ERASER) lastWritingTool else activeTool
        return if (t == ToolType.HIGHLIGHTER) ToolType.HIGHLIGHTER else ToolType.PEN
    }

    fun activeColorSlot(override: ToolType? = null): ColorSlot {
        return if (activeWritingTool(override) == ToolType.HIGHLIGHTER) {
            highlighterColors[highlighterColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)]
        } else {
            penColors[penColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)]
        }
    }

    fun activePalette(override: ToolType? = null): List<ColorSlot> {
        return if (activeWritingTool(override) == ToolType.HIGHLIGHTER) highlighterColors else penColors
    }

    fun activeColorIdx(override: ToolType? = null): Int {
        return if (activeWritingTool(override) == ToolType.HIGHLIGHTER) {
            highlighterColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)
        } else {
            penColorIndex.coerceIn(0, COLOR_SLOT_COUNT - 1)
        }
    }

    companion object {
        val DEFAULT_PEN_COLORS = listOf(
            ColorSlot("#1A1A1F", 1.0f),
            ColorSlot("#1D4ED8", 1.0f),
            ColorSlot("#DC2626", 1.0f),
            ColorSlot("#16A34A", 1.0f),
        )
        val DEFAULT_HIGHLIGHTER_COLORS = listOf(
            ColorSlot("#FACC15", 1.0f),
            ColorSlot("#4ADE80", 1.0f),
            ColorSlot("#F472B6", 1.0f),
            ColorSlot("#60A5FA", 1.0f),
        )
    }
}

val GRID_SWATCHES = listOf(
    "#111114", "#374151", "#6B7280", "#9CA3AF", "#D1D5DB", "#FFFFFF",
    "#991B1B", "#DC2626", "#EF4444", "#F97316", "#F59E0B", "#FACC15",
    "#166534", "#16A34A", "#22C55E", "#4ADE80", "#14B8A6", "#06B6D4",
    "#1E3A8A", "#1D4ED8", "#2563EB", "#3B82F6", "#6366F1", "#8B5CF6",
    "#581C87", "#7E22CE", "#A855F7", "#D946EF", "#EC4899", "#F472B6",
)

object ColorMath {
    data class Rgb(val r: Int, val g: Int, val b: Int)
    data class Hsv(val h: Float, val s: Float, val v: Float)
    data class ParsedColor(val hex: String, val alpha: Float?)

    fun hexToRgb(hex: String): Rgb {
        var h = hex.trim().removePrefix("#")
        if (h.length == 3) {
            h = "${h[0]}${h[0]}${h[1]}${h[1]}${h[2]}${h[2]}"
        }
        if (h.length < 6) return Rgb(26, 26, 31)
        val num = h.substring(0, 6).toIntOrNull(16) ?: return Rgb(26, 26, 31)
        return Rgb((num shr 16) and 255, (num shr 8) and 255, num and 255)
    }

    fun rgbToHex(r: Int, g: Int, b: Int): String {
        val rc = r.coerceIn(0, 255).toString(16).padStart(2, '0')
        val gc = g.coerceIn(0, 255).toString(16).padStart(2, '0')
        val bc = b.coerceIn(0, 255).toString(16).padStart(2, '0')
        return "#$rc$gc$bc".uppercase()
    }

    fun rgbToHsv(r: Int, g: Int, b: Int): Hsv {
        val rn = r / 255f
        val gn = g / 255f
        val bn = b / 255f
        val mx = max(rn, max(gn, bn))
        val mn = min(rn, min(gn, bn))
        val d = mx - mn
        var h = 0f
        if (d != 0f) {
            h = when (mx) {
                rn -> ((gn - bn) / d) % 6f
                gn -> (bn - rn) / d + 2f
                else -> (rn - gn) / d + 4f
            } * 60f
            if (h < 0f) h += 360f
        }
        val s = if (mx == 0f) 0f else d / mx
        return Hsv(h, s, mx)
    }

    fun hsvToRgb(h: Float, s: Float, v: Float): Rgb {
        val hh = ((h % 360f) + 360f) % 360f
        val c = v * s
        val x = c * (1f - abs(((hh / 60f) % 2f) - 1f))
        val m = v - c
        val (rf, gf, bf) = when {
            hh < 60f -> Triple(c, x, 0f)
            hh < 120f -> Triple(x, c, 0f)
            hh < 180f -> Triple(0f, c, x)
            hh < 240f -> Triple(0f, x, c)
            hh < 300f -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        return Rgb(
            ((rf + m) * 255f).roundToInt().coerceIn(0, 255),
            ((gf + m) * 255f).roundToInt().coerceIn(0, 255),
            ((bf + m) * 255f).roundToInt().coerceIn(0, 255),
        )
    }

    private val hexRegex = Regex("^#?([0-9a-fA-F]{3}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val rgbRegex = Regex("^(?:rgba?\\s*\\(\\s*)?(\\d{1,3})\\s*[,\\s]\\s*(\\d{1,3})\\s*[,\\s]\\s*(\\d{1,3})(?:\\s*[,/]\\s*([0-9.]+%?))?\\s*\\)?$", RegexOption.IGNORE_CASE)

    fun parseColorCode(input: String): ParsedColor? {
        val s = input.trim()
        if (s.isEmpty()) return null
        hexRegex.matchEntire(s)?.let { m ->
            var h = m.groupValues[1]
            var alpha: Float? = null
            when (h.length) {
                3 -> h = "${h[0]}${h[0]}${h[1]}${h[1]}${h[2]}${h[2]}"
                8 -> {
                    alpha = (h.substring(6, 8).toIntOrNull(16) ?: 255) / 255f
                    h = h.substring(0, 6)
                }
            }
            return ParsedColor("#${h.uppercase()}", alpha)
        }
        rgbRegex.matchEntire(s)?.let { m ->
            val r = (m.groupValues[1].toIntOrNull() ?: 0).coerceIn(0, 255)
            val g = (m.groupValues[2].toIntOrNull() ?: 0).coerceIn(0, 255)
            val b = (m.groupValues[3].toIntOrNull() ?: 0).coerceIn(0, 255)
            val rawA = m.groupValues[4]
            val alpha = if (rawA.isNotEmpty()) {
                if (rawA.endsWith("%")) {
                    ((rawA.dropLast(1).toFloatOrNull() ?: 100f) / 100f).coerceIn(0f, 1f)
                } else {
                    (rawA.toFloatOrNull() ?: 1f).coerceIn(0f, 1f)
                }
            } else null
            return ParsedColor(rgbToHex(r, g, b), alpha)
        }
        return null
    }
}
