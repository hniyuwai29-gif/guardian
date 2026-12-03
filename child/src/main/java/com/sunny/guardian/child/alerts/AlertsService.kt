package com.sunny.guardian.child.alerts

import com.sunny.guardian.child.diagnostics.DeviceDiagnostics
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.google.firebase.Timestamp
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.R
import com.sunny.guardian.child.apps.InstalledAppsSync
import com.sunny.guardian.child.communications.FilterSettingsStore
import com.sunny.guardian.child.polish.TransparencyActivity
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AlertsService : Service() {
    override fun onCreate() {
        super.onCreate()
        isRunning = true
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု စတင် — AlertsService")
    }

    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }
    private val episodes by lazy { getSharedPreferences("guardian_alert_episodes", MODE_PRIVATE) }
    private val appNames = mutableMapOf<String, String>()
    private var monitoring = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val familyId = monitoredFamily() ?: return
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
            if (scale <= 0 || level !in 0..scale) return

            val percentage = level * 100.0 / scale
            val currentEpisode = episodes.getString(familyId, null)
            if (percentage > 30 && currentEpisode != null) {
                episodes.edit().remove(familyId).apply()
            } else if (percentage < 20 && currentEpisode == null) {
                val alert = FirebaseServices.firestore.collection("families").document(familyId)
                    .collection("alerts").document()
                episodes.edit().putString(familyId, alert.id).apply()
                alert.set(mapOf(
                    "type" to "low_battery",
                    "batteryPercent" to percentage.toInt(),
                    "timestamp" to Timestamp.now()
                )).addOnFailureListener { error ->
                    if (episodes.getString(familyId, null) == alert.id) {
                        episodes.edit().remove(familyId).apply()
                    }
                    Log.w(TAG, "Could not save low battery alert", error)
                }
            }
        }
    }

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val familyId = monitoredFamily() ?: return
            val replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)
            val appPackage = intent.data?.schemeSpecificPart ?: return
            val appName: String
            val type: String
            when (intent.action) {
                Intent.ACTION_PACKAGE_ADDED -> {
                    appName = try {
                        @Suppress("DEPRECATION")
                        packageManager.getApplicationInfo(appPackage, 0).loadLabel(packageManager)
                            .toString().ifBlank { appPackage }
                    } catch (_: PackageManager.NameNotFoundException) {
                        appPackage
                    }
                    appNames[appPackage] = appName
                    syncInstalledApps { InstalledAppsSync.onPackageAdded(context, appPackage, replacing) }
                    if (replacing) return
                    type = "app_installed"
                }
                Intent.ACTION_PACKAGE_REMOVED -> {
                    if (!replacing) syncInstalledApps { InstalledAppsSync.onPackageRemoved(context, appPackage) }
                    if (replacing) return
                    appName = appNames.remove(appPackage) ?: appPackage
                    type = "app_removed"
                }
                else -> return
            }
            FirebaseServices.firestore.collection("families").document(familyId)
                .collection("alerts").add(mapOf(
                    "type" to type,
                    "appName" to appName.take(256),
                    "timestamp" to Timestamp.now()
                )).addOnFailureListener { error ->
                    Log.w(TAG, "Could not save package alert", error)
                }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_NOTIFICATION_DISMISSED) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (monitoredFamily() == null) return START_NOT_STICKY
        if (monitoring) return START_STICKY

        notificationManager.createNotificationChannel(NotificationChannel(
            CHANNEL_ID, getString(R.string.alerts_title), NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) })

        val openApp = PendingIntent.getActivity(
            this, NOTIFICATION_ID, Intent(this, TransparencyActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val dismiss = PendingIntent.getService(
            this, NOTIFICATION_ID, Intent(this, AlertsService::class.java).apply {
                action = ACTION_NOTIFICATION_DISMISSED
            }, PendingIntent.FLAG_IMMUTABLE
        )
        val message = getString(R.string.alerts_monitoring)
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_wifi_status)
            .setContentTitle(getString(R.string.alerts_title))
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(openApp)
            .setDeleteIntent(dismiss)
            .setOngoing(true)
            .build())

        // Read labels while packages are still installed so removals can show the app name.
        @Suppress("DEPRECATION")
        val installedApps = packageManager.getInstalledApplications(0)
        for (app in installedApps) {
            appNames[app.packageName] = app.loadLabel(packageManager).toString().ifBlank { app.packageName }
        }
        ContextCompat.registerReceiver(
            this, packageReceiver, IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply {
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addDataScheme("package")
            }, ContextCompat.RECEIVER_NOT_EXPORTED
        )
        ContextCompat.registerReceiver(
            this, batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        monitoring = true
        InstalledAppsSync.schedule(this)
        FilterSettingsStore.startListening(this)
        return START_STICKY
    }

    private fun syncInstalledApps(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                // The periodic InstalledAppsSyncWorker reconciles the list.
                Log.w(TAG, "Could not sync installed apps", error)
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        scope.cancel()
        if (monitoring) {
            unregisterReceiver(packageReceiver)
            unregisterReceiver(batteryReceiver)
        }
        super.onDestroy()
        DeviceDiagnostics.record(this, "ဝန်ဆောင်မှု ရပ်ဆိုင်း — AlertsService")
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun monitoredFamily(): String? {
        val familyId = eligibleFamily(this)
        if (familyId == null) stopSelf()
        return familyId
    }

    companion object {
        /** Step 29 watchdog liveness flag. */
        @Volatile
        var isRunning: Boolean = false
            internal set

        private const val ACTION_NOTIFICATION_DISMISSED = "com.sunny.guardian.child.ALERTS_DISMISSED"
        private const val CHANNEL_ID = "guardian_alerts"
        private const val NOTIFICATION_ID = 1501
        private const val TAG = "GuardianAlerts"

        private fun eligibleFamily(context: Context): String? {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (!manager.areNotificationsEnabled() ||
                manager.getNotificationChannel(CHANNEL_ID)?.importance == NotificationManager.IMPORTANCE_NONE
            ) return null

            return try {
                if (FirebaseServices.auth.currentUser == null) null
                else FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() }
            } catch (_: IllegalStateException) {
                null
            }
        }

        fun startIfEligible(context: Context) {
            if (eligibleFamily(context) == null) {
                context.stopService(Intent(context, AlertsService::class.java))
                return
            }
            try {
                ContextCompat.startForegroundService(context, Intent(context, AlertsService::class.java))
            } catch (error: IllegalStateException) {
                Log.w(TAG, "Could not start alerts monitoring", error)
            }
        }
    }
}
