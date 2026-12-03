package com.sunny.guardian.child.location

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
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
import android.util.Log

import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

import com.sunny.guardian.child.MainActivity
import com.sunny.guardian.child.R

class LocationForegroundService : Service() {
    override fun onDestroy() {
        isRunning = false
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — LocationForegroundService")
    }


    companion object {

        /** Step 29 watchdog liveness flag. */
        @Volatile
        var isRunning: Boolean = false
            internal set

        internal const val CHANNEL_ID =
            "guardian_location_channel"

        private const val NOTIFICATION_ID = 4001

        const val ACTION_STOP =
            "com.sunny.guardian.child.STOP_LOCATION"

        fun isIndicatorVisible(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE &&
                manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        }

        fun startIfEligible(context: Context) {
            val collector = LocationCollector(context)
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!LocationPreferences.isEnabled(context) ||
                LocationPreferences.getFamilyId(context) == null ||
                !collector.hasLocationPermission() || !collector.hasBackgroundPermission() ||
                !manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE ||
                isIndicatorVisible(context)
            ) return

            try {
                start(context)
            } catch (error: IllegalStateException) {
                Log.w("GuardianLocation", "Could not resume the location indicator", error)
            } catch (error: SecurityException) {
                Log.w("GuardianLocation", "Location permission no longer available", error)
            }
        }

        fun start(context: Context) {

            val intent = Intent(
                context,
                LocationForegroundService::class.java
            )

            ContextCompat.startForegroundService(
                context,
                intent
            )
        }

        fun stop(context: Context) {

            val intent = Intent(
                context,
                LocationForegroundService::class.java
            ).apply {
                action = ACTION_STOP
            }

            context.startService(intent)
        }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — LocationForegroundService")
        createChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (intent?.action == ACTION_STOP) {

            LocationPreferences.setEnabled(
                this,
                false
            )

            LocationScheduler.cancel(this)

            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()

            return START_NOT_STICKY
        }

        // Never run the service without a paired family
        // and explicit local sharing consent.
        if (
            !LocationPreferences.isEnabled(this) ||
            LocationPreferences.getFamilyId(this) == null
        ) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= 34) {

            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )

        } else {

            startForeground(
                NOTIFICATION_ID,
                notification
            )
        }

        return START_STICKY
    }

    private fun createChannel() {

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {

            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_location_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description =
                    getString(R.string.notification_sync)
                setShowBadge(false)
            }

            getSystemService(
                NotificationManager::class.java
            ).createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {

        val openIntent = Intent(
            this,
            MainActivity::class.java
        )

        val openPendingIntent = PendingIntent.getActivity(
            this,
            401,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(
            this,
            LocationForegroundService::class.java
        ).apply {
            action = ACTION_STOP
        }

        val stopPendingIntent = PendingIntent.getService(
            this,
            402,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(
            this,
            CHANNEL_ID
        )
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle(getString(R.string.notification_status))
            .setContentText(
                getString(R.string.notification_sync)
            )
            .setContentIntent(openPendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(
                android.R.drawable.ic_dialog_alert,
                getString(R.string.sos_notification_action),
                openPendingIntent
            )
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                getString(R.string.notification_stop_sharing),
                stopPendingIntent
            )
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? {
        return null
    }
}
