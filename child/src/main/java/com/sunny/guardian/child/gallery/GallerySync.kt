package com.sunny.guardian.child.gallery

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.google.firebase.FirebaseApp
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.MainActivity
import com.sunny.guardian.child.R
import java.util.concurrent.TimeUnit

internal object GallerySync {
    const val CHANNEL = "gallery_sharing"
    private const val NOTIFICATION = 901
    private const val WORK = "gallery_sharing"
    const val FAMILY_ID = "family_id"

    val mediaPermission: String
        get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES
        else Manifest.permission.READ_EXTERNAL_STORAGE

    fun mediaPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 34) {
        arrayOf(mediaPermission, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
    } else {
        arrayOf(mediaPermission)
    }

    fun hasMediaAccess(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, mediaPermission) == PackageManager.PERMISSION_GRANTED ||
            (Build.VERSION.SDK_INT >= 34 && ContextCompat.checkSelfPermission(
                context, Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
            ) == PackageManager.PERMISSION_GRANTED)

    fun canNotify(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun isVisible(context: Context): Boolean =
        canNotify(context) && context.getSystemService(NotificationManager::class.java)
            .activeNotifications.any { it.id == NOTIFICATION }

    fun canUpload(context: Context, familyId: String): Boolean =
        familyId.isNotBlank() && FamilyPreferences.getFamilyId(context) == familyId &&
            hasMediaAccess(context) && isVisible(context)

    fun enable(context: Context): Boolean {
        val familyId = FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }
            ?: return false
        if (!hasMediaAccess(context) || !canNotify(context) ||
            FirebaseApp.getApps(context).isEmpty()
        ) return false

        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL, context.getString(R.string.notification_gallery_channel), NotificationManager.IMPORTANCE_LOW
            )
        )
        val openApp = PendingIntent.getActivity(
            context, NOTIFICATION, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        manager.notify(
            NOTIFICATION,
            Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle(context.getString(R.string.notification_status))
                .setContentText(context.getString(R.string.notification_sync))
                .setContentIntent(openApp)
                .setOngoing(true)
                .build()
        )
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK,
            ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
            PeriodicWorkRequestBuilder<GalleryUploadWorker>(30, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setInputData(workDataOf(FAMILY_ID to familyId))
                .build()
        )
        return true
    }

    fun disable(context: Context) {
        context.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
        WorkManager.getInstance(context).cancelUniqueWork(WORK)
    }
}
