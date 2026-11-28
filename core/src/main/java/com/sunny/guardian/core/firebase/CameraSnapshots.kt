package com.sunny.guardian.core.firebase

object CameraSnapshots {
    const val MAX_BYTES = 8L * 1024 * 1024
    val photoIdPattern = Regex("[A-Za-z0-9]{20}")

    private fun family(familyId: String) =
        FirebaseServices.firestore.collection("families").document(familyId)

    fun history(familyId: String) = family(familyId).collection("camera")

    fun request(familyId: String, photoId: String) =
        family(familyId).collection("cameraRequests").document(photoId)

    fun image(familyId: String, photoId: String) =
        FirebaseServices.storage.reference.child("families/$familyId/camera/$photoId/snapshot.jpg")
}
