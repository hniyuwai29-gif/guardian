package com.sunny.guardian.child.usage

import android.app.AppOpsManager
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.net.ConnectivityManager
import android.os.Process

import com.sunny.guardian.core.models.UsageReport

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

class UsageStatsCollector(
    private val context: Context
) {

    /**
     * Checks whether the user granted Usage Access.
     */
    fun hasUsageAccess(): Boolean {

        val appOps = context.getSystemService(
            Context.APP_OPS_SERVICE
        ) as AppOpsManager

        val mode = appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName
        )

        return mode == AppOpsManager.MODE_ALLOWED
    }

    /**
     * Collects today's per-app usage statistics.
     *
     * Returns UsageReport objects.
     *
     * Usage is measured in whole minutes.
     */
    fun collectToday(): List<UsageReport> {

        if (!hasUsageAccess()) {
            throw SecurityException(
                "Usage Access permission has not been granted"
            )
        }

        val usageStatsManager =
            context.getSystemService(
                Context.USAGE_STATS_SERVICE
            ) as UsageStatsManager

        // Calculate today's local midnight.
        val calendar = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        val startTime = calendar.timeInMillis
        val endTime = System.currentTimeMillis()

        val date = SimpleDateFormat(
            "yyyy-MM-dd",
            Locale.US
        ).format(Date(startTime))

        val usageStats = usageStatsManager
            .queryAndAggregateUsageStats(
                startTime,
                endTime
            )

        val foregroundMs = usageStats.values
            .filter { it.packageName.isNotBlank() }
            .associate { it.packageName to it.totalTimeInForeground }

        // Null means mobile data could not be measured at all; the
        // reports then omit mobileBytes and the parent shows the
        // unavailable state instead of a fabricated zero.
        val mobileBytes = collectMobileBytes(startTime, endTime)

        val packages = foregroundMs.keys + mobileBytes.orEmpty().keys
        return packages
            .filter { pkg ->
                (foregroundMs[pkg] ?: 0L) > 0L || (mobileBytes?.get(pkg) ?: 0L) > 0L
            }
            .map { pkg ->
                UsageReport(
                    date = date,
                    appPackage = pkg,
                    minutesUsed = ((foregroundMs[pkg] ?: 0L) / 60_000L).toInt(),
                    mobileBytes = mobileBytes?.let { it[pkg] ?: 0L }
                )
            }
            .sortedByDescending {
                it.minutesUsed
            }
    }

    /**
     * Today's per-app mobile-data totals (received + sent) from
     * NetworkStatsManager. Returns null when measurement is unavailable
     * (for example the usage-access app-op was revoked mid-run).
     * NetworkStats buckets can straddle midnight, so totals are the
     * platform's daily approximation. A shared UID's bytes are
     * attributed to its first package to avoid double counting.
     */
    private fun collectMobileBytes(startTime: Long, endTime: Long): Map<String, Long>? {
        val manager = context.getSystemService(NetworkStatsManager::class.java) ?: return null
        val packagesByUid = mutableMapOf<Int, MutableList<String>>()
        @Suppress("DEPRECATION")
        for (app in context.packageManager.getInstalledApplications(0)) {
            val system = app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
            if (system && context.packageManager.getLaunchIntentForPackage(app.packageName) == null) continue
            packagesByUid.getOrPut(app.uid) { mutableListOf() } += app.packageName
        }
        val result = mutableMapOf<String, Long>()
        var measured = false
        for ((uid, packages) in packagesByUid) {
            try {
                @Suppress("DEPRECATION")
                val stats = manager.queryDetailsForUid(
                    ConnectivityManager.TYPE_MOBILE, null, startTime, endTime, uid
                )
                var total = 0L
                val bucket = NetworkStats.Bucket()
                while (stats.hasNextBucket()) {
                    stats.getNextBucket(bucket)
                    total += bucket.rxBytes + bucket.txBytes
                }
                stats.close()
                measured = true
                if (total > 0) result[packages.first()] = total
            } catch (_: Exception) {
                // This UID could not be measured; keep going with the rest.
            }
        }
        return if (measured) result else null
    }
}
