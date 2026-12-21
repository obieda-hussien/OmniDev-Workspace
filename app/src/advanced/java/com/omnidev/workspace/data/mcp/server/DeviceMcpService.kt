package com.omnidev.workspace.data.mcp.server

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.omnidev.workspace.MainActivity
import com.omnidev.workspace.R
import com.omnidev.workspace.core.policy.ConfirmationKind
import com.omnidev.workspace.core.policy.OmniAuditLog
import com.omnidev.workspace.domain.mcp.server.DeviceSurface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel

/**
 * Holds the device bridge open while the user has it on.
 *
 * A foreground service because Android kills anything else, and because the notification is the user's
 * visible off switch and the only place that says which computer is connected right now.
 */
class DeviceMcpService : Service() {

    private var server: McpSocketServer? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!DeviceMcpSettings.bridgeEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification(null))
        if (server == null) {
            val started = runCatching { startServer() }
            if (started.isFailure) {
                // A socket that cannot open must not leave a notification claiming a live bridge.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    private fun startServer() {
        val device = SemanticUiDeviceActions(
            actionsEnabled = { DeviceMcpSettings.actionsEnabled(this) },
            deviceState = {
                val keyguard = getSystemService(KeyguardManager::class.java)
                DeviceSurface.DeviceState(
                    locked = keyguard?.isDeviceLocked == true || keyguard?.isKeyguardLocked == true,
                    screenOn = getSystemService(PowerManager::class.java)?.isInteractive == true
                )
            }
        )
        server = McpSocketServer(
            socketName = DeviceMcpSettings.socketName(this),
            token = DeviceMcpSettings.token(this),
            device = device,
            onClientChanged = { client -> updateNotification(client) },
            onCall = { tool, action, verdict, receipt ->
                DeviceMcpCallLog.record(tool, action, verdict, receipt)
                OmniAuditLog.record(
                    tier = "device-mcp",
                    autoApproved = false,
                    kind = ConfirmationKind.CONNECTED_APP_ACTION,
                    preview = "mcp $tool action=$action -> $verdict" + (receipt?.let { " ($it)" } ?: "")
                )
            }
        ).also { it.start() }
    }

    private fun updateNotification(client: String?) {
        runCatching {
            NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, buildNotification(client))
        }
    }

    private fun buildNotification(client: String?): Notification {
        ensureChannel()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DeviceMcpService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Omni device bridge")
            .setContentText(if (client == null) "Waiting for a computer over adb" else "Connected: $client")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
    }

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Device bridge", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "com.omnidev.workspace.action.STOP_DEVICE_MCP"
        private const val CHANNEL_ID = "device_mcp_bridge"
        private const val NOTIFICATION_ID = 0x4D4350

        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, DeviceMcpService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DeviceMcpService::class.java))
        }
    }
}
