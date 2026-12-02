package com.example.inkflow.ui.components

import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inkflow.engine.CapsuleGeometry
import com.example.inkflow.engine.PenPhysics
import com.example.inkflow.model.ColorMath
import com.example.inkflow.model.EraserMode
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.ToolType
import com.example.ui.theme.InkCobalt
import com.example.ui.theme.InkCobaltSoft
import com.example.ui.theme.InkCoral
import com.example.ui.theme.InkCoralSoft
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun PenPopoverContent(
    prefs: InkFlowPrefs,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        PopoverTitle("PENS")

        // 3x2 Pen Style Grid
        val rows = PenStyle.entries.chunked(3)
        rows.forEach { rowItems ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowItems.forEach { style ->
                    val selected = prefs.penStyle == style
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) InkCobalt.copy(alpha = 0.30f) else Color.White.copy(alpha = 0.05f))
                            .border(
                                1.dp,
                                if (selected) InkCobalt else Color.White.copy(alpha = 0.10f),
                                RoundedCornerShape(10.dp),
                            )
                            .clickable { onUpdatePrefs { it.copy(penStyle = style) } }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("pen_style_${style.id}"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = penStyleIcon(style),
                            contentDescription = style.label,
                            tint = if (selected) Color.White else Color(0xFFD1D5DB),
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = style.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                            color = if (selected) Color.White else Color(0xFFD1D5DB),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // Live Stroke Preview Canvas using real StrokeEngine math
        PenStrokeLivePreview(prefs = prefs)

        Text(
            text = prefs.penStyle.desc,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF9CA3AF),
            modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
        )

        // Thickness Presets
        val sizePresets = listOf(1.8f, 3.2f, 5.2f, 8.0f)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            sizePresets.forEach { valPx ->
                val active = abs(prefs.penSize - valPx) < 0.25f
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (active) InkCobalt.copy(alpha = 0.26f) else Color.White.copy(alpha = 0.05f))
                        .border(1.dp, if (active) InkCobalt else Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
                        .clickable { onUpdatePrefs { it.copy(penSize = valPx) } },
                    contentAlignment = Alignment.Center,
                ) {
                    val dotDp = (3.5f + valPx * 1.1f).dp
                    Box(
                        modifier = Modifier
                            .size(dotDp)
                            .clip(CircleShape)
                            .background(Color(0xFFF3F4F6)),
                    )
                }
            }
        }

        InkSliderField(
            label = "Thickness",
            value = prefs.penSize,
            range = 0.6f..20.0f,
            valueLabel = "%.1f px".format(prefs.penSize),
            onValueChange = { v -> onUpdatePrefs { it.copy(penSize = (v * 5f).roundToInt() / 5f) } },
        )

        // Style-Specific Controls (Calligraphy Nib Angle / Pencil Tilt & Grain)
        if (prefs.penStyle == PenStyle.CALLIGRAPHY) {
            InkSliderField(
                label = "Nib Angle",
                value = prefs.calligraphyAngle.toFloat(),
                range = -75f..75f,
                valueLabel = "${prefs.calligraphyAngle}°",
                onValueChange = { v -> onUpdatePrefs { it.copy(calligraphyAngle = v.roundToInt()) } },
            )
            val anglePresets = listOf(-45, -35, 0, 35)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                anglePresets.forEach { deg ->
                    PresetChip(
                        label = "$deg°",
                        active = prefs.calligraphyAngle == deg,
                        modifier = Modifier.weight(1f),
                        onClick = { onUpdatePrefs { it.copy(calligraphyAngle = deg) } },
                    )
                }
            }
        } else if (prefs.penStyle == PenStyle.PENCIL) {
            InkToggleRow(
                label = "Tilt Shading",
                sub = "Tilted S Pen widens into soft shading edge",
                checked = prefs.pencilTiltShading,
                onCheckedChange = { v -> onUpdatePrefs { it.copy(pencilTiltShading = v) } },
            )
            InkSliderField(
                label = "Graphite Grain",
                value = prefs.pencilGrain.toFloat(),
                range = 20f..100f,
                valueLabel = "${prefs.pencilGrain}%",
                onValueChange = { v -> onUpdatePrefs { it.copy(pencilGrain = ((v / 5f).roundToInt() * 5).coerceIn(20, 100)) } },
            )
        }

        // Pressure Controls (hidden for Monoline)
        if (prefs.penStyle != PenStyle.MONOLINE) {
            InkToggleRow(
                label = "Pressure Sensitivity",
                sub = null,
                checked = prefs.pressureEnabled,
                onCheckedChange = { v -> onUpdatePrefs { it.copy(pressureEnabled = v) } },
            )
            InkSliderField(
                label = "Max Pressure Size",
                value = prefs.maxPressureSize,
                range = 3.0f..32.0f,
                valueLabel = "%.1f px".format(prefs.maxPressureSize),
                onValueChange = { v -> onUpdatePrefs { it.copy(maxPressureSize = (v * 2f).roundToInt() / 2f) } },
            )
            InkSliderField(
                label = "Pressure Response",
                value = prefs.pressureSensitivity.toFloat(),
                range = 0f..100f,
                valueLabel = "${prefs.pressureSensitivity}%",
                onValueChange = { v -> onUpdatePrefs { it.copy(pressureSensitivity = ((v / 5f).roundToInt() * 5).coerceIn(0, 100)) } },
            )
            InkSliderField(
                label = "Size Growth",
                value = prefs.pressureGrowth.toFloat(),
                range = 0f..100f,
                valueLabel = "${prefs.pressureGrowth}%",
                onValueChange = { v -> onUpdatePrefs { it.copy(pressureGrowth = ((v / 5f).roundToInt() * 5).coerceIn(0, 100)) } },
            )
        }

        InkSliderField(
            label = "Smoothing",
            value = prefs.smoothing.toFloat(),
            range = 0f..50f,
            valueLabel = "${prefs.smoothing}%",
            onValueChange = { v -> onUpdatePrefs { it.copy(smoothing = v.roundToInt().coerceIn(0, 50)) } },
        )

        InkToggleRow(
            label = "Zoom-Adaptive Size",
            sub = "Keep pen & highlighter size consistent when zoomed",
            checked = prefs.zoomAdaptiveSize,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(zoomAdaptiveSize = v) } },
        )
    }
}

@Composable
private fun PenStrokeLivePreview(prefs: InkFlowPrefs) {
    val slot = prefs.activeColorSlot(ToolType.PEN)
    val rgb = ColorMath.hexToRgb(slot.hex)
    val lum = (0.299f * rgb.r + 0.587f * rgb.g + 0.114f * rgb.b) / 255f
    val darkBg = lum > 0.72f
    val density = LocalDensity.current.density

    val fillPaint = remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL } }
    val strokePaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    }
    val pathScratch = remember { Path() }
    val matrixScratch = remember { Matrix() }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (darkBg) Color(0xF5111116) else Color(0xF5FFFFFF))
            .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val previewStroke = PenPhysics.buildPenPreviewStroke(
                widthPx = size.width,
                heightPx = size.height,
                prefs = prefs,
                colorSlot = slot,
                density = density,
            )
            CapsuleGeometry.renderStroke(
                canvas = drawContext.canvas.nativeCanvas,
                stroke = previewStroke,
                offsetX = 0f,
                offsetY = 0f,
                fillPaint = fillPaint,
                strokePaint = strokePaint,
                pathScratch = pathScratch,
                matrixScratch = matrixScratch,
            )
        }
    }
}

@Composable
fun HighlighterPopoverContent(
    prefs: InkFlowPrefs,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
        PopoverTitle("HIGHLIGHTER")
        val presets = listOf(14, 22, 32, 48)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { w ->
                PresetChip(
                    label = "$w",
                    active = abs(prefs.highlighterSize - w) <= 1,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdatePrefs { it.copy(highlighterSize = w) } },
                )
            }
        }
        InkSliderField(
            label = "Width",
            value = prefs.highlighterSize.toFloat(),
            range = 8f..64f,
            valueLabel = "${prefs.highlighterSize} px",
            onValueChange = { v -> onUpdatePrefs { it.copy(highlighterSize = v.roundToInt().coerceIn(8, 64)) } },
        )
        InkSliderField(
            label = "Layer Opacity",
            value = prefs.highlighterOpacity.toFloat(),
            range = 10f..85f,
            valueLabel = "${prefs.highlighterOpacity}%",
            onValueChange = { v -> onUpdatePrefs { it.copy(highlighterOpacity = v.roundToInt().coerceIn(10, 85)) } },
        )
    }
}

@Composable
fun EraserPopoverContent(
    prefs: InkFlowPrefs,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
    onClearAll: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        PopoverTitle("ERASER")
        SegmentedChoiceRow(
            options = listOf("Stroke" to EraserMode.STROKE, "Partial" to EraserMode.PARTIAL),
            selected = prefs.eraserMode,
            onSelect = { m -> onUpdatePrefs { it.copy(eraserMode = m) } },
        )
        InkSliderField(
            label = "Eraser Size",
            value = prefs.eraserSize.toFloat(),
            range = 6f..80f,
            valueLabel = "${prefs.eraserSize} px",
            onValueChange = { v -> onUpdatePrefs { it.copy(eraserSize = v.roundToInt().coerceIn(6, 80)) } },
        )
        InkSliderField(
            label = "Hold-to-Erase Delay",
            value = prefs.holdToEraseMs.toFloat(),
            range = 250f..1500f,
            valueLabel = "${prefs.holdToEraseMs} ms",
            onValueChange = { v -> onUpdatePrefs { it.copy(holdToEraseMs = ((v / 50f).roundToInt() * 50).coerceIn(250, 1500)) } },
        )
        InkSliderField(
            label = "Hold Stability Radius",
            value = prefs.holdTremorPx,
            range = 3.0f..20.0f,
            valueLabel = "%.1f px".format(prefs.holdTremorPx),
            onValueChange = { v -> onUpdatePrefs { it.copy(holdTremorPx = (v * 2f).roundToInt() / 2f) } },
        )

        HorizontalDivider(
            color = Color.White.copy(alpha = 0.12f),
            modifier = Modifier.padding(vertical = 8.dp),
        )

        InkToggleRow(
            label = "Scribble-to-Erase",
            sub = "Scratch back-and-forth over ink to erase",
            checked = prefs.scribbleToEraseEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(scribbleToEraseEnabled = v) } },
        )

        if (prefs.scribbleToEraseEnabled) {
            Spacer(Modifier.height(6.dp))
            Text("Scribble Erase Mode", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB))
            Spacer(Modifier.height(4.dp))
            SegmentedChoiceRow(
                options = listOf("Stroke" to EraserMode.STROKE, "Partial" to EraserMode.PARTIAL),
                selected = prefs.scribbleEraseMode,
                onSelect = { m -> onUpdatePrefs { it.copy(scribbleEraseMode = m) } },
            )
            Text("Scribble Sensitivity", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB))
            Spacer(Modifier.height(4.dp))
            SegmentedChoiceRow(
                options = listOf("Quick" to 2, "Balanced" to 3, "Strict" to 4),
                selected = prefs.scribbleMinReversals,
                onSelect = { n -> onUpdatePrefs { it.copy(scribbleMinReversals = n) } },
            )
        }

        DangerButton(label = "Clear All on Page", onClick = onClearAll)
    }
}

// ---- Reusable Styled Popover Primitives ----

@Composable
fun PopoverTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        color = Color(0xFF9CA3AF),
        modifier = Modifier.padding(bottom = 10.dp),
    )
}

@Composable
fun <T> SegmentedChoiceRow(
    options: List<Pair<String, T>>,
    selected: T,
    onSelect: (T) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        options.forEach { (label, value) ->
            val active = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(7.dp))
                    .background(if (active) InkCobalt else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) Color.White else Color(0xFFD1D5DB),
                )
            }
        }
    }
}

@Composable
fun PresetChip(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .height(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) InkCobalt.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.05f))
            .border(1.dp, if (active) InkCobalt else Color.White.copy(alpha = 0.14f), RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (active) Color.White else Color(0xFFE5E7EB),
        )
    }
}

@Composable
fun InkSliderField(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    valueLabel: String,
    onValueChange: (Float) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB))
            Text(valueLabel, style = MaterialTheme.typography.labelSmall, color = InkCobaltSoft, fontWeight = FontWeight.SemiBold)
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = InkCobaltSoft,
                activeTrackColor = InkCobalt,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f),
            ),
            modifier = Modifier.height(28.dp),
        )
    }
}

@Composable
fun InkToggleRow(
    label: String,
    sub: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(label, style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB))
            if (sub != null) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = InkCobalt,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color.White.copy(alpha = 0.20f),
                uncheckedBorderColor = Color.Transparent,
            ),
        )
    }
}

@Composable
fun DangerButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(InkCoral.copy(alpha = 0.15f))
            .border(1.dp, InkCoral.copy(alpha = 0.48f), RoundedCornerShape(9.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp),
            color = InkCoralSoft,
        )
    }
}
