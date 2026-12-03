package com.sunny.guardian.child.boot

import android.content.Context
import android.util.Log
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.diagnostics.DeviceDiagnostics

/**
 * Step 29 watchdog: every 15 minutes (the WorkManager periodic minimum)
 * check whether the core services that should be running still are. If
 * the OS or an OEM battery killer stopped one, enqueue the expedited
 * restart. Healthy checks write nothing, so the 100-event diagnostics log
 * is not flooded. A force-stopped app cannot be revived by any of this —
 * Android keeps it stopped until the user opens it again.
 */
class WatchdogWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        val app = applicationContext
        try {
            if (FamilyPreferences.getFamilyId(app) == null) return Result.success()
            val missing = ServiceRestarter.missingCoreServices(app)
            if (missing.isNotEmpty()) {
                DeviceDiagnostics.record(
                    app,
                    "Watchdog — ရပ်နေသော ဝန်ဆောင်မှုများ ပြန်စမည်: ${missing.joinToString()}"
                )
                ServiceRestarter.enqueueExpeditedRestart(app)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Watchdog check failed", error)
        }
        return Result.success()
    }

    companion object {
        private const val TAG = "GuardianWatchdog"
    }
}
