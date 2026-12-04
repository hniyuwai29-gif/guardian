package com.sunny.guardian.child.diagnostics

import android.Manifest.permission.*
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.work.*
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.alerts.AlertsService
import com.sunny.guardian.child.blocking.isAppBlockingServiceEnabled
import com.sunny.guardian.child.location.LocationForegroundService
import com.sunny.guardian.child.locking.LockCommandService
import com.sunny.guardian.child.usage.UsageForegroundService
import com.sunny.guardian.child.usage.UsageStatsCollector
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import java.util.concurrent.TimeUnit

internal fun batteryExempt(context: Context) =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

internal object Heartbeat {
    private const val TAG = "guardian-heartbeat"

    // Heartbeat is part of pairing: once paired, status flows to the parent
    // automatically (like usage uploads). No separate child-side toggle.
    fun family(c: Context) = FamilyPreferences.getFamilyId(c)?.takeIf { it.isNotBlank() }

    fun enable(c: Context): Boolean = arm(c)

    /** Send one heartbeat immediately (Setup check "send now"). */
    fun pulse(c: Context) {
        val id = family(c) ?: return
        WorkManager.getInstance(c).enqueueUniqueWork(
            "$TAG-pulse-$id", ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<HeartbeatWorker>()
                .setInputData(workDataOf("family" to id, "start" to true)).addTag(TAG).build()
        )
    }

    fun stop(c: Context) {
        WorkManager.getInstance(c).cancelAllWorkByTag(TAG)
    }

    fun arm(c: Context): Boolean = try {
        schedule(c)
    } catch (_: Exception) {
        DeviceDiagnostics.record(c, "စက်အခြေအနေ မျှဝေရန် စီစဉ်၍ မရပါ")
        false
    }

    private fun schedule(c: Context): Boolean {
        val id = family(c) ?: return false
        val wm = WorkManager.getInstance(c)
        wm.enqueueUniquePeriodicWork("$TAG-base-$id", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HeartbeatWorker>(15, TimeUnit.MINUTES)
                .setInputData(workDataOf("family" to id)).addTag(TAG).build())
        wm.enqueueUniqueWork("$TAG-start-$id", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HeartbeatWorker>().setInputData(workDataOf("family" to id, "start" to true)).addTag(TAG).build())
        return true
    }

    fun follow(c: Context, id: String, slot: Int) {
        WorkManager.getInstance(c).enqueueUniqueWork("$TAG-follow-$id-$slot", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HeartbeatWorker>().setInitialDelay(5, TimeUnit.MINUTES)
                .setInputData(workDataOf("family" to id, "slot" to slot)).addTag(TAG).build())
    }
}

class HeartbeatWorker(private val app: Context, params: WorkerParameters) : CoroutineWorker(app, params) {
    override suspend fun doWork(): Result = mutex.withLock {
        val id = inputData.getString("family") ?: return@withLock Result.success()
        try {
            if (Heartbeat.family(app) != id) return@withLock Result.success()
            val running = AlertsService.isRunning || LockCommandService.isRunning ||
                LocationForegroundService.isRunning || UsageForegroundService.isRunning
            if (running) Heartbeat.follow(app, id, 1 - inputData.getInt("slot", 0))
            if (!running && !inputData.getBoolean("start", false)) return@withLock Result.success()
            val now = SystemClock.elapsedRealtime()
            if (lastFamily == id && now - lastAttempt < 295_000L) return@withLock Result.success()
            lastFamily = id
            lastAttempt = now
            val payload = status()
            val db = FirebaseServices.firestore
            val ref = db.collection("families").document(id).collection("status").document("child")
            // An online transaction prevents an offline queued write from appearing fresh hours later.
            db.runTransaction { tx ->
                check(Heartbeat.family(app) == id)
                tx.set(ref, payload)
                Unit
            }.await()
            UpdateChecker.checkNow(app)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DeviceDiagnostics.record(app, "စက်အခြေအနေ မျှဝေ၍ မရပါ")
        }
        Result.success()
    }

    @Suppress("DEPRECATION")
    private fun status(): Map<String, Any> {
        val battery = requireNotNull(app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
        val level = battery.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = battery.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        require(scale > 0 && level in 0..scale)
        val version = app.packageManager.getPackageInfo(app.packageName, 0)
        val grants = permissions(app)
        val location = grants[ACCESS_FINE_LOCATION] == true || grants[ACCESS_COARSE_LOCATION] == true
        return mapOf(
            "lastSeenAt" to FieldValue.serverTimestamp(),
            "batteryPercent" to level * 100 / scale,
            "isCharging" to app.getSystemService(BatteryManager::class.java).isCharging,
            "appVersionName" to requireNotNull(version.versionName),
            "appVersionCode" to if (Build.VERSION.SDK_INT >= 28) version.longVersionCode else version.versionCode.toLong(),
            "permissions" to mapOf(
                "usageAccess" to UsageStatsCollector(app).hasUsageAccess(),
                "accessibility" to isAppBlockingServiceEnabled(app),
                "notifications" to app.getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
                "location" to location,
                "backgroundLocation" to (location && (Build.VERSION.SDK_INT < 29 || grants[ACCESS_BACKGROUND_LOCATION] == true)),
                "batteryExemption" to batteryExempt(app),
                "callScreening" to com.sunny.guardian.child.communications.CallScreeningRole.isHeld(app),
                "smsReceive" to (grants[RECEIVE_SMS] == true),
                "dndAccess" to com.sunny.guardian.child.notifications.DndController.accessGranted(app)
            )
        )
    }

    companion object {
        private val mutex = Mutex()
        private var lastFamily: String? = null
        private var lastAttempt = 0L
    }
}
