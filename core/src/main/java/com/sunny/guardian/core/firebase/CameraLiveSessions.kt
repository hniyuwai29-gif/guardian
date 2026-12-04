package com.sunny.guardian.core.firebase

object CameraLiveSessions {
    val sessionIdPattern = Regex("[a-f0-9]{32}")
    const val MAX_FRAME_BYTES = 2L * 1024 * 1024

    val tiers = listOf("low", "medium", "high")

    fun current(familyId: String) = FirebaseServices.firestore.collection("families")
        .document(familyId).collection("cameraSessions").document("current")

    fun frame(familyId: String, sessionId: String, sequence: Long) =
        "families/$familyId/cameraLive/$sessionId/$sequence.jpg"
}
