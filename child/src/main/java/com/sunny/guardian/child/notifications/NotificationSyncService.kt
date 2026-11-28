package com.sunny.guardian.child.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestoreException
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.polish.TransparencyActivity
import com.sunny.guardian.core.firebase.FirebaseServices
import java.util.Date

class NotificationSyncService : NotificationListenerService() {
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val preferences by lazy { FamilyPreferences.preferences(this) }
    private var auth: FirebaseAuth? = null
    private var connected = false
    private var indicatorPosted = false
    private val pairingListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshIndicator()
    }
    private val authListener = FirebaseAuth.AuthStateListener { refreshIndicator() }
    private val indicatorSettingsListener = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            refreshIndicator()
        }
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        if (connected) return
        connected = true
        if (Build.VERSION.SDK_INT >= 28) {
            val filter = IntentFilter().apply {
                addAction(NotificationManager.ACTION_APP_BLOCK_STATE_CHANGED)
                addAction(NotificationManager.ACTION_NOTIFICATION_CHANNEL_BLOCK_STATE_CHANGED)
            }
            ContextCompat.registerReceiver(this, indicatorSettingsListener, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        preferences.registerOnSharedPreferenceChangeListener(pairingListener)
        if (FirebaseApp.getApps(this).any { it.name == FirebaseApp.DEFAULT_APP_NAME }) {
            auth = FirebaseServices.auth.also { it.addAuthStateListener(authListener) }
        }
        refreshIndicator()
    }

    override fun onListenerDisconnected() {
        stopSync()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        stopSync()
        super.onDestroy()
    }

    private fun stopSync() {
        if (!connected) return
        connected = false
        if (Build.VERSION.SDK_INT >= 28) unregisterReceiver(indicatorSettingsListener)
        preferences.unregisterOnSharedPreferenceChangeListener(pairingListener)
        auth?.removeAuthStateListener(authListener)
        auth = null
        refreshIndicator()
    }

    override fun onNotificationPosted(posted: StatusBarNotification) {
        if (posted.packageName == packageName && posted.id == INDICATOR_ID) return
        val familyId = pairedFamilyId() ?: return

        if (!refreshIndicator()) return
        // Android may let the child dismiss an ongoing notification. Pause capture
        // when the indicator is gone until the listener is enabled again.
        if (notifications.activeNotifications.none { it.id == INDICATOR_ID }) return

        val notification = posted.notification
        val extras = notification.extras ?: Bundle.EMPTY
        val messaging = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(notification)
        val data = mapOf(
            "appPackage" to posted.packageName,
            "appName" to appName(posted.packageName),
            "title" to (extras.getCharSequence(Notification.EXTRA_TITLE)
                ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
                ?: messaging?.conversationTitle)?.toString().orEmpty(),
            "text" to (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
                ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
                ?: extras.getCharSequence(Notification.EXTRA_TEXT)
                ?: messaging?.messages?.lastOrNull()?.text)
                ?.toString().orEmpty(),
            "postedAt" to Timestamp(Date(posted.postTime))
        )
        FirebaseServices.firestore.collection("families").document(familyId)
            .collection("notifications").add(data)
            .addOnFailureListener { error ->
                val code = (error as? FirebaseFirestoreException)?.code
                Log.w(TAG, "Notification upload failed ($code)")
            }
    }

    private fun pairedFamilyId(): String? =
        FamilyPreferences.getFamilyId(this)?.takeIf {
            connected && it.isNotBlank() && auth?.currentUser != null
        }

    private fun refreshIndicator(): Boolean {
        if (pairedFamilyId() == null || !isAccessGranted(this) || !notifications.areNotificationsEnabled() ||
            notifications.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
        ) {
            if (indicatorPosted) notifications.cancel(INDICATOR_ID)
            indicatorPosted = false
            return false
        }
        if (indicatorPosted) return true

        notifications.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.notification_sync_title), NotificationManager.IMPORTANCE_LOW)
        )
        val openTransparency = PendingIntent.getActivity(
            this,
            INDICATOR_ID,
            Intent(this, TransparencyActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        notifications.notify(
            INDICATOR_ID,
            Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_wifi_status)
                .setContentTitle(getString(R.string.notification_sync_active))
                .setContentText(getString(R.string.notification_sync_indicator))
                .setContentIntent(openTransparency)
                .setOngoing(true)
                .build()
        )
        indicatorPosted = true
        return true
    }

    private fun appName(appPackage: String): String = try {
        @Suppress("DEPRECATION")
        val application = packageManager.getApplicationInfo(appPackage, 0)
        packageManager.getApplicationLabel(application).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        appPackage
    }

    companion object {
        const val CHANNEL_ID = "notification_sync"
        private const val INDICATOR_ID = 1414
        private const val TAG = "NotificationSync"

        fun isAccessGranted(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 27) {
                context.getSystemService(NotificationManager::class.java)
                    .isNotificationListenerAccessGranted(ComponentName(context, NotificationSyncService::class.java))
            } else {
                context.packageName in NotificationManagerCompat.getEnabledListenerPackages(context)
            }
    }
}
