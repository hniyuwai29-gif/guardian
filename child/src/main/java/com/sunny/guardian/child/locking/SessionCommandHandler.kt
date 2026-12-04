package com.sunny.guardian.child.locking

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.content.Context
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.Transaction
import com.sunny.guardian.child.audio.AudioRequest
import com.sunny.guardian.child.camera.CameraLiveRequest
import com.sunny.guardian.child.camera.CameraRequest
import com.sunny.guardian.child.screen.ScreenRequest
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull

internal class SessionCommandHandler(
    private val context: Context,
    private val scope: CoroutineScope
) {
    private val approvals = mutableMapOf<String, Job>()

    suspend fun request(family: DocumentReference, command: DocumentSnapshot) {
        if (approvals[command.id]?.isActive == true) return
        val type = command.getString("type")
        val payload = command.get("payload") as? Map<*, *> ?: return
        val createdAt = command.getTimestamp("createdAt") ?: return
        val expiresAt = Timestamp(createdAt.seconds + 120, createdAt.nanoseconds)
        val uid = FirebaseServices.auth.currentUser?.uid ?: return
        val sessionId = payload["sessionId"] as? String
        val record = when (type) {
            "audio_start" -> family.collection("audioSessions").document("current")
            "screen_start" -> family.collection("screenSessions").document("current")
            "camera_live_start" -> family.collection("cameraSessions").document("current")
            "camera_snapshot" -> family.collection("cameraRequests").document(command.id)
            else -> return
        }
        val familyId = family.id
        val notificationsAllowed = when (type) {
            "audio_start" -> AudioRequest.notificationAllowed(context)
            "screen_start" -> ScreenRequest.notificationsAllowed(context)
            else -> CameraRequest.notificationsAllowed(context)
        }
        val prepared = FirebaseServices.firestore.runTransaction { transaction ->
            if (transaction.get(command.reference).getString("status") != "pending") {
                return@runTransaction false
            }
            val current = transaction.get(record)
            val sameRequest = current.getString("commandId") == command.id
            if (sameRequest) return@runTransaction true
            if (!notificationsAllowed || Timestamp.now() >= expiresAt ||
                current.getString("phase") in listOf("requested", "live")
            ) {
                transaction.acknowledge(family, command.reference, "failed")
                return@runTransaction false
            }
            val data = mutableMapOf<String, Any>("commandId" to command.id, "childUid" to uid, "expiresAt" to expiresAt)
            if (type == "camera_snapshot") {
                data["status"] = "pending"
                data["facing"] = payload["facing"] as String
            } else {
                data["sessionId"] = requireNotNull(sessionId)
                data["phase"] = "requested"
                data["latest"] = -1
                if (type == "camera_live_start") {
                    data["facing"] = payload["facing"] as String
                    data["frameTier"] = payload["frameTier"] as String
                    data["torchRequested"] = false
                    data["torchState"] = "off"
                }
            }
            transaction.set(record, data)
            true
        }.await()
        if (!prepared) return

        approvals[command.id] = scope.launch {
            try {
                var prompted = false
                while (true) {
                    try {
                        val expired = Timestamp.now() >= expiresAt
                        val finished = FirebaseServices.firestore.runTransaction { transaction ->
                            if (transaction.get(command.reference).getString("status") != "pending") {
                                return@runTransaction true
                            }
                            val snapshot = transaction.get(record)
                            val phase = snapshot.getString("phase")
                            val status = snapshot.getString("status")
                            val outcome = when {
                                snapshot.getString("commandId") != command.id -> "failed"
                                status == "declined" -> "declined"
                                status == "complete" -> "done"
                                phase == "live" && !expired -> return@runTransaction false
                                phase == "ended" || status == "failed" || expired -> "failed"
                                else -> return@runTransaction false
                            }
                            if (expired && phase in listOf("requested", "live")) {
                                transaction.update(record, "phase", "ended")
                            }
                            transaction.acknowledge(family, command.reference, outcome)
                            true
                        }.await()
                        if (finished) {
                            DeviceDiagnostics.record(context, "တောင်းဆိုမှုအမိန့် ကိုင်တွယ်ပြီးဆုံး")
                            break
                        }
                        if (!prompted && !expired) {
                            prompted = true
                            when (type) {
                                "audio_start" -> AudioRequest(familyId, requireNotNull(sessionId)).notifyChild(context)
                                "screen_start" -> ScreenRequest(familyId, requireNotNull(sessionId)).notifyChild(context)
                                "camera_live_start" -> CameraLiveRequest(familyId, requireNotNull(sessionId)).notifyChild(context)
                                else -> CameraRequest(familyId, command.id).notifyChild(context)
                            }
                        }
                        awaitTerminalState(record, expiresAt)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        DeviceDiagnostics.record(context, "အမှား — တောင်းဆိုမှု အခြေအနေ စစ်ဆေး၍ မရပါ")
                        Log.w("GuardianSessions", "Could not check session command", error)
                        delay(2_000)
                    }
                }
            } finally {
                approvals.remove(command.id)
            }
        }
    }

    private suspend fun awaitTerminalState(record: DocumentReference, expiresAt: Timestamp) {
        val remaining = expiresAt.toDate().time - System.currentTimeMillis()
        withTimeoutOrNull(remaining.coerceAtLeast(1)) {
            callbackFlow {
                val registration = record.addSnapshotListener(MetadataChanges.INCLUDE) { snapshot, error ->
                    if (error != null) {
                        close(error)
                    } else if (snapshot != null && !snapshot.metadata.isFromCache &&
                        (snapshot.getString("phase") == "ended" ||
                            snapshot.getString("status") in listOf("complete", "declined", "failed"))
                    ) {
                        trySend(Unit)
                    }
                }
                awaitClose { registration.remove() }
            }.first()
        }
    }

    fun cancel() {
        approvals.values.toList().forEach { it.cancel() }
        approvals.clear()
    }
}

internal fun Transaction.acknowledge(
    family: DocumentReference,
    command: DocumentReference,
    outcome: String
) {
    val completedAt = FieldValue.serverTimestamp()
    update(command, mapOf("status" to "done", "completedAt" to completedAt))
    set(family.collection("commandResults").document(command.id),
        mapOf("completedAt" to completedAt, "outcome" to outcome))
}

internal suspend fun acknowledgeLiveSession(session: DocumentReference, sessionId: String): Boolean {
    val family = requireNotNull(session.parent.parent)
    return FirebaseServices.firestore.runTransaction { transaction ->
        val state = transaction.get(session)
        if (state.getString("sessionId") != sessionId || state.getString("phase") != "live") {
            return@runTransaction false
        }
        val commandId = state.getString("commandId") ?: return@runTransaction false
        val command = family.collection("commands").document(commandId)
        if (transaction.get(command).getString("status") != "pending") return@runTransaction false
        transaction.acknowledge(family, command, "done")
        true
    }.await()
}

internal suspend fun declineSessionCommand(record: DocumentReference, sessionId: String? = null) {
    val family = requireNotNull(record.parent.parent)
    FirebaseServices.firestore.runTransaction { transaction ->
        val state = transaction.get(record)
        val commandId = state.getString("commandId") ?: return@runTransaction
        val pending = if (sessionId == null) {
            state.getString("status") == "pending"
        } else {
            state.getString("phase") == "requested" && state.getString("sessionId") == sessionId
        }
        if (!pending) return@runTransaction
        val command = family.collection("commands").document(commandId)
        if (transaction.get(command).getString("status") != "pending") return@runTransaction
        if (sessionId == null) {
            transaction.update(record, "status", "declined")
        } else {
            transaction.update(record, "phase", "ended")
        }
        transaction.acknowledge(family, command, "declined")
    }.await()
}
