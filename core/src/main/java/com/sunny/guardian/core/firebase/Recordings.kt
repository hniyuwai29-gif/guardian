package com.sunny.guardian.core.firebase

object Recordings {
    /** Screen sessions save one screenshot every five seconds, capped at thirty minutes. */
    const val SCREEN_FRAME_INTERVAL_MS = 5_000L
    const val SCREEN_MAX_FRAMES = 360
    const val SCREEN_FRAME_MAX_BYTES = 2L * 1024 * 1024

    /** Audio recordings keep at most ~17 minutes of 16 kHz mono PCM. */
    const val AUDIO_MAX_PCM_BYTES = 32L * 1024 * 1024

    fun collection(familyId: String) = FirebaseServices.firestore.collection("families")
        .document(familyId).collection("recordings")

    fun audioId(sessionId: String) = "audio-$sessionId"

    fun screenId(sessionId: String) = "screen-$sessionId"

    fun audioPath(familyId: String, sessionId: String) =
        "families/$familyId/recordings/audio/$sessionId.wav"

    fun screenPrefix(familyId: String, sessionId: String) =
        "families/$familyId/recordings/screen/$sessionId"

    fun screenFrame(familyId: String, sessionId: String, sequence: Long) =
        "${screenPrefix(familyId, sessionId)}/$sequence.jpg"
}
