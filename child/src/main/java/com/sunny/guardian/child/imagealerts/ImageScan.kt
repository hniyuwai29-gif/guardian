package com.sunny.guardian.child.imagealerts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.gallery.GallerySync
import com.sunny.guardian.child.polish.TransparencyActivity
import java.util.concurrent.TimeUnit

internal object ImageScan {
    const val CHANNEL = "image_scan"
    const val FAMILY_ID = "family_id"
    private const val NOTIFICATION_ID = 921

    fun schedule(context: Context) {
        val familyId = FamilyPreferences.getFamilyId(context) ?: return
        if (FirebaseApp.getApps(context).isEmpty()) return
        FamilyPreferences.imageScanStart(context, familyId) ?: return
        manager(context).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.image_scan_title), NotificationManager.IMPORTANCE_LOW)
        )
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "image_scan",
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<ImageScanWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(FAMILY_ID to familyId))
                .build()
        )
    }

    fun eligible(context: Context, familyId: String): Boolean {
        val notifications = manager(context)
        return FamilyPreferences.getFamilyId(context) == familyId && GallerySync.hasMediaAccess(context) &&
            notifications.areNotificationsEnabled() &&
            (notifications.getNotificationChannel(CHANNEL)?.importance ?: 0) >= NotificationManager.IMPORTANCE_LOW
    }

    fun show(context: Context) {
        val transparency = PendingIntent.getActivity(
            context, NOTIFICATION_ID, Intent(context, TransparencyActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager(context).notify(
            NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle(context.getString(R.string.image_scan_title))
                .setContentText(context.getString(R.string.image_scan_running))
                .setContentIntent(transparency)
                .setOngoing(true)
                .setTimeoutAfter(TimeUnit.MINUTES.toMillis(10))
                .build()
        )
    }

    fun visible(context: Context, familyId: String): Boolean =
        eligible(context, familyId) && manager(context).activeNotifications.any { it.id == NOTIFICATION_ID }

    fun hide(context: Context) = manager(context).cancel(NOTIFICATION_ID)

    private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
}
