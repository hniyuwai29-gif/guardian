package com.sunny.guardian.child.locking

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.audio.AudioRequest
import com.sunny.guardian.child.camera.CameraRequest
import com.sunny.guardian.child.screen.ScreenRequest
import com.sunny.guardian.core.firebase.ScreenSessions
import com.sunny.guardian.core.firebase.CameraSnapshots
import java.time.Instant
import java.time.ZoneId

internal const val MANUAL_LOCK_FAMILY = "manual_lock_family"
internal const val MANUAL_LOCK_UNTIL = "manual_lock_until"

class GuardianMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // The worker fetches the current token, which may rotate again before it runs.
        LockTokenUploadWorker.enqueue(this)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val familyId = FamilyPreferences.getFamilyId(this) ?: return
        val data = message.data
        if (data["familyId"] != familyId) return
        if (data["command"] == "screen_request") {
            val sessionId = data["sessionId"] ?: return
            if (ScreenSessions.sessionIdPattern.matches(sessionId)) {
                ScreenRequest(familyId, sessionId).notifyChild(this)
            }
            return
        }
        if (data["command"] == "camera_snapshot") {
            val photoId = data["photoId"] ?: return
            if (!CameraSnapshots.photoIdPattern.matches(photoId)) return
            val request = CameraRequest(familyId, photoId)
            if (!CameraRequest.dashboardVisible || !request.start(this)) request.notifyChild(this)
            return
        }
        if (data["command"] == "audio_request") {
            val sessionId = data["sessionId"] ?: return
            // FCM only posts the approval prompt. High-priority delivery does not
            // grant background access to the while-in-use microphone permission.
            AudioRequest(familyId, sessionId).notifyChild(this)
            return
        }
        if (data["command"] != "lock_now") return

        val now = System.currentTimeMillis()
        val sentAt = data["sentAt"]?.toLongOrNull() ?: return
        if (sentAt !in (now - 300_000)..(now + 60_000)) return

        val zone = ZoneId.systemDefault()
        val until = Instant.ofEpochMilli(sentAt).atZone(zone).toLocalDate()
            .plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        if (until <= now) return

        FamilyPreferences.preferences(this).edit()
            .putString(MANUAL_LOCK_FAMILY, familyId)
            .putLong(MANUAL_LOCK_UNTIL, until)
            .commit()
    }
}
