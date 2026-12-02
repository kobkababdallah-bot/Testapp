package com.example.inkflow.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AutoFixOff
import androidx.compose.material.icons.filled.BorderColor
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Create
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardDoubleArrowRight
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Straighten
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.graphics.Rect
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.inkflow.model.COLOR_SLOT_COUNT
import com.example.inkflow.model.ColorSlot
import com.example.inkflow.model.InkFlowPrefs
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.PopoverKind
import com.example.inkflow.model.RadialItemId
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.ToolbarItemId
import com.example.inkflow.model.ToolbarOrientation
import com.example.inkflow.ui.InkUiState
import com.example.ui.theme.InkCobalt
import com.example.ui.theme.InkCobaltBright
import com.example.ui.theme.InkCoral
import com.example.ui.theme.InkCoralSoft
import com.example.ui.theme.InkMint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

fun penStyleIcon(style: PenStyle): ImageVector = when (style) {
    PenStyle.FOUNTAIN -> Icons.Default.Draw
    PenStyle.BALLPOINT -> Icons.Default.Edit
    PenStyle.MONOLINE -> Icons.Default.Straighten
    PenStyle.CALLIGRAPHY -> Icons.Default.Create
    PenStyle.BRUSH -> Icons.Default.Brush
    PenStyle.PENCIL -> Icons.Default.BorderColor
}

@Composable
fun InkFlowFloatingOverlay(
    state: InkUiState,
    onSelectTool: (ToolType) -> Unit,
    onTogglePopover: (PopoverKind) -> Unit,
    onQuickColorTap: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearAll: () -> Unit,
    onTogglePower: () -> Unit,
    onCollapseAllNow: () -> Unit,
    onExpandFromEdge: () -> Unit,
    onToggleLowerCollapse: () -> Unit,
    onToggleRadial: () -> Unit,
    onHoverRadial: (Boolean) -> Unit = {},
    onUpdateToolbarRatio: (Float, Float) -> Unit,
    onMoveArrangeItem: (ToolbarItemId, Int) -> Unit,
    onDragReorderItem: (ToolbarItemId, Int, Boolean?) -> Unit = { _, _, _ -> },
    onReorderRadial: (Int, Int) -> Unit = { _, _ -> },
    onFinishArrange: () -> Unit,
    onToolbarActivity: () -> Unit,
    onExclusionRectsChanged: (List<Rect>) -> Unit = {},
    popoverContent: @Composable (PopoverKind) -> Unit,
    modifier: Modifier = Modifier,
) {
    val prefs = state.prefs
    val density = LocalDensity.current
    var hoverExitPending by remember { mutableStateOf(false) }

    LaunchedEffect(hoverExitPending, prefs.radialHoverHideMs) {
        if (hoverExitPending) {
            kotlinx.coroutines.delay(prefs.radialHoverHideMs.coerceIn(80, 2500).toLong())
            hoverExitPending = false
            onHoverRadial(false)
        }
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize().safeDrawingPadding()) {
        val containerW = with(density) { maxWidth.toPx() }.coerceAtLeast(240f)
        val containerH = with(density) { maxHeight.toPx() }.coerceAtLeast(240f)
        val padPx = with(density) { 8.dp.toPx() }
        val isHoriz = prefs.toolbarOrientation == ToolbarOrientation.HORIZONTAL

        var pillW by remember(isHoriz) { mutableIntStateOf(with(density) { (if (isHoriz) 340.dp else 52.dp).roundToPx() }) }
        var pillH by remember(isHoriz) { mutableIntStateOf(with(density) { (if (isHoriz) 52.dp else 380.dp).roundToPx() }) }

        var dragOffsetX by remember { mutableFloatStateOf(0f) }
        var dragOffsetY by remember { mutableFloatStateOf(0f) }

        val maxPillX = max(padPx, containerW - pillW - padPx)
        val maxPillY = max(padPx, containerH - pillH - padPx)
        val basePillX = (padPx + prefs.toolbarXRatio * max(0f, maxPillX - padPx)).coerceIn(padPx, maxPillX)
        val basePillY = (padPx + prefs.toolbarYRatio * max(0f, maxPillY - padPx)).coerceIn(padPx, maxPillY)
        val pillX = (basePillX + dragOffsetX).coerceIn(padPx, maxPillX)
        val pillY = (basePillY + dragOffsetY).coerceIn(padPx, maxPillY)

        // Anchor calculation for collapsed Edge Tab
        val approxX = prefs.toolbarXRatio * max(1f, containerW - with(density) { 40.dp.toPx() })
        val approxY = prefs.toolbarYRatio * max(1f, containerH - with(density) { 40.dp.toPx() })
        val edgeAnchor = when {
            approxX <= with(density) { 18.dp.toPx() } -> "left"
            approxX >= containerW - with(density) { 58.dp.toPx() } -> "right"
            approxY <= with(density) { 18.dp.toPx() } -> "top"
            approxY >= containerH - with(density) { 58.dp.toPx() } -> "bottom"
            else -> "float"
        }

        // ---- Expanded Floating Pill Toolbar ----
        if (!prefs.allCollapsed) {
            val pillAlpha = (prefs.toolbarOpacity.coerceIn(40, 100) / 100f) * if (prefs.enabled) 1f else 0.72f
            val borderColor = if (state.arrangeMode) InkCobaltBright else Color.White.copy(alpha = 0.14f)

            Box(
                modifier = Modifier
                    .offset { IntOffset(pillX.roundToInt(), pillY.roundToInt()) }
                    .onSizeChanged {
                        if (it.width > 0 && it.height > 0) {
                            pillW = it.width
                            pillH = it.height
                        }
                    }
                    .onGloballyPositioned { coords ->
                        val b = coords.boundsInWindow()
                        onExclusionRectsChanged(
                            listOf(Rect(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt()))
                        )
                    }
                    .shadow(14.dp, RoundedCornerShape(26.dp), ambientColor = Color.Black, spotColor = Color.Black)
                    .clip(RoundedCornerShape(26.dp))
                    .background(Color(0xFF16161B).copy(alpha = pillAlpha))
                    .border(if (state.arrangeMode) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(26.dp))
                    .padding(horizontal = if (isHoriz) 6.dp else 4.dp, vertical = if (isHoriz) 4.dp else 6.dp)
                    .testTag("floating_toolbar_pill"),
            ) {
                val gripModifier = Modifier
                    .pointerInput(containerW, containerH, pillW, pillH, prefs.toolbarXRatio, prefs.toolbarYRatio) {
                        detectDragGestures(
                            onDragStart = { onToolbarActivity() },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                dragOffsetX += dragAmount.x
                                dragOffsetY += dragAmount.y
                            },
                            onDragEnd = {
                                val finalX = (basePillX + dragOffsetX).coerceIn(padPx, maxPillX)
                                val finalY = (basePillY + dragOffsetY).coerceIn(padPx, maxPillY)
                                val spanX = max(1f, maxPillX - padPx)
                                val spanY = max(1f, maxPillY - padPx)
                                val snapMargin = with(density) { 12.dp.toPx() }
                                val snappedX = when {
                                    finalX <= padPx + snapMargin -> 0f
                                    finalX >= maxPillX - snapMargin -> 1f
                                    else -> ((finalX - padPx) / spanX).coerceIn(0f, 1f)
                                }
                                val snappedY = when {
                                    finalY <= padPx + snapMargin -> 0f
                                    finalY >= maxPillY - snapMargin -> 1f
                                    else -> ((finalY - padPx) / spanY).coerceIn(0f, 1f)
                                }
                                dragOffsetX = 0f
                                dragOffsetY = 0f
                                onUpdateToolbarRatio(snappedX, snappedY)
                            },
                            onDragCancel = {
                                dragOffsetX = 0f
                                dragOffsetY = 0f
                            },
                        )
                    }

                val showLower = !prefs.lowerCollapsed || state.arrangeMode
                val renderContent: @Composable () -> Unit = {
                    // Drag Grip
                    Box(
                        modifier = gripModifier
                            .size(if (isHoriz) 22.dp else 36.dp, if (isHoriz) 36.dp else 22.dp)
                            .testTag("toolbar_drag_grip"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.DragIndicator,
                            contentDescription = stringResource(R.string.cd_drag_toolbar),
                            tint = Color.White.copy(alpha = 0.45f),
                            modifier = Modifier
                                .size(18.dp)
                                .rotate(if (isHoriz) 0f else 90f),
                        )
                    }

                    // Upper section
                    prefs.upperOrder.forEach { itemId ->
                        ToolbarItemSlot(
                            itemId = itemId,
                            state = state,
                            isHoriz = isHoriz,
                            onSelectTool = onSelectTool,
                            onTogglePopover = onTogglePopover,
                            onQuickColorTap = onQuickColorTap,
                            onUndo = onUndo,
                            onRedo = onRedo,
                            onClearAll = onClearAll,
                            onTogglePower = onTogglePower,
                            onCollapseAllNow = onCollapseAllNow,
                            onMoveArrangeItem = onMoveArrangeItem,
                            onToolbarActivity = onToolbarActivity,
                        )
                    }

                    // Divider
                    Box(
                        modifier = Modifier
                            .padding(vertical = if (isHoriz) 0.dp else 2.dp, horizontal = if (isHoriz) 2.dp else 0.dp)
                            .size(width = if (isHoriz) 1.dp else 26.dp, height = if (isHoriz) 26.dp else 1.dp)
                            .background(Color.White.copy(alpha = 0.16f)),
                    )

                    // Lower Collapse Chevron
                    Box(
                        modifier = Modifier
                            .size(if (isHoriz) 26.dp else 36.dp, if (isHoriz) 36.dp else 24.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                onToolbarActivity()
                                if (state.arrangeMode) onFinishArrange() else onToggleLowerCollapse()
                            }
                            .testTag("toolbar_lower_collapse_btn"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (showLower) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                            contentDescription = stringResource(R.string.cd_collapse_lower),
                            tint = Color.White.copy(alpha = 0.65f),
                            modifier = Modifier
                                .size(18.dp)
                                .rotate(if (isHoriz) -90f else 0f),
                        )
                    }

                    // Lower section
                    if (showLower) {
                        prefs.lowerOrder.forEach { itemId ->
                            ToolbarItemSlot(
                                itemId = itemId,
                                state = state,
                                isHoriz = isHoriz,
                                onSelectTool = onSelectTool,
                                onTogglePopover = onTogglePopover,
                                onQuickColorTap = onQuickColorTap,
                                onUndo = onUndo,
                                onRedo = onRedo,
                                onClearAll = onClearAll,
                                onTogglePower = onTogglePower,
                                onCollapseAllNow = onCollapseAllNow,
                                onMoveArrangeItem = onMoveArrangeItem,
                                onToolbarActivity = onToolbarActivity,
                            )
                        }
                    }

                    // Arrange mode done button
                    if (state.arrangeMode) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF10B981))
                                .clickable { onFinishArrange() }
                                .testTag("arrange_done_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Default.Check,
                                contentDescription = stringResource(R.string.cd_arrange_done),
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                if (isHoriz) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) { renderContent() }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) { renderContent() }
                }
            }
        }

        // ---- Collapsed Edge Tab + Spring Radial Quick Menu ----
        if (prefs.allCollapsed) {
            var edgeDragDx by remember { mutableFloatStateOf(0f) }
            var edgeDragDy by remember { mutableFloatStateOf(0f) }

            val tabWdp = when (edgeAnchor) {
                "top", "bottom" -> 56.dp
                "float" -> 42.dp
                else -> 26.dp
            }
            val tabHdp = when (edgeAnchor) {
                "top", "bottom" -> 26.dp
                "float" -> 42.dp
                else -> 56.dp
            }
            val tabW = with(density) { tabWdp.toPx() }
            val tabH = with(density) { tabHdp.toPx() }

            val baseTabX = when (edgeAnchor) {
                "left" -> 0f
                "right" -> max(0f, containerW - tabW)
                else -> (prefs.toolbarXRatio * max(0f, containerW - tabW)).coerceIn(padPx, max(padPx, containerW - tabW - padPx))
            }
            val baseTabY = when (edgeAnchor) {
                "top" -> 0f
                "bottom" -> max(0f, containerH - tabH)
                else -> (prefs.toolbarYRatio * max(0f, containerH - tabH)).coerceIn(padPx, max(padPx, containerH - tabH - padPx))
            }
            val tabX = (baseTabX + edgeDragDx).coerceIn(0f, max(0f, containerW - tabW))
            val tabY = (baseTabY + edgeDragDy).coerceIn(0f, max(0f, containerH - tabH))

            val radiusPx = with(density) { prefs.radialRadiusPx.coerceIn(64, 120).dp.toPx() }
            val radCenterX = when (edgeAnchor) {
                "right" -> containerW - with(density) { 12.dp.toPx() }
                "left" -> with(density) { 12.dp.toPx() }
                else -> (tabX + tabW * 0.5f).coerceIn(radiusPx + 26f, max(radiusPx + 26f, containerW - radiusPx - 26f))
            }
            val radCenterY = when (edgeAnchor) {
                "top" -> with(density) { 12.dp.toPx() }
                "bottom" -> containerH - with(density) { 12.dp.toPx() }
                else -> (tabY + tabH * 0.5f).coerceIn(radiusPx + 26f, max(radiusPx + 26f, containerH - radiusPx - 26f))
            }

            // Radial Quick Menu Orbs
            val radProgress by animateFloatAsState(
                targetValue = if (state.radialOpen) 1f else 0f,
                animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
                label = "radial_anim",
            )
            if (radProgress > 0.02f) {
                val order = prefs.radialOrder
                val count = order.size
                val fullCircle = edgeAnchor == "float"
                val (startDeg, endDeg) = when (edgeAnchor) {
                    "right" -> -106f to -254f
                    "left" -> -74f to 74f
                    "top" -> 16f to 164f
                    "bottom" -> -16f to -164f
                    else -> -90f to 270f
                }
                val pal = prefs.activePalette()
                val activeColorIdx = prefs.activeColorIdx()
                val orbSizePx = with(density) { 42.dp.toPx() }
                val uiAlpha = prefs.toolbarOpacity.coerceIn(40, 100) / 100f

                order.forEachIndexed { idx, itemId ->
                    val deg = if (fullCircle) {
                        -90f + (360f * idx) / count
                    } else {
                        startDeg + (endDeg - startDeg) * if (count > 1) idx.toFloat() / (count - 1) else 0.5f
                    }
                    val rad = deg * PI / 180.0
                    val ox = radCenterX + (cos(rad) * radiusPx * radProgress).toFloat() - orbSizePx * 0.5f
                    val oy = radCenterY + (sin(rad) * radiusPx * radProgress).toFloat() - orbSizePx * 0.5f

                    val isClear = itemId == RadialItemId.CLEAR_ALL
                    val colorSlotIdx = when (itemId) {
                        RadialItemId.COLOR_0 -> 0
                        RadialItemId.COLOR_1 -> 1
                        RadialItemId.COLOR_2 -> 2
                        RadialItemId.COLOR_3 -> 3
                        else -> -1
                    }
                    val isSelected = !isClear && colorSlotIdx == activeColorIdx && prefs.activeTool != ToolType.ERASER
                    val pageEmpty = state.strokeCount == 0 && !state.isCanvasExpanded

                    Box(
                        modifier = Modifier
                            .offset { IntOffset(ox.roundToInt(), oy.roundToInt()) }
                            .size(42.dp)
                            .alpha(radProgress * if (isClear && pageEmpty) 0.40f else 1f)
                            .shadow(10.dp, CircleShape)
                            .clip(CircleShape)
                            .background(Color(0xFF1A1A20).copy(alpha = uiAlpha))
                            .border(
                                width = if (isSelected) 2.5.dp else 1.dp,
                                color = when {
                                    isSelected -> InkCobalt
                                    isClear -> InkCoral.copy(alpha = 0.45f)
                                    else -> Color.White.copy(alpha = 0.22f)
                                },
                                shape = CircleShape,
                            )
                            .clickable(enabled = !isClear || !pageEmpty) {
                                if (isClear) onClearAll() else onQuickColorTap(colorSlotIdx)
                            }
                            .testTag("radial_orb_${itemId.id}"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isClear) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.cd_clear_all),
                                tint = InkCoralSoft,
                                modifier = Modifier.size(20.dp),
                            )
                        } else {
                            ColorDotSwatch(
                                slot = pal[colorSlotIdx],
                                selected = isSelected,
                                sizeDp = 24,
                            )
                        }
                    }
                }
            }

            // Edge Tab Pill
            val tabShape = when (edgeAnchor) {
                "right" -> RoundedCornerShape(topStart = 13.dp, bottomStart = 13.dp)
                "left" -> RoundedCornerShape(topEnd = 13.dp, bottomEnd = 13.dp)
                "top" -> RoundedCornerShape(bottomStart = 13.dp, bottomEnd = 13.dp)
                "bottom" -> RoundedCornerShape(topStart = 13.dp, topEnd = 13.dp)
                else -> CircleShape
            }
            val idleAlpha = (1f - prefs.edgeTabTransparency.coerceIn(0, 100) / 100f).coerceIn(0.12f, 1f)
            val tabAlpha = if (state.radialOpen) 1f else idleAlpha

            Box(
                modifier = Modifier
                    .offset { IntOffset(tabX.roundToInt(), tabY.roundToInt()) }
                    .onGloballyPositioned { coords ->
                        val b = coords.boundsInWindow()
                        onExclusionRectsChanged(
                            listOf(Rect(b.left.roundToInt(), b.top.roundToInt(), b.right.roundToInt(), b.bottom.roundToInt()))
                        )
                    }
                    .size(tabWdp, tabHdp)
                    .alpha(tabAlpha)
                    .shadow(8.dp, tabShape)
                    .clip(tabShape)
                    .background(if (state.radialOpen) InkCobalt else Color(0xFF18181C).copy(alpha = 0.94f))
                    .border(1.dp, if (state.radialOpen) InkCobaltBright else Color.White.copy(alpha = 0.20f), tabShape)
                    .pointerInput(edgeAnchor, prefs.radialHoverHideMs) {
                        awaitPointerEventScope {
                            while (true) {
                                val ev = awaitPointerEvent()
                                val isStylusOrMouse = ev.changes.any {
                                    it.type == PointerType.Stylus || it.type == PointerType.Mouse
                                }
                                if (isStylusOrMouse) {
                                    when (ev.type) {
                                        PointerEventType.Enter, PointerEventType.Move -> {
                                            hoverExitPending = false
                                            onHoverRadial(true)
                                        }
                                        PointerEventType.Exit -> {
                                            hoverExitPending = true
                                        }
                                    }
                                }
                            }
                        }
                    }
                    .pointerInput(edgeAnchor, containerW, containerH) {
                        detectTapGestures(
                            onTap = { onToggleRadial() },
                            onLongPress = { onExpandFromEdge() },
                            onDoubleTap = { onExpandFromEdge() },
                        )
                    }
                    .pointerInput(edgeAnchor, containerW, containerH, prefs.toolbarXRatio, prefs.toolbarYRatio) {
                        detectDragGestures(
                            onDrag = { change, amt ->
                                change.consume()
                                edgeDragDx += amt.x
                                edgeDragDy += amt.y
                            },
                            onDragEnd = {
                                val nx = (baseTabX + edgeDragDx).coerceIn(0f, max(1f, containerW - tabW))
                                val ny = (baseTabY + edgeDragDy).coerceIn(0f, max(1f, containerH - tabH))
                                val maxX = max(1f, containerW - tabW)
                                val maxY = max(1f, containerH - tabH)
                                val snap = with(density) { 16.dp.toPx() }
                                val sx = if (nx <= snap) 0f else if (nx >= maxX - snap) 1f else (nx / maxX).coerceIn(0f, 1f)
                                val sy = if (ny <= snap) 0f else if (ny >= maxY - snap) 1f else (ny / maxY).coerceIn(0f, 1f)
                                edgeDragDx = 0f
                                edgeDragDy = 0f
                                onUpdateToolbarRatio(sx, sy)
                            },
                            onDragCancel = {
                                edgeDragDx = 0f
                                edgeDragDy = 0f
                            },
                        )
                    }
                    .testTag("collapsed_edge_tab"),
                contentAlignment = Alignment.Center,
            ) {
                val iconRot = when {
                    state.radialOpen -> 0f
                    edgeAnchor == "left" -> 180f
                    edgeAnchor == "top" -> -90f
                    edgeAnchor == "bottom" -> 90f
                    else -> 0f
                }
                Icon(
                    imageVector = if (state.radialOpen) Icons.Default.Close else Icons.Default.ChevronLeft,
                    contentDescription = stringResource(R.string.cd_edge_tab),
                    tint = Color.White,
                    modifier = Modifier
                        .size(18.dp)
                        .rotate(iconRot),
                )
            }

            // Quick Expand button next to pinned Edge Tab
            if (state.radialOpen) {
                val exSize = with(density) { 32.dp.toPx() }
                val exGap = with(density) { 8.dp.toPx() }
                val exX = when (edgeAnchor) {
                    "left", "right" -> tabX
                    else -> if (tabX + tabW + exGap + exSize <= containerW) tabX + tabW + exGap else max(4f, tabX - exGap - exSize)
                }
                val exY = when (edgeAnchor) {
                    "left", "right" -> if (tabY + tabH + exGap + exSize <= containerH) tabY + tabH + exGap else max(4f, tabY - exGap - exSize)
                    else -> tabY
                }
                Box(
                    modifier = Modifier
                        .offset { IntOffset(exX.roundToInt(), exY.roundToInt()) }
                        .size(32.dp)
                        .shadow(8.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color(0xFF18181C).copy(alpha = 0.94f))
                        .border(1.dp, InkCobaltBright.copy(alpha = 0.7f), CircleShape)
                        .clickable { onExpandFromEdge() }
                        .testTag("edge_expand_toolbar_btn"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.ChevronLeft,
                        contentDescription = stringResource(R.string.cd_expand_toolbar),
                        tint = InkCobaltBright,
                        modifier = Modifier
                            .size(18.dp)
                            .rotate(if (edgeAnchor == "left") 180f else 0f),
                    )
                }
            }
        }

        // ---- Anchored Popover Panel ----
        AnimatedVisibility(
            visible = state.activePopover != null,
            enter = fadeIn() + scaleIn(initialScale = 0.94f),
            exit = fadeOut() + scaleOut(targetScale = 0.94f),
        ) {
            state.activePopover?.let { kind ->
                val popW = with(density) { 272.dp.toPx() }
                val popMaxH = (containerH - with(density) { 32.dp.toPx() }).coerceAtLeast(200f)
                val popLeft = if (prefs.allCollapsed) {
                    val cx = prefs.toolbarXRatio * containerW
                    if (cx > containerW * 0.5f) (cx - popW - with(density) { 48.dp.toPx() }) else (cx + with(density) { 48.dp.toPx() })
                } else if (isHoriz) {
                    pillX + (pillW - popW) * 0.5f
                } else {
                    if (pillX > containerW * 0.5f) (pillX - popW - with(density) { 10.dp.toPx() }) else (pillX + pillW + with(density) { 10.dp.toPx() })
                }.coerceIn(padPx, max(padPx, containerW - popW - padPx))

                val popTop = if (isHoriz && !prefs.allCollapsed) {
                    val below = pillY + pillH + with(density) { 10.dp.toPx() }
                    if (below + with(density) { 260.dp.toPx() } < containerH) below else padPx
                } else {
                    pillY.coerceIn(padPx, max(padPx, containerH - with(density) { 320.dp.toPx() }))
                }

                Box(
                    modifier = Modifier
                        .offset { IntOffset(popLeft.roundToInt(), popTop.roundToInt()) }
                        .width(272.dp)
                        .shadow(20.dp, RoundedCornerShape(18.dp), ambientColor = Color.Black, spotColor = Color.Black)
                        .clip(RoundedCornerShape(18.dp))
                        .background(Color(0xF716161B))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                        .testTag("popover_${kind.name.lowercase()}"),
                ) {
                    popoverContent(kind)
                }
            }
        }
    }
}

@Composable
private fun ToolbarItemSlot(
    itemId: ToolbarItemId,
    state: InkUiState,
    isHoriz: Boolean,
    onSelectTool: (ToolType) -> Unit,
    onTogglePopover: (PopoverKind) -> Unit,
    onQuickColorTap: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onClearAll: () -> Unit,
    onTogglePower: () -> Unit,
    onCollapseAllNow: () -> Unit,
    onMoveArrangeItem: (ToolbarItemId, Int) -> Unit,
    onToolbarActivity: () -> Unit,
) {
    val prefs = state.prefs
    val activeVisualTool = state.visualToolOverride ?: prefs.activeTool

    if (itemId == ToolbarItemId.REDO && !state.canRedo && !state.arrangeMode) return

    val arrangeBorder = if (state.arrangeMode) {
        Modifier.border(1.dp, InkCobaltBright.copy(alpha = 0.5f), RoundedCornerShape(14.dp))
    } else Modifier

    val handleClick: (() -> Unit) -> Unit = { normalAction ->
        onToolbarActivity()
        if (state.arrangeMode) {
            onMoveArrangeItem(itemId, -1)
        } else {
            normalAction()
        }
    }

    when (itemId) {
        ToolbarItemId.PEN -> PillIconButton(
            icon = penStyleIcon(prefs.penStyle),
            contentDescription = stringResource(R.string.cd_pen_tool),
            active = activeVisualTool == ToolType.PEN,
            testTag = "tool_pen_button",
            modifier = arrangeBorder,
            onClick = {
                handleClick {
                    if (prefs.activeTool == ToolType.PEN) onTogglePopover(PopoverKind.PEN)
                    else onSelectTool(ToolType.PEN)
                }
            },
        )

        ToolbarItemId.HIGHLIGHTER -> PillIconButton(
            icon = Icons.Default.BorderColor,
            contentDescription = stringResource(R.string.cd_highlighter_tool),
            active = activeVisualTool == ToolType.HIGHLIGHTER,
            testTag = "tool_highlighter_button",
            modifier = arrangeBorder,
            onClick = {
                handleClick {
                    if (prefs.activeTool == ToolType.HIGHLIGHTER) onTogglePopover(PopoverKind.HIGHLIGHTER)
                    else onSelectTool(ToolType.HIGHLIGHTER)
                }
            },
        )

        ToolbarItemId.ERASER -> PillIconButton(
            icon = Icons.Default.AutoFixOff,
            contentDescription = stringResource(R.string.cd_eraser_tool),
            active = activeVisualTool == ToolType.ERASER,
            testTag = "tool_eraser_button",
            modifier = arrangeBorder,
            onClick = {
                handleClick {
                    if (prefs.activeTool == ToolType.ERASER) onTogglePopover(PopoverKind.ERASER)
                    else onSelectTool(ToolType.ERASER)
                }
            },
        )

        ToolbarItemId.SIZE -> {
            val (raw, maxRef, dotColor) = when (prefs.activeTool) {
                ToolType.HIGHLIGHTER -> Triple(prefs.highlighterSize.toFloat(), 64f, prefs.activeColorSlot(ToolType.HIGHLIGHTER).toComposeColor())
                ToolType.ERASER -> Triple(prefs.eraserSize.toFloat(), 80f, Color(0xFFD1D5DB))
                ToolType.PEN -> Triple(prefs.penSize, 20f, prefs.activeColorSlot(ToolType.PEN).toComposeColor())
            }
            val dotDp = (6f + (raw / maxRef) * 14f).coerceIn(6f, 20f).dp
            Box(
                modifier = arrangeBorder
                    .size(if (isHoriz) 32.dp else 38.dp, if (isHoriz) 38.dp else 30.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable {
                        handleClick {
                            val target = when (prefs.activeTool) {
                                ToolType.ERASER -> PopoverKind.ERASER
                                ToolType.HIGHLIGHTER -> PopoverKind.HIGHLIGHTER
                                ToolType.PEN -> PopoverKind.PEN
                            }
                            onTogglePopover(target)
                        }
                    }
                    .testTag("tool_size_indicator"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(dotDp)
                        .clip(CircleShape)
                        .background(dotColor)
                        .border(1.5.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                )
            }
        }

        ToolbarItemId.COLORS -> {
            val pal = prefs.activePalette()
            val selIdx = prefs.activeColorIdx()
            val dotsContent: @Composable () -> Unit = {
                for (i in 0 until COLOR_SLOT_COUNT) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clickable {
                                handleClick { onQuickColorTap(i) }
                            }
                            .testTag("quick_color_$i")
                            .semantics { contentDescription = "Quick color ${i + 1}" },
                        contentAlignment = Alignment.Center,
                    ) {
                        ColorDotSwatch(
                            slot = pal[i],
                            selected = i == selIdx && prefs.activeTool != ToolType.ERASER,
                            sizeDp = 22,
                        )
                    }
                }
            }
            if (isHoriz) {
                Row(
                    modifier = arrangeBorder.padding(horizontal = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { dotsContent() }
            } else {
                Column(
                    modifier = arrangeBorder.padding(vertical = 2.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) { dotsContent() }
            }
        }

        ToolbarItemId.UNDO -> PillIconButton(
            icon = Icons.AutoMirrored.Filled.Undo,
            contentDescription = stringResource(R.string.cd_undo),
            enabled = state.canUndo || state.arrangeMode,
            testTag = "tool_undo_button",
            modifier = arrangeBorder,
            onClick = { handleClick { onUndo() } },
        )

        ToolbarItemId.REDO -> PillIconButton(
            icon = Icons.AutoMirrored.Filled.Redo,
            contentDescription = stringResource(R.string.cd_redo),
            enabled = state.canRedo || state.arrangeMode,
            testTag = "tool_redo_button",
            modifier = arrangeBorder,
            onClick = { handleClick { onRedo() } },
        )

        ToolbarItemId.CLEAR_ALL -> PillIconButton(
            icon = Icons.Default.DeleteOutline,
            contentDescription = stringResource(R.string.cd_clear_all),
            tint = InkCoralSoft,
            enabled = state.strokeCount > 0 || state.isCanvasExpanded || state.arrangeMode,
            testTag = "tool_clear_button",
            modifier = arrangeBorder,
            onClick = { handleClick { onClearAll() } },
        )

        ToolbarItemId.SETTINGS -> PillIconButton(
            icon = Icons.Default.Settings,
            contentDescription = stringResource(R.string.cd_settings),
            active = state.activePopover == PopoverKind.SETTINGS,
            testTag = "tool_settings_button",
            modifier = arrangeBorder,
            onClick = { handleClick { onTogglePopover(PopoverKind.SETTINGS) } },
        )

        ToolbarItemId.COLLAPSE_ALL -> PillIconButton(
            icon = Icons.Default.KeyboardDoubleArrowRight,
            contentDescription = stringResource(R.string.cd_collapse_all),
            active = state.activePopover == PopoverKind.COLLAPSE,
            testTag = "tool_collapse_button",
            modifier = arrangeBorder,
            onClick = {
                handleClick {
                    if (state.activePopover == PopoverKind.COLLAPSE) onCollapseAllNow()
                    else onTogglePopover(PopoverKind.COLLAPSE)
                }
            },
        )

        ToolbarItemId.POWER -> PillIconButton(
            icon = Icons.Default.PowerSettingsNew,
            contentDescription = stringResource(R.string.cd_power),
            tint = if (prefs.enabled) InkMint else InkCoral,
            containerOverride = if (prefs.enabled) Color.Transparent else InkCoral.copy(alpha = 0.16f),
            testTag = "tool_power_button",
            modifier = arrangeBorder,
            onClick = { handleClick { onTogglePower() } },
        )
    }
}

@Composable
private fun PillIconButton(
    icon: ImageVector,
    contentDescription: String,
    active: Boolean = false,
    enabled: Boolean = true,
    tint: Color? = null,
    containerOverride: Color? = null,
    testTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bg = when {
        active -> InkCobalt
        containerOverride != null -> containerOverride
        else -> Color.Transparent
    }
    val fg = when {
        active -> Color.White
        tint != null -> tint
        else -> Color(0xFFD1D5DB)
    }
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(bg)
            .alpha(if (enabled) 1f else 0.32f)
            .clickable(enabled = enabled, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = fg,
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
fun ColorDotSwatch(
    slot: ColorSlot,
    selected: Boolean,
    sizeDp: Int,
) {
    Box(
        modifier = Modifier
            .size(sizeDp.dp)
            .clip(CircleShape)
            .border(
                width = if (selected) 2.dp else 1.5.dp,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.30f),
                shape = CircleShape,
            ),
    ) {
        // Checkerboard background for alpha visualization
        Canvas(modifier = Modifier.fillMaxSize()) {
            val step = size.width / 4f
            for (y in 0..3) {
                for (x in 0..3) {
                    val dark = (x + y) % 2 == 0
                    drawRect(
                        color = if (dark) Color(0xFF55555E) else Color(0xFF2B2B30),
                        topLeft = Offset(x * step, y * step),
                        size = Size(step, step),
                    )
                }
            }
            drawRect(color = slot.toComposeColor())
        }
    }
}
