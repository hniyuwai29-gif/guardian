package com.sunny.guardian.core.firebase

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.messaging.FirebaseMessaging

/**
 * Centralized access to Firebase services.
 *
 * Firebase configuration must be supplied through
 * google-services.json before these services are used.
 */
object FirebaseServices {

    /**
     * Firebase Authentication instance.
     */
    val auth: FirebaseAuth by lazy {
        FirebaseAuth.getInstance()
    }

    /**
     * Cloud Firestore instance.
     */
    val firestore: FirebaseFirestore by lazy {
        FirebaseFirestore.getInstance()
    }

    /**
     * Firebase Cloud Messaging instance.
     */
    val messaging: FirebaseMessaging by lazy {
        FirebaseMessaging.getInstance()
    }
}
