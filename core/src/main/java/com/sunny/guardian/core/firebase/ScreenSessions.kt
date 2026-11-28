package com.sunny.guardian.core.firebase

object ScreenSessions {
    val sessionIdPattern = Regex("[a-f0-9]{32}")
    const val MAX_FRAME_BYTES = 1024 * 1024L

    fun current(familyId: String) = FirebaseServices.firestore.collection("families")
        .document(familyId).collection("screenSessions").document("current")

    fun frame(familyId: String, sessionId: String, sequence: Long) =
        FirebaseServices.storage.reference.child("families/$familyId/screen/$sessionId/$sequence.guardian-screen.jpg")
}
