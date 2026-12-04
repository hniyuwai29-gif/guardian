package com.sunny.guardian.core.firebase

/** Both the DNS parser and settings reader supply normalized, lowercase domains. */
internal fun blockedByDomainList(domain: String, entries: Set<String>, whitelist: Boolean): Boolean {
    val matched = generateSequence(domain) { it.substringAfter('.', "").ifEmpty { null } }
        .any { it in entries }
    return if (whitelist) !matched else matched
}
