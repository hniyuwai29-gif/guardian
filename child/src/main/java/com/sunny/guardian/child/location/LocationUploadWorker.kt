package com.sunny.guardian.child.location

import android.content.Context

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore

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

            val point = collector.getCurrentPoint()
                ?: return Result.retry()

            val firestore = FirebaseFirestore.getInstance()

            val locationCollection = firestore
                .collection("families")
                .document(familyId)
                .collection("locations")

            // Verify the paired device before writing.
            val familySnapshot = firestore
                .collection("families")
                .document(familyId)
                .get()
                .await()

            if (
                !familySnapshot.exists() ||
                familySnapshot.getString("childDeviceId") != currentUid
            ) {
                return Result.failure()
            }

            // Each fix gets its own Firestore document.
            locationCollection
                .add(point)
                .await()

            Result.success()

        } catch (exception: SecurityException) {

            Result.failure()

        } catch (exception: Exception) {

            Result.retry()
        }
    }
}
