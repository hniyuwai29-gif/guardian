package com.sunny.guardian.child.location

import android.content.Context
import android.util.Log

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

class LocationUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {

        return try {

            // Sharing must have been explicitly enabled.
            if (!LocationPreferences.isEnabled(applicationContext)) {
                return Result.failure()
            }

            // Never use the placeholder family ID.
            val familyId =
                LocationPreferences.getFamilyId(applicationContext)
                    ?: return Result.failure()

            // Pairing must have authenticated this device.
            val currentUid =
                FirebaseAuth.getInstance().currentUser?.uid
                    ?: return Result.retry()

            val collector = LocationCollector(
                applicationContext
            )

            if (!collector.hasLocationPermission()) {
                return Result.failure()
            }

            if (!collector.hasBackgroundPermission()) {
                return Result.failure()
            }

            val firestore = FirebaseFirestore.getInstance()
            val family = firestore.collection("families").document(familyId)

            // Verify the paired device before writing.
            val familySnapshot = family
                .get()
                .await()

            if (
                !familySnapshot.exists() ||
                familySnapshot.getString("childDeviceId") != currentUid ||
                familySnapshot.getBoolean("active") == false
            ) {
                return Result.failure()
            }

            if (!LocationForegroundService.isIndicatorVisible(applicationContext)) {
                return Result.success()
            }

            val sharingSession = LocationPreferences.sharingSession(applicationContext)
            val location = collector.getCurrentLocation() ?: return Result.retry()
            if (!LocationPreferences.isEnabled(applicationContext) ||
                LocationPreferences.getFamilyId(applicationContext) != familyId ||
                LocationPreferences.sharingSession(applicationContext) != sharingSession ||
                !LocationForegroundService.isIndicatorVisible(applicationContext)
            ) {
                return Result.failure()
            }

            val timestamp = Timestamp.now()
            val speedMps = effectiveSpeedMps(location)
            val fields = mutableMapOf<String, Any>(
                "lat" to location.latitude,
                "lng" to location.longitude,
                "timestamp" to timestamp
            )
            if (location.hasAccuracy()) {
                fields["accuracyMeters"] = location.accuracy.toDouble()
            }
            if (speedMps != null && speedMps <= 100.0) {
                fields["speedMps"] = speedMps
            }
            LocationPreferences.saveSosLocation(
                applicationContext, familyId, location.latitude, location.longitude
            )
            family.collection("locations").add(fields).await()
            updateAdaptiveCadence(location, speedMps)

            try {
                GeofenceMonitor(applicationContext, family, currentUid, sharingSession).check(location, timestamp)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Preserve the normal upload cadence. Pending events are replayed on the next fix.
                Log.w("GuardianLocation", "Could not check safe zones", error)
            }
            try {
                DrivingDetector.onFix(
                    applicationContext, family, speedMps,
                    if (location.hasAccuracy()) location.accuracy else null,
                    location.latitude, location.longitude, timestamp
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("GuardianLocation", "Could not check driving state", error)
            }
            Result.success()

        } catch (exception: CancellationException) {

            throw exception

        } catch (exception: SecurityException) {

            Result.failure()

        } catch (exception: Exception) {

            Result.retry()
        }
    }

    /**
     * Adaptive cadence: while moving, upload about every 5 minutes; while
     * stationary, fall back to the periodic 15-minute schedule. Movement is
     * judged from displacement since the previous fix and the fix speed.
     * Never fails the upload result.
     */
    /**
     * Speed for this fix: the GPS-reported speed when present, otherwise
     * displacement since the previous fix divided by elapsed time.
     * Null when neither is available (first fix without GPS speed).
     */
    private fun effectiveSpeedMps(location: android.location.Location): Double? {
        if (location.hasSpeed() && location.speed.isFinite() && location.speed >= 0f) {
            return location.speed.toDouble()
        }
        val previous = LocationPreferences.lastFix(applicationContext) ?: return null
        val results = FloatArray(1)
        android.location.Location.distanceBetween(
            previous.lat, previous.lng, location.latitude, location.longitude, results
        )
        val elapsedSeconds = (System.currentTimeMillis() - previous.timeMs) / 1000.0
        if (elapsedSeconds <= 0.0) return null
        return results[0] / elapsedSeconds
    }

    private fun updateAdaptiveCadence(location: android.location.Location, effectiveSpeedMps: Double?) {
        try {
            val nowMs = System.currentTimeMillis()
            val previous = LocationPreferences.lastFix(applicationContext)
            var moving = false
            var displacementMeters = 0f
            var speedMps = 0f
            if (previous != null) {
                val results = FloatArray(1)
                android.location.Location.distanceBetween(
                    previous.lat, previous.lng, location.latitude, location.longitude, results
                )
                displacementMeters = results[0]
                speedMps = (effectiveSpeedMps ?: 0.0).toFloat()
                moving = displacementMeters >= 100f || speedMps >= 1.5f
            }
            if (previous == null || previous.moving != moving) {
                DeviceDiagnostics.record(
                    applicationContext,
                    "တည်နေရာ ကြားချိန် — " +
                        (if (moving) "လှုပ်ရှားနေ (၅ မိနစ်)" else "ရပ်နေ (၁၅ မိနစ်)") +
                        " · ${displacementMeters.toInt()}m · ${"%.1f".format(speedMps)}m/s"
                )
            }
            LocationPreferences.saveLastFix(
                applicationContext, location.latitude, location.longitude, nowMs, moving
            )
            if (moving) {
                LocationScheduler.scheduleFollowUp(applicationContext)
            } else {
                LocationScheduler.cancelFollowUp(applicationContext)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("GuardianLocation", "Adaptive cadence update failed", error)
        }
    }
}
