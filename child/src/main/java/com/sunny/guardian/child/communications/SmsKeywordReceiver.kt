package com.sunny.guardian.child.communications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestoreException
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.child.parity.SmsKeywordMatcher
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest
import java.util.Date

internal object SmsKeywordAlerts {

    /**
     * Writes one smsAlerts document per matched keyword. Document IDs are
     * deterministic (sender + minute bucket + keyword hash) so the
     * broadcast receiver and the periodic sync cannot double-report the
     * same message; the create-only rule turns a replay into a denied
     * write, which is treated as already recorded.
     */
    suspend fun write(context: Context, sender: String, at: Long, matches: List<SmsKeywordMatcher.Match>) {
        val familyId = FamilyPreferences.getFamilyId(context)?.takeIf { it.isNotBlank() } ?: return
        if (FirebaseServices.auth.currentUser == null) return
        val collection = FirebaseServices.firestore.collection("families").document(familyId).collection("smsAlerts")
        for (match in matches) {
            try {
                collection.document(alertId(sender, at, match.keyword)).set(
                    mapOf(
                        "address" to sender.take(64),
                        "keyword" to match.keyword.take(80),
                        "snippet" to match.snippet,
                        "timestamp" to Timestamp(Date(at))
                    )
                ).await()
            } catch (error: FirebaseFirestoreException) {
                if (error.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw error
            }
        }
    }

    fun alertId(sender: String, at: Long, keyword: String): String {
        val digits = sender.filter { it.isDigit() }.ifEmpty { "unknown" }
        val hash = MessageDigest.getInstance("SHA-256")
            .digest(keyword.lowercase().toByteArray())
            .joinToString("") { "%02x".format(it) }
            .take(16)
        return "sms_${digits}_${at / 60_000}_$hash"
    }
}

/**
 * Checks each incoming SMS against the parent-written settings/smsKeywords.
 * Only the sender, matched keyword, a short snippet and the time are
 * uploaded for an alert; the message itself is never altered or hidden.
 */
class SmsKeywordReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return
        val sender = messages[0].originatingAddress.orEmpty()
        val body = messages.joinToString("") { it.messageBody.orEmpty() }
        val at = messages[0].timestampMillis.takeIf { it > 0 } ?: System.currentTimeMillis()
        if (body.isEmpty()) return

        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                FilterSettingsStore.refresh(context)
                val matches = SmsKeywordMatcher.find(body, FilterSettingsStore.smsKeywords(context))
                if (matches.isNotEmpty()) {
                    SmsKeywordAlerts.write(context, sender, at, matches)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The periodic sync re-checks received messages as a fallback.
            } finally {
                pending.finish()
            }
        }
    }
}
