package com.sunny.guardian.child.usage

import android.app.AppOpsManager
import android.app.usage.UsageStatsManager
import android.content.Context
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

        return usageStats.values
            .filter { stats ->
                stats.totalTimeInForeground > 0 &&
                    stats.packageName.isNotBlank()
            }
            .map { stats ->

                val minutes = (
                    stats.totalTimeInForeground / 60_000L
                ).toInt()

                UsageReport(
                    date = date,
                    appPackage = stats.packageName,
                    minutesUsed = minutes
                )
            }
            .sortedByDescending {
                it.minutesUsed
            }
    }
}
