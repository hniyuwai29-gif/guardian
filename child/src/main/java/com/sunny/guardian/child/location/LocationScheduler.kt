package com.sunny.guardian.child.location

import android.content.Context

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager

import java.util.concurrent.TimeUnit

object LocationScheduler {

    private const val WORK_NAME =
        "guardian_location_upload"

    private const val INTERVAL_MINUTES = 15L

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

    fun cancel(context: Context) {

        WorkManager.getInstance(context)
            .cancelUniqueWork(WORK_NAME)
    }
}
