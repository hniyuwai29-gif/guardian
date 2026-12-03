package com.sunny.guardian.child.location

import android.content.Context
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.sunny.guardian.child.parity.DrivingPolicy
import kotlinx.coroutines.tasks.await

/**
 * Writes a drivingAlerts document when location fixes show sustained
 * fast movement (see DrivingPolicy). Runs only inside the location
 * upload flow, so the existing sharing consent and visible-indicator
 * gates apply unchanged. State is kept per family in preferences.
 */
internal object DrivingDetector {

    private const val PREFS = "guardian_driving"

    suspend fun onFix(
        context: Context,
        family: DocumentReference,
        speedMps: Double?,
        accuracyMeters: Float?,
        lat: Double,
        lng: Double,
        timestamp: Timestamp
    ) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val countKey = "count_${family.id}"
        val alertKey = "alert_${family.id}"
        val state = DrivingPolicy.State(
            consecutiveFast = prefs.getInt(countKey, 0),
            lastAlertAt = prefs.getLong(alertKey, 0L)
        )
        val now = timestamp.toDate().time
        val (next, alert) = DrivingPolicy.onFix(state, speedMps, accuracyMeters, now)
        prefs.edit().putInt(countKey, next.consecutiveFast).apply()
        if (!alert || speedMps == null) return

        family.collection("drivingAlerts").document("drv_$now").set(
            mapOf(
                "timestamp" to timestamp,
                "speedMps" to speedMps,
                "lat" to lat,
                "lng" to lng
            )
        ).await()
        // Consume the throttle only after the alert is stored, so a failed
        // write is retried on the next fast fix instead of being lost.
        prefs.edit().putLong(alertKey, next.lastAlertAt).apply()
    }
}
