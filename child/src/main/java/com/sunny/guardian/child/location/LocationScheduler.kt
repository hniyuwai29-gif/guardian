package com.sunny.guardian.child.location

import android.content.Context

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager

import java.util.concurrent.TimeUnit

object LocationScheduler {

    private const val WORK_NAME =
        "guardian_location_upload"

    private const val INTERVAL_MINUTES = 15L

    private const val FOLLOWUP_WORK_NAME = "guardian_location_followup"

    private const val FOLLOWUP_DELAY_MINUTES = 5L

    fun schedule(context: Context) {

        val familyId =
            LocationPreferences.getFamilyId(context)
                ?: return

        if (!LocationPreferences.isEnabled(context)) {
            return
        }

        val request =
            PeriodicWorkRequestBuilder<LocationUploadWorker>(
                INTERVAL_MINUTES,
                TimeUnit.MINUTES
            ).build()

        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
    }

    /**
     * While the device is moving, chain a one-time upload every ~5 minutes so the
     * parent sees a denser route. The periodic 15-minute work stays as the base.
     */
    fun scheduleFollowUp(context: Context) {
        if (LocationPreferences.getFamilyId(context) == null) return
        if (!LocationPreferences.isEnabled(context)) return
        val request = OneTimeWorkRequestBuilder<LocationUploadWorker>()
            .setInitialDelay(FOLLOWUP_DELAY_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(FOLLOWUP_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    fun cancelFollowUp(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(FOLLOWUP_WORK_NAME)
    }

    fun cancel(context: Context) {

        WorkManager.getInstance(context)
            .cancelUniqueWork(WORK_NAME)
        cancelFollowUp(context)
    }
}
