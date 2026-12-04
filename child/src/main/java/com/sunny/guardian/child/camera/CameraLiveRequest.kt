package com.sunny.guardian.child.camera

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.google.firebase.firestore.DocumentSnapshot
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.core.firebase.CameraLiveSessions
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.tasks.await

internal data class CameraLiveRequest(val familyId: String, val sessionId: String) {
    val document get() = CameraLiveSessions.current(familyId)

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
        if (!CameraRequest.notificationsAllowed(context)) return
        val open = PendingIntent.getActivity(
            context, REQUEST_NOTIFICATION,
            intent(context, CameraLiveActivity::class.java).setAction(sessionId),
            PendingIntent.FLAG_IMMUTABLE
        )
        CameraRequest.notificationManager(context).notify(
            sessionId, REQUEST_NOTIFICATION, NotificationCompat.Builder(context, CameraRequest.CHANNEL)
                .setSmallIcon(R.drawable.ic_wifi_status)
                .setContentTitle(context.getString(R.string.camera_live_request))
                .setContentText(context.getString(R.string.camera_live_request_hint))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(120_000L)
                .build()
        )
    }

    companion object {
        private const val REQUEST_NOTIFICATION = 122

        fun from(context: Context, intent: Intent?): CameraLiveRequest? {
            val familyId = FamilyPreferences.getFamilyId(context) ?: return null
            val sessionId = intent?.getStringExtra("sessionId") ?: return null
            return if (intent.getStringExtra("familyId") == familyId &&
                CameraLiveSessions.sessionIdPattern.matches(sessionId)
            ) CameraLiveRequest(familyId, sessionId) else null
        }
    }
}
