package com.sunny.guardian.child.locking

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.google.firebase.FirebaseApp
import com.google.firebase.firestore.FirebaseFirestoreException
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await

class LockTokenUploadWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val familyId = FamilyPreferences.getFamilyId(applicationContext) ?: return Result.success()
        if (FirebaseApp.getApps(applicationContext).isEmpty()) return Result.success()
        val uid = FirebaseServices.auth.currentUser?.uid ?: return Result.failure()

        return try {
            val token = FirebaseServices.messaging.token.await()
            if (familyId == FamilyPreferences.getFamilyId(applicationContext)) {
                FirebaseServices.firestore.collection("families").document(familyId)
                    .collection("messaging").document(uid)
                    .set(mapOf("token" to token)).await()
            }
            Result.success()
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: FirebaseFirestoreException) {
            if (exception.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                Result.failure()
            } else {
                Result.retry()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        fun enqueue(context: Context) {
            if (FamilyPreferences.getFamilyId(context) == null ||
                FirebaseApp.getApps(context).isEmpty()
            ) return

            val request = OneTimeWorkRequestBuilder<LockTokenUploadWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "guardian_lock_token",
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                request
            )
        }
    }
}
