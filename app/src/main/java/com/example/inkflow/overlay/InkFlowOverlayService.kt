package com.example.inkflow.overlay

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.inkflow.input.AccessibilityPassthroughService

/**
 * Persistent Foreground Service hosting the system-wide InkFlow stylus overlay.
 * Declares `specialUse` foregroundServiceType for Android 14–16 compliance, with compact
 * notification actions to Pause/Resume, Save PNG Screenshot, or Stop the overlay.
 */
class InkFlowOverlayService : Service() {

    private var overlayManager: OverlayWindowManager? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        InkFlowSessionController.ensureInitialized(this)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopOverlayAndSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PAUSE -> {
                InkFlowSessionController.togglePower()
                updateNotification()
                return START_STICKY
            }
            ACTION_EXPORT_PNG -> {
                overlayManager?.exportOverlayScreenshot()
                return START_STICKY
            }
        }

        // Verify either Accessibility overlay or SYSTEM_ALERT_WINDOW is granted
        val canDraw = AccessibilityPassthroughService.currentInstance() != null ||
            Settings.canDrawOverlays(this)
        if (!canDraw) {
            InkFlowSessionController.setOverlayRunning(false)
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        if (overlayManager == null) {
            overlayManager = OverlayWindowManager(this).also { it.attach() }
        }
        InkFlowSessionController.setOverlayRunning(true)
        return START_STICKY
    }

    override fun onDestroy() {
        overlayManager?.detach()
        overlayManager = null
        InkFlowSessionController.setOverlayRunning(false)
        super.onDestroy()
    }

    private fun stopOverlayAndSelf() {
        overlayManager?.detach()
        overlayManager = null
        InkFlowSessionController.setOverlayRunning(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "InkFlow Stylus Overlay",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "Keeps InkFlow floating stylus annotation active over apps"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val enabled = InkFlowSessionController.prefs.value.enabled
        val openAppIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val toggleIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, InkFlowOverlayService::class.java).setAction(ACTION_TOGGLE_PAUSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val pngIntent = PendingIntent.getService(
            this,
            12,
            Intent(this, InkFlowOverlayService::class.java).setAction(ACTION_EXPORT_PNG),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            13,
            Intent(this, InkFlowOverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val statusText = if (enabled) {
            "Stylus ink active • Fingers scroll underlying apps"
        } else {
            "Paused (Native 120 Hz passthrough) • Ink visible"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("InkFlow Overlay")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openAppIntent)
            .addAction(0, if (enabled) "Pause" else "Resume", toggleIntent)
            .addAction(0, "Save PNG", pngIntent)
            .addAction(0, "Stop", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "inkflow_overlay_channel"
        private const val NOTIFICATION_ID = 4110
        const val ACTION_START = "com.example.inkflow.ACTION_START"
        const val ACTION_STOP = "com.example.inkflow.ACTION_STOP"
        const val ACTION_TOGGLE_PAUSE = "com.example.inkflow.ACTION_TOGGLE_PAUSE"
        const val ACTION_EXPORT_PNG = "com.example.inkflow.ACTION_EXPORT_PNG"

        fun startOverlay(context: Context) {
            val intent = Intent(context, InkFlowOverlayService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopOverlay(context: Context) {
            val intent = Intent(context, InkFlowOverlayService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }

        fun togglePause(context: Context) {
            val intent = Intent(context, InkFlowOverlayService::class.java).setAction(ACTION_TOGGLE_PAUSE)
            context.startService(intent)
        }
    }
}
