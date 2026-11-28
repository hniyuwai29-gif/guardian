package com.sunny.guardian.child.audio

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
import com.sunny.guardian.core.firebase.AudioSessions

internal data class AudioRequest(val familyId: String, val sessionId: String, val expiresAt: Long) {

    fun isCurrent(context: Context): Boolean =
        familyId == FamilyPreferences.getFamilyId(context) &&
            AudioSessions.sessionIdPattern.matches(sessionId) &&
            expiresAt - System.currentTimeMillis() in 1..(AudioSessions.SESSION_MILLIS + 5_000)

    fun intent(context: Context, target: Class<*>): Intent =
        Intent(context, target).putExtra("familyId", familyId)
            .putExtra("sessionId", sessionId).putExtra("expiresAt", expiresAt)

    fun notifyChild(context: Context) {
        if (!isCurrent(context) || !notificationAllowed(context)) return
        val open = PendingIntent.getActivity(
            context, REQUEST_NOTIFICATION, intent(context, AudioRequestActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(context.getString(R.string.audio_request))
            .setContentText(context.getString(R.string.audio_request_hint))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setTimeoutAfter((expiresAt - System.currentTimeMillis()).coerceAtLeast(1))
            .build()
        context.getSystemService(NotificationManager::class.java).notify(REQUEST_NOTIFICATION, notification)
    }

    companion object {
        const val CHANNEL = "live_microphone"
        const val REQUEST_NOTIFICATION = 1101

        fun from(intent: Intent?): AudioRequest? {
            val family = intent?.getStringExtra("familyId") ?: return null
            val session = intent.getStringExtra("sessionId") ?: return null
            return AudioRequest(family, session, intent.getLongExtra("expiresAt", 0L))
        }

        fun notificationAllowed(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java)
            val channel = manager.getNotificationChannel(CHANNEL) ?: run {
                manager.createNotificationChannel(
                    NotificationChannel(CHANNEL, context.getString(R.string.audio_channel), NotificationManager.IMPORTANCE_DEFAULT)
                )
                manager.getNotificationChannel(CHANNEL) ?: return false
            }
            val groupBlocked = android.os.Build.VERSION.SDK_INT >= 28 && channel.group?.let {
                manager.getNotificationChannelGroup(it)?.isBlocked
            } == true
            return manager.areNotificationsEnabled() && channel.importance != NotificationManager.IMPORTANCE_NONE &&
                !groupBlocked
        }

        fun microphoneAllowed(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
    }
}
