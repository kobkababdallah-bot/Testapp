package com.example.inkflow.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.inkflow.model.ColorMath
import com.example.inkflow.model.GRID_SWATCHES
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarOrientation
import com.example.ui.theme.InkCobalt
import com.example.ui.theme.InkCobaltSoft
import com.example.ui.theme.InkMonoFamily
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ColorPopoverContent(
    prefs: InkFlowPrefs,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
    onUpdateActiveColor: (String, Float) -> Unit,
) {
    val writingTool = prefs.activeWritingTool()
    val slotIdx = prefs.activeColorIdx(writingTool)
    val slot = prefs.activeColorSlot(writingTool)
    val initRgb = remember(slot.hex) { ColorMath.hexToRgb(slot.hex) }
    val initHsv = remember(slot.hex) { ColorMath.rgbToHsv(initRgb.r, initRgb.g, initRgb.b) }

    var curH by remember(slotIdx, writingTool) { mutableFloatStateOf(initHsv.h) }
    var curS by remember(slotIdx, writingTool) { mutableFloatStateOf(initHsv.s) }
    var curV by remember(slotIdx, writingTool) { mutableFloatStateOf(initHsv.v) }
    var curA by remember(slotIdx, writingTool) { mutableFloatStateOf(slot.alpha) }

    fun formatCode(hex: String): String {
        return if (prefs.colorFormat == "rgb") {
            val rgb = ColorMath.hexToRgb(hex)
            "${rgb.r}, ${rgb.g}, ${rgb.b}"
        } else hex.uppercase()
    }

    var codeText by remember(slotIdx, writingTool, prefs.colorFormat) { mutableStateOf(formatCode(slot.hex)) }

    LaunchedEffect(slot.hex, prefs.colorFormat) {
        val parsed = ColorMath.parseColorCode(codeText)
        if (parsed == null || parsed.hex != slot.hex.uppercase()) {
            codeText = formatCode(slot.hex)
        }
    }

    fun emitHsv(h: Float, s: Float, v: Float, a: Float) {
        curH = h
        curS = s
        curV = v
        curA = a
        val rgb = ColorMath.hsvToRgb(h, s, v)
        val hex = ColorMath.rgbToHex(rgb.r, rgb.g, rgb.b)
        codeText = formatCode(hex)
        onUpdateActiveColor(hex, a)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 480.dp)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        PopoverTitle("${if (writingTool == ToolType.HIGHLIGHTER) "HIGHLIGHTER" else "PEN"} COLOR ${slotIdx + 1}")

        SegmentedChoiceRow(
            options = listOf("Grid" to "grid", "Sliders" to "sliders"),
            selected = prefs.colorTab,
            onSelect = { tab -> onUpdatePrefs { it.copy(colorTab = tab) } },
        )

        if (prefs.colorTab == "grid") {
            val rows = GRID_SWATCHES.chunked(6)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                rows.forEach { rowHexes ->
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        rowHexes.forEach { hex ->
                            val rgb = ColorMath.hexToRgb(hex)
                            val active = slot.hex.equals(hex, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Color(rgb.r, rgb.g, rgb.b))
                                    .border(
                                        width = if (active) 2.5.dp else 1.dp,
                                        color = if (active) InkCobalt else Color.White.copy(alpha = 0.16f),
                                        shape = RoundedCornerShape(8.dp),
                                    )
                                    .clickable {
                                        val hsv = ColorMath.rgbToHsv(rgb.r, rgb.g, rgb.b)
                                        emitHsv(hsv.h, hsv.s, hsv.v, curA)
                                    },
                            )
                        }
                    }
                }
            }
        } else {
            // Hue Track
            Text("Hue", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB), modifier = Modifier.padding(bottom = 5.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(22.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val rx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitHsv(rx * 359.99f, curS, curV, curA)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val rx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitHsv(rx * 359.99f, curS, curV, curA)
                        }
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color(0xFFFF0000),
                                Color(0xFFFFFF00),
                                Color(0xFF00FF00),
                                Color(0xFF00FFFF),
                                Color(0xFF0000FF),
                                Color(0xFFFF00FF),
                                Color(0xFFFF0000),
                            )
                        )
                    )
                    val cx = (curH / 360f) * size.width
                    drawCircle(Color.White, radius = size.height * 0.44f, center = Offset(cx, size.height * 0.5f))
                    val pure = ColorMath.hsvToRgb(curH, 1f, 1f)
                    drawCircle(Color(pure.r, pure.g, pure.b), radius = size.height * 0.30f, center = Offset(cx, size.height * 0.5f))
                }
            }

            Spacer(Modifier.height(10.dp))

            // 2D Saturation / Value Box
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(10.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            val rx = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ry = (offset.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitHsv(curH, rx, 1f - ry, curA)
                        }
                    }
                    .pointerInput(Unit) {
                        detectDragGestures { change, _ ->
                            change.consume()
                            val rx = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            val ry = (change.position.y / size.height.coerceAtLeast(1)).coerceIn(0f, 1f)
                            emitHsv(curH, rx, 1f - ry, curA)
                        }
                    },
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val pure = ColorMath.hsvToRgb(curH, 1f, 1f)
                    drawRect(color = Color(pure.r, pure.g, pure.b))
                    drawRect(brush = Brush.horizontalGradient(listOf(Color.White, Color.Transparent)))
                    drawRect(brush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
                    val hx = curS * size.width
                    val hy = (1f - curV) * size.height
                    drawCircle(Color.Black.copy(alpha = 0.6f), radius = 10.dp.toPx(), center = Offset(hx, hy))
                    drawCircle(Color.White, radius = 8.dp.toPx(), center = Offset(hx, hy))
                    val cur = ColorMath.hsvToRgb(curH, curS, curV)
                    drawCircle(Color(cur.r, cur.g, cur.b), radius = 5.5.dp.toPx(), center = Offset(hx, hy))
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // Opacity Track
        InkSliderField(
            label = "Opacity",
            value = curA * 100f,
            range = 0f..100f,
            valueLabel = "${(curA * 100f).roundToInt()}%",
            onValueChange = { pct -> emitHsv(curH, curS, curV, (pct.roundToInt() / 100f).coerceIn(0f, 1f)) },
        )

        // Bottom Preview + Format Toggle + Code Input
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            ColorDotSwatch(slot = slot, selected = false, sizeDp = 30)

            Box(
                modifier = Modifier
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(8.dp))
                    .clickable {
                        val nextFmt = if (prefs.colorFormat == "hex") "rgb" else "hex"
                        onUpdatePrefs { it.copy(colorFormat = nextFmt) }
                    }
                    .padding(horizontal = 9.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (prefs.colorFormat == "rgb") "RGB" else "HEX",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFFE5E7EB),
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(32.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(Color.Black.copy(alpha = 0.36f))
                    .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                BasicTextField(
                    value = codeText,
                    onValueChange = { next ->
                        codeText = next
                        ColorMath.parseColorCode(next)?.let { parsed ->
                            val rgb = ColorMath.hexToRgb(parsed.hex)
                            val hsv = ColorMath.rgbToHsv(rgb.r, rgb.g, rgb.b)
                            curH = hsv.h
                            curS = hsv.s
                            curV = hsv.v
                            if (parsed.alpha != null) curA = parsed.alpha
                            onUpdateActiveColor(parsed.hex, curA)
                        }
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.labelSmall.copy(
                        color = Color.White,
                        fontFamily = InkMonoFamily,
                        fontSize = 12.sp,
                    ),
                    cursorBrush = SolidColor(InkCobaltSoft),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
fun CollapsePopoverContent(
    prefs: InkFlowPrefs,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
    onCollapseNow: () -> Unit,
) {
    var exactText by remember(prefs.autoCollapseMs) { mutableStateOf(prefs.autoCollapseMs.toString()) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 500.dp)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        PopoverTitle("AUTO-COLLAPSE")

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(InkCobalt)
                .clickable(onClick = onCollapseNow)
                .padding(vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text("Collapse Toolbar Now", style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.sp), color = Color.White)
        }

        InkToggleRow(
            label = "Auto-Collapse When Unused",
            sub = "Collapses entire bar to edge tab after idle delay",
            checked = prefs.autoCollapseEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(autoCollapseEnabled = v) } },
        )

        val presets = listOf(1000, 3000, 5000, 10000)
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            presets.forEach { ms ->
                PresetChip(
                    label = "$ms",
                    active = prefs.autoCollapseMs == ms,
                    modifier = Modifier.weight(1f),
                    onClick = { onUpdatePrefs { it.copy(autoCollapseMs = ms) } },
                )
            }
        }

        InkSliderField(
            label = "Idle Delay",
            value = prefs.autoCollapseMs.coerceIn(500, 30000).toFloat(),
            range = 500f..30000f,
            valueLabel = "${prefs.autoCollapseMs} ms",
            onValueChange = { v ->
                val snapped = ((v / 250f).roundToInt() * 250).coerceIn(500, 30000)
                onUpdatePrefs { it.copy(autoCollapseMs = snapped) }
            },
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Exact Time", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(
                    modifier = Modifier
                        .width(86.dp)
                        .height(30.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(Color.Black.copy(alpha = 0.36f))
                        .border(1.dp, Color.White.copy(alpha = 0.18f), RoundedCornerShape(7.dp))
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    BasicTextField(
                        value = exactText,
                        onValueChange = { str ->
                            exactText = str.filter { it.isDigit() }.take(5)
                            val parsed = exactText.toIntOrNull()
                            if (parsed != null && parsed >= 250) {
                                onUpdatePrefs { it.copy(autoCollapseMs = parsed.coerceIn(250, 60000)) }
                            }
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = MaterialTheme.typography.labelSmall.copy(color = Color.White, fontFamily = InkMonoFamily),
                        cursorBrush = SolidColor(InkCobaltSoft),
                    )
                }
                Text("ms", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
            }
        }

        HorizontalDivider(color = Color.White.copy(alpha = 0.12f), modifier = Modifier.padding(vertical = 8.dp))
        PopoverTitle("COLLAPSED ARROW & POPUP")

        InkSliderField(
            label = "Arrow Transparency",
            value = prefs.edgeTabTransparency.toFloat(),
            range = 0f..100f,
            valueLabel = "${prefs.edgeTabTransparency}%",
            onValueChange = { v -> onUpdatePrefs { it.copy(edgeTabTransparency = ((v / 5f).roundToInt() * 5).coerceIn(0, 100)) } },
        )

        // Idle preview strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(9.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Idle look (brightens on tap)", style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
            Box(
                modifier = Modifier
                    .size(22.dp, 34.dp)
                    .alpha((1f - prefs.edgeTabTransparency / 100f).coerceIn(0.08f, 1f))
                    .clip(RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp))
                    .background(Color(0xFF18181C))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(topStart = 10.dp, bottomStart = 10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.ChevronLeft, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
        }

        InkSliderField(
            label = "Hover Hide Delay",
            value = prefs.radialHoverHideMs.toFloat(),
            range = 150f..2500f,
            valueLabel = "${prefs.radialHoverHideMs} ms",
            onValueChange = { v -> onUpdatePrefs { it.copy(radialHoverHideMs = ((v / 50f).roundToInt() * 50).coerceIn(150, 2500)) } },
        )

        InkSliderField(
            label = "Popup Arc Radius",
            value = prefs.radialRadiusPx.toFloat(),
            range = 64f..120f,
            valueLabel = "${prefs.radialRadiusPx} px",
            onValueChange = { v -> onUpdatePrefs { it.copy(radialRadiusPx = ((v / 2f).roundToInt() * 2).coerceIn(64, 120)) } },
        )
    }
}

@Composable
fun SettingsPopoverContent(
    prefs: InkFlowPrefs,
    arrangeMode: Boolean,
    onUpdatePrefs: ((InkFlowPrefs) -> InkFlowPrefs) -> Unit,
    onToggleArrangeMode: () -> Unit,
    onResetOrder: () -> Unit,
    onResetCanvasView: () -> Unit,
    onResetAllSettings: () -> Unit,
    onSaveScreenshot: () -> Unit = {},
    onClearAll: () -> Unit,
) {
    var advancedOpen by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 520.dp)
            .verticalScroll(rememberScrollState())
            .padding(12.dp),
    ) {
        PopoverTitle("SETTINGS")

        Text("Toolbar Orientation", style = MaterialTheme.typography.bodyMedium, color = Color(0xFFE5E7EB), modifier = Modifier.padding(bottom = 5.dp))
        SegmentedChoiceRow(
            options = listOf("Vertical" to ToolbarOrientation.VERTICAL, "Horizontal" to ToolbarOrientation.HORIZONTAL),
            selected = prefs.toolbarOrientation,
            onSelect = { o -> onUpdatePrefs { it.copy(toolbarOrientation = o) } },
        )

        InkToggleRow(
            label = "Stylus-Only Mode",
            sub = "On: Stylus writes, finger scrolls • Off: Touch & mouse draw",
            checked = prefs.stylusOnly,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(stylusOnly = v) } },
        )
        InkToggleRow(
            label = "Pressure Sensitivity",
            sub = "Dynamic ink width from S Pen force",
            checked = prefs.pressureEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(pressureEnabled = v) } },
        )
        InkToggleRow(
            label = "Auto-Save Per Page",
            sub = "Persist ink for each URL or paper canvas",
            checked = prefs.autoSave,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(autoSave = v) } },
        )
        InkToggleRow(
            label = "Hold-to-Erase",
            sub = "Silent long-press auto-returns on lift",
            checked = prefs.holdToEraseEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(holdToEraseEnabled = v) } },
        )
        InkToggleRow(
            label = "Scribble-to-Erase",
            sub = "Scratch rapidly over ink to erase",
            checked = prefs.scribbleToEraseEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(scribbleToEraseEnabled = v) } },
        )
        InkToggleRow(
            label = "3-Finger Infinite Canvas",
            sub = "3 fingers move ink any direction • 1 finger scrolls",
            checked = prefs.threeFingerCanvasScroll,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(threeFingerCanvasScroll = v) } },
        )
        InkToggleRow(
            label = "Pinch-to-Zoom (2 Fingers)",
            sub = "Zooms canvas smoothly from 0.35x to 5.0x",
            checked = prefs.twoFingerZoom,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(twoFingerZoom = v) } },
        )
        InkToggleRow(
            label = "Haptic Feedback",
            sub = "Subtle vibration on erase & icon lift",
            checked = prefs.hapticsEnabled,
            onCheckedChange = { v -> onUpdatePrefs { it.copy(hapticsEnabled = v) } },
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            SecondaryPillButton(
                label = if (arrangeMode) "Done Arranging" else "Arrange Icons",
                accent = true,
                modifier = Modifier.weight(1f),
                onClick = onToggleArrangeMode,
            )
            SecondaryPillButton(
                label = "Reset Order",
                accent = false,
                modifier = Modifier.weight(1f),
                onClick = onResetOrder,
            )
        }

        Spacer(Modifier.height(6.dp))
        SecondaryPillButton(
            label = "Save Screenshot with Ink (PNG)",
            accent = true,
            modifier = Modifier.fillMaxWidth(),
            onClick = onSaveScreenshot,
        )

        // Expandable Advanced & Performance
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(9.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(9.dp))
                .clickable { advancedOpen = !advancedOpen }
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Advanced & Performance", style = MaterialTheme.typography.labelMedium, color = InkCobaltSoft)
            Text(if (advancedOpen) "▾" else "▸", color = InkCobaltSoft)
        }

        if (advancedOpen) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
            ) {
                InkToggleRow(
                    label = "Stylus Tip Prediction",
                    sub = "Reduces perceived latency on fast S Pen strokes",
                    checked = prefs.stylusPrediction,
                    onCheckedChange = { v -> onUpdatePrefs { it.copy(stylusPrediction = v) } },
                )

                Text(
                    "Render Quality (DPR): ${"%.1f".format(prefs.maxDpr)}x",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFE5E7EB),
                    modifier = Modifier.padding(top = 4.dp, bottom = 5.dp),
                )
                SegmentedChoiceRow(
                    options = listOf("1.0x Fast" to 1.0f, "1.5x Bal" to 1.5f, "2.0x Crisp" to 2.0f),
                    selected = when {
                        abs(prefs.maxDpr - 1.0f) < 0.05f -> 1.0f
                        abs(prefs.maxDpr - 1.5f) < 0.05f -> 1.5f
                        else -> 2.0f
                    },
                    onSelect = { d -> onUpdatePrefs { it.copy(maxDpr = d) } },
                )

                InkSliderField(
                    label = "Toolbar Opacity",
                    value = prefs.toolbarOpacity.toFloat(),
                    range = 40f..100f,
                    valueLabel = "${prefs.toolbarOpacity}%",
                    onValueChange = { v -> onUpdatePrefs { it.copy(toolbarOpacity = ((v / 5f).roundToInt() * 5).coerceIn(40, 100)) } },
                )
                InkSliderField(
                    label = "Light-Touch Floor",
                    value = prefs.pressureFloor.toFloat(),
                    range = 0f..25f,
                    valueLabel = "${prefs.pressureFloor}%",
                    onValueChange = { v -> onUpdatePrefs { it.copy(pressureFloor = v.roundToInt().coerceIn(0, 25)) } },
                )
                InkSliderField(
                    label = "Drag-Hold Delay",
                    value = prefs.dragHoldMs.toFloat(),
                    range = 150f..700f,
                    valueLabel = "${prefs.dragHoldMs} ms",
                    onValueChange = { v -> onUpdatePrefs { it.copy(dragHoldMs = ((v / 25f).roundToInt() * 25).coerceIn(150, 700)) } },
                )
                InkSliderField(
                    label = "Eraser Ring Hide",
                    value = prefs.hoverRingHideMs.toFloat(),
                    range = 60f..500f,
                    valueLabel = "${prefs.hoverRingHideMs} ms",
                    onValueChange = { v -> onUpdatePrefs { it.copy(hoverRingHideMs = ((v / 20f).roundToInt() * 20).coerceIn(60, 500)) } },
                )
                InkSliderField(
                    label = "Undo History Limit",
                    value = prefs.maxHistory.toFloat(),
                    range = 15f..150f,
                    valueLabel = "${prefs.maxHistory}",
                    onValueChange = { v -> onUpdatePrefs { it.copy(maxHistory = ((v / 5f).roundToInt() * 5).coerceIn(15, 150)) } },
                )
                InkSliderField(
                    label = "3-Finger Scroll Speed",
                    value = prefs.canvasScrollSpeed.toFloat(),
                    range = 50f..200f,
                    valueLabel = "${prefs.canvasScrollSpeed}%",
                    onValueChange = { v -> onUpdatePrefs { it.copy(canvasScrollSpeed = ((v / 10f).roundToInt() * 10).coerceIn(50, 200)) } },
                )
                InkSliderField(
                    label = "Auto-Save Delay",
                    value = prefs.autoSaveDebounceMs.toFloat(),
                    range = 300f..5000f,
                    valueLabel = "${prefs.autoSaveDebounceMs} ms",
                    onValueChange = { v -> onUpdatePrefs { it.copy(autoSaveDebounceMs = ((v / 100f).roundToInt() * 100).coerceIn(300, 5000)) } },
                )

                Spacer(Modifier.height(4.dp))
                SecondaryPillButton(
                    label = "Return Canvas to Original View",
                    accent = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onResetCanvasView,
                )
                Spacer(Modifier.height(6.dp))
                SecondaryPillButton(
                    label = "Reset All Settings to Defaults",
                    accent = false,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = onResetAllSettings,
                )
            }
        }

        DangerButton(label = "Clear All on Page", onClick = onClearAll)
    }
}

@Composable
private fun SecondaryPillButton(
    label: String,
    accent: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(if (accent) InkCobalt.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.08f))
            .border(
                1.dp,
                if (accent) InkCobalt.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.16f),
                RoundedCornerShape(9.dp),
            )
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp, horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (accent) Color(0xFFBFDBFE) else Color(0xFFE5E7EB),
            maxLines = 1,
        )
    }
}
