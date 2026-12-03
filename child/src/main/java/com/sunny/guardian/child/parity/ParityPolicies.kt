package com.sunny.guardian.child.parity

/**
 * Pure decision logic for Step 36b. No Android dependencies so the rules
 * can be exercised by tests/ParityPolicyChecks.kt exactly as shipped.
 */

internal object CallFilterPolicy {

    fun normalize(raw: String?): String = raw.orEmpty().filter { it.isDigit() }

    fun matches(listed: String, incoming: String): Boolean {
        val a = normalize(listed)
        val b = normalize(incoming)
        if (a.isEmpty() || b.isEmpty()) return false
        if (a == b) return true
        // Country-code tolerant: +959… and 09… share the last 9 digits.
        return a.length >= 9 && b.length >= 9 && a.takeLast(9) == b.takeLast(9)
    }

    fun shouldBlock(mode: String, numbers: List<String>, incoming: String?): Boolean {
        val number = incoming.orEmpty()
        return when (mode) {
            "blacklist" -> numbers.any { matches(it, number) }
            // An empty whitelist would block every caller including the
            // parent, so it is treated as off until numbers are added.
            "whitelist" -> numbers.isNotEmpty() && numbers.none { matches(it, number) }
            else -> false
        }
    }
}

internal object SmsKeywordMatcher {

    data class Match(val keyword: String, val snippet: String)

    fun find(body: String, keywords: List<String>): List<Match> {
        if (body.isEmpty()) return emptyList()
        val lower = body.lowercase()
        return keywords
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.length <= 80 }
            .distinctBy { it.lowercase() }
            .mapNotNull { keyword ->
                val index = lower.indexOf(keyword.lowercase())
                if (index < 0) null else Match(keyword, snippet(body, index, keyword.length))
            }
            .take(3)
    }

    fun snippet(body: String, index: Int, length: Int): String {
        val start = (index - 40).coerceAtLeast(0)
        val end = (index + length + 40).coerceAtMost(body.length)
        var text = body.substring(start, end).replace(Regex("\\s+"), " ").trim()
        if (start > 0) text = "…$text"
        if (end < body.length) text = "$text…"
        return if (text.length <= 160) text else text.take(159) + "…"
    }
}

internal object DrivingPolicy {

    const val MIN_SPEED_MPS = 8.0
    const val MAX_SPEED_MPS = 60.0
    const val MAX_ACCURACY_METERS = 100f
    const val ALERT_THROTTLE_MS = 30 * 60_000L

    data class State(val consecutiveFast: Int = 0, val lastAlertAt: Long = 0L)

    /**
     * Returns the next state and whether a driving alert should be written.
     * A fix counts as fast only at 8–60 m/s with accuracy no worse than
     * 100 m; faster readings are treated as GPS glitches. Two consecutive
     * fast fixes raise an alert, at most one per 30 minutes.
     */
    fun onFix(state: State, speedMps: Double?, accuracyMeters: Float?, now: Long): Pair<State, Boolean> {
        val fast = speedMps != null && speedMps in MIN_SPEED_MPS..MAX_SPEED_MPS &&
            accuracyMeters != null && accuracyMeters <= MAX_ACCURACY_METERS
        if (!fast) return State(0, state.lastAlertAt) to false
        val count = state.consecutiveFast + 1
        val alert = count >= 2 && now - state.lastAlertAt >= ALERT_THROTTLE_MS
        return State(count, if (alert) now else state.lastAlertAt) to alert
    }
}

internal object InstalledAppsPolicy {

    /**
     * Packages that appeared since the known set was recorded. Before the
     * baseline exists nothing is "new", so switching auto-block on never
     * retro-blocks apps that were already installed.
     */
    fun newPackages(known: Set<String>, current: Set<String>, baselineEstablished: Boolean): Set<String> =
        if (!baselineEstablished) emptySet() else current - known
}
