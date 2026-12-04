package com.sunny.guardian.core.firebase

object DomainHistory {
    fun collection(familyId: String) = FirebaseServices.firestore.collection("families")
        .document(familyId).collection("domainHistory")
}
