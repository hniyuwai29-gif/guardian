package com.sunny.guardian.parent.commands

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.core.firebase.FirebaseServices
import com.sunny.guardian.core.firebase.PairingRepository
import com.sunny.guardian.parent.R
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.tasks.await

private fun family(familyId: String) =
    FirebaseServices.firestore.collection("families").document(familyId)

internal suspend fun sendSessionCommand(
    familyId: String,
    type: String,
    payload: Map<String, String>
): String {
    val uid = PairingRepository().ensureAnonymousSignIn()
    val command = family(familyId).collection("commands").document()
    command.set(mapOf(
        "type" to type,
        "createdAt" to FieldValue.serverTimestamp(),
        "status" to "pending",
        "createdBy" to uid,
        "payload" to payload
    )).await()
    return command.id
}

private fun result(familyId: String, commandId: String) =
    family(familyId).collection("commandResults").document(commandId)

internal suspend fun awaitSessionCommand(familyId: String, commandId: String): String =
    callbackFlow {
        val registration = result(familyId, commandId).addSnapshotListener { snapshot, error ->
            if (error != null) close(error)
            else snapshot?.getString("outcome")?.let { trySend(it) }
        }
        awaitClose { registration.remove() }
    }.first()

@Composable
internal fun sessionCommandStatus(familyId: String, commandId: String?): Int {
    var status by remember(familyId, commandId) { mutableIntStateOf(R.string.session_command_pending) }
    DisposableEffect(familyId, commandId) {
        val registration = commandId?.let {
            result(familyId, it)
                .addSnapshotListener { snapshot, error ->
                    status = when {
                        error != null -> R.string.session_command_failed
                        snapshot?.exists() != true -> R.string.session_command_pending
                        snapshot.getString("outcome") == "done" -> R.string.session_command_done
                        snapshot.getString("outcome") == "declined" -> R.string.session_command_declined
                        else -> R.string.session_command_failed
                    }
                }
        }
        onDispose { registration?.remove() }
    }
    return status
}
