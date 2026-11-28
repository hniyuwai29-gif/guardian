package com.sunny.guardian.child.location

import android.content.Context
import android.util.Log

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

import com.sunny.guardian.core.models.LocationPoint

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
            val point = LocationPoint(lat = location.latitude, lng = location.longitude, timestamp = timestamp)
            LocationPreferences.saveSosLocation(
                applicationContext, familyId, location.latitude, location.longitude
            )
            family.collection("locations").add(point).await()

            try {
                GeofenceMonitor(applicationContext, family, currentUid, sharingSession).check(location, timestamp)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // Preserve the normal upload cadence. Pending events are replayed on the next fix.
                Log.w("GuardianLocation", "Could not check safe zones", error)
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
}
