package com.sunny.guardian.child.locking

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import com.sunny.guardian.child.usage.UsageStatsCollector
import com.sunny.guardian.core.models.DowntimeSchedule
import java.time.LocalTime
import java.time.ZonedDateTime

private val scheduleTimeFormat = Regex("(?:[01][0-9]|2[0-3]):[0-5][0-9]")

internal fun DowntimeSchedule.isActiveAt(time: LocalTime): Boolean {
    if (!enabled) return false
    if (!scheduleTimeFormat.matches(startTime) || !scheduleTimeFormat.matches(endTime)) return false
    val start = LocalTime.parse(startTime)
    val end = LocalTime.parse(endTime)

    return when {
        start < end -> time >= start && time < end
        start > end -> time >= start || time < end
        else -> false
    }
}

internal class DailyAppUsage(context: Context, private val counts: (String) -> Boolean) {
    private val collector = UsageStatsCollector(context)
    private val manager = context.getSystemService(UsageStatsManager::class.java)

    @Suppress("DEPRECATION")
    fun millisecondsAt(now: ZonedDateTime): Map<String, Long>? {
        if (!collector.hasUsageAccess()) return emptyMap()
        val today = now.toLocalDate()
        val midnight = today.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val end = now.toInstant().toEpochMilli()
        val historyStart = today.minusDays(1).atStartOfDay(now.zone).toInstant().toEpochMilli()
        val events = manager.queryEvents(historyStart, end) ?: return null
        val event = UsageEvents.Event()
        val countablePackages = mutableMapOf<String, Boolean>()
        var foregroundCounts = false
        var foreground: String? = null
        var since = midnight
        val totals = mutableMapOf<String, Long>()
        fun accumulate(until: Long) {
            val app = foreground ?: return
            if (foregroundCounts) totals[app] = (totals[app] ?: 0L) + until - since
        }

        while (events.hasNextEvent() && events.getNextEvent(event)) {
            val next = when (event.eventType) {
                UsageEvents.Event.MOVE_TO_FOREGROUND -> event.packageName
                UsageEvents.Event.MOVE_TO_BACKGROUND ->
                    if (event.packageName == foreground) null else continue
                UsageEvents.Event.SCREEN_NON_INTERACTIVE,
                UsageEvents.Event.DEVICE_SHUTDOWN -> null
                else -> continue
            }
            if (next == foreground) continue
            val transition = event.timeStamp.coerceIn(midnight, end)
            accumulate(transition)
            since = transition
            foreground = next
            foregroundCounts = next != null && countablePackages.getOrPut(next) { counts(next) }
        }

        accumulate(end)
        return totals
    }
}
