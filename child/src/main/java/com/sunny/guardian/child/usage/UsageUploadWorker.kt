package com.sunny.guardian.child.usage

import android.content.Context

import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters

import com.google.firebase.firestore.FirebaseFirestore
import com.sunny.guardian.child.FamilyPreferences

import kotlinx.coroutines.tasks.await

import java.security.MessageDigest

class UsageUploadWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private fun createDocumentId(
        date: String,
        packageName: String
    ): String {

        val input = "$date|$packageName"

        val hash = MessageDigest
            .getInstance("SHA-256")
            .digest(input.toByteArray())

        val hashString = hash.joinToString("") {
            "%02x".format(it)
        }

        return "${date}_$hashString"
    }

    override suspend fun doWork(): Result {

        return try {

            val familyId = inputData.getString(
                UsageTrackingConfig.WORK_INPUT_FAMILY_ID
            ) ?: FamilyPreferences.getFamilyId(
                applicationContext
            )

            if (familyId.isNullOrBlank()) {
                return Result.failure()
            }

            if (
                familyId ==
                UsageTrackingConfig.FAMILY_ID_PLACEHOLDER
            ) {
                return Result.failure()
            }

            // Ensure that a stale worker cannot upload
            // to a different family after local pairing changes.
            val savedFamilyId =
                FamilyPreferences.getFamilyId(applicationContext)

            if (savedFamilyId != familyId) {
                return Result.failure()
            }

            val collector = UsageStatsCollector(
                applicationContext
            )

            if (!collector.hasUsageAccess()) {
                return Result.failure()
            }

            val reports = collector.collectToday()

            val firestore = FirebaseFirestore.getInstance()

            val collection = firestore
                .collection("families")
                .document(familyId)
                .collection("usageReports")

            for (report in reports) {

                val documentId = createDocumentId(
                    report.date,
                    report.appPackage
                )

                // Write a map so an unmeasured mobileBytes stays absent
                // (a POJO null would be stored and fail rule validation).
                val data = mutableMapOf<String, Any>(
                    "date" to report.date,
                    "appPackage" to report.appPackage,
                    "minutesUsed" to report.minutesUsed
                )
                report.mobileBytes?.let { data["mobileBytes"] = it }

                collection
                    .document(documentId)
                    .set(data)
                    .await()
            }

            Result.success()

        } catch (exception: SecurityException) {

            Result.failure()

        } catch (exception: Exception) {

            Result.retry()
        }
    }
}
