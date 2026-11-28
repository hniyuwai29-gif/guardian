package com.sunny.guardian.core.firebase

import android.icu.text.IDNA
import com.google.firebase.firestore.DocumentSnapshot
import java.util.Locale

data class WebFilterSettings(val blockedDomains: Set<String>, val enabled: Boolean) {
    fun blocks(domain: String): Boolean =
        generateSequence(domain) { name -> name.substringAfter('.', "").ifEmpty { null } }
            .any { it in blockedDomains }

    companion object {
        private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

        private val idna by lazy {
            IDNA.getUTS46Instance(
                IDNA.USE_STD3_RULES or IDNA.CHECK_BIDI or IDNA.CHECK_CONTEXTJ or
                    IDNA.CHECK_CONTEXTO or IDNA.NONTRANSITIONAL_TO_ASCII
            )
        }

        fun normalizeDomain(input: String): String? {
            val trimmed = input.trim()
            if (trimmed.length !in 1..253 || trimmed.any { it.isWhitespace() }) return null
            val ascii = if (trimmed.any { it.code > 127 }) {
                val status = IDNA.Info()
                val converted = idna.nameToASCII(trimmed, StringBuilder(), status)
                if (status.hasErrors()) return null
                converted.toString()
            } else {
                trimmed
            }
            val domain = ascii.lowercase(Locale.ROOT)
            return domain.takeIf {
                it.length in 1..253 && it.split('.').all(label::matches) &&
                    it.substringAfterLast('.').any { char -> char in 'a'..'z' }
            }
        }

        // Firestore paths alternate collections and documents. Keep one settings document per family.
        fun document(familyId: String) = FirebaseServices.firestore.collection("families")
            .document(familyId).collection("settings").document("webFilter")

        fun from(snapshot: DocumentSnapshot) = WebFilterSettings(
            blockedDomains = (snapshot.get("blockedDomains") as? List<*>).orEmpty()
                .mapNotNull { (it as? String)?.let(::normalizeDomain) }.toSet(),
            enabled = snapshot.get("enabled") == true
        )
    }
}
