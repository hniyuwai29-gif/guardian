package com.sunny.guardian.child.boot

import android.content.Context
import androidx.work.Worker
import androidx.work.WorkerParameters

/**
 * Expedited one-shot restart. Expedited work is exempt from the Android
 * 12+ background foreground-service start restrictions, so the core
 * services can be started from here even when the app was in the
 * background. The expedited fallback is disabled inside the restart so a
 * failing start cannot enqueue itself in a loop.
 */
class ServiceRestartWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        ServiceRestarter.restartCoreServices(
            applicationContext,
            "watchdog",
            allowExpeditedFallback = false
        )
        return Result.success()
    }
}
