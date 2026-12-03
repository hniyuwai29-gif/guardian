package com.sunny.guardian.child.blocking

import java.time.ZonedDateTime

fun main() {
    val midnight = ZonedDateTime.parse("2026-11-01T00:00:00-04:00[America/New_York]")
    val at = midnight.toInstant().toEpochMilli()
    val policy = AccessGrants(approvals = listOf(
        Approval(at - 1, 15, null), Approval(at, 15, null),
        Approval(at + 1, 15, null), Approval(at, 0, "com.example.reader")
    ))
    check(policy.bonus(midnight) == 15L)
    check(policy.bonus(midnight.plusHours(24)) == 30L) // 25-hour local day
    check(policy.bonus(midnight.plusDays(1)) == 0L)
    check(!policy.unlocked("com.example.reader", at - 1))
    check(policy.unlocked("com.example.reader", at + 899_999))
    check(!policy.unlocked("com.example.reader", at + 900_000))
    check(!policy.unlocked("com.example.other", at))
}
