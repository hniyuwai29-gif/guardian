package com.sunny.guardian.child.locking

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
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
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.QuerySnapshot
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.blocking.AppBlockingService
import com.sunny.guardian.child.notifications.DndController
import com.sunny.guardian.child.polish.TransparencyActivity
import com.sunny.guardian.core.firebase.AudioSessions
import com.sunny.guardian.core.firebase.CameraLiveSessions
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.ScreenSessions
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
    override fun onCreate() {
        super.onCreate()
        isRunning = true
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — LockCommandService")
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sessionCommands = SessionCommandHandler(this, scope)
    private val lockJobs = mutableMapOf<String, Job>()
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
        sessionCommands.cancel()
        lockJobs.values.toList().forEach { it.cancel() }
        lockJobs.clear()
        listeningFamily = familyId
        listenerJob = scope.launch {
            try {
                DndController.syncState(this@LockCommandService, familyId)
            } catch (error: Exception) {
                Log.w(TAG, "Could not sync Do Not Disturb state", error)
            }
            while (isActive && eligibleFamily(this@LockCommandService) == familyId) {
                try {
                    listenForCommands(familyId)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    DeviceDiagnostics.record(this@LockCommandService, "အမှား — အမိန့်များကို ဖတ်ရှု၍ မရပါ")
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

        val observed = mutableSetOf<String>()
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
            observed.retainAll(snapshot.documents.map { it.id }.toSet())
            for (command in snapshot.documents.sortedBy { it.getTimestamp("createdAt") }) {
                if (observed.add(command.id)) DeviceDiagnostics.record(this, "အမိန့် လက်ခံရရှိ")
                when (command.getString("type")) {
                    "audio_start", "screen_start", "camera_snapshot", "camera_live_start" ->
                        sessionCommands.request(family, command)
                    "audio_stop", "screen_stop", "camera_live_stop" -> stopSession(familyId, command)
                    "camera_torch" -> handleTorch(familyId, command)
                    "dnd_set" -> handleDnd(familyId, command)
                    "lock_now", "unlock_now" -> {
                        if (lockJobs[command.id]?.isActive == true) continue
                        val unlock = command.getString("type") == "unlock_now"
                        lockJobs[command.id] = scope.launch {
                            try {
                                while (eligibleFamily(this@LockCommandService) == familyId) {
                                    try {
                                        if (if (unlock) AppBlockingService.unlockNow(familyId)
                                            else AppBlockingService.lockNow(familyId)) {
                                            val completedAt = FieldValue.serverTimestamp()
                                            firestore.batch()
                                                .update(command.reference, mapOf("status" to "done", "completedAt" to completedAt))
                                                .set(family.collection("commandResults").document(command.id), mapOf("completedAt" to completedAt))
                                                .commit().await()
                                            DeviceDiagnostics.record(this@LockCommandService, if (unlock) "လော့ခ်ဖြေ အမိန့် ပြီးဆုံး" else "လော့ခ်အမိန့် ပြီးဆုံး")
                                            break
                                        }
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (error: Exception) {
                                        Log.w(TAG, "Could not acknowledge lock command", error)
                                    }
                                    delay(RETRY_DELAY_MS)
                                }
                            } finally {
                                lockJobs.remove(command.id)
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun stopSession(familyId: String, command: DocumentSnapshot) {
        val sessionId = (command.get("payload") as? Map<*, *>)?.get("sessionId") as? String ?: return
        val session = when (command.getString("type")) {
            "audio_stop" -> AudioSessions.current(familyId)
            "camera_live_stop" -> CameraLiveSessions.current(familyId)
            else -> ScreenSessions.current(familyId)
        }
        val ack = FirebaseServices.firestore.collection("families").document(familyId)
            .collection("commandResults").document(command.id)

        val completed = FirebaseServices.firestore.runTransaction { transaction ->
            if (transaction.get(command.reference).getString("status") != "pending") {
                return@runTransaction false
            }
            val current = transaction.get(session)
            if (current.getString("sessionId") == sessionId &&
                current.getString("phase") in listOf("requested", "live")
            ) {
                transaction.update(session, "phase", "ended")
            }
            val completedAt = FieldValue.serverTimestamp()
            transaction.update(command.reference, mapOf("status" to "done", "completedAt" to completedAt))
            transaction.set(ack, mapOf("completedAt" to completedAt, "outcome" to "done"))
            true
        }.await()
        if (completed) DeviceDiagnostics.record(this, "ရပ်ဆိုင်းရန် အမိန့် ပြီးဆုံး")
    }

    private suspend fun handleTorch(familyId: String, command: DocumentSnapshot) {
        val payload = command.get("payload") as? Map<*, *> ?: return
        val sessionId = payload["sessionId"] as? String ?: return
        val on = (payload["torch"] as? String) == "on"
        val family = FirebaseServices.firestore.collection("families").document(familyId)
        val session = CameraLiveSessions.current(familyId)
        val applied = FirebaseServices.firestore.runTransaction { transaction ->
            if (transaction.get(command.reference).getString("status") != "pending") {
                return@runTransaction false
            }
            val current = transaction.get(session)
            val active = current.getString("sessionId") == sessionId &&
                current.getString("phase") in listOf("requested", "live")
            if (active) transaction.update(session, "torchRequested", on)
            transaction.acknowledge(family, command.reference, if (active) "done" else "failed")
            active
        }.await()
        if (applied) DeviceDiagnostics.record(this, "ဖလက်ရှ်မီး အမိန့် ပြီးဆုံး")
    }

    private suspend fun handleDnd(familyId: String, command: DocumentSnapshot) {
        val payload = command.get("payload") as? Map<*, *> ?: return
        val muted = (payload["muted"] as? String) == "on"
        val family = FirebaseServices.firestore.collection("families").document(familyId)
        val pending = FirebaseServices.firestore.runTransaction { transaction ->
            transaction.get(command.reference).getString("status") == "pending"
        }.await()
        if (!pending) return
        val applied = DndController.apply(this, muted)
        try {
            DndController.syncState(this, familyId)
        } catch (error: Exception) {
            Log.w(TAG, "Could not sync Do Not Disturb state", error)
        }
        FirebaseServices.firestore.runTransaction { transaction ->
            if (transaction.get(command.reference).getString("status") != "pending") {
                return@runTransaction false
            }
            transaction.acknowledge(family, command.reference, if (applied) "done" else "failed")
            true
        }.await()
        DeviceDiagnostics.record(this, if (applied) "အသံပိတ် အမိန့် ပြီးဆုံး" else "အသံပိတ် အမိန့် မဆောင်ရွက်နိုင်ပါ")
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — LockCommandService")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        /** Step 29 watchdog liveness flag. */
        @Volatile
        var isRunning: Boolean = false
            internal set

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
