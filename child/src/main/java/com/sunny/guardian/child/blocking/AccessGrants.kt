package com.sunny.guardian.child.blocking

import com.google.firebase.firestore.ListenerRegistration
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine

private fun <T> watch(register: ((T) -> Unit, (Throwable) -> Unit) -> ListenerRegistration): Flow<T> =
    callbackFlow {
        val listener = register({ trySend(it) }, { close(it) })
        awaitClose { listener.remove() }
    }

internal fun accessGrants(family: String, uid: String): Flow<AccessGrants> {
    val root = FirebaseServices.firestore.collection("families").document(family)
    val settings = root.collection("settings")
    val allowed = watch<Set<String>> { emit, fail ->
        settings.document("alwaysAllowed").collection("packages").addSnapshotListener { snapshot, error ->
            if (error != null) fail(error) else emit(snapshot?.documents.orEmpty().map { it.id }.toSet())
        }
    }
    val zone = watch<String> { emit, fail ->
        settings.document("downtimeZone").addSnapshotListener { snapshot, error ->
            if (error != null) fail(error) else emit(snapshot?.getString("zoneId").orEmpty())
        }
    }
    val approvals = watch<List<Approval>> { emit, fail ->
        root.collection("requests").whereEqualTo("childDeviceId", uid).whereEqualTo("status", "approved")
            .addSnapshotListener { snapshot, error ->
                if (error != null) fail(error)
                else emit(snapshot?.documents.orEmpty().mapNotNull { doc ->
                    // Older parents did not record a decision time.
                    val at = (doc.getTimestamp("approvedAt") ?: doc.getTimestamp("createdAt"))
                        ?.toDate()?.time ?: return@mapNotNull null
                    Approval(at, doc.getLong("approvedMinutes") ?: 0L, doc.getString("packageName"))
                })
            }
    }
    val pending = watch<Set<String>> { emit, fail ->
        root.collection("pendingApps").addSnapshotListener { snapshot, error ->
            if (error != null) fail(error) else emit(snapshot?.documents.orEmpty().map { it.id }.toSet())
        }
    }
    return combine(allowed, zone, approvals, pending) { allowedApps, zoneId, approved, pendingApps ->
        AccessGrants(allowedApps, zoneId, approved, pendingApps)
    }
}
