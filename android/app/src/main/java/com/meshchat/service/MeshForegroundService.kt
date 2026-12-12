package com.meshchat.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.meshchat.MainActivity

/**
 * Persistent Android Foreground Service keeping the Bluetooth multi-hop mesh node active
 * even when the app is backgrounded or the screen is turned off.
 */
class MeshForegroundService : Service() {

    companion object {
        const val CHANNEL_ID = "meshchat_bt_mesh_service"
        const val NOTIFICATION_ID = 1002
        const val ACTION_START = "com.meshchat.action.START_BT_MESH"
        const val ACTION_STOP = "com.meshchat.action.STOP_BT_MESH"
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureChannel()
        val openIntent = Intent(this, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingOpen = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("MeshChat Node Active")
            .setContentText("Bluetooth multi-hop relay running • E2E encrypted")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pendingOpen)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun ensureChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "MeshChat Node (Active)",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Persistent notification keeping the offline Bluetooth mesh relay active."
            }
            manager.createNotificationChannel(channel)
        }
    }
}
