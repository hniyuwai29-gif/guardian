package com.sunny.guardian.child.communications

import android.content.Context
import com.google.firebase.firestore.ListenerRegistration
import com.sunny.guardian.child.FamilyPreferences
import com.sunny.guardian.core.firebase.FirebaseServices
import kotlinx.coroutines.tasks.await
import org.json.JSONArray

/**
 * Local cache of the parent-written filter settings (settings/callFilter
 * and settings/smsKeywords). Call screening must answer within seconds,
 * so it reads this cache synchronously; a Firestore listener keeps the
 * cache fresh while the process is alive and the communications sync
 * refreshes it every run.
 */
internal object FilterSettingsStore {

    private const val PREFS = "guardian_filter_settings"

    data class CallFilter(val mode: String, val numbers: List<String>)

    @Volatile
    private var listeningFamily: String? = null
    private var registrations: List<ListenerRegistration> = emptyList()

    fun callFilter(context: Context): CallFilter {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CallFilter(
            prefs.getString("call_mode", "off") ?: "off",
            readList(prefs.getString("call_numbers", null))
        )
    }

    fun smsKeywords(context: Context): List<String> =
        readList(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("sms_keywords", null))

    @Synchronized
    fun startListening(context: Context) {
        val app = context.applicationContext
        val familyId = FamilyPreferences.getFamilyId(app)?.takeIf { it.isNotBlank() } ?: return
        if (listeningFamily == familyId) return
        try {
            if (FirebaseServices.auth.currentUser == null) return
        } catch (_: IllegalStateException) {
            return
        }
        registrations.forEach { it.remove() }
        val settings = FirebaseServices.firestore.collection("families").document(familyId).collection("settings")
        registrations = listOf(
            settings.document("callFilter").addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null) {
                    storeCallFilter(
                        app,
                        snapshot.getString("mode") ?: "off",
                        (snapshot.get("numbers") as? List<*>)?.filterIsInstance<String>().orEmpty()
                    )
                }
            },
            settings.document("smsKeywords").addSnapshotListener { snapshot, error ->
                if (error == null && snapshot != null) {
                    storeKeywords(
                        app,
                        (snapshot.get("keywords") as? List<*>)?.filterIsInstance<String>().orEmpty()
                    )
                }
            }
        )
        listeningFamily = familyId
    }

    suspend fun refresh(context: Context) {
        val app = context.applicationContext
        val familyId = FamilyPreferences.getFamilyId(app)?.takeIf { it.isNotBlank() } ?: return
        try {
            if (FirebaseServices.auth.currentUser == null) return
            val settings = FirebaseServices.firestore.collection("families").document(familyId).collection("settings")
            val call = settings.document("callFilter").get().await()
            storeCallFilter(
                app,
                call.getString("mode") ?: "off",
                (call.get("numbers") as? List<*>)?.filterIsInstance<String>().orEmpty()
            )
            val sms = settings.document("smsKeywords").get().await()
            storeKeywords(
                app,
                (sms.get("keywords") as? List<*>)?.filterIsInstance<String>().orEmpty()
            )
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Keep the last cached settings when the refresh cannot complete.
        }
    }

    private fun storeCallFilter(context: Context, mode: String, numbers: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("call_mode", if (mode in listOf("off", "blacklist", "whitelist")) mode else "off")
            .putString("call_numbers", JSONArray(numbers).toString())
            .apply()
    }

    private fun storeKeywords(context: Context, keywords: List<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("sms_keywords", JSONArray(keywords).toString())
            .apply()
    }

    private fun readList(json: String?): List<String> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val array = JSONArray(json)
            List(array.length()) { array.optString(it) }.filter { it.isNotEmpty() }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
