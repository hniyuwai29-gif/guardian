package com.sunny.guardian.child.screen

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.firebase.firestore.DocumentSnapshot
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.ScreenSessions
import kotlinx.coroutines.tasks.await

internal data class ScreenRequest(val familyId: String, val sessionId: String) {
    val document get() = ScreenSessions.current(familyId)

    fun matches(snapshot: DocumentSnapshot): Boolean {
        val uid = FirebaseServices.auth.currentUser?.uid ?: return false
        return snapshot.getString("sessionId") == sessionId && snapshot.getString("childUid") == uid
    }

    suspend fun transition(from: String?, to: String): Boolean =
        FirebaseServices.firestore.runTransaction { transaction ->
            val snapshot = transaction.get(document)
            val phase = snapshot.getString("phase")
            if (!matches(snapshot) || phase == "ended" || (from != null && phase != from)) {
                false
            } else {
                transaction.update(document, "phase", to)
                true
            }
        }.await()

    fun intent(context: Context, target: Class<*>) =
        Intent(context, target).putExtra("familyId", familyId).putExtra("sessionId", sessionId)

    fun notifyChild(context: Context) {
        if (!notificationsAllowed(context)) return
        val open = PendingIntent.getActivity(
            context, REQUEST_NOTIFICATION,
            intent(context, ScreenRequestActivity::class.java).setAction(sessionId),
            PendingIntent.FLAG_IMMUTABLE
        )
        notificationManager(context).notify(
            sessionId, REQUEST_NOTIFICATION, NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_wifi_status)
                .setContentTitle(context.getString(R.string.screen_request))
                .setContentText(context.getString(R.string.screen_request_hint))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(120_000L)
                .build()
        )
    }

    companion object {
        const val CHANNEL = "screen_sharing"
        private const val REQUEST_NOTIFICATION = 130

        fun from(context: Context, intent: Intent?): ScreenRequest? {
            val familyId = FamilyPreferences.getFamilyId(context) ?: return null
            val sessionId = intent?.getStringExtra("sessionId") ?: return null
            return if (intent.getStringExtra("familyId") == familyId &&
                ScreenSessions.sessionIdPattern.matches(sessionId)
            ) ScreenRequest(familyId, sessionId) else null
        }

        fun notificationManager(context: Context): NotificationManager =
            context.getSystemService(NotificationManager::class.java).apply {
                createNotificationChannel(NotificationChannel(
                    CHANNEL,
                    context.getString(R.string.screen_title),
                    NotificationManager.IMPORTANCE_DEFAULT
                ))
            }

        fun notificationsAllowed(context: Context): Boolean =
            notificationManager(context).let { manager ->
                val channel = manager.getNotificationChannel(CHANNEL) ?: return false
                val groupBlocked = android.os.Build.VERSION.SDK_INT >= 28 && channel.group?.let {
                    manager.getNotificationChannelGroup(it)?.isBlocked
                } == true
                manager.areNotificationsEnabled() &&
                    channel.importance != NotificationManager.IMPORTANCE_NONE && !groupBlocked
            }
    }
}
