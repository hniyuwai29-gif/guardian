package com.sunny.guardian.child.locking

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.blocking.AppBlockingService
import com.sunny.guardian.child.polish.TransparencyActivity
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

class LockCommandService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var listenerJob: Job? = null
    private var listeningFamily: String? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val familyId = eligibleFamily(this)
        if (intent?.action == ACTION_DISMISSED || familyId == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (listeningFamily == familyId && listenerJob?.isActive == true) return START_STICKY

        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(
            CHANNEL_ID, getString(R.string.lock_commands_title), NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) })

        val openApp = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, TransparencyActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismiss = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, LockCommandService::class.java).apply {
                action = ACTION_DISMISSED
            }, PendingIntent.FLAG_IMMUTABLE
        )
        val message = getString(R.string.lock_commands_listening)
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.lock_commands_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setDeleteIntent(dismiss)
            .setOngoing(true)
            .build())

        listenerJob?.cancel()
        listeningFamily = familyId
        listenerJob = scope.launch {
            while (isActive && eligibleFamily(this@LockCommandService) == familyId) {
                try {
                    listenForCommands(familyId)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    Log.w(TAG, "Could not process lock commands", exception)
                    delay(RETRY_DELAY_MS)
                }
            }
            stopSelf()
        }
        return START_STICKY
    }

    private suspend fun listenForCommands(familyId: String) {
        val firestore = FirebaseServices.firestore
        val family = firestore.collection("families").document(familyId)
        val pendingCommands = family.collection("commands")
            .whereEqualTo("status", "pending")

        callbackFlow<QuerySnapshot> {
            val registration = pendingCommands.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                if (error != null) {
                    close(error)
                } else if (snapshot != null && !snapshot.metadata.isFromCache) {
                    trySend(snapshot)
                }
            }
            awaitClose { registration.remove() }
        }.conflate().collect { snapshot ->
            for (command in snapshot.documents) {
                if (command.getString("type") != "lock_now") continue
                // Leave commands pending while the accessibility lock is unavailable.
                while (true) {
                    if (eligibleFamily(this) != familyId) {
                        stopSelf()
                        return@collect
                    }
                    if (AppBlockingService.lockNow(familyId)) break
                    delay(RETRY_DELAY_MS)
                }

                val completedAt = FieldValue.serverTimestamp()
                firestore.batch()
                    .update(command.reference, mapOf("status" to "done", "completedAt" to completedAt))
                    .set(family.collection("commandResults").document(command.id), mapOf("completedAt" to completedAt))
                    .commit()
                    .await()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        internal const val CHANNEL_ID = "guardian_lock_commands"
        private const val NOTIFICATION_ID = 1502
        private const val ACTION_DISMISSED = "com.sunny.guardian.child.LOCK_COMMANDS_DISMISSED"
        private const val RETRY_DELAY_MS = 5_000L
        private const val TAG = "GuardianLockCommands"

        private fun eligibleFamily(context: Context): String? {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
            ) return null

            return try {
                if (FirebaseServices.auth.currentUser == null) null
                else FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }
            } catch (_: IllegalStateException) {
                null
            }
        }

        fun startIfEligible(context: Context) {
            val intent = Intent(context, LockCommandService::class.java)
            if (eligibleFamily(context) == null) {
                context.stopService(intent)
                return
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (exception: IllegalStateException) {
                Log.w(TAG, "Could not start the lock command listener", exception)
            }
        }
    }
}
