package com.sunny.guardian.child.usage

import android.content.Context

import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf

import java.util.concurrent.TimeUnit

object UsageTrackingScheduler {

    fun schedule(context: Context) {

        // Do not schedule uploads until pairing succeeds.
        val familyId =
            UsageTrackingConfig.getFamilyId(context)
                ?: return

        val inputData = workDataOf(
            UsageTrackingConfig.WORK_INPUT_FAMILY_ID to familyId
        )

        val request =
            PeriodicWorkRequestBuilder<UsageUploadWorker>(
                UsageTrackingConfig.UPLOAD_INTERVAL_MINUTES,
                TimeUnit.MINUTES
            )
                .setInputData(inputData)
                .build()

        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(
                UsageTrackingConfig.WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
    }

    fun cancel(context: Context) {

        WorkManager.getInstance(context)
            .cancelUniqueWork(
                UsageTrackingConfig.WORK_NAME
            )
    }
}
