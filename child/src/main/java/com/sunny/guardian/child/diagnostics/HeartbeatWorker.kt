package com.sunny.guardian.child.diagnostics

import android.Manifest.permission.*
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.work.*
import com.google.firebase.firestore.FieldValue
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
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
    private const val CONSENT = "statusSharingFamily"
    private const val CHANNEL = "guardian_status_sharing"
    private const val NOTICE = 32601
    private const val TAG = "guardian-heartbeat"

    fun family(c: Context) = FamilyPreferences.getFamilyId(c)?.takeIf {
        it.isNotBlank() && FamilyPreferences.preferences(c).getString(CONSENT, null) == it
    }

    fun enable(c: Context): Boolean {
        val id = FamilyPreferences.getFamilyId(c) ?: return false
        val nm = c.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Guardian · စက်အခြေအနေ မျှဝေမှု", NotificationManager.IMPORTANCE_LOW))
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        FamilyPreferences.preferences(c).edit().putString(CONSENT, id).apply()
        return arm(c)
    }

    fun stop(c: Context) {
        FamilyPreferences.preferences(c).edit().remove(CONSENT).apply()
        WorkManager.getInstance(c).cancelAllWorkByTag(TAG)
        c.getSystemService(NotificationManager::class.java).cancel(NOTICE)
    }

    fun arm(c: Context): Boolean = try {
        schedule(c)
    } catch (_: Exception) {
        DeviceDiagnostics.record(c, "စက်အခြေအနေ မျှဝေရန် စီစဉ်၍ မရပါ")
        false
    }

    private fun schedule(c: Context): Boolean {
        val id = family(c) ?: return false
        val nm = c.getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled() || nm.getNotificationChannel(CHANNEL)?.importance in listOf(null, NotificationManager.IMPORTANCE_NONE)) return false
        val stop = PendingIntent.getBroadcast(c, NOTICE, Intent(c, StopStatusSharing::class.java), PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(c, NOTICE, Intent(c, SetupCheckActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(NOTICE, NotificationCompat.Builder(c, CHANNEL).setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle("Guardian · မိဘထံ စက်အခြေအနေ မျှဝေနေသည်")
            .setContentText("ဘက်ထရီ၊ ဗားရှင်းနှင့် ခွင့်ပြုချက် အခြေအနေများ")
            .setContentIntent(open).setDeleteIntent(stop).setOngoing(true).setOnlyAlertOnce(true)
            .addAction(0, "မျှဝေမှု ရပ်ရန်", stop).build())
        val wm = WorkManager.getInstance(c)
        wm.enqueueUniquePeriodicWork("$TAG-base-$id", ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<HeartbeatWorker>(15, TimeUnit.MINUTES)
                .setInputData(workDataOf("family" to id)).addTag(TAG).build())
        wm.enqueueUniqueWork("$TAG-start-$id", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HeartbeatWorker>().setInputData(workDataOf("family" to id, "start" to true)).addTag(TAG).build())
        return true
    }

    fun visible(c: Context): Boolean {
        val nm = c.getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
            nm.activeNotifications.any { it.id == NOTICE }
    }

    fun follow(c: Context, id: String, slot: Int) {
        WorkManager.getInstance(c).enqueueUniqueWork("$TAG-follow-$id-$slot", ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<HeartbeatWorker>().setInitialDelay(5, TimeUnit.MINUTES)
                .setInputData(workDataOf("family" to id, "slot" to slot)).addTag(TAG).build())
    }
}

class StopStatusSharing : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Heartbeat.stop(context)
}

class HeartbeatWorker(private val app: Context, params: WorkerParameters) : CoroutineWorker(app, params) {
    override suspend fun doWork(): Result = mutex.withLock {
        val id = inputData.getString("family") ?: return@withLock Result.success()
        try {
            if (Heartbeat.family(app) != id || !Heartbeat.visible(app)) return@withLock Result.success()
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
                check(Heartbeat.family(app) == id && Heartbeat.visible(app))
                tx.set(ref, payload)
                Unit
            }.await()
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
                "batteryExemption" to batteryExempt(app)
            )
        )
    }

    companion object {
        private val mutex = Mutex()
        private var lastFamily: String? = null
        private var lastAttempt = 0L
    }
}
