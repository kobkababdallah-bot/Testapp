package com.example.inkflow.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CenterFocusWeak
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.R
import com.example.inkflow.engine.FrontBufferInkView
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PaperBackground
import com.example.inkflow.model.PopoverKind
import com.example.inkflow.model.ToolType
import com.example.inkflow.model.WorkspaceMode
import com.example.inkflow.overlay.InkFlowOverlayService
import com.example.inkflow.ui.components.CollapsePopoverContent
import com.example.inkflow.ui.components.ColorPopoverContent
import com.example.inkflow.ui.components.EraserPopoverContent
import com.example.inkflow.ui.components.HighlighterPopoverContent
import com.example.inkflow.ui.components.InkFlowFloatingOverlay
import com.example.inkflow.ui.components.PenPopoverContent
import com.example.inkflow.ui.components.SettingsPopoverContent
import com.example.ui.theme.InkCobalt
import com.example.ui.theme.InkCobaltBright
import com.example.ui.theme.InkCobaltSoft
import com.example.ui.theme.InkCoral
import com.example.ui.theme.InkMint
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun InkFlowWorkspaceScreen(
    viewModel: InkFlowViewModel,
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val focusManager = LocalFocusManager.current
    val snackbarHostState = remember { SnackbarHostState() }

    var inkViewRef by remember { mutableStateOf<FrontBufferInkView?>(null) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var appliedStrokesVersion by remember { mutableIntStateOf(-1) }

    // Live system permission statuses refreshed on every ON_RESUME
    var hasOverlayPerm by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasNotifPerm by remember { mutableStateOf(checkNotificationPermission(context)) }

    val notifPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasNotifPerm = granted
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            viewModel.importPhotoFromUri(uri)
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPerm = Settings.canDrawOverlays(context)
                hasNotifPerm = checkNotificationPermission(context)
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                viewModel.flushSaves()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            viewModel.flushSaves()
        }
    }

    LaunchedEffect(state.exportStatusMessage) {
        val msg = state.exportStatusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearExportMessage()
    }

    BackHandler(enabled = state.showOverlayHubSheet || state.activePopover != null || state.arrangeMode) {
        when {
            state.showOverlayHubSheet -> viewModel.setOverlayHubVisible(false)
            state.arrangeMode -> viewModel.setArrangeMode(false)
            state.activePopover != null -> viewModel.closePopover()
        }
    }

    Scaffold(
        containerColor = Color(0xFF0E0F14),
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
        ) {
            // Top Studio Chrome (collapsible in Fullscreen mode)
            if (!state.fullScreen) {
                InkFlowTopBar(
                    state = state,
                    hasOverlayPerm = hasOverlayPerm,
                    onModeChange = { viewModel.setWorkspaceMode(it) },
                    onOpenOverlayHub = { viewModel.setOverlayHubVisible(!state.showOverlayHubSheet) },
                    onQuickToggleOverlay = {
                        if (state.overlayRunning) {
                            InkFlowOverlayService.stopOverlay(context)
                        } else if (hasOverlayPerm || state.accessibilityConnected) {
                            InkFlowOverlayService.startOverlay(context)
                        } else {
                            viewModel.setOverlayHubVisible(true)
                        }
                    },
                    onToggleStylusOnly = {
                        viewModel.updatePrefs { it.copy(stylusOnly = !it.stylusOnly) }
                    },
                    onPaperSelect = { viewModel.setPaperBackground(it) },
                    onImportPhoto = {
                        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onClearPhoto = { viewModel.clearImportedPhoto() },
                    onSavePng = { viewModel.exportCanvasPng(inkViewRef?.renderVisibleInkToBitmap()) },
                    onResetView = { inkViewRef?.resetCanvasView() },
                    onToggleFullscreen = { viewModel.toggleFullScreen() },
                    onUrlChange = { viewModel.setUrlBarText(it) },
                    onUrlSubmit = {
                        focusManager.clearFocus()
                        val resolved = viewModel.navigateToInputUrl(state.urlBarText)
                        webViewRef?.loadUrl(resolved)
                    },
                    onWebBack = { webViewRef?.goBack() },
                    onWebForward = { webViewRef?.goForward() },
                    onWebReload = { webViewRef?.reload() },
                )
            }

            // Main Stage: Live 120 Hz InkFlow Surface + Optional WebView + Floating Pill Toolbar
            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                if (state.workspaceMode == WorkspaceMode.WEB) {
                    InkFlowWebLayer(
                        initialUrl = state.currentUrl,
                        onWebViewReady = { webViewRef = it },
                        onPageCommitted = { url, back, fwd -> viewModel.onWebPageCommitted(url, back, fwd) },
                        onProgress = { p, loading -> viewModel.onWebProgress(p, loading) },
                    )
                }

                // Live 120 Hz Hardware Low-Latency Ink Surface (FrontBufferInkView)
                AndroidView(
                    factory = { ctx ->
                        FrontBufferInkView(ctx, isSystemOverlay = false).apply {
                            inkViewRef = this
                            updatePrefs(state.prefs)
                            setPaperBackground(state.prefs.paperBackground, state.workspaceMode == WorkspaceMode.CANVAS)
                            setBackgroundImage(state.importedImage)
                            listener = object : FrontBufferInkView.Listener {
                                override fun onStrokesChanged(
                                    strokes: List<InkStroke>,
                                    canUndo: Boolean,
                                    canRedo: Boolean,
                                    isCanvasExpanded: Boolean,
                                ) {
                                    viewModel.onStrokesChanged(strokes, canUndo, canRedo, isCanvasExpanded)
                                }

                                override fun onVisualToolOverride(tool: ToolType?) {
                                    viewModel.setVisualToolOverride(tool)
                                }

                                override fun onCanvasInteractionStarted() {
                                    viewModel.onCanvasInteractionStarted()
                                }

                                override fun onTransformChanged(scale: Float) {
                                    viewModel.onTransformChanged(scale)
                                }

                                override fun onTogglePowerShortcut() {
                                    viewModel.togglePower()
                                }
                            }
                        }
                    },
                    update = { view ->
                        inkViewRef = view
                        view.updatePrefs(state.prefs)
                        view.setPaperBackground(state.prefs.paperBackground, state.workspaceMode == WorkspaceMode.CANVAS)
                        view.setBackgroundImage(state.importedImage)
                        if (appliedStrokesVersion != state.loadedStrokesVersion) {
                            appliedStrokesVersion = state.loadedStrokesVersion
                            view.setLoadedStrokes(state.loadedStrokes)
                        }
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("ink_canvas_view"),
                )

                // Fullscreen exit chip
                if (state.fullScreen) {
                    IconButton(
                        onClick = { viewModel.toggleFullScreen() },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .padding(10.dp)
                            .size(48.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC16161B))
                            .border(1.dp, Color.White.copy(alpha = 0.16f), CircleShape)
                            .testTag("exit_fullscreen_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Default.FullscreenExit,
                            contentDescription = stringResource(R.string.cd_fullscreen),
                            tint = Color.White,
                        )
                    }
                }

                // Zoom Indicator Chip when zoomed != 100%
                androidx.compose.animation.AnimatedVisibility(
                    visible = abs(state.canvasScale - 1.0f) > 0.03f,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(14.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(18.dp))
                            .background(Color(0xE616161B))
                            .border(1.dp, Color.White.copy(alpha = 0.15f), RoundedCornerShape(18.dp))
                            .clickable { inkViewRef?.resetCanvasView() }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                            .testTag("zoom_reset_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusWeak,
                            contentDescription = stringResource(R.string.cd_reset_view),
                            tint = InkCobaltSoft,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "${(state.canvasScale * 100f).roundToInt()}% · Reset",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                        )
                    }
                }

                // Floating Pill Toolbar + Radial Edge Menu + Popovers
                InkFlowFloatingOverlay(
                    state = state,
                    onSelectTool = { viewModel.selectTool(it) },
                    onTogglePopover = { viewModel.togglePopover(it) },
                    onQuickColorTap = { viewModel.onQuickColorTap(it) },
                    onUndo = { inkViewRef?.undo() },
                    onRedo = { inkViewRef?.redo() },
                    onClearAll = { inkViewRef?.clearAll() },
                    onTogglePower = { viewModel.togglePower() },
                    onCollapseAllNow = { viewModel.collapseAllNow() },
                    onExpandFromEdge = { viewModel.expandFromEdgeTab() },
                    onToggleLowerCollapse = {
                        viewModel.updatePrefs { it.copy(lowerCollapsed = !it.lowerCollapsed) }
                    },
                    onToggleRadial = { viewModel.toggleRadialMenu(pinned = true) },
                    onHoverRadial = { viewModel.hoverRadialMenu(it) },
                    onUpdateToolbarRatio = { xr, yr ->
                        viewModel.updatePrefs { it.copy(toolbarXRatio = xr, toolbarYRatio = yr) }
                    },
                    onMoveArrangeItem = { item, dir -> viewModel.moveToolbarItem(item, dir) },
                    onDragReorderItem = { item, idx, upper -> viewModel.dragReorderToolbarItem(item, idx, upper) },
                    onReorderRadial = { from, to -> viewModel.reorderRadialItem(from, to) },
                    onFinishArrange = { viewModel.setArrangeMode(false) },
                    onToolbarActivity = { viewModel.onToolbarActivity() },
                    popoverContent = { kind ->
                        when (kind) {
                            PopoverKind.PEN -> PenPopoverContent(
                                prefs = state.prefs,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                            )
                            PopoverKind.HIGHLIGHTER -> HighlighterPopoverContent(
                                prefs = state.prefs,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                            )
                            PopoverKind.ERASER -> EraserPopoverContent(
                                prefs = state.prefs,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                                onClearAll = { inkViewRef?.clearAll() },
                            )
                            PopoverKind.COLOR -> ColorPopoverContent(
                                prefs = state.prefs,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                                onUpdateActiveColor = { hex, alpha -> viewModel.updateActiveColorSlot(hex, alpha) },
                            )
                            PopoverKind.COLLAPSE -> CollapsePopoverContent(
                                prefs = state.prefs,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                                onCollapseNow = { viewModel.collapseAllNow() },
                            )
                            PopoverKind.SETTINGS -> SettingsPopoverContent(
                                prefs = state.prefs,
                                arrangeMode = state.arrangeMode,
                                onUpdatePrefs = { viewModel.updatePrefs(it) },
                                onToggleArrangeMode = { viewModel.setArrangeMode(!state.arrangeMode) },
                                onResetOrder = { viewModel.resetToolbarOrder() },
                                onResetCanvasView = { inkViewRef?.resetCanvasView() },
                                onResetAllSettings = { viewModel.resetAllSettingsToDefaults() },
                                onSaveScreenshot = { viewModel.exportCanvasPng(inkViewRef?.renderVisibleInkToBitmap()) },
                                onClearAll = { inkViewRef?.clearAll() },
                            )
                        }
                    },
                )

                // System-Wide Overlay Control Hub & Permission Onboarding Panel
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.showOverlayHubSheet,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    SystemOverlayHubOverlay(
                        state = state,
                        hasOverlayPerm = hasOverlayPerm,
                        hasNotifPerm = hasNotifPerm,
                        onClose = { viewModel.setOverlayHubVisible(false) },
                        onRequestOverlayPerm = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}"),
                            )
                            context.startActivity(intent)
                        },
                        onOpenAccessibilitySettings = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onRequestNotifPerm = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onStartOverlay = { InkFlowOverlayService.startOverlay(context) },
                        onStopOverlay = { InkFlowOverlayService.stopOverlay(context) },
                        onTogglePause = { InkFlowOverlayService.togglePause(context) },
                        onSavePng = { viewModel.exportCanvasPng(inkViewRef?.renderVisibleInkToBitmap()) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SystemOverlayHubOverlay(
    state: InkUiState,
    hasOverlayPerm: Boolean,
    hasNotifPerm: Boolean,
    onClose: () -> Unit,
    onRequestOverlayPerm: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onRequestNotifPerm: () -> Unit,
    onStartOverlay: () -> Unit,
    onStopOverlay: () -> Unit,
    onTogglePause: () -> Unit,
    onSavePng: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xB8090A0F))
            .clickable(onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 540.dp)
                .fillMaxWidth()
                .clickable(enabled = false) {},
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF14161E),
            border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
            shadowElevation = 24.dp,
        ) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(
                            text = "System-Wide InkFlow Overlay",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                        )
                        Text(
                            text = "120 Hz S Pen writing over any app, PDF, browser, or video",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9CA3AF),
                        )
                    }
                    IconButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp).testTag("close_overlay_hub_btn"),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close overlay hub", tint = Color.White)
                    }
                }

                // Primary Start / Stop / Pause controls
                val readyToLaunch = hasOverlayPerm || state.accessibilityConnected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = if (state.overlayRunning) onStopOverlay else onStartOverlay,
                        enabled = readyToLaunch,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (state.overlayRunning) InkCoral else InkCobalt,
                        ),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f).height(48.dp).testTag("overlay_launch_button"),
                    ) {
                        Icon(
                            imageVector = if (state.overlayRunning) Icons.Default.Close else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (state.overlayRunning) "Stop System Overlay" else "Start System Overlay",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    if (state.overlayRunning) {
                        OutlinedButton(
                            onClick = onTogglePause,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.height(48.dp).testTag("overlay_pause_button"),
                        ) {
                            Icon(
                                imageVector = if (state.prefs.enabled) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = InkCobaltSoft,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (state.prefs.enabled) "Pause" else "Resume",
                                color = Color.White,
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color.White.copy(alpha = 0.10f))

                // Step 1: Display Over Other Apps
                PermissionStepCard(
                    icon = Icons.Default.Layers,
                    title = "1. Display Over Other Apps",
                    subtitle = "Required to draw the floating stylus surface & toolbar over apps",
                    granted = hasOverlayPerm,
                    actionLabel = "Grant Overlay",
                    testTag = "perm_overlay_btn",
                    onAction = onRequestOverlayPerm,
                )

                // Step 2: Accessibility Service (TYPE_ACCESSIBILITY_OVERLAY + Finger Passthrough)
                PermissionStepCard(
                    icon = Icons.Default.AccessibilityNew,
                    title = "2. Accessibility Finger Passthrough",
                    subtitle = "Forwards 1-finger scroll & 2-finger pinch to apps while S Pen writes, stays above fullscreen video, and saves ink per app",
                    granted = state.accessibilityConnected,
                    actionLabel = "Enable Service",
                    testTag = "perm_accessibility_btn",
                    onAction = onOpenAccessibilitySettings,
                )

                // Step 3: Notifications (Android 13+)
                PermissionStepCard(
                    icon = Icons.Default.NotificationsActive,
                    title = "3. Persistent Overlay Notification",
                    subtitle = "Keeps InkFlow alive in background with quick Pause, Save PNG & Stop actions",
                    granted = hasNotifPerm,
                    actionLabel = "Allow",
                    testTag = "perm_notif_btn",
                    onAction = onRequestNotifPerm,
                )

                // Quick Settings Tile & Export Tip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.White.copy(alpha = 0.05f))
                        .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Quick Settings Tile & Export",
                            style = MaterialTheme.typography.labelLarge,
                            color = InkCobaltSoft,
                        )
                        Text(
                            text = "Add the InkFlow tile in Quick Settings for 1-tap toggle from any screen. Current context: ${state.foregroundPackage}",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color(0xFF9CA3AF),
                        )
                    }
                    OutlinedButton(
                        onClick = onSavePng,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.height(48.dp).testTag("hub_save_png_btn"),
                    ) {
                        Icon(Icons.Default.CameraAlt, contentDescription = null, tint = InkMint, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("PNG", color = Color.White, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun PermissionStepCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String,
    testTag: String,
    onAction: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (granted) InkMint.copy(alpha = 0.09f) else Color.White.copy(alpha = 0.05f),
        ),
        shape = RoundedCornerShape(14.dp),
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            if (granted) InkMint.copy(alpha = 0.35f) else Color.White.copy(alpha = 0.10f),
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(CircleShape)
                    .background(if (granted) InkMint.copy(alpha = 0.18f) else InkCobalt.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (granted) Icons.Default.CheckCircle else icon,
                    contentDescription = null,
                    tint = if (granted) InkMint else InkCobaltBright,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.labelLarge, color = Color.White)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color(0xFF9CA3AF))
            }
            if (!granted) {
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(containerColor = InkCobalt),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.height(48.dp).testTag(testTag),
                ) {
                    Text(actionLabel, style = MaterialTheme.typography.labelMedium)
                }
            } else {
                Text(
                    text = "Active",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = InkMint,
                    modifier = Modifier.padding(horizontal = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun InkFlowTopBar(
    state: InkUiState,
    hasOverlayPerm: Boolean,
    onModeChange: (WorkspaceMode) -> Unit,
    onOpenOverlayHub: () -> Unit,
    onQuickToggleOverlay: () -> Unit,
    onToggleStylusOnly: () -> Unit,
    onPaperSelect: (PaperBackground) -> Unit,
    onImportPhoto: () -> Unit,
    onClearPhoto: () -> Unit,
    onSavePng: () -> Unit,
    onResetView: () -> Unit,
    onToggleFullscreen: () -> Unit,
    onUrlChange: (String) -> Unit,
    onUrlSubmit: () -> Unit,
    onWebBack: () -> Unit,
    onWebForward: () -> Unit,
    onWebReload: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF12131A))
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Mode Switcher Pill (Canvas vs Web)
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.White.copy(alpha = 0.08f))
                    .padding(3.dp),
            ) {
                ModeChip(
                    label = stringResource(R.string.mode_canvas),
                    icon = Icons.Default.Edit,
                    active = state.workspaceMode == WorkspaceMode.CANVAS,
                    testTag = "mode_canvas_tab",
                    onClick = { onModeChange(WorkspaceMode.CANVAS) },
                )
                ModeChip(
                    label = stringResource(R.string.mode_web),
                    icon = Icons.Default.Public,
                    active = state.workspaceMode == WorkspaceMode.WEB,
                    testTag = "mode_web_tab",
                    onClick = { onModeChange(WorkspaceMode.WEB) },
                )
            }

            // System-Wide Overlay Control Pill
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (state.overlayRunning) InkMint.copy(alpha = 0.18f)
                        else InkCobalt.copy(alpha = 0.22f)
                    )
                    .border(
                        1.dp,
                        if (state.overlayRunning) InkMint.copy(alpha = 0.55f)
                        else InkCobaltBright.copy(alpha = 0.55f),
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(onClick = onOpenOverlayHub)
                    .padding(horizontal = 10.dp, vertical = 7.dp)
                    .testTag("overlay_hub_chip"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Layers,
                    contentDescription = null,
                    tint = if (state.overlayRunning) InkMint else InkCobaltSoft,
                    modifier = Modifier.size(15.dp),
                )
                Text(
                    text = if (state.overlayRunning) "Overlay ON" else "System Overlay",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = Color.White,
                    maxLines = 1,
                )
            }

            // Input Mode Quick Toggle (Stylus-Only vs Mouse/Touch)
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (state.prefs.stylusOnly) InkCobalt.copy(alpha = 0.14f)
                        else Color(0x2810B981)
                    )
                    .border(
                        1.dp,
                        if (state.prefs.stylusOnly) InkCobalt.copy(alpha = 0.35f)
                        else InkMint.copy(alpha = 0.45f),
                        RoundedCornerShape(14.dp),
                    )
                    .clickable(onClick = onToggleStylusOnly)
                    .padding(horizontal = 9.dp, vertical = 7.dp)
                    .testTag("input_mode_toggle"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = if (state.prefs.stylusOnly) Icons.Default.Tune else Icons.Default.TouchApp,
                    contentDescription = null,
                    tint = if (state.prefs.stylusOnly) InkCobaltSoft else InkMint,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (state.prefs.stylusOnly) stringResource(R.string.input_stylus_only) else stringResource(R.string.input_touch_draw),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Save PNG Screenshot button
            IconButton(
                onClick = onSavePng,
                modifier = Modifier.size(40.dp).testTag("topbar_save_png_btn"),
            ) {
                Icon(
                    imageVector = Icons.Default.CameraAlt,
                    contentDescription = stringResource(R.string.cd_save_png),
                    tint = Color(0xFFD1D5DB),
                    modifier = Modifier.size(20.dp),
                )
            }

            // Fullscreen toggle
            IconButton(
                onClick = onToggleFullscreen,
                modifier = Modifier.size(40.dp).testTag("enter_fullscreen_button"),
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = stringResource(R.string.cd_fullscreen),
                    tint = Color(0xFFD1D5DB),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Context Secondary Row: Paper/Photo Strip (Canvas Mode) OR URL Bar (Web Mode)
        if (state.workspaceMode == WorkspaceMode.CANVAS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = 10.dp, end = 10.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                PaperBackground.entries.forEach { bg ->
                    val selected = state.prefs.paperBackground == bg && state.importedImage == null
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (selected) InkCobalt else Color.White.copy(alpha = 0.07f))
                            .border(
                                1.dp,
                                if (selected) InkCobaltBright else Color.White.copy(alpha = 0.12f),
                                RoundedCornerShape(10.dp),
                            )
                            .clickable {
                                if (state.importedImage != null) onClearPhoto()
                                onPaperSelect(bg)
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("paper_${bg.id}"),
                    ) {
                        Text(
                            text = bg.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (selected) Color.White else Color(0xFFD1D5DB),
                        )
                    }
                }

                // Import Photo button (Zero-permission Android Photo Picker)
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (state.importedImage != null) InkCobalt.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.07f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(10.dp))
                        .clickable { onImportPhoto() }
                        .padding(horizontal = 10.dp, vertical = 5.dp)
                        .testTag("import_photo_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.Image,
                        contentDescription = stringResource(R.string.cd_import_photo),
                        tint = InkCobaltSoft,
                        modifier = Modifier.size(14.dp),
                    )
                    Text("Photo", style = MaterialTheme.typography.labelSmall, color = Color(0xFFE5E7EB))
                }

                if (state.isCanvasExpanded || abs(state.canvasScale - 1f) > 0.03f) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.07f))
                            .clickable { onResetView() }
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.CenterFocusWeak,
                            contentDescription = stringResource(R.string.cd_reset_view),
                            tint = InkMint,
                            modifier = Modifier.size(14.dp),
                        )
                        Text("Reset View", style = MaterialTheme.typography.labelSmall, color = InkMint)
                    }
                }

                // Quick Launch Overlay pill if not yet running
                if (!state.overlayRunning) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (hasOverlayPerm) InkMint.copy(alpha = 0.18f) else InkCobalt.copy(alpha = 0.20f))
                            .border(1.dp, if (hasOverlayPerm) InkMint.copy(alpha = 0.45f) else InkCobalt.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                            .clickable(onClick = onQuickToggleOverlay)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                            .testTag("quick_launch_overlay_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, tint = if (hasOverlayPerm) InkMint else InkCobaltSoft, modifier = Modifier.size(14.dp))
                        Text(
                            text = if (hasOverlayPerm) "Launch Overlay" else "Setup Overlay",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                        )
                    }
                }
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 6.dp, end = 10.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(onClick = onWebBack, enabled = state.canGoBack, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = if (state.canGoBack) Color.White else Color.White.copy(alpha = 0.30f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                IconButton(onClick = onWebForward, enabled = state.canGoForward, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = stringResource(R.string.cd_forward),
                        tint = if (state.canGoForward) Color.White else Color.White.copy(alpha = 0.30f),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.40f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 10.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    BasicTextField(
                        value = state.urlBarText,
                        onValueChange = onUrlChange,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White, fontSize = 12.sp),
                        cursorBrush = SolidColor(InkCobaltSoft),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { onUrlSubmit() }),
                        modifier = Modifier.fillMaxWidth().testTag("url_input_field"),
                    )
                }
                IconButton(onClick = onWebReload, modifier = Modifier.size(36.dp)) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = stringResource(R.string.cd_reload),
                        tint = Color(0xFFD1D5DB),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (state.pageLoading) {
                LinearProgressIndicator(
                    progress = { (state.pageProgress / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp),
                    color = InkCobaltBright,
                    trackColor = Color.Transparent,
                )
            }
        }
    }
}

@Composable
private fun ModeChip(
    label: String,
    icon: ImageVector,
    active: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (active) InkCobalt else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (active) Color.White else Color(0xFF9CA3AF),
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (active) Color.White else Color(0xFF9CA3AF),
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun InkFlowWebLayer(
    initialUrl: String,
    onWebViewReady: (WebView) -> Unit,
    onPageCommitted: (String, Boolean, Boolean) -> Unit,
    onProgress: (Int, Boolean) -> Unit,
) {
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        if (url != null) {
                            onPageCommitted(url, view?.canGoBack() == true, view?.canGoForward() == true)
                        }
                    }
                }
                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgress(newProgress, newProgress in 1..99)
                    }
                }
                loadUrl(initialUrl)
                onWebViewReady(this)
            }
        },
        modifier = Modifier.fillMaxSize().testTag("web_annotate_view"),
    )
}

private fun checkNotificationPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
}
