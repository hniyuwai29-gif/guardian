package com.sunny.guardian.parent.imagealerts

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.parent.FamilyPreferences
import com.sunny.guardian.parent.MainActivity
import com.sunny.guardian.parent.R

class ImageAlertMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        saveToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (message.data["type"] != "image_alert") return
        val familyId = FamilyPreferences.getFamilyId(this) ?: return
        if (message.data["familyId"] != familyId || !canNotify(this)) return
        val alertId = message.data["alertId"] ?: return
        val tap = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(OPEN_IMAGE_ALERTS, true)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        manager(this).notify(
            "$familyId/$alertId", 0,
            Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_gallery)
                .setContentTitle(getString(R.string.image_alerts_title))
                .setContentText(getString(R.string.image_alerts_notification))
                .setVisibility(Notification.VISIBILITY_PRIVATE)
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
        )
    }

    internal companion object {
        const val OPEN_IMAGE_ALERTS = "open_image_alerts"
        private const val CHANNEL = "image_alerts"

        fun hasPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

        fun canNotify(context: Context): Boolean {
            val notifications = manager(context)
            return hasPermission(context) && notifications.areNotificationsEnabled() &&
                notifications.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun register(context: Context) {
            if (FirebaseApp.getApps(context).isEmpty() || FamilyPreferences.getFamilyId(context) == null) return
            manager(context).createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.image_alerts_title),
                    NotificationManager.IMPORTANCE_DEFAULT)
            )
            if (!canNotify(context)) return
            val app = context.applicationContext
            FirebaseMessaging.getInstance().token.addOnSuccessListener { saveToken(app, it) }
        }

        fun openSettings(context: Context) {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            })
        }

        private fun saveToken(context: Context, token: String) {
            if (!canNotify(context)) return
            val familyId = FamilyPreferences.getFamilyId(context) ?: return
            if (FirebaseServices.auth.currentUser == null) return
            FirebaseServices.firestore.document("families/$familyId/imageAlertMessaging/parent")
                .set(mapOf("token" to token))
        }

        private fun manager(context: Context) = context.getSystemService(NotificationManager::class.java)
    }
}
