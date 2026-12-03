package com.sunny.guardian.core.firebase

import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.sunny.guardian.core.models.AllowedWindow
import com.sunny.guardian.core.models.AppSchedule
import com.sunny.guardian.core.models.SHARED_GAMES
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class ScheduleRepository {
    private fun collection(family: String) = FirebaseFirestore.getInstance()
        .collection("families").document(family).collection("appSchedules")

    fun updates(family: String): Flow<Map<String, AppSchedule>> = callbackFlow {
        val registration = collection(family).addSnapshotListener { snapshot, error ->
            if (error != null) close(error)
            else if (snapshot != null) {
                try {
                    trySend(snapshot.documents.associate { it.id to it.schedule() })
                } catch (invalid: RuntimeException) {
                    close(invalid)
                }
            }
        }
        awaitClose { registration.remove() }
    }

    suspend fun save(family: String, id: String, rule: AppSchedule) {
        val data = mutableMapOf<String, Any>(
            "dailyLimitMinutes" to rule.dailyLimitMinutes,
            "windows" to rule.windows.map {
                mapOf("days" to it.days, "startMinute" to it.startMinute, "endMinute" to it.endMinute)
            }
        )
        if (id != SHARED_GAMES) data["isGame"] = rule.isGame
        collection(family).document(id).set(data).await()
    }

    private fun DocumentSnapshot.schedule(): AppSchedule {
        val windows = (get("windows") as? List<*>).orEmpty().map { raw ->
            val window = raw as Map<*, *>
            AllowedWindow(
                (window["days"] as List<*>).map { (it as Number).toInt() },
                (window["startMinute"] as Number).toInt(),
                (window["endMinute"] as Number).toInt()
            )
        }
        return AppSchedule(getBoolean("isGame") ?: false, getLong("dailyLimitMinutes")?.toInt() ?: 0, windows)
    }
}
