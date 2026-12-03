package com.sunny.guardian.child.notifications

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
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
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.polish.TransparencyActivity
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.SocialDetectionSettings
import java.util.Date

class NotificationSyncService : NotificationListenerService() {
    override fun onCreate() {
        super.onCreate()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — NotificationSyncService")
    }

    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val preferences by lazy { FamilyPreferences.preferences(this) }
    private var auth: FirebaseAuth? = null
    private var connected = false
    private var indicatorPosted = false
    private var keywordListener: ListenerRegistration? = null
    private var keywordPair: Pair<String, String>? = null
    private var keywords = emptyList<String>()
    private val pairingListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        refreshSyncState()
    }
    private val authListener = FirebaseAuth.AuthStateListener { refreshSyncState() }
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
        refreshSyncState()
    }

    override fun onListenerDisconnected() {
        stopSync()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        stopSync()
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — NotificationSyncService")
    }

    private fun stopSync() {
        if (!connected) return
        connected = false
        if (Build.VERSION.SDK_INT >= 28) unregisterReceiver(indicatorSettingsListener)
        preferences.unregisterOnSharedPreferenceChangeListener(pairingListener)
        auth?.removeAuthStateListener(authListener)
        auth = null
        refreshSyncState()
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
        val appPackage = posted.packageName
        val appName = appName(appPackage)
        val title = (extras.getCharSequence(Notification.EXTRA_TITLE)
            ?: extras.getCharSequence(Notification.EXTRA_TITLE_BIG)
            ?: messaging?.conversationTitle)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT)
            ?: extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString("\n")
            ?: extras.getCharSequence(Notification.EXTRA_TEXT)
            ?: messaging?.messages?.lastOrNull()?.text)?.toString().orEmpty()
        val postedAt = Timestamp(Date(posted.postTime))
        val data = mapOf(
            "appPackage" to appPackage,
            "appName" to appName,
            "title" to title,
            "text" to text,
            "postedAt" to postedAt
        )
        FirebaseServices.firestore.collection("families").document(familyId)
            .collection("notifications").add(data)
            .addOnFailureListener { error ->
                val code = (error as? FirebaseFirestoreException)?.code
                Log.w(TAG, "Notification upload failed ($code)")
            }
        if (keywordPair != (familyId to auth?.currentUser?.uid)) return
        for (keyword in keywords) {
            val match = text.indexOf(keyword, ignoreCase = true)
            if (match < 0 && !title.contains(keyword, ignoreCase = true)) continue

            val start = (match - (SocialDetectionSettings.MAX_SNIPPET_LENGTH - keyword.length) / 2)
                .coerceAtLeast(0)
            val end = (start + SocialDetectionSettings.MAX_SNIPPET_LENGTH).coerceAtMost(text.length)
            val snippet = text.substring(start, end)
                .dropWhile(Char::isLowSurrogate).dropLastWhile(Char::isHighSurrogate)
            SocialDetectionSettings.alerts(familyId).add(mapOf(
                "appPackage" to appPackage,
                "appName" to appName,
                "keyword" to keyword,
                "snippet" to snippet,
                "timestamp" to postedAt
            )).addOnFailureListener { error ->
                val code = (error as? FirebaseFirestoreException)?.code
                Log.w(TAG, "Social alert upload failed ($code)")
            }
        }
    }

    private fun refreshSyncState() {
        refreshIndicator()
        val familyId = pairedFamilyId()
        val uid = auth?.currentUser?.uid
        val pair = if (familyId != null && uid != null) familyId to uid else null
        if (pair == keywordPair) return

        keywordListener?.remove()
        keywordPair = pair
        keywords = emptyList()
        keywordListener = pair?.let { current ->
            SocialDetectionSettings.document(current.first)
                .addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (keywordPair == current) {
                        // Use the current server settings so a stale cache cannot report removed keywords.
                        keywords = snapshot?.takeUnless { it.metadata.isFromCache }
                            ?.let(SocialDetectionSettings::keywords).orEmpty()
                        if (error != null) Log.w(TAG, "Social detection settings unavailable (${error.code})")
                    }
                }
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
