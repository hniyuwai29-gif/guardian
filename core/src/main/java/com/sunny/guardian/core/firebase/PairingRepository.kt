package com.sunny.guardian.core.firebase

import android.util.Base64

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.sunny.guardian.core.media.MediaStorage
import com.sunny.guardian.core.models.Family

import kotlinx.coroutines.tasks.await

import java.security.SecureRandom

/**
 * Shared family pairing operations.
 *
 * Parent:
 * - Anonymous authentication
 * - Family creation
 *
 * Child:
 * - Anonymous authentication
 * - Claim an existing family
 */
class PairingRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore =
        FirebaseFirestore.getInstance()
) {

    companion object {
        private const val FAMILY_ID_BYTES = 32
    }

    private val secureRandom = SecureRandom()

    /**
     * Authenticate anonymously, preserving the existing
     * Firebase anonymous account when one exists.
     */
    suspend fun ensureAnonymousSignIn(): String {

        auth.currentUser?.uid?.let {
            return it
        }

        val result = auth.signInAnonymously().await()

        return result.user?.uid
            ?: throw IllegalStateException(
                "Anonymous authentication failed"
            )
    }

    /**
     * Generate a cryptographically random family ID.
     */
    private fun generateFamilyId(): String {

        val bytes = ByteArray(FAMILY_ID_BYTES)

        secureRandom.nextBytes(bytes)

        return Base64.encodeToString(
            bytes,
            Base64.URL_SAFE or
                Base64.NO_WRAP or
                Base64.NO_PADDING
        )
    }

    /**
     * Create a new family document.
     *
     * The parent becomes the owner.
     * The childDeviceId remains empty until claimed.
     */
    suspend fun createFamily(): String {

        val parentUid = ensureAnonymousSignIn()

        val familyId = generateFamilyId()

        MediaStorage.ensureMembership(familyId)

        val family = Family(
            familyId = familyId,
            parentUid = parentUid,
            childDeviceId = ""
        )

        firestore
            .collection("families")
            .document(familyId)
            .set(family)
            .await()

        return familyId
    }

    /**
     * Child claims an existing family.
     *
     * The Firebase anonymous UID is used as the
     * child installation identifier.
     *
     * Firestore transaction ensures that only one
     * child can claim the family.
     */
    suspend fun claimFamily(
        familyId: String
    ) {

        require(isValidFamilyId(familyId)) {
            "Invalid Guardian pairing QR code"
        }

        val childUid = ensureAnonymousSignIn()

        val familyReference = firestore
            .collection("families")
            .document(familyId)

        firestore.runTransaction { transaction ->

            val snapshot = transaction.get(familyReference)

            require(snapshot.exists()) {
                "Guardian family does not exist"
            }

            val parentUid = snapshot.getString("parentUid")
                ?: throw IllegalStateException(
                    "Family owner is missing"
                )

            val existingChild = snapshot
                .getString("childDeviceId")
                .orEmpty()

            require(parentUid != childUid) {
                "Parent and child must use separate accounts"
            }

            require(existingChild.isEmpty() || existingChild == childUid) {
                "This family is already paired with a child"
            }

            require(
                snapshot.getString("familyId") == familyId
            ) {
                "Family ID does not match"
            }

            if (existingChild == childUid) return@runTransaction

            // Only update the child device identifier.
            transaction.update(
                familyReference,
                "childDeviceId",
                childUid
            )

        }.await()

        MediaStorage.ensureMembership(familyId)
    }

    /**
     * Validate the expected 256-bit Base64 URL-safe ID.
     */
    fun isValidFamilyId(familyId: String): Boolean {
        return familyId.matches(
            Regex("^[A-Za-z0-9_-]{43}$")
        )
    }
}
