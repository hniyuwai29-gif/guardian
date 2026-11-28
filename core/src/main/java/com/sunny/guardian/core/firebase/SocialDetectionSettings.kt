package com.sunny.guardian.core.firebase

import com.google.firebase.firestore.DocumentSnapshot

object SocialDetectionSettings {
    const val MAX_KEYWORDS = 50
    const val MAX_KEYWORD_LENGTH = 80
    const val MAX_SNIPPET_LENGTH = 160

    private fun family(familyId: String) =
        FirebaseServices.firestore.collection("families").document(familyId)

    fun document(familyId: String) = family(familyId).collection("settings").document("socialDetection")

    fun alerts(familyId: String) = family(familyId).collection("socialAlerts")

    fun keyword(input: String): String? = input.trim().takeIf { it.length in 1..MAX_KEYWORD_LENGTH }

    fun keywords(snapshot: DocumentSnapshot): List<String> =
        (snapshot.get("keywords") as? List<*>).orEmpty()
            .mapNotNull { (it as? String)?.let(::keyword) }
}
