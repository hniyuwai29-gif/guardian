package com.sunny.guardian.child.location

import android.content.Context
import android.location.Location
import android.util.Log
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.sunny.guardian.core.models.SafeZone
import kotlinx.coroutines.tasks.await
import org.json.JSONObject

internal class GeofenceMonitor(
    private val context: Context,
    private val family: DocumentReference,
    childUid: String,
    private val sharingSession: String
) {
    private val state = context.getSharedPreferences(
        "geofences_${family.id}_$childUid",
        Context.MODE_PRIVATE
    )
    private val events = family.collection("geofenceEvents")

    suspend fun check(fix: Location, timestamp: Timestamp) {
        if (!stillSharing()) return
        val zones = family.collection("safeZones").get(Source.SERVER).await()
        if (!stillSharing()) return
        if (state.getString("session", null) != sharingSession) {
            check(state.edit().clear().putString("session", sharingSession).commit())
        }

        // Persist crossings before sending them. A restart can replay the same event ID.
        for ((key, value) in state.all) {
            if (key.startsWith("pending:") && value is String) {
                if (!stillSharing()) return
                send(key, JSONObject(value))
            }
        }

        if (!fix.hasAccuracy() || !fix.accuracy.isFinite() || fix.accuracy <= 0f) {
            state.edit().remove("confirmedInside").remove("confirmedAt").apply()
            return
        }

        val distance = FloatArray(1)
        val insideZones = mutableSetOf<String>()
        for (document in zones.documents) {
            if (!stillSharing()) return
            val zone = document.toObject(SafeZone::class.java) ?: continue
            if (!zone.enabled) continue

            val zoneName = zone.name ?: if (document.id == "home") "အိမ်" else continue
            val revision = zone.updatedAt ?: continue
            val key = "zone:${document.id}"
            val configuration = "${revision.seconds}:${revision.nanoseconds}:"
            val previous = state.getString(key, null)?.takeIf { it.startsWith(configuration) }

            Location.distanceBetween(fix.latitude, fix.longitude, zone.latitude, zone.longitude, distance)
            val margin = maxOf(15.0, fix.accuracy.toDouble())
            // Keep the last confirmed side while the fix overlaps the boundary.
            val inside = when {
                distance[0] + margin <= zone.radiusMeters -> true
                distance[0] - margin >= zone.radiusMeters -> false
                else -> continue
            }

            if (inside) insideZones += document.id
            val confirmed = "$configuration$inside"
            if (previous == confirmed) continue
            val edit = state.edit().putString(key, confirmed)
            if (previous == null) {
                // A new or edited zone establishes a baseline without producing an alert.
                check(edit.commit())
                continue
            }

            val pendingKey = "pending:${events.document().id}"
            val event = JSONObject()
                .put("zoneId", document.id)
                .put("zoneName", zoneName)
                .put("transition", if (inside) "entered" else "exited")
                .put("seconds", timestamp.seconds)
                .put("nanoseconds", timestamp.nanoseconds)
            check(edit.putString(pendingKey, event.toString()).commit())
            if (stillSharing()) send(pendingKey, event)
        }

        if (stillSharing()) {
            state.edit().putStringSet("confirmedInside", insideZones)
                .putLong("confirmedAt", timestamp.toDate().time).apply()
        }

        val currentKeys = zones.documents.mapTo(mutableSetOf()) { "zone:${it.id}" }
        val obsoleteKeys = state.all.keys.filter { it.startsWith("zone:") && it !in currentKeys }
        if (obsoleteKeys.isNotEmpty()) {
            val edit = state.edit()
            obsoleteKeys.forEach { edit.remove(it) }
            check(edit.commit())
        }
    }

    companion object {
        fun recentlyInside(context: Context, familyId: String, uid: String, zone: String, now: Long): Boolean {
            if (!LocationPreferences.isEnabled(context) || LocationPreferences.getFamilyId(context) != familyId ||
                !LocationForegroundService.isIndicatorVisible(context)) return false
            val collector = LocationCollector(context)
            if (!collector.hasLocationPermission() || !collector.hasBackgroundPermission()) return false
            val stored = context.getSharedPreferences("geofences_${familyId}_$uid", Context.MODE_PRIVATE)
            return stored.getString("session", null) == LocationPreferences.sharingSession(context) &&
                now - stored.getLong("confirmedAt", 0) in 0L..1_800_000L &&
                zone in stored.getStringSet("confirmedInside", emptySet()).orEmpty()
        }
    }

    private fun stillSharing(): Boolean =
        LocationPreferences.isEnabled(context) &&
            LocationPreferences.getFamilyId(context) == family.id &&
            LocationPreferences.sharingSession(context) == sharingSession &&
            LocationForegroundService.isIndicatorVisible(context)

    private suspend fun send(key: String, event: JSONObject) {
        val data = mapOf(
            "zoneId" to event.getString("zoneId"),
            "zoneName" to event.getString("zoneName"),
            "transition" to event.getString("transition"),
            "timestamp" to Timestamp(event.getLong("seconds"), event.getInt("nanoseconds"))
        )
        try {
            events.document(key.removePrefix("pending:")).set(data).await()
        } catch (error: FirebaseFirestoreException) {
            // A replay after an acknowledged create is denied by the create-only rule.
            if (error.code != FirebaseFirestoreException.Code.PERMISSION_DENIED) throw error
            Log.w("GeofenceMonitor", "Geofence event write denied", error)
        }
        check(state.edit().remove(key).commit())
    }
}
