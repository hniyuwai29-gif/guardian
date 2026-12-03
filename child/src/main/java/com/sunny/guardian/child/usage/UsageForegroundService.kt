package com.sunny.guardian.child.usage

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

import com.sunny.guardian.child.MainActivity
import com.sunny.guardian.child.R

class UsageForegroundService : Service() {
    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — UsageForegroundService")
    }


    override fun onCreate() {
        super.onCreate()
        isRunning = true
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — UsageForegroundService")

        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (
            intent?.action == UsageTrackingConfig.ACTION_STOP
        ) {
            com.sunny.guardian.child.boot.ServiceRestarter.setUsageTrackingWanted(this, false)

            UsageTrackingScheduler.cancel(this)

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()

            return START_NOT_STICKY
        }

        val notification = createNotification()

        if (Build.VERSION.SDK_INT >= 34) {

            startForeground(
                UsageTrackingConfig.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )

        } else {

            startForeground(
                UsageTrackingConfig.NOTIFICATION_ID,
                notification
            )
        }

        return START_STICKY
    }

    /**
     * Create the persistent notification channel.
     */
    private fun createNotificationChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                UsageTrackingConfig.NOTIFICATION_CHANNEL_ID,
                getString(R.string.usage_notification_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {

                description = getString(
                    R.string.notification_sync
                )

                setShowBadge(false)
            }

            val manager = getSystemService(
                NotificationManager::class.java
            )

            manager.createNotificationChannel(channel)
        }
    }

    /**
     * Build the foreground notification.
     */
    private fun createNotification(): Notification {

        val openAppIntent = Intent(
            this,
            MainActivity::class.java
        )

        val openAppPendingIntent = PendingIntent.getActivity(
            this,
            100,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(
            this,
            UsageForegroundService::class.java
        ).apply {
            action = UsageTrackingConfig.ACTION_STOP
        }

        val stopPendingIntent = PendingIntent.getService(
            this,
            101,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(
            this,
            UsageTrackingConfig.NOTIFICATION_CHANNEL_ID
        )
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(
                getString(R.string.notification_status)
            )
            .setContentText(
                getString(R.string.notification_sync)
            )
            .setContentIntent(openAppPendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_dialog_info,
                getString(R.string.stop_tracking),
                stopPendingIntent
            )
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }

    companion object {

        /** Step 29 watchdog liveness flag. */
        @Volatile
        var isRunning: Boolean = false
            internal set

        /**
         * Start the visible foreground service.
         */
        fun start(context: android.content.Context) {

            val intent = Intent(
                context,
                UsageForegroundService::class.java
            )

            ContextCompat.startForegroundService(
                context,
                intent
            )
        }

        /**
         * Stop the foreground service.
         */
        fun stop(context: android.content.Context) {

            val intent = Intent(
                context,
                UsageForegroundService::class.java
            ).apply {
                action = UsageTrackingConfig.ACTION_STOP
            }

            context.startService(intent)
        }
    }
}
