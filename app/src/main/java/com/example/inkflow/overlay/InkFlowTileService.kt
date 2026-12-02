package com.example.inkflow.overlay

import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.example.inkflow.input.AccessibilityPassthroughService

/**
 * Android Quick Settings Tile for instant 1-tap InkFlow overlay launch & Native Passthrough toggle.
 */
class InkFlowTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        InkFlowSessionController.ensureInitialized(this)
        refreshTile()
    }

    override fun onClick() {
        super.onClick()
        InkFlowSessionController.ensureInitialized(this)
        val running = InkFlowSessionController.overlayRunning.value
        val canDraw = AccessibilityPassthroughService.currentInstance() != null ||
            Settings.canDrawOverlays(this)

        if (!running) {
            if (canDraw) {
                InkFlowSessionController.updatePrefs { it.copy(enabled = true) }
                InkFlowOverlayService.startOverlay(this)
            }
        } else {
            // Toggle between Active Ink and Native Passthrough Pause Mode
            InkFlowOverlayService.togglePause(this)
        }
        refreshTile()
    }

    private fun refreshTile() {
        val tile = qsTile ?: return
        val running = InkFlowSessionController.overlayRunning.value
        val enabled = InkFlowSessionController.prefs.value.enabled
        tile.label = "InkFlow"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                !running -> "Off"
                enabled -> "Active Ink"
                else -> "Paused"
            }
        }
        tile.state = when {
            running && enabled -> Tile.STATE_ACTIVE
            else -> Tile.STATE_INACTIVE
        }
        tile.updateTile()
    }
}
