package com.sunny.guardian.child.blocking

import java.time.ZonedDateTime

internal data class Approval(val at: Long, val minutes: Long, val app: String?)

internal data class AccessGrants(
    val allowed: Set<String> = emptySet(),
    val downtimeZone: String = "",
    val approvals: List<Approval> = emptyList(),
    // Newly installed apps waiting for the parent to allow them
    // (Step 36b auto-block). Blocked until the parent removes them.
    val pending: Set<String> = emptySet()
) {
    fun bonus(now: ZonedDateTime): Long {
        val midnight = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
        val current = now.toInstant().toEpochMilli()
        return approvals.sumOf { if (it.at in midnight..current) it.minutes else 0L }
    }

    fun unlocked(pkg: String, now: Long) = approvals.any {
        it.app == pkg && now - it.at in 0L until 900_000L
    }
}
