package com.sunny.guardian.child.camera

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.CameraSnapshots

internal data class CameraRequest(val familyId: String, val photoId: String) {
    fun start(context: Context): Boolean {
        if (!allowed(context)) return false
        return try {
            ContextCompat.startForegroundService(context, intent(context, CameraSnapshotService::class.java))
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    fun notifyChild(context: Context) {
        val manager = notificationManager(context)
        if (!notificationsAllowed(context)) return
        val open = PendingIntent.getActivity(
            context,
            0,
            intent(context, CameraRequestActivity::class.java).setAction(photoId),
            PendingIntent.FLAG_IMMUTABLE
        )
        manager.notify(photoId, REQUEST_NOTIFICATION, NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(context.getString(R.string.camera_request_title))
            .setContentText(context.getString(R.string.camera_request_hint))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setTimeoutAfter(120_000L)
            .build())
    }

    private fun intent(context: Context, target: Class<*>) =
        Intent(context, target).putExtra("familyId", familyId).putExtra("photoId", photoId)

    companion object {
        const val CHANNEL = "camera_snapshots"
        private const val REQUEST_NOTIFICATION = 121

        fun from(context: Context, intent: Intent?): CameraRequest? {
            val familyId = FamilyPreferences.getFamilyId(context) ?: return null
            val photoId = intent?.getStringExtra("photoId") ?: return null
            return if (intent.getStringExtra("familyId") == familyId &&
                CameraSnapshots.photoIdPattern.matches(photoId)
            ) CameraRequest(familyId, photoId) else null
        }

        fun notificationManager(context: Context): NotificationManager =
            context.getSystemService(NotificationManager::class.java).apply {
                createNotificationChannel(NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.camera_channel),
                    NotificationManager.IMPORTANCE_LOW
                ))
            }

        fun notificationsAllowed(context: Context): Boolean {
            val manager = notificationManager(context)
            val channel = manager.getNotificationChannel(CHANNEL) ?: return false
            val groupBlocked = android.os.Build.VERSION.SDK_INT >= 28 && channel.group?.let {
                manager.getNotificationChannelGroup(it)?.isBlocked
            } == true
            return manager.areNotificationsEnabled() &&
                channel.importance != NotificationManager.IMPORTANCE_NONE && !groupBlocked
        }

        fun allowed(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED && notificationsAllowed(context)
    }
}
