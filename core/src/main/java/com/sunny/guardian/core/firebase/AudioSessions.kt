package com.sunny.guardian.core.firebase

object AudioSessions {
    const val SAMPLE_RATE = 16_000
    const val CHUNK_BYTES = SAMPLE_RATE * 2
    val sessionIdPattern = Regex("[a-f0-9]{32}")

    fun current(familyId: String) = FirebaseServices.firestore.collection("families")
        .document(familyId).collection("audioSessions").document("current")

    fun chunk(familyId: String, sessionId: String, sequence: Long) =
        FirebaseServices.storage.reference.child("families/$familyId/audio/$sessionId/$sequence.guardian-audio.pcm")
}
