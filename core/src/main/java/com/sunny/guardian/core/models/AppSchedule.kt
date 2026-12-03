package com.sunny.guardian.core.models

import java.time.LocalDateTime

data class AllowedWindow(
    val days: List<Int>,
    val startMinute: Int,
    val endMinute: Int
) {
    fun includes(now: LocalDateTime): Boolean {
        val day = now.dayOfWeek.value
        val minute = now.hour * 60 + now.minute
        return if (startMinute < endMinute) {
            day in days && minute in startMinute until endMinute
        } else {
            (day in days && minute >= startMinute) ||
                (now.dayOfWeek.minus(1).value in days && minute < endMinute)
        }
    }
}

data class AppSchedule(
    val isGame: Boolean = false,
    val dailyLimitMinutes: Int = 0,
    val windows: List<AllowedWindow> = emptyList()
) {
    fun outside(now: LocalDateTime) = windows.isNotEmpty() && windows.none { it.includes(now) }
    fun exhausted(milliseconds: Long) = dailyLimitMinutes > 0 && milliseconds >= dailyLimitMinutes * 60_000L
}

const val SHARED_GAMES = "games"
const val MAX_WINDOWS = 7
