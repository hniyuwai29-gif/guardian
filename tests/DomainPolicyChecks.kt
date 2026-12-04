package com.sunny.guardian.core.firebase

fun main() {
    val domains = setOf("example.org")
    for (name in listOf("example.org", "a.b.example.org")) {
        check(!blockedByDomainList(name, domains, whitelist = true))
        check(blockedByDomainList(name, domains, whitelist = false))
    }
    for (name in listOf("example.org.evil.test", "otherexample.org", "org")) {
        check(blockedByDomainList(name, domains, whitelist = true))
        check(!blockedByDomainList(name, domains, whitelist = false))
    }
    check(blockedByDomainList("example.org", emptySet(), whitelist = true))
    check(!blockedByDomainList("example.org", emptySet(), whitelist = false))
}
