package io.github.legion2.badge_dashboard.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.github.legion2.badge_dashboard.shared.R

class ForegroundService : Service() {
    private val binder = ServiceBinder()

    override fun onCreate() {
        super.onCreate()

        createNotificationChannel()
        val notification = createNotification()
        val foregroundServiceType =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else null

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && foregroundServiceType != null) {
            this.startForeground(
                NOTIFICATION_ID, notification,
                foregroundServiceType
            )
        } else {
            this.startForeground(NOTIFICATION_ID, notification)
        }
    }

    /**
     * Required for standalone foreground service
     */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    /**
     * Required for communication with this service.
     */
    override fun onBind(p0: Intent?): IBinder {
        return binder
    }

    private fun createNotification(): Notification {
        return NotificationCompat.Builder(this@ForegroundService, NOTIFICATION_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("Badge Dashboard")
            .setContentText("")
            .setPriority(NotificationCompat.PRIORITY_LOW) // must be low or higher
            .setOngoing(true) // prevent swiping away
            .build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            this.stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            this.stopForeground(true)
        }
    }

    private fun createNotificationChannel() {
        val importance = NotificationManager.IMPORTANCE_LOW
        val channel = NotificationChannel(
            NOTIFICATION_CHANNEL_ID,
            NOTIFICATION_CHANNEL_NAME,
            importance
        ).apply {
            description = NOTIFICATION_CHANNEL_DESCRIPTION
            setShowBadge(false)
        }
        val notificationManager =
            getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    inner class ServiceBinder : Binder() {
        fun getService(): ForegroundService = this@ForegroundService
    }

    companion object {
        private const val NOTIFICATION_CHANNEL_ID = "badge_dashboard"
        private const val NOTIFICATION_CHANNEL_NAME = "Badge Dashboard"
        private const val NOTIFICATION_CHANNEL_DESCRIPTION = "Badge Dashboard Device Connection"
        private const val NOTIFICATION_ID = 87646
    }
}
