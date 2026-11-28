package com.sunny.guardian.parent.usage

import com.google.firebase.firestore.FirebaseFirestore

import com.sunny.guardian.core.models.UsageReport

import kotlinx.coroutines.tasks.await

class UsageReportRepository {

    /**
     * Initialize Firestore only when a repository
     * operation actually needs it.
     *
     * This avoids Firebase initialization during
     * project compilation or object construction.
     */
    private val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    /**
     * Returns today's date in local ISO format.
     *
     * Example: 2026-11-28
     */
    fun getTodayDate(): String {

        val formatter =
            java.text.SimpleDateFormat(
                "yyyy-MM-dd",
                java.util.Locale.US
            )

        return formatter.format(java.util.Date())
    }

    /**
     * Read today's usage reports for a family.
     *
     * Firestore:
     * families/{familyId}/usageReports/{reportId}
     */
    suspend fun getTodayUsage(
        familyId: String
    ): List<UsageReport> {

        require(familyId.isNotBlank()) {
            "Family ID cannot be empty"
        }

        val today = getTodayDate()

        val snapshot = firestore
            .collection("families")
            .document(familyId)
            .collection("usageReports")
            .whereEqualTo("date", today)
            .get()
            .await()

        return snapshot.documents
            .mapNotNull { document ->
                document.toObject(
                    UsageReport::class.java
                )
            }
            .filter { report ->
                report.appPackage.isNotBlank() &&
                    report.minutesUsed >= 0
            }
            .sortedByDescending { report ->
                report.minutesUsed
            }
    }

    suspend fun getSeenAppPackages(familyId: String): Set<String> =
        firestore.collection("families").document(familyId)
            .collection("usageReports").get().await()
            .documents.mapNotNull { it.getString("appPackage") }
            .filter { it.isNotBlank() }
            .toSet()

    /**
     * Calculate total minutes across app reports.
     */
    fun getTotalMinutes(
        reports: List<UsageReport>
    ): Int {

        return reports.sumOf {
            it.minutesUsed
        }
    }

    /**
     * Return the five highest-usage applications.
     */
    fun getTopFiveApps(
        reports: List<UsageReport>
    ): List<UsageReport> {

        return reports
            .sortedByDescending {
                it.minutesUsed
            }
            .take(5)
    }
}
