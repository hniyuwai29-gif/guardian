package com.sunny.guardian.child.notifications

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.tasks.await

/** Parent-controlled Do Not Disturb mute for the child phone. */
internal object DndController {
    private const val TAG = "GuardianDnd"

    fun accessGranted(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    fun isMuted(context: Context): Boolean =
        context.getSystemService(NotificationManager::class.java).currentInterruptionFilter ==
            NotificationManager.INTERRUPTION_FILTER_NONE

    /** Returns true when the requested mute state is in effect afterwards. */
    fun apply(context: Context, muted: Boolean): Boolean {
        if (!accessGranted(context)) return false
        return try {
            context.getSystemService(NotificationManager::class.java).setInterruptionFilter(
                if (muted) NotificationManager.INTERRUPTION_FILTER_NONE
                else NotificationManager.INTERRUPTION_FILTER_ALL
            )
            isMuted(context) == muted
        } catch (error: SecurityException) {
            Log.w(TAG, "Do Not Disturb change was denied", error)
            false
        }
    }

    suspend fun syncState(context: Context, familyId: String) {
        FirebaseServices.firestore.collection("families").document(familyId)
            .collection("settings").document("dnd")
            .set(mapOf(
                "muted" to isMuted(context),
                "accessGranted" to accessGranted(context),
                "updatedAt" to FieldValue.serverTimestamp()
            )).await()
    }
}
