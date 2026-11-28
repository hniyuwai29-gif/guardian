package com.sunny.guardian.core.firebase

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.firestore.SetOptions
import com.sunny.guardian.core.models.Rule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.tasks.await

/**
 * Shared Firestore repository for Guardian rules.
 *
 * Parent:
 * - Writes rules.
 *
 * Child:
 * - Receives live rule updates.
 *
 * Firestore document:
 * families/{familyId}/rules/current
 */
class RuleRepository(
    private val firestore: FirebaseFirestore =
        FirebaseFirestore.getInstance()
) {

    /**
     * Returns the Firestore document reference.
     */
    private fun ruleDocument(familyId: String) =
        firestore
            .collection("families")
            .document(familyId)
            .collection("rules")
            .document("current")

    /**
     * Creates or updates parental control rules.
     *
     * Intended for the parent application.
     *
     * Merge preserves fields not included in
     * the supplied update.
     */
    suspend fun updateRule(
        familyId: String,
        rule: Rule
    ) {
        require(familyId.isNotBlank()) {
            "Family ID cannot be empty"
        }

        ruleDocument(familyId)
            .set(rule, SetOptions.merge())
            .await()
    }

    suspend fun getBlockedApps(familyId: String): List<String> =
        ruleDocument(familyId).get(Source.SERVER).await()
            .toObject(Rule::class.java)?.blockedApps.orEmpty()

    suspend fun updateBlockedApps(familyId: String, blockedApps: List<String>) {
        ruleDocument(familyId)
            .set(mapOf("blockedApps" to blockedApps), SetOptions.merge())
            .await()
    }

    /**
     * Creates a real-time Firestore Flow.
     *
     * The listener is removed when collection
     * is cancelled.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun ruleUpdates(
        familyId: String
    ): Flow<Rule?> = callbackFlow {

        val registration = ruleDocument(familyId)
            .addSnapshotListener { snapshot, error ->

                if (error != null) {
                    close(error)
                    return@addSnapshotListener
                }

                if (snapshot == null || !snapshot.exists()) {
                    trySend(null)
                    return@addSnapshotListener
                }

                try {
                    trySend(snapshot.toObject(Rule::class.java))
                } catch (exception: RuntimeException) {
                    close(exception)
                }
            }

            awaitClose {
                registration.remove()
            }
        }

    /**
     * Observes parental control rules.
     *
     * Intended for the child application.
     *
     * @param familyId Shared family identifier.
     * @param scope Lifecycle-owned CoroutineScope.
     *
     * @return StateFlow containing the latest Rule.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeRule(
        familyId: String,
        scope: CoroutineScope
    ): StateFlow<Rule?> {

        require(familyId.isNotBlank()) {
            "Family ID cannot be empty"
        }

        return ruleUpdates(familyId)
            .catch {
                emit(null)
            }
            .stateIn(
                scope = scope,
                started = SharingStarted.WhileSubscribed(
                    stopTimeoutMillis = 5_000
                ),
                initialValue = null
            )
    }
}
