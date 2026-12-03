package com.sunny.guardian.child.boot

import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.sunny.guardian.child.alerts.AlertsService
import com.sunny.guardian.child.apps.InstalledAppsSync
import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import com.sunny.guardian.child.location.LocationForegroundService
import com.sunny.guardian.child.location.LocationPreferences
import com.sunny.guardian.child.locking.LockCommandService
import com.sunny.guardian.child.usage.UsageForegroundService
import com.sunny.guardian.child.usage.UsageTrackingConfig
import com.sunny.guardian.child.usage.UsageTrackingScheduler
import java.util.concurrent.TimeUnit

/**
 * Step 29 (boot resilience): restarts Guardian's core foreground services
 * after a reboot, an app update, or an OS/OEM kill, and keeps a periodic
 * watchdog armed. Every start goes through the services' own eligibility
 * checks, so a service whose visible indicator is blocked or whose feature
 * is switched off stays off — the watchdog never fights those choices.
 */
internal object ServiceRestarter {
    private const val TAG = "GuardianBoot"
    private const val PREFS = "guardian_boot"
    private const val KEY_USAGE_WANTED = "usage_tracking_wanted"
    private const val RESTART_WORK = "guardian-service-restart"
    private const val WATCHDOG_WORK = "guardian-watchdog"

    fun restartCoreServices(context: Context, reason: String, allowExpeditedFallback: Boolean = true) {
        val app = context.applicationContext
        DeviceDiagnostics.record(app, "ဝန်ဆောင်မှုများ ပြန်စရန် ကြိုးစား — $reason")
        LockCommandService.startIfEligible(app)
        AlertsService.startIfEligible(app)
        InstalledAppsSync.schedule(app)
        LocationForegroundService.startIfEligible(app)
        restartUsageIfWanted(app, allowExpeditedFallback)
    }

    fun restartUsageIfWanted(context: Context, allowExpeditedFallback: Boolean = true) {
        val app = context.applicationContext
        if (!isUsageTrackingWanted(app)) return
        try {
            UsageForegroundService.start(app)
            UsageTrackingScheduler.schedule(app)
        } catch (error: IllegalStateException) {
            DeviceDiagnostics.record(app, "အမှား — အသုံးပြုမှု ခြေရာခံခြင်း ပြန်စ၍ မရပါ")
            Log.w(TAG, "Could not restart usage tracking", error)
            if (allowExpeditedFallback) enqueueExpeditedRestart(app)
        } catch (error: SecurityException) {
            DeviceDiagnostics.record(app, "အမှား — အသုံးပြုမှု ခြေရာခံခြင်း ပြန်စ၍ မရပါ")
            Log.w(TAG, "Could not restart usage tracking", error)
        }
    }

    /**
     * Usage tracking counts as wanted only while the start/stop choice in
     * the app says so. Pressing stop clears the flag, and the watchdog
     * then leaves the usage service off.
     */
    fun setUsageTrackingWanted(context: Context, wanted: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_USAGE_WANTED, wanted)
            .apply()
    }

    fun isUsageTrackingWanted(context: Context): Boolean {
        if (UsageTrackingConfig.getFamilyId(context) == null) return false
        return context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_USAGE_WANTED, false)
    }

    /**
     * Core services that should be running right now but are not. A service
     * is only listed when its own eligibility conditions hold (paired,
     * notifications on, feature enabled), matching startIfEligible.
     */
    fun missingCoreServices(context: Context): List<String> {
        val app = context.applicationContext
        val notificationsOn = app.getSystemService(NotificationManager::class.java)
            .areNotificationsEnabled()
        val missing = mutableListOf<String>()
        if (notificationsOn && !LockCommandService.isRunning) missing += "LockCommandService"
        if (notificationsOn && !AlertsService.isRunning) missing += "AlertsService"
        if (notificationsOn &&
            LocationPreferences.isEnabled(app) &&
            LocationPreferences.getFamilyId(app) != null &&
            !LocationForegroundService.isRunning
        ) missing += "LocationForegroundService"
        if (isUsageTrackingWanted(app) && !UsageForegroundService.isRunning) {
            missing += "UsageForegroundService"
        }
        return missing
    }

    fun enqueueExpeditedRestart(context: Context) {
        val request = OneTimeWorkRequestBuilder<ServiceRestartWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(RESTART_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun scheduleWatchdog(context: Context) {
        val request = PeriodicWorkRequestBuilder<WatchdogWorker>(15, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WATCHDOG_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }
}
