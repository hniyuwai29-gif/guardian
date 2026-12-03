package com.sunny.guardian.child.parity

fun main() {
    // Call filter: exact, country-code tolerant, modes.
    check(CallFilterPolicy.matches("+95 9 123 456 789", "09123456789"))
    check(CallFilterPolicy.matches("09123456789", "+959123456789"))
    check(CallFilterPolicy.matches("12345", "12345"))
    check(!CallFilterPolicy.matches("09123456789", "09987654321"))
    check(!CallFilterPolicy.matches("", "09123456789"))
    check(!CallFilterPolicy.matches("09123456789", ""))
    check(CallFilterPolicy.shouldBlock("blacklist", listOf("09123456789"), "+959123456789"))
    check(!CallFilterPolicy.shouldBlock("blacklist", listOf("09123456789"), "09987654321"))
    check(!CallFilterPolicy.shouldBlock("blacklist", listOf("09123456789"), null))
    check(CallFilterPolicy.shouldBlock("whitelist", listOf("09123456789"), "09987654321"))
    check(!CallFilterPolicy.shouldBlock("whitelist", emptyList(), "09987654321"))
    check(CallFilterPolicy.shouldBlock("whitelist", listOf("09123456789"), null))
    check(!CallFilterPolicy.shouldBlock("whitelist", listOf("09123456789"), "+959123456789"))
    check(!CallFilterPolicy.shouldBlock("off", listOf("09123456789"), "09123456789"))
    check(!CallFilterPolicy.shouldBlock("unknown", listOf("09123456789"), "09123456789"))

    // SMS keywords: case-insensitive, snippet capped, at most 3 matches.
    val body = "Hello, your OTP code is 123456. Do not share it with anyone at all please."
    val matches = SmsKeywordMatcher.find(body, listOf("otp", "share", "missing"))
    check(matches.map { it.keyword } == listOf("otp", "share"))
    check(matches.all { it.snippet.length <= 160 })
    check(matches[0].snippet.contains("OTP"))
    check(SmsKeywordMatcher.find(body, listOf("OTP", "otp")).size == 1)
    check(SmsKeywordMatcher.find("", listOf("otp")).isEmpty())
    check(SmsKeywordMatcher.find(body, listOf("  ")).isEmpty())
    val longBody = "x".repeat(500) + "needle" + "y".repeat(500)
    val longMatch = SmsKeywordMatcher.find(longBody, listOf("needle")).single()
    check(longMatch.snippet.length <= 160 && longMatch.snippet.contains("needle"))
    check(SmsKeywordMatcher.find("a b c d", listOf("a", "b", "c", "d")).size == 3)

    // Driving: two consecutive fast fixes, accuracy gate, 30-minute throttle.
    var state = DrivingPolicy.State()
    var alert: Boolean
    state = DrivingPolicy.onFix(state, 9.0, 20f, 1_000).also { alert = it.second }.first
    check(!alert)
    state = DrivingPolicy.onFix(state, 12.0, 20f, 2_000).also { alert = it.second }.first
    check(alert)
    state = DrivingPolicy.onFix(state, 12.0, 20f, 3_000).also { alert = it.second }.first
    check(!alert)
    state = DrivingPolicy.onFix(state, 12.0, 20f, 2_000 + 1_800_000).also { alert = it.second }.first
    check(alert)
    state = DrivingPolicy.onFix(state, 1.0, 20f, 2_000_000).also { alert = it.second }.first
    check(!alert && state.consecutiveFast == 0)
    state = DrivingPolicy.onFix(state, 12.0, 500f, 2_100_000).also { alert = it.second }.first
    check(!alert && state.consecutiveFast == 0)
    state = DrivingPolicy.onFix(state, 90.0, 20f, 2_200_000).also { alert = it.second }.first
    check(!alert && state.consecutiveFast == 0)
    state = DrivingPolicy.onFix(state, null, 20f, 2_300_000).also { alert = it.second }.first
    check(!alert && state.consecutiveFast == 0)
    state = DrivingPolicy.onFix(state, 8.0, 100f, 2_400_000).also { alert = it.second }.first
    check(!alert && state.consecutiveFast == 1)

    // Installed apps: no retro-blocking before the baseline exists.
    check(InstalledAppsPolicy.newPackages(setOf("a"), setOf("a", "b"), false).isEmpty())
    check(InstalledAppsPolicy.newPackages(setOf("a"), setOf("a", "b"), true) == setOf("b"))
    check(InstalledAppsPolicy.newPackages(setOf("a", "b"), setOf("a"), true).isEmpty())
}
